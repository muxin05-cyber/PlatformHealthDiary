package com.example.healthdiary.data.repository

import com.example.healthdiary.data.remote.api.PatientsApi
import com.example.healthdiary.data.remote.dto.DoctorRequestDto
import com.example.healthdiary.data.remote.dto.PatientDoctorDto
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

/**
 * Врачи пациента и согласие на добавление без Android: сеть подменена
 * фейком (v287).
 *
 * Проверяется поведение, обещанное пациенту:
 *  • «Мои врачи» приходят с датой («Пациент с …») и признаком ожидания
 *    ответа — по ним карточка решает, показывать дату или «ждёт»;
 *  • подтверждение и отказ вызывают ровно те эндпоинты и сообщают
 *    успех только на `2xx` (ответы `204` без тела);
 *  • удаление врача — `DELETE` по `doctorAccountId`, повтор безопасен;
 *  • ошибки сервера превращаются в готовый текст, а не в «HTTP 404».
 */
class PatientDoctorsRepositoryTest {

    // ── «Мои врачи» ─────────────────────────────────────────────────

    @Test
    fun `список врачей делится на подтверждённых и ожидающих`() = runBlocking {

        val api = FakePatientsApi(
            doctorsProvider = {
                listOf(
                    PatientDoctorDto(
                        doctorAccountId = "doctor-1",
                        name = "Иванова Мария",
                        clinic = "Клиника «Здоровье»",
                        specialty = "Кардиолог",
                        since = "2026-11-05T12:00:00+03:00",
                        pending = false
                    ),
                    PatientDoctorDto(
                        doctorAccountId = "doctor-2",
                        name = "Петров Иван",
                        since = null,
                        pending = true
                    )
                )
            }
        )

        val split = PatientDoctorsRepository(api).doctors().getOrThrow()

        assertEquals(listOf("doctor-1"), split.confirmed.map { it.accountId })
        assertEquals(listOf("doctor-2"), split.pending.map { it.accountId })

        /* Дата связи сохраняется как пришла: подпись строит форматтер. */
        assertEquals("2026-11-05T12:00:00+03:00", split.confirmed.first().since)
        assertFalse(split.isEmpty)
    }

    @Test
    fun `врач без идентификатора отбрасывается, а пустой список — пустое состояние`() =
        runBlocking {

            val api = FakePatientsApi(
                doctorsProvider = {
                    listOf(
                        PatientDoctorDto(doctorAccountId = null, name = "Кто-то"),
                        PatientDoctorDto(doctorAccountId = "  ", name = "Тоже кто-то")
                    )
                }
            )

            val split = PatientDoctorsRepository(api).doctors().getOrThrow()

            assertTrue(split.confirmed.isEmpty())
            assertTrue(split.pending.isEmpty())
            assertTrue(split.isEmpty)
        }

    // ── Запросы врачей ──────────────────────────────────────────────

    @Test
    fun `запросы читаются вместе с областями данных`() = runBlocking {

        val api = FakePatientsApi(
            requestsProvider = {
                listOf(
                    DoctorRequestDto(
                        requestId = "request-1",
                        doctorAccountId = "doctor-1",
                        doctorName = "Иванова Мария",
                        clinic = "Клиника «Здоровье»",
                        specialty = "Кардиолог",
                        requestedAt = "2026-12-02T18:30:00+03:00",
                        dataScopes = listOf("profile", "surveys", "answers", "dynamics")
                    )
                )
            }
        )

        val requests = PatientDoctorsRepository(api).requests().getOrThrow()

        assertEquals(1, requests.size)

        val request = requests.first()

        assertEquals("request-1", request.requestId)
        assertEquals("Иванова Мария", request.doctorName)

        /*
         * Перечень данных — это предупреждение пациенту, поэтому он не
         * может быть пустым ни при полном ответе, ни при отсутствии
         * поля.
         */
        assertEquals(4, request.scopes.size)

        assertTrue(
            request.scopes.contains(
                com.example.healthdiary.feature.doctors.domain.DoctorDataScope.Profile
            )
        )
    }

    @Test
    fun `запрос без requestId отбрасывается`() = runBlocking {

        val api = FakePatientsApi(
            requestsProvider = {
                listOf(
                    DoctorRequestDto(requestId = null, doctorName = "Без id"),
                    DoctorRequestDto(requestId = "request-2", doctorName = "Иванова Мария")
                )
            }
        )

        val requests = PatientDoctorsRepository(api).requests().getOrThrow()

        assertEquals(listOf("request-2"), requests.map { it.requestId })
    }

    @Test
    fun `ответ 204 без тела считается успехом`() = runBlocking {

        val api = FakePatientsApi()

        val repository = PatientDoctorsRepository(api)

        assertTrue(repository.approve("request-1").isSuccess)
        assertTrue(repository.decline("request-1").isSuccess)
        assertTrue(repository.removeDoctor("doctor-1").isSuccess)

        assertEquals("request-1", api.approved.single())
        assertEquals("request-1", api.declined.single())
        assertEquals("doctor-1", api.removedDoctors.single())
    }

    @Test
    fun `ошибка сервера становится текстом для пациента`() = runBlocking {

        val api = FakePatientsApi(
            approveProvider = { errorResponse(404) }
        )

        val result = PatientDoctorsRepository(api).approve("request-1")

        assertTrue(result.isFailure)

        /* Текст `toUserMessage` для 404 — «Не найдено», без HTTP-кодов. */
        assertEquals("Не найдено", result.exceptionOrNull()?.message)
    }

    @Test
    fun `неудачный ответ не считается подтверждением`() = runBlocking {

        val api = FakePatientsApi(
            declineProvider = { errorResponse(500) }
        )

        assertTrue(PatientDoctorsRepository(api).decline("request-1").isFailure)
    }

    private fun errorResponse(code: Int): Response<Unit> = Response.error(
        code,
        "{}".toResponseBody("application/json".toMediaType())
    )

    /** Подмена сети: запоминает, что и с какими аргументами вызвали. */
    private class FakePatientsApi(
        private val requestsProvider: () -> List<DoctorRequestDto> = { emptyList() },
        private val doctorsProvider: () -> List<PatientDoctorDto> = { emptyList() },
        private val approveProvider: () -> Response<Unit> = { Response.success(Unit) },
        private val declineProvider: () -> Response<Unit> = { Response.success(Unit) },
        private val removeProvider: () -> Response<Unit> = { Response.success(Unit) }
    ) : PatientsApi {

        val approved = mutableListOf<String>()
        val declined = mutableListOf<String>()
        val removedDoctors = mutableListOf<String>()

        override suspend fun doctorRequests(): List<DoctorRequestDto> = requestsProvider()

        override suspend fun approveDoctorRequest(requestId: String): Response<Unit> {
            approved += requestId
            return approveProvider()
        }

        override suspend fun declineDoctorRequest(requestId: String): Response<Unit> {
            declined += requestId
            return declineProvider()
        }

        override suspend fun doctors(): List<PatientDoctorDto> = doctorsProvider()

        override suspend fun removeDoctor(doctorAccountId: String): Response<Unit> {
            removedDoctors += doctorAccountId
            return removeProvider()
        }
    }
}
