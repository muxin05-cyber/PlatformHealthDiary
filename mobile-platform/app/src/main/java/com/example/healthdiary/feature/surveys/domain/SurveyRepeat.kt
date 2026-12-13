package com.example.healthdiary.feature.surveys.domain

/**
 * Адаптивные повторные прохождения (миграция 35): прохождение бывает
 * полным (`full`) и коротким (`focused`). Короткое содержит только
 * вопросы, по которым в прошлый раз был низкий балл, и повторяется по
 * циклу; раз в N дней пациент проходит полный опрос заново.
 *
 * Здесь только чистые функции без Android, сети и Compose: условие
 * показа бейджа и тексты подсказки покрыты юнит-тестами
 * (`SurveyRepeatTest`, `SurveySessionFocusedTest`), а экраны остаются
 * тонкими. Тот же приём, что у [SurveyFormatting].
 */
object SurveyRepeat {

    /** Полный набор вопросов. */
    const val TYPE_FULL = "full"

    /** Короткий набор вопросов с низким баллом. */
    const val TYPE_FOCUSED = "focused"

    /** Заголовок бейджа на экране прохождения. */
    const val BADGE_TITLE = "Короткое прохождение"

    /**
     * Строка на экране завершения: объясняет, почему вопросов было
     * меньше, чем в обычном опросе.
     */
    const val COMPLETED_LINE =
        "Это было короткое прохождение (только вопросы с низким баллом)"

    /**
     * Короткое ли прохождение.
     *
     * Порядок проверок: явный `repeatType` важнее флага, потому что флаг
     * сервер считает из него же. `full` — прохождение полное, даже если
     * флаг почему-то пришёл `true` (так не бывает, но ответ сервера не
     * должен давать противоречивый бейдж). Нет `repeatType` — решает
     * флаг `isFocused`.
     *
     * @param repeatType `full` | `focused`; null — старый сервер/кэш
     * @param isFocused флаг сервера; null — поля нет
     * @return true — показываем бейдж и строку завершения
     */
    fun isFocused(repeatType: String?, isFocused: Boolean?): Boolean {

        val type = repeatType?.trim()

        return when {
            type.equals(TYPE_FOCUSED, ignoreCase = true) -> true
            type.equals(TYPE_FULL, ignoreCase = true) -> false
            else -> isFocused == true
        }
    }

    /** «1 день», «2 дня», «5 дней» — как в остальных подписях приложения. */
    fun daysWord(count: Int): String {

        val mod100 = count % 100
        val mod10 = count % 10

        return when {
            mod100 in 11..14 -> "дней"
            mod10 == 1 -> "день"
            mod10 in 2..4 -> "дня"
            else -> "дней"
        }
    }

    /**
     * Подсказка под бейджем: почему вопросов мало и когда снова будет
     * полный опрос.
     *
     * Длину цикла сервер в прохождении пока не присылает
     * ([com.example.healthdiary.data.remote.dto.SurveyInstanceDto.repeatCycleDays]).
     * Если она есть — «Раз в N дней — полный опрос»; если нет — не
     * выдумываем число, а говорим «по итогам прошлого прохождения».
     *
     * @param cycleDays длина цикла адаптивного режима; null/≤0 — неизвестна
     */
    fun hint(cycleDays: Int?): String {

        val reason =
            "Здесь только вопросы, по которым в прошлый раз был низкий балл."

        val cycle = cycleDays
            ?.takeIf { it > 0 }
            ?.let { "Раз в $it ${daysWord(it)} — полный опрос." }
            ?: "Полный опрос — по итогам прошлого прохождения."

        return "$reason $cycle"
    }
}
