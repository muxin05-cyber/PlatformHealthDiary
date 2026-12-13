package com.example.healthdiary.feature.surveys.domain

import com.example.healthdiary.core.util.DateFormats
import java.util.Locale

/**
 * Подписи и порядок карточек «Моих опросов» и поиска.
 *
 * Здесь только чистые функции без Android и без сети: их поведение
 * покрыто юнит-тестами (`SurveyFormattingTest`, `SurveyInstancePickerTest`),
 * а экраны и ViewModel остаются тонкими. Это тот же приём, что у
 * статистики ([com.example.healthdiary.feature.statistics.domain]).
 */
object SurveyFormatting {

    /**
     * Кем подписывается назначение врача, когда его имени нет.
     *
     * Сервер отдаёт «Врач» (заглушка) либо почту врача; пациент в
     * обоих случаях читает «Ваш врач» — это не пустое место и не
     * контакт врача.
     */
    const val DOCTOR_FALLBACK = "Ваш врач"

    /** Заглушка сервера, когда у врача нет ни профиля, ни почты. */
    private const val DOCTOR_SERVER_STUB = "Врач"

    /**
     * Уровень доступа словами. Неизвестный код не выдумываем:
     * пустая строка означает «сервер такого не присылал».
     */
    fun accessLabel(access: String?): String = when (access) {
        MySurveyItem.ACCESS_PUBLIC -> "Публичный"
        MySurveyItem.ACCESS_CLOSED -> "Закрытый"
        else -> ""
    }

    /**
     * Статус карточки. «Завершён» — прохождения закрыты, «В работе» —
     * есть незавершённое (или прохождений ещё не было).
     */
    fun statusLabel(active: Boolean): String = if (active) "В работе" else "Завершён"

    /** «1 вопрос», «2 вопроса», «5 вопросов». */
    fun questionsWord(count: Int): String {

        val mod100 = count % 100
        val mod10 = count % 10

        return when {
            mod100 in 11..14 -> "вопросов"
            mod10 == 1 -> "вопрос"
            mod10 in 2..4 -> "вопроса"
            else -> "вопросов"
        }
    }

    /** «3 вопроса» — готовая подпись для карточки. */
    fun questionsLabel(count: Int): String = "$count ${questionsWord(count)}"

    /**
     * Публичный ID так, как его диктуют пациенту: шесть цифр.
     * Пустая строка — сервер ID не прислал (старая версия либо `0`).
     */
    fun publicIdDigits(publicId: Int): String =
        if (publicId <= 0) "" else publicId.toString().padStart(6, '0')

    /** Готовая подпись «ID 111111» для карточки. */
    fun publicIdLabel(publicId: Int): String {
        val digits = publicIdDigits(publicId)
        return if (digits.isEmpty()) "" else "ID $digits"
    }

    /** «Автор: Демо-врач»; без автора подпись не нужна. */
    fun authorLabel(authorName: String?): String =
        authorName?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "Автор: $it" }
            .orEmpty()

    /**
     * Кто назначил опрос — так, как читает пациент:
     *  - `clinician` → «Врач: Петрова А.» (имя — из профиля врача,
     *    «Фамилия И.О.»; сервер подстрахуется «Врач»);
     *  - `patient` → «Вы сами»;
     *  - `system` → «Система»;
     *  - поля нет (старый сервер) → пустая строка: подпись не
     *    выдумываем и строку в карточке не показываем.
     */
    fun assignedByLabel(item: MySurveyItem): String =
        clinicianLabel(item, withColon = true)

    /**
     * Та же подпись для диалога нового назначения.
     *
     * Диалог подписывает строку «Назначил», поэтому:
     *  - у врача двоеточия внутри значения нет («Назначил: Врач:
     *    Петрова А.» читалось бы как ошибка), и показывается **имя
     *    врача**, без слова «Врач» перед ним;
     *  - если имени нет (врач не заполнил профиль) — «Ваш врач»,
     *    а не пустое место и **не почта**: сервер в этом случае
     *    подставляет адрес почты врача, а контакты врача пациенту
     *    видеть незачем (см. [doctorName]).
     */
    fun assignedByAssignLabel(item: MySurveyItem): String =
        clinicianLabel(item, withColon = false)

    /**
     * Имя врача из `assignedBy.displayName` — или null, если имени нет.
     *
     * null во всех случаях, когда показывать нечего:
     *  - назначил не врач (`patient`, `system`, старый сервер);
     *  - `displayName` пустое;
     *  - серверная заглушка «Врач» (у врача нет профиля и почты);
     *  - `displayName` — это почта (`AssignmentAuthorResolver` на
     *    сервере падает до `users.accounts.email`, когда в профиле
     *    врача нет ни фамилии, ни имени). Почту врача пациенту не
     *    показываем: ни в карточке, ни в диалоге, ни в уведомлении.
     */
    fun doctorName(item: MySurveyItem): String? {

        if (item.assignedByKind != MySurveyItem.ASSIGNED_BY_CLINICIAN) {
            return null
        }

        return cleanDoctorName(item.assignedByDisplayName)
    }

    /**
     * Инициалы врача для аватара в диалоге: «Петрова А.» → «ПА».
     *
     * Пустая строка — рисовать нечего (нет имени или это не ФИО):
     * тогда в аватаре показывается иконка человека, а не буквы из
     * служебной заглушки.
     */
    fun doctorInitials(name: String?): String {

        val clean = cleanDoctorName(name) ?: return ""

        val letters = clean
            .split(' ', '.', ',', '·', '-', '\t')
            .filter { it.isNotBlank() }
            .mapNotNull { word -> word.firstOrNull()?.uppercaseChar() }
            .filter { it.isLetter() }

        return letters.take(2).joinToString("")
    }

    /**
     * Подпись «кто назначил» для уведомления: «Назначил врач Петрова А.».
     *
     * Пустая строка, если имя врача неизвестно: «Назначил врач» без
     * имени в шторке читается как обрывок.
     */
    fun assignmentSourceLabel(item: MySurveyItem): String =
        doctorName(item)?.let { "Назначил врач $it" }.orEmpty()

    /**
     * Общая часть подписей «кто назначил».
     *
     * Сервер, когда у врача нет профиля и почты, отдаёт `displayName =
     * "Врач"` — тогда «Врач: Врач» не печатаем, а оставляем «Врач».
     */
    private fun clinicianLabel(
        item: MySurveyItem,
        withColon: Boolean
    ): String = when (item.assignedByKind) {

        MySurveyItem.ASSIGNED_BY_CLINICIAN -> {

            val name = doctorName(item)

            when {
                /* Диалог: «Ваш врач» вместо пустой строки. */
                name == null && !withColon -> DOCTOR_FALLBACK
                name == null -> "Врач"
                withColon -> "Врач: $name"
                else -> name
            }
        }

        MySurveyItem.ASSIGNED_BY_PATIENT -> "Вы сами"

        MySurveyItem.ASSIGNED_BY_SYSTEM -> "Система"

        else -> ""
    }

    /**
     * Нормализация `assignedBy.displayName`: null — показывать нечего.
     *
     * Отбрасывает пустые строки, серверную заглушку «Врач» и почту.
     */
    private fun cleanDoctorName(raw: String?): String? {

        val name = raw?.trim().orEmpty()

        if (name.isEmpty()) return null

        if (name.equals(DOCTOR_SERVER_STUB, ignoreCase = true)) return null

        /* Почта вместо ФИО: сервер отдаёт её, когда профиля нет. */
        if (name.contains('@')) return null

        return name
    }

    /**
     * Дата первого прохождения: «Первое прохождение: 05.11.2026» или
     * «Ещё не проходили». Опрос назначен, но не начат — это нормальное
     * состояние, а не «нет данных», поэтому текст есть всегда.
     */
    fun firstPassedLabel(item: MySurveyItem): String {

        val date = DateFormats.dateOfIso(item.firstPassedAt)

        return if (date == null) {
            "Ещё не проходили"
        } else {
            "Первое прохождение: $date"
        }
    }

    /**
     * Сколько раз опрос пройден: «Пройден 3 раза».
     *
     * Пустая строка — прохождений ноль или одно: карточка уже говорит,
     * когда опрос завершён («Завершён 25.10, 20:00»), и «Пройден 1 раз»
     * рядом было бы повтором. Счётчик важен именно с двух прохождений:
     * раньше карточка показывала только последнее (`lastCompletedAt`), и
     * пациент видел «только последнее прохождение» (v288).
     */
    fun runsCountLabel(item: MySurveyItem): String {

        if (item.runs < 2) return ""

        return "Пройден ${item.runs} ${runsWord(item.runs)}"
    }

    /** «раз», «раза» — форма слова для числа прохождений. */
    fun runsWord(count: Int): String {

        val mod100 = count % 100
        val mod10 = count % 10

        return when {
            mod100 in 11..14 -> "раз"
            mod10 in 2..4 -> "раза"
            else -> "раз"
        }
    }

    /**
     * Дата назначения для диалога: «05.11.2026». Пустая строка — сервер
     * момента назначения не прислал (старая версия): строку не рисуем.
     */
    fun assignedDateLabel(item: MySurveyItem): String =
        DateFormats.dateOfIso(item.assignedAt).orEmpty()

    /**
     * Значение строки «Первое прохождение» для блока характеристик:
     * «05.11.2026» или «Ещё не проходили».
     *
     * Отличие от [firstPassedLabel] только в отсутствии подписи внутри
     * значения: в блоке «подпись — значение» подпись уже стоит слева,
     * и «Первое прохождение: Первое прохождение: 05.11.2026» читалось
     * бы дважды.
     */
    fun firstPassedDateLabel(item: MySurveyItem): String =
        DateFormats.dateOfIso(item.firstPassedAt) ?: "Ещё не проходили"

    /**
     * Момент последней активности без глагола: «25.10, 20:00».
     *
     * Та же логика выбора даты, что у [activityLabel] (завершение важнее
     * начала), но для строки блока характеристик: «Завершён» там —
     * подпись статуса, а не часть значения. Пустая строка — прохождений
     * не было либо сервер не прислал время.
     */
    fun lastActivityDateLabel(item: MySurveyItem): String =
        DateFormats.dateTimeOfIso(item.lastCompletedAt ?: item.lastStartedAt)
            .orEmpty()

    /** Подпись категории: пустую строку не показываем. */
    fun categoryLabel(category: String?): String =
        category?.trim()?.takeIf { it.isNotEmpty() }.orEmpty()

    /**
     * Дата последней активности: «Завершён 25.10, 20:00» или
     * «Начат 25.10, 20:00». Пустая строка — даты нет (ни одного
     * прохождения либо сервер не прислал время).
     */
    fun activityLabel(item: MySurveyItem): String {

        /*
         * v289: у возобновлённого опроса в подписи — начало нового
         * прохождения. Иначе карточка говорила бы «Завершён 21.11»
         * рядом с плашкой «Начат», и пациент читал бы дату прошлого
         * прохождения как дату текущего.
         */
        if (item.resumed) {

            val resumedAt = DateFormats.dateTimeOfIso(item.lastStartedAt)

            if (resumedAt != null) return "Начат $resumedAt"
        }

        val completed = DateFormats.dateTimeOfIso(item.lastCompletedAt)

        if (completed != null) {
            return "Завершён $completed"
        }

        val started = DateFormats.dateTimeOfIso(item.lastStartedAt)

        return if (started != null) "Начат $started" else ""
    }

    /**
     * Заголовок экрана деталей: название опроса как есть, но без
     * пустых пробелов вокруг (сервер отдаёт название из конструктора).
     */
    fun titleLabel(title: String): String = title.trim()

    /**
     * Порядок «Моих опросов»: активные первыми, внутри группы — по
     * моменту последней активности (свежие выше), затем по названию.
     *
     * Момент сравнивается строкой ISO-8601: сервер отдаёт UTC в
     * одинаковом формате, поэтому лексикографический порядок совпадает
     * с хронологическим, а разбирать даты не нужно (и нельзя —
     * java.time на API 24 недоступен).
     */
    fun sortMySurveys(items: List<MySurveyItem>): List<MySurveyItem> =
        items.sortedWith(
            compareByDescending<MySurveyItem> { it.isActive }
                .thenByDescending { it.lastActivityIso.orEmpty() }
                .thenBy { it.title.lowercase(Locale.ROOT) }
                .thenBy { it.id }
        )

    /**
     * Две группы экрана: «Активные» и «Завершённые».
     * Пустые группы не показываются — экран решает по размеру.
     *
     * Группировка идёт по [MySurveyItem.isActive], а не по серверному
     * `active`: локально возобновлённое прохождение (v289) важнее
     * серверного статуса, иначе карточка «Пройден» лежала бы среди
     * завершённых, хотя пациент только что продолжил опрос.
     */
    fun splitMySurveys(items: List<MySurveyItem>): MySurveySections {

        val ordered = sortMySurveys(items)

        return MySurveySections(
            active = ordered.filter { it.isActive },
            completed = ordered.filterNot { it.isActive }
        )
    }

    /**
     * Текст пустого состояния поиска. Пустой запрос и «ничего не
     * нашлось» — разные ситуации: в первом случае публичных опросов
     * действительно нет, во втором пациент ошибся в строке или ID.
     */
    fun searchEmptyText(query: String): String =
        if (query.isBlank()) {
            "Публичных опросов пока нет. Если врач передал вам код, " +
                    "введите его на вкладке «Мои опросы»"
        } else {
            "Ничего не нашлось. Проверьте название, автора или ID опроса"
        }
}

/** Группы «Моих опросов»: активные и завершённые. */
data class MySurveySections(
    val active: List<MySurveyItem>,
    val completed: List<MySurveyItem>
) {

    val isEmpty: Boolean get() = active.isEmpty() && completed.isEmpty()
}
