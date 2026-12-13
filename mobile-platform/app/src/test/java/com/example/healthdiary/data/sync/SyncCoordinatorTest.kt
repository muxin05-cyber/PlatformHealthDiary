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
import java.io.IOException

/**
 * Логика очереди отправки без Android и без сети.
 *
 * Это тот самый участок, который раньше не был покрыт тестами,
 * хотя именно он решает, потеряются данные или нет.
 */
class SyncCoordinatorTest {

    // ── Фейки портов ───────────────────────────────────────────────

    private class FakeNetwork(online: Boolean) : NetworkStatus {
        override val online = MutableStateFlow(online)
        override fun isOnline(): Boolean = online.value
    }

    private class FakeSession(private val accountId: String?) : AccountSessionProvider {
        override fun currentAccountId(): String? = accountId
    }

    private class FakeOutbox(
        private val answers: List<PendingAnswer>
    ) : OutboxGateway {

        val sent = mutableListOf<String>()
        val retried = mutableListOf<String>()
        val failed = mutableListOf<String>()

        var failedTotal = 0
        var requestedAccountId: String? = null
        var refreshCount = 0

        override suspend fun refreshPendingCount(accountId: String) {
            refreshCount++
        }

        override suspend fun nextPending(
            accountId: String,
            limit: Int,
            now: Long
        ): List<PendingAnswer> {
            requestedAccountId = accountId
            return answers.take(limit)
        }

        override suspend fun markSent(clientId: String) {
            sent += clientId
        }

        override suspend fun markRetry(
            clientId: String,
            retryCount: Int,
            nextAttemptAt: Long,
            error: String
        ) {
            retried += clientId
        }

        override suspend fun markFailed(clientId: String, error: String) {
            failed += clientId
            failedTotal++
        }

        override suspend fun countPending(accountId: String): Int =
            (answers.size - sent.size).coerceAtLeast(0)

        override suspend fun countByState(accountId: String, state: String): Int =
            failedTotal

        override suspend fun countUnsentForSurvey(
            accountId: String,
            surveyId: String
        ): Int = answers.count { answer ->
            answer.surveyId == surveyId && answer.clientId !in sent
        }
    }

    private class FakeProfile(private var dirty: Boolean) : ProfileSyncGateway {
        var pushCount = 0

        override suspend fun hasPendingChanges(accountId: String): Boolean = dirty

        override suspend fun pushToServer(accountId: String): ProfilePushResult {
            pushCount++
            dirty = false
            return ProfilePushResult.Sent
        }
    }

    private class FakeUploader(
        /** Ошибка для N-го вызова; null — вызов успешный. */
        private val failures: List<Throwable?> = emptyList()
    ) : AnswerUploader {

        val uploaded = mutableListOf<String>()
        var calls = 0
        private var callIndex = 0

        override suspend fun upload(answers: List<PendingAnswer>) {
            calls++
            val failure = failures.getOrNull(callIndex)
            callIndex++

            if (failure != null) throw failure

            answers.forEach { uploaded += it.clientId }
        }
    }

    /** Флаг «сессия истекла» без SharedPreferences. */
    private class FakeSessionExpiry(expired: Boolean = false) : SessionExpiryGateway {

        override val expired = MutableStateFlow(expired)

        var marks = 0

        override fun isExpired(): Boolean = expired.value

        override fun markExpired() {
            marks++
            expired.value = true
        }

        override fun clearExpired() {
            expired.value = false
        }
    }

    private fun answer(
        clientId: String,
        surveyId: String = "survey-1",
        retryCount: Int = 0
    ) = PendingAnswer(
        clientId = clientId,
        accountId = "acc-1",
        surveyId = surveyId,
        questionId = "q-$clientId",
        questionText = "Как самочувствие?",
        answer = "Хорошо",
        answeredAt = 1_000L,
        retryCount = retryCount,
        nextAttemptAt = 0L,
        lastError = null
    )

    private fun coordinator(
        network: NetworkStatus = FakeNetwork(true),
        session: AccountSessionProvider = FakeSession("acc-1"),
        outbox: OutboxGateway = FakeOutbox(emptyList()),
        profile: ProfileSyncGateway = FakeProfile(false),
        uploader: AnswerUploader = FakeUploader(),
        completions: SurveyCompletionGateway = NoCompletions(),
        completer: SurveyCompleter = NoCompleter(),
        sessionExpiry: SessionExpiryGateway = FakeSessionExpiry()
    ) = SyncCoordinator(
        scope = CoroutineScope(Job()),
        network = network,
        session = session,
        outbox = outbox,
        profile = profile,
        uploader = uploader,
        completions = completions,
        completer = completer,
        sessionExpiry = sessionExpiry,
        onSynced = {}
    )

    private fun httpError(code: Int): HttpException = HttpException(
        Response.error<Unit>(
            code,
            "{}".toResponseBody("application/json".toMediaType())
        )
    )

    // ── Тесты ──────────────────────────────────────────────────────

    @Test
    fun `ответы одного опроса уходят одним запросом`() = runBlocking {
        val outbox = FakeOutbox(listOf(answer("a"), answer("b")))
        val uploader = FakeUploader()

        val result = coordinator(outbox = outbox, uploader = uploader).syncNow()

        assertEquals(1, uploader.calls)
        assertEquals(listOf("a", "b"), uploader.uploaded)
        assertEquals(listOf("a", "b"), outbox.sent)
        assertEquals(2, result.sent)
        assertEquals(0, result.rejected)
    }

    @Test
    fun `очередь запрашивается по текущему аккаунту`() = runBlocking {
        val outbox = FakeOutbox(listOf(answer("a")))

        coordinator(outbox = outbox).syncNow()

        assertEquals("acc-1", outbox.requestedAccountId)
    }

    @Test
    fun `профиль с неотправленными правками уходит до ответов`() = runBlocking {
        val profile = FakeProfile(dirty = true)

        coordinator(
            outbox = FakeOutbox(listOf(answer("a"))),
            profile = profile
        ).syncNow()

        assertEquals(1, profile.pushCount)
    }

    @Test
    fun `временная ошибка откладывает всю группу и прекращает обход`() =
        runBlocking {
            val outbox = FakeOutbox(listOf(answer("a"), answer("b")))
            val uploader = FakeUploader(listOf(IOException("нет сети")))

            val result = coordinator(outbox = outbox, uploader = uploader).syncNow()

            assertEquals(listOf("a", "b"), outbox.retried)
            assertTrue(outbox.sent.isEmpty())
            assertEquals(1, uploader.calls)
            assertEquals(0, result.sent)
            assertEquals(0, result.rejected)
        }

    @Test
    fun `окончательная ошибка помечает группу и обход продолжается`() = runBlocking {
        val outbox = FakeOutbox(
            listOf(
                answer("a", surveyId = "survey-1"),
                answer("b", surveyId = "survey-2")
            )
        )

        val uploader = FakeUploader(listOf(httpError(400)))

        val result = coordinator(outbox = outbox, uploader = uploader).syncNow()

        assertEquals(listOf("a"), outbox.failed)
        assertEquals(listOf("b"), outbox.sent)
        assertEquals(2, uploader.calls)
        assertEquals(1, result.rejected)
        assertEquals(1, result.sent)
        assertTrue(outbox.retried.isEmpty())
    }

    @Test
    fun `ошибка 429 считается временной`() = runBlocking {
        val outbox = FakeOutbox(listOf(answer("a")))
        val uploader = FakeUploader(listOf(httpError(429)))

        coordinator(outbox = outbox, uploader = uploader).syncNow()

        assertEquals(listOf("a"), outbox.retried)
        assertTrue(outbox.failed.isEmpty())
    }

    @Test
    fun `ошибка 503 считается временной`() = runBlocking {
        val outbox = FakeOutbox(listOf(answer("a")))
        val uploader = FakeUploader(listOf(httpError(503)))

        coordinator(outbox = outbox, uploader = uploader).syncNow()

        assertEquals(listOf("a"), outbox.retried)
        assertTrue(outbox.failed.isEmpty())
    }

    @Test
    fun `401 не помечает ответы и не ретраит их, а поднимает флаг сессии`() =
        runBlocking {
            val outbox = FakeOutbox(listOf(answer("a"), answer("b")))
            val expiry = FakeSessionExpiry()
            val uploader = FakeUploader(listOf(httpError(401)))

            val result = coordinator(
                outbox = outbox,
                uploader = uploader,
                sessionExpiry = expiry
            ).syncNow()

            // Ответы не «битые» и не просроченные: их просто некуда
            // отправить до повторного входа.
            assertTrue(outbox.failed.isEmpty())
            assertTrue(outbox.retried.isEmpty())
            assertTrue(outbox.sent.isEmpty())

            assertEquals("session_expired", result.skippedReason)
            assertTrue(result.sessionExpired)
            assertTrue(expiry.expired.value)
            assertEquals(1, expiry.marks)

            // Второй проход не должен даже обращаться к серверу.
            val second = coordinator(
                outbox = FakeOutbox(listOf(answer("c"))),
                uploader = uploader,
                sessionExpiry = expiry
            ).syncNow()

            assertEquals("session_expired", second.skippedReason)
            assertEquals(1, uploader.calls)
        }

    @Test
    fun `404 повторяется, но после лимита помечается FAILED`() = runBlocking {

        // Ещё не лимит: ответ откладывается и обход прекращается.
        val below = FakeOutbox(listOf(answer("a", retryCount = 0)))
        coordinator(
            outbox = below,
            uploader = FakeUploader(listOf(httpError(404)))
        ).syncNow()

        assertEquals(listOf("a"), below.retried)
        assertTrue(below.failed.isEmpty())

        // Достигли границы: больше не ждём, ответ остаётся на устройстве.
        val limit = FakeOutbox(
            listOf(
                answer(
                    "b",
                    retryCount = SyncFailureClassifier.MAX_NOT_FOUND_ATTEMPTS - 1
                )
            )
        )

        val result = coordinator(
            outbox = limit,
            uploader = FakeUploader(listOf(httpError(404)))
        ).syncNow()

        assertEquals(listOf("b"), limit.failed)
        assertTrue(limit.retried.isEmpty())
        assertEquals(1, result.rejected)
    }

    @Test
    fun `404 на втором опросе не мешает первому отправиться`() = runBlocking {
        val outbox = FakeOutbox(
            listOf(
                answer("a", surveyId = "survey-1"),
                answer(
                    "b",
                    surveyId = "survey-2",
                    retryCount = SyncFailureClassifier.MAX_NOT_FOUND_ATTEMPTS - 1
                )
            )
        )

        val uploader = FakeUploader(listOf(null, httpError(404)))

        val result = coordinator(outbox = outbox, uploader = uploader).syncNow()

        assertEquals(listOf("a"), outbox.sent)
        assertEquals(listOf("b"), outbox.failed)
        assertEquals(1, result.sent)
        assertEquals(1, result.rejected)
    }

    @Test
    fun `без сети отправка пропускается`() = runBlocking {
        val outbox = FakeOutbox(listOf(answer("a")))
        val uploader = FakeUploader()

        val result = coordinator(
            network = FakeNetwork(false),
            outbox = outbox,
            uploader = uploader
        ).syncNow()

        assertEquals("offline", result.skippedReason)
        assertEquals(0, uploader.calls)
    }

    @Test
    fun `без сессии отправка пропускается`() = runBlocking {
        val uploader = FakeUploader()

        val result = coordinator(
            session = FakeSession(null),
            uploader = uploader
        ).syncNow()

        assertEquals("no_session", result.skippedReason)
        assertEquals(0, uploader.calls)
    }

    @Test
    fun `пустая очередь не делает запросов`() = runBlocking {
        val uploader = FakeUploader()

        val result = coordinator(uploader = uploader).syncNow()

        assertEquals(0, result.sent)
        assertEquals(0, uploader.calls)
    }
}
