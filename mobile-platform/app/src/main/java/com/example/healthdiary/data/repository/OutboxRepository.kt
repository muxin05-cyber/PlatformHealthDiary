package com.example.healthdiary.data.repository

import android.content.ContentValues
import com.example.healthdiary.core.security.AccountAccess
import com.example.healthdiary.core.security.CryptoManager
import com.example.healthdiary.core.security.RecordAad
import com.example.healthdiary.core.storage.AppDatabase
import com.example.healthdiary.data.sync.OutboxGateway
import com.example.healthdiary.core.util.AppDispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Ответ, ожидающий отправки на сервер.
 */
data class PendingAnswer(
    val clientId: String,
    val accountId: String,
    val surveyId: String,
    val questionId: String,
    val questionText: String,
    val answer: String,
    val answeredAt: Long,
    val retryCount: Int,
    val nextAttemptAt: Long,
    val lastError: String?
)

/**
 * Очередь исходящих ответов (outbox).
 *
 * Ответы попадают сюда сразу после завершения опроса и лежат
 * на устройстве до успешной отправки. Это ключевая часть
 * офлайн-режима: без интернета пользователь проходит опрос
 * как обычно, а данные уходят позже сами.
 */
class OutboxRepository(
    private val database: AppDatabase,
    private val crypto: CryptoManager,
    /**
     * Аккаунт, открытый на устройстве. Очередь отдаёт ответы только
     * ему: чужой `accountId` в вызове — отказ, а не чужие строки
     * (см. [AccountAccess]).
     */
    private val currentAccountId: () -> String? = { null }
) : OutboxGateway {

    companion object {
        const val STATE_PENDING = "PENDING"
        const val STATE_SENT = "SENT"
        const val STATE_FAILED = "FAILED"
    }

    private val _pendingCount = MutableStateFlow(0)

    val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()

    /** Данные этого аккаунта можно читать/менять. */
    private fun owns(accountId: String): Boolean =
        AccountAccess.isOwner(accountId, currentAccountId())

    override suspend fun refreshPendingCount(accountId: String) {
        _pendingCount.value = withContext(AppDispatchers.io) {
            countPending(accountId)
        }
    }

    override suspend fun countPending(accountId: String): Int =
        withContext(AppDispatchers.io) {
            if (!owns(accountId)) return@withContext 0

            database.readableDatabase.rawQuery(
                "SELECT COUNT(*) FROM ${AppDatabase.TABLE_OUTBOX} " +
                        "WHERE account_id = ? AND state = ?",
                arrayOf(accountId, STATE_PENDING)
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        }

    /**
     * Ответы конкретного аккаунта, которые пора отправить.
     *
     * Фильтр по `account_id` обязателен: на одном устройстве может
     * быть несколько аккаунтов, и без него неотправленные ответы
     * первого пользователя ушли бы с токеном второго.
     */
    override suspend fun nextPending(
        accountId: String,
        limit: Int,
        now: Long
    ): List<PendingAnswer> = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext emptyList()

        val failed = mutableListOf<String>()

        val pending = database.readableDatabase.rawQuery(
            "SELECT client_id, account_id, survey_id, question_id, " +
                    "question_text_encrypted, answer_encrypted, answered_at, " +
                    "retry_count, next_attempt_at, last_error " +
                    "FROM ${AppDatabase.TABLE_OUTBOX} " +
                    "WHERE account_id = ? AND state = ? AND next_attempt_at <= ? " +
                    "ORDER BY answered_at, client_id LIMIT ?",
            arrayOf(accountId, STATE_PENDING, now.toString(), limit.toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val answer = readPendingAnswer(cursor, accountId)

                    if (answer == null) {
                        failed.add(cursor.getString(0))
                    } else {
                        add(answer)
                    }
                }
            }
        }

        // Строка не расшифровывается (повреждена или от старой схемы) —
        // не отправляем пустое значение на сервер, помечаем FAILED.
        failed.forEach { clientId ->
            markFailed(clientId, "Не удалось расшифровать ответ")
        }

        pending
    }

    override suspend fun markSent(clientId: String) = withContext(AppDispatchers.io) {
        database.writableDatabase.execSQL(
            "UPDATE ${AppDatabase.TABLE_OUTBOX} SET state = ?, last_error = NULL " +
                    "WHERE client_id = ?",
            arrayOf<Any?>(STATE_SENT, clientId)
        )

        Unit
    }

    /**
     * Фиксирует неудачную попытку: увеличивает счётчик и
     * откладывает следующий заход по экспоненте.
     */
    override suspend fun markRetry(
        clientId: String,
        retryCount: Int,
        nextAttemptAt: Long,
        error: String
    ) = withContext(AppDispatchers.io) {
        database.writableDatabase.execSQL(
            "UPDATE ${AppDatabase.TABLE_OUTBOX} " +
                    "SET retry_count = ?, next_attempt_at = ?, last_error = ? " +
                    "WHERE client_id = ?",
            arrayOf<Any?>(retryCount, nextAttemptAt, error.take(300), clientId)
        )

        Unit
    }

    /**
     * Ответ отклонён сервером окончательно (400/403/422 и т.п.).
     * Повторять бессмысленно: данные не станут валиднее, а очередь
     * будет бесконечно висеть. Такие ответы видны пользователю
     * счётчиком «не удалось отправить».
     */
    override suspend fun markFailed(
        clientId: String,
        error: String
    ) = withContext(AppDispatchers.io) {
        database.writableDatabase.execSQL(
            "UPDATE ${AppDatabase.TABLE_OUTBOX} " +
                    "SET state = ?, retry_count = retry_count + 1, last_error = ? " +
                    "WHERE client_id = ?",
            arrayOf<Any?>(STATE_FAILED, error.take(300), clientId)
        )

        Unit
    }

    /**
     * Возврат отклонённых ответов в очередь: пользователь нажал
     * «Повторить» после того, как починили сервер.
     */
    suspend fun requeueFailed(accountId: String): Int =
        withContext(AppDispatchers.io) {

            if (!owns(accountId)) return@withContext 0

            val updated = database.writableDatabase.update(
                AppDatabase.TABLE_OUTBOX,
                ContentValues().apply {
                    put("state", STATE_PENDING)
                    put("retry_count", 0)
                    put("next_attempt_at", 0L)
                },
                "account_id = ? AND state = ?",
                arrayOf<String>(accountId, STATE_FAILED)
            )

            refreshPendingCount(accountId)

            updated
        }

    override suspend fun countByState(
        accountId: String,
        state: String
    ): Int = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext 0

        database.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ${AppDatabase.TABLE_OUTBOX} " +
                    "WHERE account_id = ? AND state = ?",
            arrayOf(accountId, state)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    /**
     * Сколько ответов этого прохождения сервер ещё не принял (v270).
     *
     * Считаются все состояния, кроме `SENT`: и ждущие отправки, и
     * отложенные, и отклонённые. Нужно очереди завершений — `complete`
     * отправляется только когда ответы уже на сервере. Отклонённый
     * ответ тоже держит завершение: иначе сервер получил бы
     * «прохождение завершено» с дырой в ответах, а пациент увидел бы
     * итог, которого на сервере нет. После «Повторить» отклонённые
     * ответы возвращаются в `PENDING` и уезжают вместе с завершением.
     */
    override suspend fun countUnsentForSurvey(
        accountId: String,
        surveyId: String
    ): Int = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext 0

        database.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ${AppDatabase.TABLE_OUTBOX} " +
                    "WHERE account_id = ? AND survey_id = ? AND state <> ?",
            arrayOf(accountId, surveyId, STATE_SENT)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    suspend fun pendingForAccount(accountId: String): List<PendingAnswer> =
        withContext(AppDispatchers.io) {

            if (!owns(accountId)) return@withContext emptyList()

            val failed = mutableListOf<String>()

            val pending = database.readableDatabase.rawQuery(
                "SELECT client_id, account_id, survey_id, question_id, " +
                        "question_text_encrypted, answer_encrypted, answered_at, " +
                        "retry_count, next_attempt_at, last_error " +
                        "FROM ${AppDatabase.TABLE_OUTBOX} " +
                        "WHERE account_id = ? AND state = ? " +
                        "ORDER BY answered_at, client_id",
                arrayOf(accountId, STATE_PENDING)
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val answer = readPendingAnswer(cursor, accountId)

                        if (answer == null) {
                            failed.add(cursor.getString(0))
                        } else {
                            add(answer)
                        }
                    }
                }
            }

            failed.forEach { clientId ->
                markFailed(clientId, "Не удалось расшифровать ответ")
            }

            pending
        }

    /**
     * Читает строку очереди и расшифровывает текст вопроса и ответ.
     * Возвращает null, если расшифровка не удалась: такие строки
     * отправлять нельзя (на сервер ушло бы пустое значение).
     *
     * Запись привязана к своим идентификаторам (AAD): если строку
     * переставили в другой опрос/вопрос того же аккаунта, GCM не сойдётся
     * и ответ будет помечен нерасшифрованным, а не уйдёт «под чужим
     * вопросом». Записи до появления AAD читаются запасным путём.
     */
    private fun readPendingAnswer(
        cursor: android.database.Cursor,
        accountId: String
    ): PendingAnswer? {

        val surveyId = cursor.getString(2)
        val questionId = cursor.getString(3)

        val aad = RecordAad.outbox(accountId, surveyId, questionId)

        val questionText = crypto.decryptFor(accountId, cursor.getString(4), aad)
        val answer = crypto.decryptFor(accountId, cursor.getString(5), aad)

        if (questionText == null || answer == null) return null

        return PendingAnswer(
            clientId = cursor.getString(0),
            accountId = cursor.getString(1),
            surveyId = surveyId,
            questionId = questionId,
            questionText = questionText,
            answer = answer,
            answeredAt = cursor.getLong(6),
            retryCount = cursor.getInt(7),
            nextAttemptAt = cursor.getLong(8),
            lastError = cursor.getString(9)
        )
    }
}
