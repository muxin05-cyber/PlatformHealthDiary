package com.example.healthdiary.data.remote.dto

/**
 * Запрос врача на добавление пациента в его кабинет (v287).
 *
 * `GET api/patients/doctor-requests` — сторона пациента в модели
 * согласия: пока пациент не подтвердил запрос, врач не видит данных, а
 * врачебные эндпоинты по пациенту отвечают `403` (это обеспечивает
 * сервер, приложение только спрашивает).
 *
 * Все поля nullable и с `null` по умолчанию: ответ приходит от живого
 * сервера, а частично заполненный объект не должен ронять экран.
 * `DataScopes` приходит списком кодов (`profile`, `surveys`, `answers`,
 * `dynamics`) — это **предупреждение** пациенту, а не фильтр: после
 * подтверждения открываются все перечисленные данные.
 *
 * `RequestedAt` — момент отправки запроса в ISO-8601
 * (`2026-12-02T20:17:09.123456+03:00`); разбирается тем же
 * `DateFormats.dateOfIso`, что и остальные моменты сервера.
 */
data class DoctorRequestDto(
    /** `clinician_patients.id`: по нему пациент подтверждает или отклоняет. */
    val requestId: String? = null,
    /** `accounts.id` врача. */
    val doctorAccountId: String? = null,
    /** Имя и фамилия врача из его профиля; «Врач», если профиль пуст. */
    val doctorName: String? = null,
    /** Место работы; null — не указано. */
    val clinic: String? = null,
    /** Специальность (профессия); null — не указано. */
    val specialty: String? = null,
    /** Когда отправлен запрос (ISO-8601). */
    val requestedAt: String? = null,
    /** Какие данные откроются врачу: `profile`, `surveys`, `answers`, `dynamics`. */
    val dataScopes: List<String>? = null
)

/**
 * Врач в списке «Мои врачи» (`GET api/patients/doctors`).
 *
 * Список собирается сервером из связей пациента: подтверждённые
 * (`pending = false`, заполнен `since`) и ожидающие ответа
 * (`pending = true`, `since = null`). Отклонённые в список не попадают.
 *
 * @param doctorAccountId `accounts.id` врача — по нему врач удаляется
 *        из «Моих врачей»
 * @param name имя и фамилия («Врач», если профиль не заполнен)
 * @param clinic место работы; null — не указано
 * @param specialty специальность; null — не указано
 * @param since когда связь стала подтверждённой (ISO-8601); null — запрос
 *        ещё не подтверждён
 * @param pending запрос ждёт ответа пациента: врач данных не видит
 */
data class PatientDoctorDto(
    val doctorAccountId: String? = null,
    val name: String? = null,
    val clinic: String? = null,
    val specialty: String? = null,
    val since: String? = null,
    val pending: Boolean = false
)
