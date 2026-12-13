package com.example.healthdiary.data.repository

import com.example.healthdiary.core.storage.NotificationsStateStore
import com.example.healthdiary.data.remote.api.NotificationsApi
import com.example.healthdiary.data.remote.dto.NotificationDto
import com.example.healthdiary.data.remote.dto.NotificationsResponse
import com.example.healthdiary.feature.surveys.domain.SurveyStops
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.IOException

/**
 * Репозиторий уведомлений «врач остановил опрос» без Android: сеть
 * подменена фейком, хранилище — набором в памяти.
 *
 * Проверяется поведение, которое обещано пациенту:
 *  • уведомление показывается один раз, даже после перезапуска
 *    (состояние «показано» переживает создание репозитория заново);
 *  • ошибка сети не «съедает» уведомление: оно придёт при следующем
 *    запуске;
 *  • «Понятно» при отсутствии сети не ломает очередь: отметка
 *    «прочитано» запоминается и повторяется, а следующее сообщение
 *    показывается как обычно;
 *  • отсутствующий `read-all` (404) — не ошибка.
 */
class NotificationsRepositoryTest {

    private val accountId = "account-1"

    private fun dto(id: Long, createdAt: String? = "2026-11-14T10:00:00Z") =
        NotificationDto(
            id = id,
            kind = SurveyStops.KIND_SURVEY_ARCHIVED,
            title = "Опрос остановлен",
            body = "Врач остановил прохождение опроса «Сон». " +
                    "Причина: нет необходимости",
            createdAt = createdAt,
            surveyTitle = "Сон"
        )

    @Test
    fun `непрочитанные уведомления разбираются и показываются по одному`() =
        runBlocking {

            val api = FakeNotificationsApi(
                response = NotificationsResponse(
                    items = listOf(dto(1), dto(2)),
                    unread = 2
                )
            )

            val repository = repository(api)

            repository.refresh(accountId)

            assertEquals(listOf(2L, 1L), repository.queue(accountId).map { it.id })

            val first = repository.next(accountId)
            assertEquals(2L, first?.id)

            repository.markShown(accountId, first!!)

            assertEquals(1L, repository.next(accountId)?.id)
        }

    @Test
    fun `показанное уведомление не возвращается после перезапуска`() = runBlocking {

        val state = FakeStateStore()
        val api = FakeNotificationsApi(
            response = NotificationsResponse(items = listOf(dto(10)))
        )

        val firstRun = repository(api, state)

        firstRun.refresh(accountId)
        firstRun.markShown(accountId, firstRun.next(accountId)!!)

        /* «Перезапуск»: новый репозиторий, тот же аккаунт и то же хранилище. */
        val secondRun = repository(api, state)

        secondRun.refresh(accountId)

        assertNull(secondRun.next(accountId))
        assertTrue(state.notificationsShownIds(accountId).contains("10"))
    }

    @Test
    fun `ошибка сети не помечает уведомление показанным`() = runBlocking {

        val state = FakeStateStore()

        val offline = repository(
            api = FakeNotificationsApi(fetchError = IOException("нет сети")),
            state = state
        )

        assertTrue(offline.refresh(accountId).isEmpty())
        assertNull(offline.next(accountId))

        /* Сеть вернулась — уведомление впервые приходит и показывается. */
        val online = repository(
            api = FakeNotificationsApi(
                response = NotificationsResponse(items = listOf(dto(11)))
            ),
            state = state
        )

        assertEquals(1, online.refresh(accountId).size)
        assertEquals(11L, online.next(accountId)?.id)
    }

    @Test
    fun `без серверного токена в сеть не ходим`() = runBlocking {

        val api = FakeNotificationsApi(
            response = NotificationsResponse(items = listOf(dto(12)))
        )

        val repository = repository(api, hasToken = { false })

        assertTrue(repository.refresh(accountId).isEmpty())
        assertEquals(0, api.fetchCalls)
    }

    @Test
    fun `Понятно при отсутствии сети не ломает очередь`() = runBlocking {

        val state = FakeStateStore()

        val api = FakeNotificationsApi(
            response = NotificationsResponse(items = listOf(dto(1), dto(2))),
            readError = IOException("нет сети")
        )

        val repository = repository(api, state)

        repository.refresh(accountId)

        val first = repository.next(accountId)!!
        repository.markShown(accountId, first)

        val confirmed = repository.acknowledge(accountId, first)

        assertFalse(confirmed)

        /*
         * Отметка не потеряна: она ждёт повторной отправки. При этом
         * очередь идёт дальше — следующее сообщение показывается.
         */
        assertTrue(state.notificationsPendingReadIds(accountId).contains("2"))
        assertEquals(1L, repository.next(accountId)?.id)
    }

    @Test
    fun `отметка прочтения повторяется при следующем запуске`() = runBlocking {

        val state = FakeStateStore()
        state.setNotificationsPendingReadIds(accountId, setOf("5"))

        val api = FakeNotificationsApi()

        val repository = repository(api, state)

        assertEquals(1, repository.retryPendingReads(accountId))

        assertEquals(listOf(5L), api.readCalls)
        assertTrue(state.notificationsPendingReadIds(accountId).isEmpty())
    }

    @Test
    fun `неподтвержденная отметка остается до следующего раза`() = runBlocking {

        val state = FakeStateStore()
        state.setNotificationsPendingReadIds(accountId, setOf("5"))

        val api = FakeNotificationsApi(
            readError = IOException("нет сети"),
            readAllResult = Response.error(
                404,
                "".toResponseBody("application/json".toMediaType())
            )
        )

        val repository = repository(api, state)

        assertEquals(0, repository.retryPendingReads(accountId))
        assertEquals(setOf("5"), state.notificationsPendingReadIds(accountId))
    }

    @Test
    fun `отсутствующий read-all обрабатывается мягко`() = runBlocking {

        val state = FakeStateStore()
        state.setNotificationsPendingReadIds(accountId, setOf("7"))

        val api = FakeNotificationsApi(
            /* Endpoint есть, но пока не работает: отметка по одному тоже не прошла. */
            readResult = Response.error(
                404,
                "".toResponseBody("application/json".toMediaType())
            ),
            readAllResult = Response.error(
                404,
                "".toResponseBody("application/json".toMediaType())
            )
        )

        val repository = repository(api, state)

        /* Ни исключения, ни потери отметки: повторим при следующем запуске. */
        assertEquals(0, repository.retryPendingReads(accountId))
        assertEquals(setOf("7"), state.notificationsPendingReadIds(accountId))
    }

    @Test
    fun `Понятно при живом сервере очищает отметку`() = runBlocking {

        val state = FakeStateStore()
        val api = FakeNotificationsApi(
            response = NotificationsResponse(items = listOf(dto(3)))
        )

        val repository = repository(api, state)

        repository.refresh(accountId)

        val notice = repository.next(accountId)!!
        repository.markShown(accountId, notice)

        assertTrue(repository.acknowledge(accountId, notice))
        assertTrue(state.notificationsPendingReadIds(accountId).isEmpty())
        assertEquals(listOf(3L), api.readCalls)
    }

    private fun repository(
        api: FakeNotificationsApi,
        state: FakeStateStore = FakeStateStore(),
        hasToken: () -> Boolean = { true }
    ) = NotificationsRepository(
        api = api,
        state = state,
        hasServerToken = hasToken
    )

    /** Хранилище в памяти вместо SharedPreferences. */
    private class FakeStateStore : NotificationsStateStore {

        private val shown = mutableMapOf<String, Set<String>>()
        private val pending = mutableMapOf<String, Set<String>>()

        override fun notificationsShownIds(accountId: String): Set<String> =
            shown[accountId].orEmpty()

        override fun setNotificationsShownIds(
            accountId: String,
            ids: Set<String>
        ) {
            shown[accountId] = ids
        }

        override fun notificationsPendingReadIds(accountId: String): Set<String> =
            pending[accountId].orEmpty()

        override fun setNotificationsPendingReadIds(
            accountId: String,
            ids: Set<String>
        ) {
            pending[accountId] = ids
        }
    }

    /** Сеть без Android: ответы задаются тестом. */
    private class FakeNotificationsApi(
        private val response: NotificationsResponse = NotificationsResponse(),
        private val fetchError: Throwable? = null,
        private val readResult: Response<Unit> = Response.success(Unit),
        private val readAllResult: Response<Unit> = Response.success(Unit),
        private val readError: Throwable? = null
    ) : NotificationsApi {

        var fetchCalls = 0
        var readAllCalls = 0
        val readCalls = mutableListOf<Long>()

        override suspend fun getNotifications(
            limit: Int?,
            unreadOnly: Boolean?
        ): NotificationsResponse {

            fetchCalls++

            fetchError?.let { throw it }

            return response
        }

        override suspend fun markRead(id: Long): Response<Unit> {

            readCalls += id

            readError?.let { throw it }

            return readResult
        }

        override suspend fun markAllRead(): Response<Unit> {

            readAllCalls++

            return readAllResult
        }
    }
}
