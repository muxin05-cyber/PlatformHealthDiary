package com.example.healthdiary.data.repository

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.example.healthdiary.core.security.AccountAccess
import com.example.healthdiary.core.storage.AppDatabase
import com.example.healthdiary.core.util.AppDispatchers
import com.example.healthdiary.data.sync.PendingCompletion
import com.example.healthdiary.data.sync.SurveyCompletionGateway
import com.example.healthdiary.data.sync.SurveyCompletionState
import kotlinx.coroutines.withContext
import retrofit2.HttpException

/**
 * Очередь сообщений «прохождение завершено» (v270).
 *
 * Зачем отдельная очередь. Завершение прохождения — это отдельное
 * событие для сервера: при ветвлении последний вопрос маршрута не
 * обязательно последний в списке, и по одним ответам сервер не отличает
 * «прошёл до конца» от «остановился на середине». Событие, как и
 * ответы, обязано доехать даже без сети, поэтому оно ложится в свою
 * таблицу и отправляется той же синхронизацией.
 *
 * Почему не строка в очереди ответов: у события нет ни вопроса, ни
 * значения ответа, ни `clientId`, а `NOT NULL`-колонки очереди ответов
 * пришлось бы заполнять пустышками — сервер получил бы «ответ на
 * несуществующий вопрос».
 *
 * Ключ таблицы — `(account_id, survey_id)`: повторное завершение того же
 * прохождения не создаёт второе событие. Это и есть локальная
 * идемпотентность: сервер идемпотентен сам, а клиент даже не пробует
 * отправить второй раз.
 *
 * Строки не шифруются: в них нет ни ответов, ни названия опроса — только
 * два идентификатора, местное время и состояние отправки.
 */
class SurveyCompletionRepository(
    private val database: AppDatabase,
    /**
     * Аккаунт, открытый на устройстве: очередь отдаёт и меняет события
     * только ему (см. [AccountAccess]).
     */
    private val currentAccountId: () -> String? = { null }
) : SurveyCompletionGateway {

    /** Данные этого аккаунта можно читать/менять. */
    private fun owns(accountId: String): Boolean =
        AccountAccess.isOwner(accountId, currentAccountId())

    /**
     * Ставит событие в очередь внутри **уже открытой** транзакции
     * завершения прохождения.
     *
     * Так `complete` не может потеряться между записью ответов и
     * пометкой «завершён»: либо в базе есть и то, и другое, либо
     * ничего (транзакция откатывается, черновики остаются).
     *
     * Повторный вызов ничего не меняет: `INSERT OR IGNORE` по ключу
     * `(account, survey)` — существующая строка любого состояния
     * остаётся как есть (см. [SurveyCompletionGuard]).
     *
     * @return `true`, если строки ещё не было
     */
    internal fun enqueueInTransaction(
        db: SQLiteDatabase,
        accountId: String,
        surveyId: String,
        completedAt: Long
    ): Boolean {

        if (accountId.isBlank() || surveyId.isBlank()) return false

        val inserted = db.insertWithOnConflict(
            AppDatabase.TABLE_SURVEY_COMPLETIONS,
            null,
            ContentValues().apply {
                put("account_id", accountId)
                put("survey_id", surveyId)
                put("completed_at", completedAt)
                put("state", SurveyCompletionState.PENDING)
                put("retry_count", 0)
                put("next_attempt_at", 0L)
                put("last_error", null as String?)
            },
            SQLiteDatabase.CONFLICT_IGNORE
        )

        return inserted != -1L
    }

    /**
     * Постановка в очередь вне транзакции завершения.
     *
     * Нужна там, где прохождение уже отмечено завершённым раньше
     * (повторный заход на экран итога), а события в очереди нет —
     * например, база осталась с версии до v270.
     *
     * @return `true`, если событие добавлено
     */
    suspend fun enqueue(
        accountId: String,
        surveyId: String,
        completedAt: Long
    ): Boolean = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext false

        runCatching {
            enqueueInTransaction(
                db = database.writableDatabase,
                accountId = accountId,
                surveyId = surveyId,
                completedAt = completedAt
            )
        }.getOrDefault(false)
    }

    override suspend fun nextPending(
        accountId: String,
        limit: Int,
        now: Long
    ): List<PendingCompletion> = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext emptyList()

        database.readableDatabase.rawQuery(
            "SELECT account_id, survey_id, completed_at, retry_count, " +
                    "next_attempt_at, last_error " +
                    "FROM ${AppDatabase.TABLE_SURVEY_COMPLETIONS} " +
                    "WHERE account_id = ? AND state = ? AND next_attempt_at <= ? " +
                    "ORDER BY completed_at, survey_id LIMIT ?",
            arrayOf(
                accountId,
                SurveyCompletionState.PENDING,
                now.toString(),
                limit.toString()
            )
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(
                        PendingCompletion(
                            accountId = cursor.getString(0),
                            surveyId = cursor.getString(1),
                            completedAt = cursor.getLong(2),
                            retryCount = cursor.getInt(3),
                            nextAttemptAt = cursor.getLong(4),
                            lastError = cursor.getString(5)
                        )
                    )
                }
            }
        }
    }

    override suspend fun markSent(accountId: String, surveyId: String) =
        updateState(
            accountId = accountId,
            surveyId = surveyId,
            state = SurveyCompletionState.SENT,
            extra = "last_error = NULL"
        )

    override suspend fun markRetry(
        accountId: String,
        surveyId: String,
        retryCount: Int,
        nextAttemptAt: Long,
        error: String
    ) = updateState(
        accountId = accountId,
        surveyId = surveyId,
        state = SurveyCompletionState.PENDING,
        extra = "retry_count = $retryCount, " +
                "next_attempt_at = $nextAttemptAt, " +
                "last_error = ${quote(error.take(300))}"
    )

    override suspend fun markDropped(
        accountId: String,
        surveyId: String,
        error: String
    ) = updateState(
        accountId = accountId,
        surveyId = surveyId,
        state = SurveyCompletionState.DROPPED,
        extra = "last_error = ${quote(error.take(300))}"
    )

    override suspend fun markFailed(
        accountId: String,
        surveyId: String,
        error: String
    ) = updateState(
        accountId = accountId,
        surveyId = surveyId,
        state = SurveyCompletionState.FAILED,
        extra = "retry_count = retry_count + 1, " +
                "last_error = ${quote(error.take(300))}"
    )

    override suspend fun countPending(accountId: String): Int =
        withContext(AppDispatchers.io) {

            if (!owns(accountId)) return@withContext 0

            database.readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM ${AppDatabase.TABLE_SURVEY_COMPLETIONS} " +
                        "WHERE account_id = ? AND state = ?",
                arrayOf(accountId, SurveyCompletionState.PENDING)
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        }

    /**
     * Одно действие над строкой очереди: состояние плюс дополнительные
     * поля одним `UPDATE`.
     *
     * `extra` собирается здесь из чисел и экранированной строки:
     * значения не приходят из интерфейса, но экранирование оставлено,
     * чтобы текст ошибки сервера не сломал SQL.
     */
    private suspend fun updateState(
        accountId: String,
        surveyId: String,
        state: String,
        extra: String
    ) = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext Unit

        runCatching {
            database.writableDatabase.execSQL(
                "UPDATE ${AppDatabase.TABLE_SURVEY_COMPLETIONS} " +
                        "SET state = ?, $extra " +
                        "WHERE account_id = ? AND survey_id = ?",
                arrayOf<Any?>(state, accountId, surveyId)
            )
        }

        Unit
    }

    private companion object {

        /** Строковый литерал SQL с экранированными кавычками. */
        fun quote(value: String): String =
            "'" + value.replace("'", "''") + "'"
    }
}

/**
 * Правила очереди завершений — без Android и без базы.
 *
 * Вынесено отдельным объектом, как [CompletionGuard]: поведение
 * «повторный финиш не дублирует событие» и «complete не обгоняет
 * ответы» фиксируется JVM-тестом, а не только чтением кода.
 */
internal object SurveyCompletionGuard {

    /**
     * Нужно ли писать событие, если строка с таким ключом уже есть.
     *
     * `null` — строки нет, событие новое. `PENDING` — прежняя попытка
     * ещё не ушла, повторно создавать нечего. `SENT`/`DROPPED`/
     * `FAILED` — событие уже закрыто: второй раз отправлять нельзя,
     * иначе на сервере появится второе событие завершения.
     */
    fun shouldEnqueue(existingState: String?): Boolean =
        existingState == null || existingState == SurveyCompletionState.PENDING

    /**
     * Пора ли отправлять `complete`.
     *
     * @param unsentAnswers сколько ответов прохождения ещё не принято
     *        сервером (см. `OutboxGateway.countUnsentForSurvey`)
     */
    fun isReadyToSend(unsentAnswers: Int): Boolean = unsentAnswers <= 0
}

/**
 * Что делать с исходом отправки `complete`.
 *
 * Отдельно от [com.example.healthdiary.data.sync.SyncFailureClassifier]:
 * там `404` — временная ошибка («опрос ещё не дошёл до сервера», бывает
 * при офлайн-регистрации), и ответы повторяются. Для завершения это
 * неверно: `complete` отправляется только после того, как ответы этого
 * прохождения уже приняты сервером, значит прохождение на сервере
 * существует. `404` здесь означает «чужое прохождение», а `409` —
 * «заброшено» (abandoned): завершать нечего, повтор вернёт тот же код.
 */
internal object SurveyCompleteDecision {

    /** Исход одного вызова `complete`. */
    enum class Outcome {

        /** Сервер подтвердил завершение (`2xx`). */
        CONFIRMED,

        /** `409`/`404`: завершить нельзя. Событие снимается с очереди. */
        DROPPED,

        /** `401`: сессия истекла — нужен повторный вход. */
        SESSION_EXPIRED,

        /** Нет сети, `5xx`, `408`, `429` — повторим по экспоненте. */
        RETRY,

        /** Остальные `4xx`: сервер отклонил окончательно. */
        FAILED
    }

    /** @param error исключение запроса или `null`, если сервер ответил `2xx` */
    fun of(error: Throwable?): Outcome = when {

        error == null -> Outcome.CONFIRMED

        /*
         * Не HTTP-ошибка (IOException, таймаут, обрыв) — сеть. Повтор
         * по экспоненте безопасен: вызов идемпотентен.
         */
        error !is HttpException -> Outcome.RETRY

        else -> when (error.code()) {

            409 -> Outcome.DROPPED
            404 -> Outcome.DROPPED
            401 -> Outcome.SESSION_EXPIRED
            408, 429 -> Outcome.RETRY
            in 500..599 -> Outcome.RETRY
            else -> Outcome.FAILED
        }
    }

    /**
     * Короткая причина для журнала действий: только слова, без
     * идентификаторов прохождения.
     */
    fun reason(error: Throwable?): String = when (error) {
        null -> "ok"
        is HttpException -> "http_${error.code()}"
        is java.io.IOException -> "network"
        else -> error.javaClass.simpleName.ifBlank { "unknown" }
    }
}
