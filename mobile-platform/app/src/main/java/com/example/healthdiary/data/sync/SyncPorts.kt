package com.example.healthdiary.data.sync

import com.example.healthdiary.data.repository.PendingAnswer
import com.example.healthdiary.data.repository.ProfilePushResult
import kotlinx.coroutines.flow.StateFlow


/**
 * Порты (интерфейсы) для синхронизации.
 *
 * Смысл — отделить логику отправки от Android и Retrofit, чтобы
 * её можно было проверять обычными JVM-тестами с фейками:
 * «сервер ответил 400», «сеть пропала на втором ответе», «очередь
 * пуста». Без этого самая хрупкая часть приложения оставалась
 * непокрытой тестами.
 */

interface AccountSessionProvider {
    fun currentAccountId(): String?
}

interface NetworkStatus {
    val online: StateFlow<Boolean>
    fun isOnline(): Boolean
}

interface OutboxGateway {
    suspend fun refreshPendingCount(accountId: String)
    suspend fun nextPending(accountId: String, limit: Int, now: Long): List<PendingAnswer>
    suspend fun markSent(clientId: String)
    suspend fun markRetry(clientId: String, retryCount: Int, nextAttemptAt: Long, error: String)
    suspend fun markFailed(clientId: String, error: String)
    suspend fun countPending(accountId: String): Int
    suspend fun countByState(accountId: String, state: String): Int

    /**
     * Сколько ответов этого прохождения ещё не принято сервером
     * (любое состояние, кроме `SENT`).
     *
     * Нужно очереди завершений: `complete` уходит только когда все
     * ответы прохождения уже на сервере. Иначе сервер получил бы
     * «опрос завершён» без ответов, а ответы доехали бы следующим
     * запуском — пациент и врач увидели бы завершённое прохождение
     * с пустыми вопросами.
     */
    suspend fun countUnsentForSurvey(accountId: String, surveyId: String): Int
}

/**
 * Запись очереди «прохождение завершено».
 *
 * @property completedAt локальный момент завершения (когда пациент
 *         нажал «Завершить»); сервер ставит своё время, а это остаётся
 *         для разбора порядка событий на устройстве
 */
data class PendingCompletion(
    val accountId: String,
    val surveyId: String,
    val completedAt: Long,
    val retryCount: Int,
    val nextAttemptAt: Long,
    val lastError: String?
)

/**
 * Очередь сообщений «прохождение завершено» — отдельная от очереди
 * ответов, потому что это не ответ на вопрос: у неё нет ни текста
 * вопроса, ни `clientId`, ни значения.
 *
 * Как и ответы, она переживает перезапуск: запись остаётся на
 * устройстве до подтверждения сервера. Ключ — пара
 * `(аккаунт, прохождение)`, поэтому повторное завершение не создаёт
 * второе событие (см. `SurveyCompletionGuard`).
 */
interface SurveyCompletionGateway {

    /** Записи, которые пора отправить (по времени завершения). */
    suspend fun nextPending(
        accountId: String,
        limit: Int,
        now: Long
    ): List<PendingCompletion>

    /** Сервер подтвердил завершение. */
    suspend fun markSent(accountId: String, surveyId: String)

    /** Временная ошибка: откладываем попытку по экспоненте. */
    suspend fun markRetry(
        accountId: String,
        surveyId: String,
        retryCount: Int,
        nextAttemptAt: Long,
        error: String
    )

    /**
     * `409`/`404`: завершить прохождение нельзя (заброшено или чужое).
     * Повторять бессмысленно — событие снимается с очереди, но строка
     * остаётся для журнала и разбора.
     */
    suspend fun markDropped(accountId: String, surveyId: String, error: String)

    /** Окончательный отказ сервера (400/403/422). */
    suspend fun markFailed(accountId: String, surveyId: String, error: String)

    suspend fun countPending(accountId: String): Int
}

/**
 * Отправка «прохождение завершено» на сервер.
 *
 * Ошибка — исключение (`HttpException` для не-2xx, `IOException` для
 * сети): исход разбирает `SurveyCompleteDecision`, а транспорт остаётся
 * глупым, чтобы его можно было заменить фейком в тестах.
 */
interface SurveyCompleter {
    suspend fun complete(surveyId: String)
}

/** Состояния записи очереди завершений (общие с реализацией). */
object SurveyCompletionState {

    /** Ждёт отправки (в том числе после временной ошибки). */
    const val PENDING = "PENDING"

    /** Сервер подтвердил завершение. */
    const val SENT = "SENT"

    /** `409`/`404`: завершение не нужно или невозможно. */
    const val DROPPED = "DROPPED"

    /** Окончательный отказ сервера. */
    const val FAILED = "FAILED"
}

interface ProfileSyncGateway {
    suspend fun hasPendingChanges(accountId: String): Boolean

    /**
     * Отправка локальных правок с разрешением конфликта:
     * серверная версия может оказаться новее (см. `ProfileConflict`).
     * Возвращает исход, чтобы вызывающий код мог отличить
     * «отправлено» от «сервер победил» и «сеть недоступна».
     */
    suspend fun pushToServer(accountId: String): ProfilePushResult
}

/**
 * Состояние «серверная сессия истекла».
 *
 * Флаг живёт в настройках (переживает перезапуск), а поток нужен
 * экрану: Главная показывает баннер «Сессия истекла — войдите заново».
 * Координатор не знает ни про SharedPreferences, ни про Compose.
 */
interface SessionExpiryGateway {

    /** Флаг для экранов. */
    val expired: StateFlow<Boolean>

    fun isExpired(): Boolean

    /** Сервер ответил 401: сессия больше не действует. */
    fun markExpired()

    /** Сессия восстановлена (вход, выход): флаг снимается. */
    fun clearExpired()
}

interface AnswerUploader {
    /**
     * Отправляет ответы одного опроса одним запросом.
     * Пустой список не передаётся.
     */
    suspend fun upload(answers: List<PendingAnswer>)
}
