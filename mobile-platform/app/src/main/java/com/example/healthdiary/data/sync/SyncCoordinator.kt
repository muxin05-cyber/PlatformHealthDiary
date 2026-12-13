package com.example.healthdiary.data.sync

import com.example.healthdiary.core.sync.Backoff
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.data.repository.PendingAnswer
import com.example.healthdiary.data.repository.SurveyCompleteDecision
import com.example.healthdiary.data.repository.SurveyCompletionGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.io.IOException

data class SyncResult(
    val sent: Int = 0,

    /** Ответы, которые сервер отклонил окончательно. */
    val rejected: Int = 0,

    /** Осталось в очереди на отправку. */
    val remaining: Int = 0,

    /** Всего отклонённых ответов у аккаунта. */
    val rejectedTotal: Int = 0,

    /** Серверная сессия больше не действует (401) — нужен повторный вход. */
    val sessionExpired: Boolean = false,

    /**
     * Сколько прохождений сервер подтвердил завершёнными в этот запуск
     * (v270). Экран итога этого не ждёт: завершение локальное,
     * отправка идёт следом.
     */
    val completed: Int = 0,

    /**
     * Сколько событий завершения снято с очереди без отправки: `409`
     * (заброшено) или `404` (чужое прохождение). Это не ошибка для
     * пациента — опрос уже завершён на устройстве.
     */
    val completeDropped: Int = 0,

    val skippedReason: String? = null
) {
    val isSkipped: Boolean get() = skippedReason != null
}

/**
 * Отправка накопленного на сервер.
 *
 * Без WorkManager (его нет в офлайн-наборе зависимостей):
 *  • просыпаемся, когда появилась сеть (NetworkStatus);
 *  • раз в 15 минут проверяем очередь, пока приложение живо;
 *  • вручную по кнопке «Отправить».
 *
 * Ошибки делятся на четыре класса (см. [SyncFailureKind]):
 *  • временные (нет сети, 5xx, 408, 429) — откладываем попытку
 *    по экспоненте и прекращаем обход, чтобы не долбить сервер;
 *  • 404 — тоже временная (офлайн-регистрация: опрос мог ещё не
 *    дойти до сервера), но с верхней границей повторов: после
 *    [SyncFailureClassifier.MAX_NOT_FOUND_ATTEMPTS] ответ помечается
 *    FAILED с понятным текстом, чтобы «битый» ответ не жил вечно;
 *  • 401 — сессия истекла: ответы НЕ помечаются FAILED и не
 *    ретраятся, обход прекращается, а приложение получает сигнал
 *    «сессия истекла» (баннер на Главной и повторный вход);
 *  • окончательные (400, 403, 422) — статус FAILED, обход
 *    продолжается. Иначе «битый» ответ вечно занимал бы голову
 *    очереди, а счётчик «ждут отправки» рос бы без причины. Пакет из
 *    нескольких ответов разбирается по одному: один непринятый ответ
 *    не утягивает за собой нормальные (см. [isolateRejected]).
 *
 * Один запуск разбирает несколько порций очереди
 * ([MAX_ROUNDS_PER_SYNC] × [BATCH_LIMIT]): иначе «последние» ответы
 * длинного опроса доезжали бы только следующим запуском, то есть до
 * 15 минут спустя, и завершение прохождения на сервере откладывалось.
 *
 * После ответов тот же запуск отправляет очередь «прохождение
 * завершено» ([dispatchCompletions]): завершение — отдельный вызов
 * `POST api/surveys/{instanceId}/complete`, и он уходит только когда
 * ответы прохождения уже приняты сервером.
 */
class SyncCoordinator(
    private val scope: CoroutineScope,
    private val network: NetworkStatus,
    private val session: AccountSessionProvider,
    private val outbox: OutboxGateway,
    private val profile: ProfileSyncGateway,
    private val uploader: AnswerUploader,
    /**
     * Очередь «прохождение завершено» (v270). Отдельная от [outbox]:
     * завершение — не ответ на вопрос, у него нет ни вопроса, ни
     * значения, но доехать до сервера оно обязано так же.
     */
    private val completions: SurveyCompletionGateway,
    /** Отправка одного события завершения; ошибки — исключением. */
    private val completer: SurveyCompleter,
    /** Флаг «сессия истекла»: ставится при 401, снимается при входе/выходе. */
    private val sessionExpiry: SessionExpiryGateway,
    /** Отметка «была успешная отправка» — вынесена колбэком,
     *  чтобы координатор не зависел от SharedPreferences. */
    private val onSynced: (Long) -> Unit = {}
) {

    private val mutex = Mutex()

    private var started = false

    fun start() {

        if (started) return
        started = true

        scope.launch {
            network.online.collect { online ->
                if (online) syncNow()
            }
        }

        scope.launch {
            while (isActive) {
                delay(PERIODIC_INTERVAL_MS)

                if (network.isOnline()) {
                    syncNow()
                }
            }
        }
    }

    /**
     * Одна попытка отправить очередь. Возвращает статистику,
     * которая нужна экрану для сообщения пользователю.
     */
    suspend fun syncNow(): SyncResult = mutex.withLock {

        Breadcrumbs.event("sync:start")

        val accountId = session.currentAccountId()
            ?: return@withLock SyncResult(skippedReason = "no_session").also {
                Breadcrumbs.event("sync:skip", "no_session")
            }

        /*
         * Сессия уже признана истёкшей: повторять отправку нельзя —
         * каждый заход получит 401 и только зря растратит батарею.
         * Ждём повторного входа: он снимет флаг.
         */
        if (sessionExpiry.isExpired()) {
            outbox.refreshPendingCount(accountId)
            return@withLock SyncResult(
                remaining = outbox.countPending(accountId),
                rejectedTotal = outbox.countByState(
                    accountId,
                    OutboxGatewayState.FAILED
                ),
                sessionExpired = true,
                skippedReason = REASON_SESSION_EXPIRED
            ).also {
                Breadcrumbs.event("sync:skip", "session_expired")
            }
        }

        if (!network.isOnline()) {
            outbox.refreshPendingCount(accountId)
            return@withLock SyncResult(skippedReason = "offline").also {
                Breadcrumbs.event("sync:skip", "offline")
            }
        }

        /*
         * Профиль отправляем первым: без него ответы на сервере
         * не к кому привязать, если пользователь вошёл на новом
         * устройстве и локальный профиль ещё не уехал.
         */
        if (profile.hasPendingChanges(accountId)) {
            profile.pushToServer(accountId)
        }

        var sent = 0
        var rejected = 0
        var sessionExpired = false

        /*
         * Пакетов за один запуск может быть несколько: очередь читается
         * порциями (BATCH_LIMIT), и раньше всё, что не влезло в первую
         * порцию, ждало следующего запуска — до 15 минут, а при
         * выключенном экране и дольше. Пациент, прошедший длинный опрос
         * офлайн, не получал на сервере «все ответы» сразу: последние
         * вопросы доезжали отдельным заходом, а прогресс и завершение
         * прохождения на сервере откладывались.
         *
         * Ограничение по числу кругов остаётся: один запуск не должен
         * занимать эфир бесконечно (MAX_ROUNDS_PER_SYNC × BATCH_LIMIT).
         */
        val handled = mutableSetOf<String>()
        var shouldStop = false
        var rounds = 0

        while (!shouldStop && rounds < MAX_ROUNDS_PER_SYNC) {

            rounds++

            val pending = outbox.nextPending(
                accountId = accountId,
                limit = BATCH_LIMIT,
                now = System.currentTimeMillis()
            )

            if (pending.isEmpty()) break

            /*
             * Источник вернул уже обработанные строки — значит, статус
             * в очереди не изменился (сбой записи). Повторять тот же
             * пакет нельзя: это дубликаты на сервере и лишний трафик.
             */
            if (pending.any { it.clientId in handled }) break

            pending.forEach { handled += it.clientId }

            val batch = sendBatch(pending)

            sent += batch.sent
            rejected += batch.rejected
            sessionExpired = sessionExpired || batch.sessionExpired
            shouldStop = batch.stop
        }

        val remaining = outbox.countPending(accountId)
        outbox.refreshPendingCount(accountId)

        /*
         * v270: «прохождение завершено» — отдельным вызовом после
         * ответов, а не вместо них и не вместе с ними.
         *
         * Проход выполняется всегда, когда он вообще возможен (есть
         * сеть и сессия), даже если сейчас не ушло ни одного ответа:
         * типичный случай — приложение упало сразу после успешной
         * отправки ответов, и событие завершения ждёт в очереди с
         * прошлого запуска.
         *
         * Порядок держит `SurveyCompletionGuard.isReadyToSend`: пока
         * по прохождению есть неотправленные ответы (в том числе
         * отклонённые, ждущие «Повторить»), событие не отправляется.
         * После 401 не отправляем ничего: сервер всё равно ответит 401.
         */
        var completed = 0
        var completeDropped = 0

        if (!sessionExpired) {

            val outcome = dispatchCompletions(accountId)

            completed = outcome.confirmed
            completeDropped = outcome.dropped
            sessionExpired = outcome.sessionExpired
        }

        if (sent > 0 || completed > 0) {

            /*
             * Успешный контакт с сервером — даже если это было только
             * подтверждение завершения: Главная показывает «данные
             * обновлены только что» по этой отметке.
             */
            onSynced(System.currentTimeMillis())

            /*
             * Только счётчики: ни идентификаторов ответов, ни опросов.
             * По «sent» и «remaining» видно, доехала ли очередь.
             */
            Breadcrumbs.event("sync:ok", "sent=$sent remaining=$remaining")
        }

        if (rejected > 0) {
            Breadcrumbs.event("sync:error:rejected", "count=$rejected")
        }

        SyncResult(
            sent = sent,
            rejected = rejected,
            remaining = remaining,
            rejectedTotal = outbox.countByState(
                accountId,
                OutboxGatewayState.FAILED
            ),
            sessionExpired = sessionExpired,
            completed = completed,
            completeDropped = completeDropped,
            skippedReason = if (sessionExpired) REASON_SESSION_EXPIRED else null
        )
    }

    /**
     * Что произошло с событиями завершения за один запуск (v270).
     *
     * @param confirmed сервер подтвердил завершение
     * @param dropped события сняты с очереди: `409` (заброшено) или
     *        `404` (чужое прохождение)
     */
    private data class CompletionOutcome(
        val confirmed: Int = 0,
        val dropped: Int = 0,
        val sessionExpired: Boolean = false
    )

    /**
     * Отправка очереди «прохождение завершено» (v270).
     *
     * Полный контракт: `POST api/surveys/{instanceId}/complete`, `200`
     * `{"status":"completed","completedAt":…}` — идемпотентно, `409` для
     * заброшенного прохождения, `404` для чужого.
     *
     * Правила:
     *  • событие берётся, только если по прохождению нет неотправленных
     *    ответов — иначе сервер получил бы «завершено» с дырой в ответах;
     *  • `409`/`404` — ожидаемые исходы: событие снимается, ошибка
     *    пишется в журнал, повтор не делается (код повторится);
     *  • `401` — флаг сессии и остановка, как у ответов;
     *  • нет сети, `5xx`, `408`, `429` — отложить по экспоненте;
     *  • остальные `4xx` — окончательный отказ, строка помечается
     *    `FAILED` и остаётся на устройстве для разбора.
     *
     * Ошибки не пробрасываются наружу: завершение на сервере — не то,
     * из-за чего стоит ронять синхронизацию ответов.
     */
    private suspend fun dispatchCompletions(accountId: String): CompletionOutcome {

        val pending = runCatching {
            completions.nextPending(
                accountId = accountId,
                limit = MAX_COMPLETIONS_PER_SYNC,
                now = System.currentTimeMillis()
            )
        }.getOrDefault(emptyList())

        var confirmed = 0
        var dropped = 0

        for (completion in pending) {

            /*
             * Ответы ещё не приняты сервером — событие ждёт. Проверка
             * локальная и дешёвая, поэтому выполняется перед каждым
             * сетевым вызовом.
             */
            val unsent = runCatching {
                outbox.countUnsentForSurvey(accountId, completion.surveyId)
            }.getOrDefault(0)

            if (!SurveyCompletionGuard.isReadyToSend(unsent)) continue

            val failure = runCatching {
                completer.complete(completion.surveyId)
            }.exceptionOrNull()

            when (SurveyCompleteDecision.of(failure)) {

                SurveyCompleteDecision.Outcome.CONFIRMED -> {
                    completions.markSent(accountId, completion.surveyId)
                    confirmed++
                    Breadcrumbs.event("complete:ok")
                }

                SurveyCompleteDecision.Outcome.DROPPED -> {
                    /*
                     * 409/404: прохождение заброшено или чужое.
                     * Повтор вернёт тот же код, поэтому событие
                     * снимается. Экран итога уже показан — пациент
                     * ничего не замечает.
                     */
                    completions.markDropped(
                        accountId = accountId,
                        surveyId = completion.surveyId,
                        error = SurveyCompleteDecision.reason(failure)
                    )
                    dropped++
                    Breadcrumbs.event(
                        "complete:dropped",
                        SurveyCompleteDecision.reason(failure)
                    )
                }

                SurveyCompleteDecision.Outcome.SESSION_EXPIRED -> {
                    sessionExpiry.markExpired()
                    Breadcrumbs.event("complete:error", "session_expired")
                    return CompletionOutcome(
                        confirmed = confirmed,
                        dropped = dropped,
                        sessionExpired = true
                    )
                }

                SurveyCompleteDecision.Outcome.RETRY -> {

                    val attempt = completion.retryCount + 1

                    completions.markRetry(
                        accountId = accountId,
                        surveyId = completion.surveyId,
                        retryCount = attempt,
                        nextAttemptAt = Backoff.nextAttemptAt(
                            now = System.currentTimeMillis(),
                            retryCount = attempt
                        ),
                        error = SurveyCompleteDecision.reason(failure)
                    )

                    Breadcrumbs.event(
                        "complete:error:retry",
                        SurveyCompleteDecision.reason(failure)
                    )

                    // Сеть, скорее всего, недоступна целиком: остальные
                    // события подождут следующего запуска.
                    return CompletionOutcome(
                        confirmed = confirmed,
                        dropped = dropped
                    )
                }

                SurveyCompleteDecision.Outcome.FAILED -> {
                    completions.markFailed(
                        accountId = accountId,
                        surveyId = completion.surveyId,
                        error = SurveyCompleteDecision.reason(failure)
                    )
                    Breadcrumbs.event(
                        "complete:error:rejected",
                        SurveyCompleteDecision.reason(failure)
                    )
                }
            }
        }

        return CompletionOutcome(confirmed = confirmed, dropped = dropped)
    }

    /**
     * Что произошло с одним пакетом ответов.
     *
     * @param stop прекратить обход: ошибка временная (нет сети, 5xx,
     *        429) или сессия истекла — следующие пакеты ждут
     * @param sessionExpired сервер ответил 401
     */
    private data class BatchOutcome(
        val sent: Int = 0,
        val rejected: Int = 0,
        val stop: Boolean = false,
        val sessionExpired: Boolean = false
    )

    /**
     * Отправляет пакет очереди: по одному запросу на прохождение.
     *
     * Группировка по опросу нужна серверу: он принимает массив ответов
     * одного прохождения и считает прогресс по факту записи.
     */
    private suspend fun sendBatch(pending: List<PendingAnswer>): BatchOutcome {

        var sent = 0
        var rejected = 0

        val groups = pending.groupBy { it.surveyId }

        for ((_, answers) in groups) {

            val outcome = uploadGroup(answers)

            sent += outcome.sent
            rejected += outcome.rejected

            if (outcome.stop || outcome.sessionExpired) {
                return BatchOutcome(sent, rejected, stop = true, sessionExpired = outcome.sessionExpired)
            }
        }

        return BatchOutcome(sent = sent, rejected = rejected)
    }

    /**
     * Один запрос на прохождение и разбор отказа.
     *
     * Отказ, который сервер назвал окончательным (`400`, `403`, `422`),
     * раньше помечал `FAILED` **весь** пакет прохождения. Один
     * непринятый ответ (например, вопрос успел исчезнуть из определения)
     * уносил с собой и совершенно нормальные ответы: они не уезжали,
     * пока пациент не нажмёт «Повторить». Поэтому пакет из нескольких
     * ответов в этом случае разбирается по одному: плохой ответ
     * остаётся на устройстве со своим текстом ошибки, остальные уходят.
     */
    private suspend fun uploadGroup(answers: List<PendingAnswer>): BatchOutcome {

        val failure = runCatching {
            uploader.upload(answers)
        }.exceptionOrNull()

        if (failure == null) {
            answers.forEach { outbox.markSent(it.clientId) }
            return BatchOutcome(sent = answers.size)
        }

        val kind = SyncFailureClassifier.classify(failure)

        /*
         * Код отказа в журнале: `sync:error:401`, `sync:error:network`,
         * `sync:error:rejected`. Сам текст ошибки — в поле detail
         * через sanitize, без идентификаторов.
         */
        Breadcrumbs.event(
            name = "sync:error:${failureCode(failure)}",
            detail = kind.name.lowercase()
        )

        return when (kind) {

            SyncFailureKind.SESSION_EXPIRED -> {

                /*
                 * 401 не трогает статусы ответов: они не «битые»,
                 * их просто некуда отправить до повторного входа.
                 * Флаг покажет баннер, а дальше синхронизация
                 * ждёт входа — без бесконечных запросов.
                 */
                sessionExpiry.markExpired()
                BatchOutcome(sessionExpired = true, stop = true)
            }

            SyncFailureKind.TRANSIENT -> {

                val attempt = answers.minOf { it.retryCount } + 1
                val nextAttemptAt = Backoff.nextAttemptAt(
                    now = System.currentTimeMillis(),
                    retryCount = attempt
                )

                answers.forEach { answer ->
                    outbox.markRetry(
                        clientId = answer.clientId,
                        retryCount = attempt,
                        nextAttemptAt = nextAttemptAt,
                        error = SyncFailureClassifier.describe(failure)
                    )
                }

                // Сеть, скорее всего, недоступна целиком: нет смысла
                // перебирать остальные опросы в этой попытке.
                BatchOutcome(stop = true)
            }

            SyncFailureKind.NOT_FOUND -> {

                val attempt = answers.minOf { it.retryCount } + 1

                if (attempt >= SyncFailureClassifier.MAX_NOT_FOUND_ATTEMPTS) {

                    /*
                     * Сервер так и не узнал опрос за отведённое
                     * число попыток: дальше ждать нечего. Помечаем
                     * FAILED — пользователь увидит «Повторить».
                     */
                    val message = SyncFailureClassifier.giveUpMessage()

                    answers.forEach { outbox.markFailed(it.clientId, message) }

                    BatchOutcome(rejected = answers.size)

                } else {

                    val nextAttemptAt = Backoff.nextAttemptAt(
                        now = System.currentTimeMillis(),
                        retryCount = attempt
                    )

                    answers.forEach { answer ->
                        outbox.markRetry(
                            clientId = answer.clientId,
                            retryCount = attempt,
                            nextAttemptAt = nextAttemptAt,
                            error = "HTTP 404 — опрос ещё не на сервере"
                        )
                    }

                    BatchOutcome(stop = true)
                }
            }

            SyncFailureKind.PERMANENT -> {

                val error = SyncFailureClassifier.describe(failure)

                if (answers.size > 1) {
                    isolateRejected(answers, error)
                } else {
                    answers.forEach { outbox.markFailed(it.clientId, error) }
                    BatchOutcome(rejected = answers.size)
                }
            }
        }
    }

    /**
     * Разбор пакета, отклонённого целиком, по одному ответу.
     *
     * @param error описание отказа пакета (для ответов, которые сервер
     *        не примет и по отдельности)
     */
    private suspend fun isolateRejected(
        answers: List<PendingAnswer>,
        error: String
    ): BatchOutcome {

        var sent = 0
        var rejected = 0

        for (answer in answers) {

            val failure = runCatching {
                uploader.upload(listOf(answer))
            }.exceptionOrNull()

            if (failure == null) {
                outbox.markSent(answer.clientId)
                sent++
                continue
            }

            when (SyncFailureClassifier.classify(failure)) {

                SyncFailureKind.PERMANENT -> {
                    outbox.markFailed(answer.clientId, error)
                    rejected++
                }

                SyncFailureKind.SESSION_EXPIRED -> {
                    sessionExpiry.markExpired()
                    return BatchOutcome(
                        sent = sent,
                        rejected = rejected,
                        stop = true,
                        sessionExpired = true
                    )
                }

                // Сеть/сервер моргнули посреди разбора: остаток пакета
                // остаётся в очереди нетронутым, повтор — следующим
                // запуском.
                else -> {
                    return BatchOutcome(sent = sent, rejected = rejected, stop = true)
                }
            }
        }

        return BatchOutcome(sent = sent, rejected = rejected)
    }

    /**
     * Короткий код отказа для журнала.
     *
     * Только HTTP-код, `network` или имя класса исключения: текст
     * сообщения может содержать что угодно (в том числе данные из
     * ответа сервера), и в журнал он не попадает.
     */
    private fun failureCode(error: Throwable): String = when (error) {
        is HttpException -> error.code().toString()
        is IOException -> "network"
        else -> error.javaClass.simpleName.ifBlank { "unknown" }
    }

    private companion object {
        const val PERIODIC_INTERVAL_MS = 15 * 60 * 1000L
        const val BATCH_LIMIT = 25

        /**
         * Сколько пакетов разбирать за один запуск: 4 × 25 ответов.
         * Больше — уже не «попытка отправить накопленное», а долгая
         * работа в эфире; остаток дойдёт следующим запуском.
         */
        const val MAX_ROUNDS_PER_SYNC = 4

        /**
         * Сколько событий «прохождение завершено» разбирать за один
         * запуск. Обычно их единицы (пациент завершает один-два опроса),
         * а ограничение защищает от «долга», накопленного без сети:
         * остаток уйдёт следующим запуском.
         */
        const val MAX_COMPLETIONS_PER_SYNC = 10

        /** Причина пропуска: нужен повторный вход. */
        const val REASON_SESSION_EXPIRED = "session_expired"
    }
}

/**
 * Значения состояний очереди, общие с OutboxRepository.
 * Отдельный объект, чтобы координатор не зависел от Android-реализации.
 */
object OutboxGatewayState {
    const val FAILED = "FAILED"
}
