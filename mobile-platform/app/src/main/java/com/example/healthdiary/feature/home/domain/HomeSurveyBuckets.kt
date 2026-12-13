package com.example.healthdiary.feature.home.domain

import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.CachedSurvey
import com.example.healthdiary.data.remote.dto.SurveyInstanceDto

/**
 * Раскладка кэша прохождений по блокам Главной.
 *
 * Логика была внутри `HomeViewModel.publishSurveys` и смешивалась с
 * записью в `StateFlow`: её нельзя было проверить тестом, а правила
 * («Сегодня», «Пропущенные», «Пройденные», серия дней) — самые
 * чувствительные на экране, пациент видит по ним, что уже сделано.
 *
 * Здесь только чистые функции: вход — список кэша и текущий момент,
 * выход — готовые блоки.
 */
object HomeSurveyBuckets {

    /**
     * Результат раскладки.
     *
     * @param ordered весь кэш в порядке отображения
     * @param today незавершённые опросы, у которых наступила дата и не
     *        истёк срок
     * @param missed просроченные и прерванные
     * @param completed завершённые сегодня (свежие выше)
     * @param streakDays серия ежедневных прохождений
     */
    data class Buckets(
        val ordered: List<SurveyInstanceDto>,
        val today: List<SurveyInstanceDto>,
        val missed: List<SurveyInstanceDto>,
        val completed: List<SurveyInstanceDto>,
        val streakDays: Int
    )

    /**
     * Раскладывает кэш по блокам.
     *
     * @param surveys кэш аккаунта
     * @param now текущий момент, мс
     * @param todayIso сегодняшняя дата в ISO
     */
    fun of(
        surveys: List<CachedSurvey>,
        now: Long,
        todayIso: String
    ): Buckets {

        /*
         * Порядок: дата, затем время начала. В режиме «несколько раз
         * в день» на одну дату приходится несколько прохождений, и
         * сортировка только по дате перемешивала бы 09:00 / 14:00 / 20:00.
         * Пустой startedAt (старый сервер, демо) — раньше остальных.
         */
        val ordered = surveys.sortedWith(
            compareBy({ it.date }, { it.startedAt.orEmpty() }, { it.id })
        )

        /*
         * Список «Сегодня» — незавершённые опросы, у которых уже
         * наступила дата и ещё не истёк срок прохождения. Завершённые
         * сюда больше не попадают: они уходят в «Пройденные», иначе
         * уже сделанная анкета висела бы среди тех, что ещё нужно
         * пройти (v228). Опросы, предзагруженные на будущие дни, лежат
         * в кэше и появятся сами, когда дата наступит.
         */
        val today = ordered
            .filter { survey -> survey.date <= todayIso }
            .filter { survey -> (survey.effectiveDeadline() ?: Long.MAX_VALUE) >= now }
            .filterNot { survey -> survey.isAbandoned }
            .filterNot { survey -> survey.isCompleted }
            .map { it.toDto() }

        val missed = ordered
            .filter { survey ->
                !survey.isCompleted &&
                        (survey.isAbandoned ||
                                (survey.effectiveDeadline() ?: Long.MAX_VALUE) < now)
            }
            .map { it.toDto() }

        /*
         * «Пройденные» — только сегодняшние. Вчерашние прохождения
         * остаются в статистике и «Моих опросах», а на Главной они
         * занимали бы место каждый день. Порядок — свежие выше.
         */
        val completed = ordered
            .filter { survey -> survey.isCompleted && survey.isCompletedOn(todayIso) }
            .sortedByDescending { survey -> survey.completedAt ?: 0L }
            .map { it.toDto() }

        /*
         * Серия ежедневных прохождений — для карточки «Продолжайте
         * заботиться о себе». Берём даты завершения из всего кэша,
         * а не только сегодняшние: серия считается по дням подряд.
         * Если время завершения неизвестно (опрос пройден на другом
         * устройстве), используем дату самого опроса.
         */
        val completedDates = surveys
            .filter { survey -> survey.isCompleted }
            .mapNotNull { survey ->
                survey.completedAt?.let(DateFormats::isoOf)
                    ?: survey.date.takeIf { it.isNotBlank() }
            }
            .toSet()

        return Buckets(
            ordered = ordered.map { survey -> survey.toDto() },
            today = today,
            missed = missed,
            completed = completed,
            streakDays = CompletionStreak.days(
                completedDates = completedDates,
                todayIso = todayIso
            )
        )
    }
}

/**
 * Пройден ли опрос сегодня.
 *
 * Время завершения хранится в локальной БД (`completed_at`);
 * у прохождений, завершённых на другом устройстве, его может
 * не быть — тогда датой считаем дату самого опроса.
 */
fun CachedSurvey.isCompletedOn(todayIso: String): Boolean {

    val finishedAt = completedAt

    return if (finishedAt != null) {
        DateFormats.isoOf(finishedAt) == todayIso
    } else {
        date == todayIso
    }
}
