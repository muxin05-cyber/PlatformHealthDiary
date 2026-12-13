package com.example.healthdiary.core.diagnostics

import com.example.healthdiary.data.repository.AssignmentCheck
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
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
 * Кнопка «Проверить сейчас» на экране «Уведомления и фон».
 *
 * Проверяется ровно то, из-за чего жаловались: кнопка должна возвращать
 * понятный результат и не падать без сети и при `401`. И отдельно —
 * главное правило доставки: если уведомление показать не удалось (нет
 * разрешения), назначение **не** помечается «виденным», иначе оно
 * потеряется навсегда.
 */
class ManualAssignmentCheckTest {

    private fun item(
        id: String = "template-1",
        assignedAt: String = "2026-11-22T18:00:00Z"
    ): MySurveyItem = MySurveyItem(
        id = id,
        templateId = id,
        publicId = 12,
        title = "Опросник тревожности",
        description = null,
        category = null,
        authorName = null,
        access = MySurveyItem.ACCESS_CLOSED,
        active = true,
        status = null,
        questions = 10,
        runs = 0,
        lastStartedAt = null,
        lastCompletedAt = null,
        assignedByKind = MySurveyItem.ASSIGNED_BY_CLINICIAN,
        assignedAt = assignedAt
    )

    private fun check(
        fresh: List<MySurveyItem>,
        all: List<MySurveyItem> = fresh
    ) = AssignmentCheck(items = all, fresh = fresh, forDialog = fresh)

    private fun httpError(code: Int): Throwable = HttpException(
        Response.error<Any>(
            code,
            "{\"error\":\"unauthorized\"}"
                .toResponseBody("application/json".toMediaType())
        )
    )

    /**
     * Обёртка репозитория: `remoteResult` кладёт исходную ошибку в
     * `cause`, поэтому причина ищется по цепочке.
     */
    private fun wrapped(cause: Throwable): Throwable =
        IllegalStateException(cause.message ?: "ошибка", cause)

    @Test
    fun `без сети запрос не отправляется`() = runBlocking {

        var requested = false

        val result = ManualAssignmentCheck(
            hasSession = { true },
            isOnline = { false },
            check = {
                requested = true
                Result.success(check(emptyList()))
            },
            notify = { emptyList() },
            markSeen = { }
        ).run()

        assertEquals(ManualCheckResult.Offline, result)
        assertFalse("запрос без сети не нужен", requested)
    }

    @Test
    fun `без серверной сессии — NoSession`() = runBlocking {

        val result = ManualAssignmentCheck(
            hasSession = { false },
            isOnline = { true },
            check = { Result.failure(IllegalStateException("не вызывается")) },
            notify = { emptyList() },
            markSeen = { }
        ).run()

        assertEquals(ManualCheckResult.NoSession, result)
    }

    @Test
    fun `401 не роняет проверку`() = runBlocking {

        val result = ManualAssignmentCheck(
            hasSession = { true },
            isOnline = { true },
            check = { Result.failure(wrapped(httpError(401))) },
            notify = { emptyList() },
            markSeen = { }
        ).run()

        assertEquals(ManualCheckResult.NoSession, result)
    }

    @Test
    fun `обрыв сети во время запроса — Offline`() = runBlocking {

        val result = ManualAssignmentCheck(
            hasSession = { true },
            isOnline = { true },
            check = {
                Result.failure(
                    wrapped(IOException("Unable to resolve host"))
                )
            },
            notify = { emptyList() },
            markSeen = { }
        ).run()

        assertEquals(ManualCheckResult.Offline, result)
    }

    @Test
    fun `ошибка сервера возвращается текстом`() = runBlocking {

        val result = ManualAssignmentCheck(
            hasSession = { true },
            isOnline = { true },
            check = {
                Result.failure(
                    wrapped(
                        IllegalStateException("Сервер временно недоступен")
                    )
                )
            },
            notify = { emptyList() },
            markSeen = { }
        ).run()

        assertTrue(result is ManualCheckResult.Failed)
        assertTrue(
            (result as ManualCheckResult.Failed).message
                .contains("Сервер временно недоступен")
        )
    }

    @Test
    fun `исключение в запросе не пробрасывается наружу`() = runBlocking {

        val result = ManualAssignmentCheck(
            hasSession = { true },
            isOnline = { true },
            check = { throw IllegalStateException("сбой разбора") },
            notify = { emptyList() },
            markSeen = { }
        ).run()

        assertTrue(result is ManualCheckResult.Failed)
    }

    @Test
    fun `нет разрешения — уведомление не показано и назначение не помечено виденным`() =
        runBlocking {

            val fresh = listOf(item())

            val marked = mutableListOf<List<MySurveyItem>>()

            val result = ManualAssignmentCheck(
                hasSession = { true },
                isOnline = { true },
                check = { Result.success(check(fresh)) },
                /*
                 * Нет разрешения POST_NOTIFICATIONS или канал выключен:
                 * система не приняла ни одного уведомления.
                 */
                notify = { emptyList() },
                markSeen = { items -> marked.add(items) }
            ).run()

            assertEquals(
                ManualCheckResult.FoundNew(count = 1, shown = false),
                result
            )

            assertTrue(
                "назначение нельзя помечать виденным, иначе оно потеряется",
                marked.isEmpty()
            )
        }

    @Test
    fun `есть разрешение — уведомление показано и назначение помечено виденным`() =
        runBlocking {

            val fresh = listOf(item())

            val marked = mutableListOf<List<MySurveyItem>>()

            val result = ManualAssignmentCheck(
                hasSession = { true },
                isOnline = { true },
                check = { Result.success(check(fresh)) },
                notify = { items -> items },
                markSeen = { items -> marked.add(items) }
            ).run()

            assertEquals(
                ManualCheckResult.FoundNew(count = 1, shown = true),
                result
            )

            assertEquals(1, marked.size)
        }

    @Test
    fun `новых назначений нет`() = runBlocking {

        val all = listOf(item())

        val result = ManualAssignmentCheck(
            hasSession = { true },
            isOnline = { true },
            check = { Result.success(check(fresh = emptyList(), all = all)) },
            notify = { emptyList() },
            markSeen = { }
        ).run()

        assertEquals(ManualCheckResult.NothingNew, result)
    }

    @Test
    fun `свой опрос из поиска не считается новым назначением`() = runBlocking {

        val own = item().copy(
            assignedByKind = MySurveyItem.ASSIGNED_BY_PATIENT
        )

        var notified = false

        val result = ManualAssignmentCheck(
            hasSession = { true },
            isOnline = { true },
            check = { Result.success(check(listOf(own))) },
            notify = {
                notified = true
                it
            },
            markSeen = { }
        ).run()

        assertEquals(ManualCheckResult.NothingNew, result)
        assertFalse("о собственном действии не уведомляем", notified)
    }
}
