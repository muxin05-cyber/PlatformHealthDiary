package com.example.healthdiary.data.repository

import com.example.healthdiary.core.util.AppDispatchers
import com.example.healthdiary.data.remote.api.PatientsApi
import com.example.healthdiary.data.remote.remoteResult
import com.example.healthdiary.feature.doctors.domain.DoctorRequest
import com.example.healthdiary.feature.doctors.domain.DoctorsSplit
import com.example.healthdiary.feature.doctors.domain.toDoctors
import com.example.healthdiary.feature.doctors.domain.toRequest
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import retrofit2.Response

/**
 * Врачи пациента и согласие на добавление (v287).
 *
 * Запросы и списки — только с сервера, без кэша: `pending` и `since`
 * меняются в кабинете врача, а показать вчерашний снимок «кто видит мои
 * данные» в медицинском приложении опаснее, чем честно сказать «нет
 * связи» (**все** врачи, включая уже подтверждённых, — это список
 * доступа к медицинским данным).
 *
 * Ответы приходят `204` без тела, поэтому успех изменяющих вызовов
 * проверяется по коду ([Response.isSuccessful]) — тот же разбор, что у
 * `DELETE api/surveys/{templateId}/assignment`: с non-null `Unit`
 * Retrofit падал на пустом теле.
 *
 * Офлайн — это ошибка, а не очередь: согласие подтверждает сервер, и
 * «локально разрешено, но сервер не знает» — самое плохое из
 * возможных состояний. Поэтому экран честно говорит «Нужна сеть…», а
 * пациент повторяет.
 */
class PatientDoctorsRepository(
    private val api: PatientsApi
) {

    /**
     * Запросы врачей, ожидающие ответа: свежие сверху.
     *
     * @return `Result.success` со списком либо `Result.failure` с
     *         готовым текстом ошибки (его можно показать как есть)
     */
    suspend fun requests(): Result<List<DoctorRequest>> =
        remoteResult(REQUESTS_ERROR, path = "api/patients/doctor-requests") {
            withContext(AppDispatchers.io) {
                api.doctorRequests().mapNotNull { it.toRequest() }
            }
        }

    /**
     * «Мои врачи»: подтверждённые связи и запросы, ожидающие ответа.
     *
     * Отклонённые сервер не возвращает — это и есть «врач не получает
     * доступ», проверенное на сервере, а не на экране.
     */
    suspend fun doctors(): Result<DoctorsSplit> =
        remoteResult(DOCTORS_ERROR, path = "api/patients/doctors") {
            withContext(AppDispatchers.io) {
                api.doctors().toDoctors()
            }
        }

    /**
     * Подтвердить запрос: врач получает доступ к данным пациента.
     *
     * Идемпотентно (`204` на повтор), поэтому повторное нажатие после
     * обрыва связи безопасно.
     */
    suspend fun approve(requestId: String): Result<Unit> =
        remoteResult(APPROVE_ERROR, path = "api/patients/doctor-request/approve") {
            withContext(AppDispatchers.io) {
                requireSuccess(api.approveDoctorRequest(requestId))
            }
        }

    /**
     * Отклонить запрос: врач доступа не получает.
     *
     * Эффект обеспечивает сервер (связь остаётся `declined`), приложение
     * только сообщает решение — поэтому после отказа запрос не
     * возвращается даже при обновлении списка.
     */
    suspend fun decline(requestId: String): Result<Unit> =
        remoteResult(DECLINE_ERROR, path = "api/patients/doctor-request/decline") {
            withContext(AppDispatchers.io) {
                requireSuccess(api.declineDoctorRequest(requestId))
            }
        }

    /**
     * Убрать врача из пациентов: доступ закрывается.
     *
     * Идемпотентно: несуществующий врач — тоже `204` (для пациента это
     * желаемое состояние), поэтому повтор безопасен. История и ответы у
     * врача остаются — сервер закрывает только доступ.
     */
    suspend fun removeDoctor(doctorAccountId: String): Result<Unit> =
        remoteResult(REMOVE_ERROR, path = "api/patients/doctors") {
            withContext(AppDispatchers.io) {
                requireSuccess(api.removeDoctor(doctorAccountId))
            }
        }

    /** Пустой ответ `204` — успех; не-2xx превращаем в `HttpException`. */
    private fun requireSuccess(response: Response<Unit>) {

        if (!response.isSuccessful) throw HttpException(response)
    }

    private companion object {

        const val REQUESTS_ERROR = "Не удалось загрузить запросы врачей"

        const val DOCTORS_ERROR = "Не удалось загрузить врачей"

        const val APPROVE_ERROR = "Не удалось подтвердить запрос"

        const val DECLINE_ERROR = "Не удалось отклонить запрос"

        const val REMOVE_ERROR = "Не удалось убрать врача"
    }
}
