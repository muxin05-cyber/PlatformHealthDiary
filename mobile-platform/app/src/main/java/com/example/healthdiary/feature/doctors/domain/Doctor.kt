package com.example.healthdiary.feature.doctors.domain

import com.example.healthdiary.data.remote.dto.DoctorRequestDto
import com.example.healthdiary.data.remote.dto.PatientDoctorDto

/**
 * Врач на вкладке «Мои врачи» (v287).
 *
 * Модель экрана, а не DTO: сервер отдаёт момент связи строкой ISO-8601 и
 * признак «ждёт ответа», а карточке нужны готовые подписи
 * («Пациент с 05.11.2026», «Ждёт вашего ответа»). Перевод — в
 * [DoctorFormatting], чистых функциях с юнит-тестами.
 *
 * @param accountId `accounts.id` врача: по нему доступ врача к данным
 *        пациента запрещается («Запретить доступ»)
 * @param name имя и фамилия из профиля врача; пустая строка — профиль не
 *        заполнен (подпись «Врач» подставляет [DoctorFormatting])
 * @param clinic место работы; null — не указано
 * @param specialty специальность; null — не указано
 * @param since когда связь стала подтверждённой (ISO-8601); null — запрос
 *        ещё не подтверждён
 * @param pending запрос ждёт ответа пациента: врач данных не видит
 */
data class Doctor(
    val accountId: String,
    val name: String,
    val clinic: String?,
    val specialty: String?,
    val since: String?,
    val pending: Boolean
)

/**
 * Запрос врача на добавление пациента (v287).
 *
 * Пока пациент не ответил, врач видит его только в своём списке
 * «Запросы» (имя и дата), а данные закрыты сервером. Приложение обязано
 * показать запрос и **объяснить**, что откроется после подтверждения:
 * [scopes] — ровно то, что перечисляет сервер.
 *
 * @param doctorName имя и фамилия врача; сервер подставляет «Врач», если
 *        профиль не заполнен
 * @param requestedAt когда запрос отправлен (ISO-8601)
 * @param scopes какие данные откроются врачу после подтверждения
 */
data class DoctorRequest(
    val requestId: String,
    val doctorAccountId: String,
    val doctorName: String,
    val clinic: String?,
    val specialty: String?,
    val requestedAt: String?,
    val scopes: List<DoctorDataScope>
)

/**
 * Область данных, которая открывается врачу после подтверждения.
 *
 * Коды — часть контракта сервера (`PatientDoctorRequestDto.DATA_SCOPES`):
 * `profile`, `surveys`, `answers`, `dynamics`. Тексты подписей живут
 * здесь, а не на экране, чтобы предупреждение в диалоге и в
 * уведомлении нельзя было развести.
 *
 * Неизвестный код сервера ([fromCodes]) отбрасывает: показать пациенту
 * выдуманную строку о его данных хуже, чем не показать новую.
 */
enum class DoctorDataScope(
    /** Код сервера. */
    val code: String,
    /** Строка перечня в окне согласия. */
    val description: String
) {

    Profile(
        code = "profile",
        description = "Профиль: имя, возраст, город, хронические заболевания"
    ),

    Surveys(
        code = "surveys",
        description = "Ваши опросы: назначенные и пройденные"
    ),

    Answers(
        code = "answers",
        description = "Ответы на вопросы анкет"
    ),

    Dynamics(
        code = "dynamics",
        description = "Динамика и статистика по опросам"
    );

    companion object {

        /**
         * Разбор `dataScopes` сервера.
         *
         * Порядок — канонический (профиль → опросы → ответы → динамика),
         * а не порядок ответа: пациент читает один и тот же список.
         *
         * Пустой или отсутствующий список — **все** области, а не пусто:
         * контракт объявляет их константой, а окно без перечня данных
         * обессмысливало бы согласие. Неизвестные коды игнорируются.
         */
        fun fromCodes(codes: List<String>?): List<DoctorDataScope> {

            val known = entries.filter { scope ->
                codes.orEmpty().any { it.trim().equals(scope.code, ignoreCase = true) }
            }

            return known.ifEmpty { entries }
        }
    }
}

/**
 * Разбор ответа `GET api/patients/doctors`.
 *
 * Запись без `doctorAccountId` отбрасывается (`null`): без него врача
 * нельзя ни показать осмысленно, ни убрать — карточка-призрак только
 * мешала бы.
 */
fun PatientDoctorDto.toDoctor(): Doctor? {

    val id = doctorAccountId?.trim().orEmpty()

    if (id.isEmpty()) return null

    return Doctor(
        accountId = id,
        name = name.orEmpty(),
        clinic = clinic,
        specialty = specialty,
        since = since,
        pending = pending
    )
}

/**
 * Разбор ответа `GET api/patients/doctor-requests`.
 *
 * `requestId` обязателен: по нему пациент подтверждает или отклоняет
 * запрос, и без него окно согласия нечем закрыть.
 */
fun DoctorRequestDto.toRequest(): DoctorRequest? {

    val id = requestId?.trim().orEmpty()

    if (id.isEmpty()) return null

    return DoctorRequest(
        requestId = id,
        doctorAccountId = doctorAccountId.orEmpty(),
        doctorName = doctorName.orEmpty(),
        clinic = clinic,
        specialty = specialty,
        requestedAt = requestedAt,
        scopes = DoctorDataScope.fromCodes(dataScopes)
    )
}

/**
 * Делит список «Мои врачи» на подтверждённых и ожидающих ответа.
 *
 * Порядок внутри групп — серверный: он отдаёт свежие связи первыми, а
 * пересортировка на клиенте разошлась бы с кабинетом врача.
 *
 * @property confirmed врачи, которые видят данные пациента
 * @property pending запросы, которые ещё ждут ответа
 */
data class DoctorsSplit(
    val confirmed: List<Doctor> = emptyList(),
    val pending: List<Doctor> = emptyList()
) {

    /** Список пуст: показывается пустое состояние. */
    val isEmpty: Boolean get() = confirmed.isEmpty() && pending.isEmpty()
}

/** Разбор и группировка ответа `GET api/patients/doctors`. */
fun List<PatientDoctorDto>.toDoctors(): DoctorsSplit {

    val doctors = mapNotNull { it.toDoctor() }

    return DoctorsSplit(
        confirmed = doctors.filterNot { it.pending },
        pending = doctors.filter { it.pending }
    )
}
