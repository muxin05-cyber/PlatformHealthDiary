package com.example.healthdiary.data.sync

import com.example.healthdiary.data.repository.PendingAnswer
import com.example.healthdiary.data.repository.ProfilePushResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

/**
 * Отправка «прохождение завершено» отдельным вызовом (v270).
 *
 * Контракт: `POST api/surveys/{instanceId}/complete` — идемпотентно,
 * `409` для заброшенного прохождения, `404` для чужого.
 *
 * Закреплено поведение, которого раньше не было вовсе:
 *  1. после завершения прохождения `complete` уходит **один** раз;
 *  2. он уходит только после того, как ответы этого прохождения уже
 *     приняты сервером;
 *  3. офлайн событие остаётся в очереди и уходит, когда появилась сеть;
 *  4. `409`/`404` не повторяются и не ломают синхронизацию (экран к
 *     этому моменту уже показал итог — завершение локальное);
 *  5. повторная синхронизация уже отправленное событие не дублирует.
 *
 * Ответы на вопросы здесь не проверяются намеренно: у них свои тесты
 * (`SyncCoordinatorTest`, `SyncCoordinatorBatchTest`), а этот файл
 * смотрит только на очередь завершений.
 */
class SyncCoordinatorCompletionTest {

    // ── Фейки ──────────────────────────────────────────────────────

    private class FakeNetwork(online: Boolean = true) : NetworkStatus {
        override val online = MutableStateFlow(online)
        override fun isOnline(): Boolean = online.value
    }

    private class FakeSession(private val accountId: String? = "acc-1") :
        AccountSessionProvider {
        override fun currentAccountId(): String? = accountId
    }

    /**
     * Очередь ответов с состояниями, как настоящая таблица.
     *
     * @param uploaderReject отказ сервера для пакета ответов (`null` —
     *        пакет принят)
     */
    private class FakeOutbox(
        private val answers: List<PendingAnswer> = emptyList(),
        private val uploaderReject: (List<PendingAnswer>) -> Throwable? = { null }
    ) : OutboxGateway {

        private val state = mutableMapOf<String, String>()

        val sent = mutableListOf<String>()
        val failed = mutableListOf<String>()

        init {
            answers.forEach { state[it.clientId] = PENDING }
        }

        override suspend fun refreshPendingCount(accountId: String) = Unit

        override suspend fun nextPending(
            accountId: String,
            limit: Int,
            now: Long
        ): List<PendingAnswer> = answers
            .filter { state[it.clientId] == PENDING }
            .take(limit)

        override suspend fun markSent(clientId: String) {
            sent += clientId
            state[clientId] = SENT
        }

        override suspend fun markRetry(
            clientId: String,
            retryCount: Int,
            nextAttemptAt: Long,
            error: String
        ) {
            /* Остаётся PENDING: попытка повторится. */
        }

        override suspend fun markFailed(clientId: String, error: String) {
            failed += clientId
            state[clientId] = FAILED
        }

        override suspend fun countPending(accountId: String): Int =
            answers.count { state[it.clientId] == PENDING }

        override suspend fun countByState(accountId: String, state: String): Int =
            answers.count { this.state[it.clientId] == state }

        override suspend fun countUnsentForSurvey(
            accountId: String,
            surveyId: String
        ): Int = answers.count { answer ->
            answer.surveyId == surveyId && state[answer.clientId] != SENT
        }

        /** Отправка пакета: как `RemoteAnswerUploader`, но с отказом по требованию теста. */
        suspend fun upload(batch: List<PendingAnswer>) {
            uploaderReject(batch)?.let { throw it }
        }

        private companion object {
            const val PENDING = "PENDING"
            const val SENT = "SENT"
            const val FAILED = "FAILED"
        }
    }

    private class FakeAnswers(private val outbox: FakeOutbox) : AnswerUploader {
        var calls = 0
        override suspend fun upload(answers: List<PendingAnswer>) {
            calls++
            outbox.upload(answers)
            answers.forEach { outbox.markSent(it.clientId) }
        }
    }

    /** Очередь завершений: строки меняют состояние, как в базе. */
    private class FakeCompletions(
        private val queued: List<PendingCompletion>
    ) : SurveyCompletionGateway {

        private val state = mutableMapOf<String, String>()
        private val nextAttemptAt = mutableMapOf<String, Long>()

        val sent = mutableListOf<String>()
        val dropped = mutableListOf<String>()
        val retried = mutableListOf<String>()
        val failed = mutableListOf<String>()

        init {
            queued.forEach {
                state[it.surveyId] = PENDING
                nextAttemptAt[it.surveyId] = it.nextAttemptAt
            }
        }

        override suspend fun nextPending(
            accountId: String,
            limit: Int,
            now: Long
        ): List<PendingCompletion> = queued
            .filter { completion ->
                state[completion.surveyId] == PENDING &&
                        (nextAttemptAt[completion.surveyId] ?: 0L) <= now
            }
            .take(limit)

        override suspend fun markSent(accountId: String, surveyId: String) {
            sent += surveyId
            state[surveyId] = SENT
        }

        override suspend fun markRetry(
            accountId: String,
            surveyId: String,
            retryCount: Int,
            nextAttemptAt: Long,
            error: String
        ) {
            retried += surveyId
            this.nextAttemptAt[surveyId] = nextAttemptAt
        }

        override suspend fun markDropped(
            accountId: String,
            surveyId: String,
            error: String
        ) {
            dropped += surveyId
            state[surveyId] = DROPPED
        }

        override suspend fun markFailed(
            accountId: String,
            surveyId: String,
            error: String
        ) {
            failed += surveyId
            state[surveyId] = FAILED
        }

        override suspend fun countPending(accountId: String): Int =
            queued.count { state[it.surveyId] == PENDING }

        fun stateOf(surveyId: String): String? = state[surveyId]

        private companion object {
            const val PENDING = "PENDING"
            const val SENT = "SENT"
            const val DROPPED = "DROPPED"
            const val FAILED = "FAILED"
        }
    }

    /**
     * Сервер завершения: запоминает вызовы и умеет отвечать отказом.
     *
     * @param behaviour `null` — успех, иначе исключение с кодом ответа
     */
    private class RecordingCompleter(
        private val behaviour: suspend (String) -> Throwable? = { null }
    ) : SurveyCompleter {

        val calls = mutableListOf<String>()

        override suspend fun complete(surveyId: String) {
            calls += surveyId
            behaviour(surveyId)?.let { throw it }
        }
    }

    private class FakeProfile : ProfileSyncGateway {
        override suspend fun hasPendingChanges(accountId: String): Boolean = false
        override suspend fun pushToServer(accountId: String): ProfilePushResult =
            ProfilePushResult.Sent
    }

    private class FakeSessionExpiry : SessionExpiryGateway {
        override val expired = MutableStateFlow(false)
        override fun isExpired(): Boolean = expired.value
        override fun markExpired() { expired.value = true }
        override fun clearExpired() { expired.value = false }
    }

    // ── Данные ─────────────────────────────────────────────────────

    private fun coordinator(
        network: NetworkStatus = FakeNetwork(),
        outbox: OutboxGateway,
        uploader: AnswerUploader,
        completions: SurveyCompletionGateway,
        completer: SurveyCompleter,
        sessionExpiry: SessionExpiryGateway = FakeSessionExpiry()
    ) = SyncCoordinator(
        scope = CoroutineScope(Job()),
        network = network,
        session = FakeSession(),
        outbox = outbox,
        profile = FakeProfile(),
        uploader = uploader,
        completions = completions,
        completer = completer,
        sessionExpiry = sessionExpiry,
        onSynced = {}
    )

    private fun answer(
        clientId: String,
        surveyId: String = "survey-1"
    ) = PendingAnswer(
        clientId = clientId,
        accountId = "acc-1",
        surveyId = surveyId,
        questionId = "q-$clientId",
        questionText = "Как самочувствие?",
        answer = "Хорошо",
        answeredAt = 1_000L,
        retryCount = 0,
        nextAttemptAt = 0L,
        lastError = null
    )

    private fun completion(
        surveyId: String = "survey-1",
        completedAt: Long = 2_000L,
        nextAttemptAt: Long = 0L
    ) = PendingCompletion(
        accountId = "acc-1",
        surveyId = surveyId,
        completedAt = completedAt,
        retryCount = 0,
        nextAttemptAt = nextAttemptAt,
        lastError = null
    )

    private fun httpError(code: Int): HttpException = HttpException(
        Response.error<Unit>(
            code,
            "{}".toResponseBody("application/json".toMediaType())
        )
    )

    // ── Один вызов после завершения ────────────────────────────────

    @Test
    fun `после завершения complete уходит один раз и после ответов`() =
        runBlocking {

            val outbox = FakeOutbox(listOf(answer("a"), answer("b")))
            val answers = FakeAnswers(outbox)
            val completions = FakeCompletions(listOf(completion()))

            var unsentAtComplete = -1

            val completer = RecordingCompleter { surveyId ->
                /*
                 * На момент вызова complete ответы прохождения уже
                 * приняты сервером: иначе сервер получил бы
                 * «завершено» с дырой в ответах.
                 */
                unsentAtComplete = outbox.countUnsentForSurvey("acc-1", surveyId)
                null
            }

            val result = coordinator(
                outbox = outbox,
                uploader = answers,
                completions = completions,
                completer = completer
            ).syncNow()

            assertEquals(2, result.sent)
            assertEquals(listOf("survey-1"), completer.calls)
            assertEquals(1, result.completed)
            assertEquals(0, result.completeDropped)
            assertEquals(0, unsentAtComplete)
            assertEquals("SENT", completions.stateOf("survey-1"))
        }

    @Test
    fun `повторная синхронизация не дублирует завершение`() = runBlocking {

        val outbox = FakeOutbox(listOf(answer("a")))
        val completions = FakeCompletions(listOf(completion()))
        val completer = RecordingCompleter()
        val answers = FakeAnswers(outbox)

        val sync = coordinator(
            outbox = outbox,
            uploader = answers,
            completions = completions,
            completer = completer
        )

        sync.syncNow()

        // Пациент ещё раз вернулся на экран итога и «завершил» снова:
        // очередь отдаёт только PENDING, а строка уже SENT.
        sync.syncNow()
        sync.syncNow()

        assertEquals(listOf("survey-1"), completer.calls)
        assertEquals(1, completions.sent.size)
    }

    // ── Частичный выход ────────────────────────────────────────────

    @Test
    fun `без завершения прохождения complete не вызывается`() = runBlocking {

        /*
         * Частичный выход: пациент ответил на несколько вопросов и
         * закрыл экран. `finishSurvey` не вызывался, поэтому события в
         * очереди нет — очередь завершений пуста, и сетевого вызова
         * тоже нет, хотя ответы уходят как обычно.
         */
        val outbox = FakeOutbox(listOf(answer("a"), answer("b")))
        val completions = FakeCompletions(emptyList())
        val completer = RecordingCompleter()

        val result = coordinator(
            outbox = outbox,
            uploader = FakeAnswers(outbox),
            completions = completions,
            completer = completer
        ).syncNow()

        assertEquals(2, result.sent)
        assertEquals(0, result.completed)
        assertTrue(completer.calls.isEmpty())
    }

    @Test
    fun `complete не обгоняет неотправленные ответы`() = runBlocking {

        // Сервер не принял ответы (сеть пропала): завершать рано.
        val outbox = FakeOutbox(
            answers = listOf(answer("a"), answer("b")),
            uploaderReject = { IOException("нет сети") }
        )

        val completions = FakeCompletions(listOf(completion()))
        val completer = RecordingCompleter()

        val result = coordinator(
            outbox = outbox,
            uploader = FakeAnswers(outbox),
            completions = completions,
            completer = completer
        ).syncNow()

        assertEquals(0, result.sent)
        assertTrue(completer.calls.isEmpty())
        assertEquals(0, result.completed)
        assertEquals("PENDING", completions.stateOf("survey-1"))
    }

    @Test
    fun `отклонённый ответ тоже держит завершение`() = runBlocking {

        // Ответ отклонён окончательно (400): в ответах будет дыра,
        // поэтому событие завершения ждёт, а не уходит.
        val outbox = FakeOutbox(
            answers = listOf(answer("bad")),
            uploaderReject = { httpError(400) }
        )

        val completions = FakeCompletions(listOf(completion()))
        val completer = RecordingCompleter()

        coordinator(
            outbox = outbox,
            uploader = FakeAnswers(outbox),
            completions = completions,
            completer = completer
        ).syncNow()

        assertEquals(listOf("bad"), outbox.failed)
        assertTrue(completer.calls.isEmpty())
        assertEquals("PENDING", completions.stateOf("survey-1"))
    }

    // ── Офлайн-очередь ─────────────────────────────────────────────

    @Test
    fun `офлайн событие ждёт в очереди и уходит после восстановления сети`() =
        runBlocking {

            val outbox = FakeOutbox(listOf(answer("a")))
            val completions = FakeCompletions(listOf(completion()))
            val completer = RecordingCompleter()

            val network = FakeNetwork(online = false)

            val offline = coordinator(
                network = network,
                outbox = outbox,
                uploader = FakeAnswers(outbox),
                completions = completions,
                completer = completer
            )

            // Нет сети: ни ответы, ни завершение не уходят, событие
            // остаётся в очереди (как и у ответов).
            val skipped = offline.syncNow()

            assertEquals("offline", skipped.skippedReason)
            assertTrue(completer.calls.isEmpty())
            assertEquals(1, completions.countPending("acc-1"))

            // Сеть появилась: один запуск отправляет и ответы, и
            // завершение.
            network.online.value = true

            val online = offline.syncNow()

            assertEquals(1, online.sent)
            assertEquals(listOf("survey-1"), completer.calls)
            assertEquals(1, online.completed)
            assertEquals(0, completions.countPending("acc-1"))
        }

    // ── 409 и 404 ──────────────────────────────────────────────────

    @Test
    fun `409 снимает событие, не повторяет его и не ломает синхронизацию`() =
        runBlocking {

            val outbox = FakeOutbox(listOf(answer("a")))
            val completions = FakeCompletions(listOf(completion()))
            val completer = RecordingCompleter { httpError(409) }

            val sync = coordinator(
                outbox = outbox,
                uploader = FakeAnswers(outbox),
                completions = completions,
                completer = completer
            )

            val result = sync.syncNow()

            // Ответы доехали, событие снято с очереди.
            assertEquals(1, result.sent)
            assertEquals(0, result.completed)
            assertEquals(1, result.completeDropped)
            assertEquals(listOf("survey-1"), completions.dropped)
            assertEquals("DROPPED", completions.stateOf("survey-1"))

            // Синхронизация не считается сломанной и сессия не истекла.
            assertFalse(result.sessionExpired)
            assertTrue(result.isSkipped.not())

            // Повтор ничего не отправляет: строки в очереди больше нет.
            sync.syncNow()
            assertEquals(1, completer.calls.size)
        }

    @Test
    fun `404 снимает событие так же, как 409`() = runBlocking {

        val outbox = FakeOutbox(listOf(answer("a")))
        val completions = FakeCompletions(listOf(completion()))
        val completer = RecordingCompleter { httpError(404) }

        val result = coordinator(
            outbox = outbox,
            uploader = FakeAnswers(outbox),
            completions = completions,
            completer = completer
        ).syncNow()

        assertEquals(listOf("survey-1"), completions.dropped)
        assertEquals(1, result.completeDropped)
        assertFalse(result.sessionExpired)
    }

    // ── Ошибки ─────────────────────────────────────────────────────

    @Test
    fun `временная ошибка завершения откладывает попытку`() = runBlocking {

        val outbox = FakeOutbox(listOf(answer("a")))
        val completions = FakeCompletions(listOf(completion()))
        val completer = RecordingCompleter { httpError(503) }

        val sync = coordinator(
            outbox = outbox,
            uploader = FakeAnswers(outbox),
            completions = completions,
            completer = completer
        )

        val result = sync.syncNow()

        assertEquals(listOf("survey-1"), completions.retried)
        assertEquals("PENDING", completions.stateOf("survey-1"))
        assertEquals(0, result.completed)
        // Временная ошибка — не «отклонено»: строка не закрыта.
        assertTrue(completions.failed.isEmpty())
        assertTrue(completions.dropped.isEmpty())

        // Повтор сразу же не делается: попытка отложена по экспоненте.
        sync.syncNow()
        assertEquals(1, completer.calls.size)
    }

    @Test
    fun `401 на завершении поднимает флаг сессии`() = runBlocking {

        val outbox = FakeOutbox(listOf(answer("a")))
        val completions = FakeCompletions(listOf(completion()))
        val completer = RecordingCompleter { httpError(401) }
        val expiry = FakeSessionExpiry()

        val result = coordinator(
            outbox = outbox,
            uploader = FakeAnswers(outbox),
            completions = completions,
            completer = completer,
            sessionExpiry = expiry
        ).syncNow()

        assertTrue(expiry.expired.value)
        assertTrue(result.sessionExpired)

        // Событие не «битое»: оно ждёт повторного входа.
        assertEquals("PENDING", completions.stateOf("survey-1"))
    }
}
