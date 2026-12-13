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
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/**
 * Очередь отправки на длинных и частичных наборах ответов.
 *
 * Три дефекта, которые здесь закреплены:
 *  1. за один запуск уходил только первый пакет (`BATCH_LIMIT`), поэтому
 *     последние ответы длинного опроса доезжали лишь следующим запуском
 *     (до 15 минут спустя) — «все пройденные данные» доходили не сразу;
 *  2. окончательный отказ сервера помечал `FAILED` весь пакет
 *     прохождения: один непринятый ответ уносил с собой нормальные;
 *  3. повторная отправка после падения приложения должна опираться на
 *     устойчивые `client_id` — иначе на сервере появляются дубликаты.
 */
class SyncCoordinatorBatchTest {

    // ── Фейки ──────────────────────────────────────────────────────

    private class FakeNetwork(online: Boolean = true) : NetworkStatus {
        override val online = MutableStateFlow(online)
        override fun isOnline(): Boolean = online.value
    }

    private class FakeSession(private val accountId: String = "acc-1") :
        AccountSessionProvider {
        override fun currentAccountId(): String? = accountId
    }

    /**
     * Очередь как настоящая таблица: строки меняют состояние.
     *
     * @param keepPending не записывать `SENT` — имитация падения
     *        приложения между успешным ответом сервера и записью статуса
     */
    private class PagedOutbox(
        private val rows: List<PendingAnswer>,
        private val keepPending: Boolean = false
    ) : OutboxGateway {

        private val state = mutableMapOf<String, String>()
        private val nextAttemptAt = mutableMapOf<String, Long>()

        val sent = mutableListOf<String>()
        val retried = mutableListOf<String>()
        val failed = mutableListOf<String>()

        init {
            rows.forEach { state[it.clientId] = PENDING }
        }

        override suspend fun refreshPendingCount(accountId: String) = Unit

        override suspend fun nextPending(
            accountId: String,
            limit: Int,
            now: Long
        ): List<PendingAnswer> = rows
            .filter { answer ->
                state[answer.clientId] == PENDING &&
                        (nextAttemptAt[answer.clientId] ?: 0L) <= now
            }
            .take(limit)

        override suspend fun markSent(clientId: String) {
            sent += clientId
            if (!keepPending) state[clientId] = SENT
        }

        override suspend fun markRetry(
            clientId: String,
            retryCount: Int,
            nextAttemptAt: Long,
            error: String
        ) {
            retried += clientId
            this.nextAttemptAt[clientId] = nextAttemptAt
        }

        override suspend fun markFailed(clientId: String, error: String) {
            failed += clientId
            state[clientId] = FAILED
        }

        override suspend fun countPending(accountId: String): Int =
            rows.count { state[it.clientId] == PENDING }

        override suspend fun countByState(accountId: String, state: String): Int =
            rows.count { this.state[it.clientId] == state }

        override suspend fun countUnsentForSurvey(
            accountId: String,
            surveyId: String
        ): Int = rows.count { answer ->
            answer.surveyId == surveyId && this.state[answer.clientId] != SENT
        }

        private companion object {
            const val PENDING = "PENDING"
            const val SENT = "SENT"
            const val FAILED = "FAILED"
        }
    }

    private class FakeProfile : ProfileSyncGateway {
        override suspend fun hasPendingChanges(accountId: String): Boolean = false
        override suspend fun pushToServer(accountId: String): ProfilePushResult =
            ProfilePushResult.Sent
    }

    /** Сервер, который помнит `client_id`: идемпотентность как у бэкенда. */
    private class RecordingServer(
        private val reject: (List<PendingAnswer>) -> Throwable? = { null }
    ) : AnswerUploader {

        var calls = 0

        /** Все обращения к серверу, с повторами. */
        val received = mutableListOf<String>()

        /** Что реально сохранено (уникальные `client_id`). */
        val stored = linkedSetOf<String>()

        override suspend fun upload(answers: List<PendingAnswer>) {
            calls++
            reject(answers)?.let { throw it }
            answers.forEach { answer ->
                received += answer.clientId
                stored += answer.clientId
            }
        }

        fun receivedCount(clientId: String): Int = received.count { it == clientId }
    }

    private class FakeSessionExpiry : SessionExpiryGateway {
        override val expired = MutableStateFlow(false)
        override fun isExpired(): Boolean = expired.value
        override fun markExpired() { expired.value = true }
        override fun clearExpired() { expired.value = false }
    }

    private fun coordinator(
        outbox: OutboxGateway,
        uploader: AnswerUploader
    ) = SyncCoordinator(
        scope = CoroutineScope(Job()),
        network = FakeNetwork(),
        session = FakeSession(),
        outbox = outbox,
        profile = FakeProfile(),
        uploader = uploader,
        completions = NoCompletions(),
        completer = NoCompleter(),
        sessionExpiry = FakeSessionExpiry(),
        onSynced = {}
    )

    private fun answer(
        clientId: String,
        surveyId: String = "survey-1",
        questionId: String = "q-$clientId",
        retryCount: Int = 0
    ) = PendingAnswer(
        clientId = clientId,
        accountId = "acc-1",
        surveyId = surveyId,
        questionId = questionId,
        questionText = "Как самочувствие?",
        answer = "Хорошо",
        answeredAt = 1_000L,
        retryCount = retryCount,
        nextAttemptAt = 0L,
        lastError = null
    )

    private fun httpError(code: Int): HttpException = HttpException(
        Response.error<Unit>(
            code,
            "{}".toResponseBody("application/json".toMediaType())
        )
    )

    // ── Пакеты ─────────────────────────────────────────────────────

    @Test
    fun `длинный опрос уходит за один запуск целиком`() = runBlocking {

        val answers = (1..30).map { answer("a$it") }
        val outbox = PagedOutbox(answers)
        val server = RecordingServer()

        val result = coordinator(outbox, server).syncNow()

        assertEquals(30, result.sent)
        assertEquals(30, outbox.sent.size)
        assertEquals(30, server.stored.size)
        assertEquals(0, result.remaining)
    }

    @Test
    fun `несколько опросов уходят за один запуск`() = runBlocking {

        val answers = (1..20).map { answer("a$it", surveyId = "survey-1") } +
                (1..20).map { answer("b$it", surveyId = "survey-2") }

        val outbox = PagedOutbox(answers)
        val server = RecordingServer()

        val result = coordinator(outbox, server).syncNow()

        assertEquals(40, result.sent)
        assertEquals(40, server.stored.size)
        assertEquals(0, result.remaining)
    }

    @Test
    fun `источник, отдающий уже обработанное, не крутит очередь`() = runBlocking {

        // Статус не записывается: очередь возвращает те же строки снова.
        val outbox = PagedOutbox(
            rows = listOf(answer("a"), answer("b")),
            keepPending = true
        )

        val server = RecordingServer()

        coordinator(outbox, server).syncNow()

        // Один пакет — один запрос, без повторной отправки того же.
        assertEquals(1, server.calls)
        assertEquals(2, server.stored.size)
    }

    // ── Повтор после kill ──────────────────────────────────────────

    @Test
    fun `повторная отправка после падения не создаёт дублей на сервере`() =
        runBlocking {

            val answers = listOf(answer("a"), answer("b"), answer("c"))

            // Первый запуск: сервер ответил, но приложение умерло
            // до записи статуса — строки остались в очереди.
            val first = PagedOutbox(answers, keepPending = true)
            val server = RecordingServer()

            coordinator(first, server).syncNow()

            assertEquals(3, server.stored.size)

            // Второй запуск после перезапуска: те же client_id.
            val second = PagedOutbox(answers)
            coordinator(second, server).syncNow()

            // Каждый ответ дошёл дважды, но сохранён один раз:
            // идемпотентность держится на устойчивом client_id.
            answers.forEach { answer ->
                assertEquals(2, server.receivedCount(answer.clientId))
            }
            assertEquals(3, server.stored.size)
            assertEquals(3, second.sent.size)
        }

    // ── Окончательный отказ ────────────────────────────────────────

    @Test
    fun `отклонённый пакет разбирается по одному ответу`() = runBlocking {

        val answers = listOf(
            answer("a", questionId = "q-a"),
            answer("bad", questionId = "q-bad"),
            answer("c", questionId = "q-c")
        )

        val outbox = PagedOutbox(answers)

        val server = RecordingServer { batch ->
            if (batch.any { it.questionId == "q-bad" }) httpError(400) else null
        }

        val result = coordinator(outbox, server).syncNow()

        // «Плохой» ответ остался на устройстве, остальные ушли.
        assertEquals(listOf("bad"), outbox.failed)
        assertEquals(listOf("a", "c"), outbox.sent)
        assertEquals(2, result.sent)
        assertEquals(1, result.rejected)
        assertEquals(setOf("a", "c"), server.stored)
    }

    @Test
    fun `одиночный окончательный отказ не повторяется`() = runBlocking {

        val outbox = PagedOutbox(listOf(answer("a")))

        val server = RecordingServer { httpError(422) }

        val result = coordinator(outbox, server).syncNow()

        assertEquals(listOf("a"), outbox.failed)
        assertTrue(outbox.retried.isEmpty())
        assertEquals(1, result.rejected)
        assertEquals(1, server.calls)
    }

    @Test
    fun `временная ошибка во время разбора останавливает обход`() = runBlocking {

        val answers = listOf(answer("a"), answer("b"), answer("c"))

        val outbox = PagedOutbox(answers)

        var calls = 0

        val server = RecordingServer { batch ->
            calls++
            when {
                // Пакет отклонён окончательно.
                batch.size > 1 -> httpError(400)
                // Первый одиночный ответ принят, на втором пропала сеть.
                calls == 3 -> httpError(503)
                else -> null
            }
        }

        val result = coordinator(outbox, server).syncNow()

        assertEquals(1, result.sent)
        assertTrue(outbox.failed.isEmpty())
        // Второй и третий ответы не тронуты: они уйдут следующим запуском.
        assertTrue("c" !in outbox.sent)
        assertEquals(2, result.remaining)
    }
}
