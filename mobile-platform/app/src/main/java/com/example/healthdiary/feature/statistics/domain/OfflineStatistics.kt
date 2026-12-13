package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.feature.statistics.domain.model.DayInfo
import com.example.healthdiary.feature.statistics.domain.model.DayStatus
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting

/**
 * Прохождение опроса в том виде, в каком его видит статистика.
 *
 * Отдельная модель, а не `CachedSurvey`: агрегация должна считаться
 * без Android и без базы, иначе её нельзя проверить юнит-тестом.
 * ViewModel переводит строки локального кэша в эти записи один раз.
 *
 * @param templateId опрос, по которому создано прохождение (может быть null)
 * @param title      название опроса с сервера (v192); null — старый сервер
 * @param category   категория из снимка версии шаблона — fallback подписи
 * @param typeLabel  «Ежедневный» и т. п. — подпись, если названия нет
 * @param completed  прохождение завершено (статус COMPLETED)
 * @param startedButNotFinished опрос начат (partial/abandoned) или есть ответы
 */
data class SurveyProgressRecord(
    val surveyId: String,
    val templateId: String?,
    val title: String?,
    val category: String,
    val typeLabel: String,
    val dateIso: String,
    val startedAt: String?,
    val completed: Boolean,
    val startedButNotFinished: Boolean,
    val questionsTotal: Int,
    val questionsAnswered: Int,
    /**
     * Была ли попытка прохождения: завершено, начато или есть хотя бы
     * один ответ. Слоты, которые сервер создал заранее и пациент ни
     * разу не открыл, попыткой не считаются — иначе предзагрузка на
     * +3 дня раздувала «Прохождений» (v237).
     *
     * По умолчанию выводится из статусов, чтобы старые вызовы не
     * ломались.
     */
    val attempted: Boolean = completed || startedButNotFinished
)

/**
 * Карточка одного опроса: несколько прохождений одного шаблона
 * сведены в одну строку.
 *
 * @param key        устойчивый ключ группы (`template:…` / `category:…`)
 * @param title      подпись: название опроса, иначе категория
 * @param subtitle   уточнение (категория или тип), может отсутствовать
 * @param lastDateIso дата последнего прохождения этого опроса
 * @param answeredTotal сколько вопросов отвечено во всех прохождениях
 * @param questionsTotal сколько вопросов было во всех прохождениях
 */
data class SurveyStatisticsCard(
    val key: String,
    val title: String,
    val subtitle: String?,
    val completedCount: Int,
    val totalCount: Int,
    val answeredTotal: Int,
    val questionsTotal: Int,
    val lastDateIso: String
) {

    /** Доля завершённых прохождений, 0…100. */
    val progressPercent: Int
        get() = if (totalCount <= 0) 0 else completedCount * 100 / totalCount

    /**
     * Факт вместо процента: «Отвечено 12 из 14 вопросов».
     *
     * Процент заполненности из статистики убран: «75%» пациенту ничего
     * не объясняет и выглядит как оценка, а число отвеченных вопросов —
     * это факт, который можно сверить с самим опросом.
     */
    val answersLabel: String
        get() = fillFactLabel(answeredTotal, questionsTotal)

    /** Готовый статус для карточки — без «выдуманных» состояний. */
    val statusLabel: String
        get() = when {
            totalCount <= 0 -> "Нет прохождений"
            completedCount >= totalCount -> "Все пройдены"
            completedCount == 0 -> "Есть незавершённые"
            else -> "Завершено $completedCount из $totalCount"
        }
}

/**
 * Размер месяца статистики без процентов.
 *
 * @param answersTotal сколько вопросов отвечено во всех прохождениях
 * @param questionsTotal сколько вопросов было во всех прохождениях
 */
data class AnswersFact(
    val answeredTotal: Int,
    val questionsTotal: Int
) {

    /** «Отвечено 12 из 14 вопросов», без процентов и шкал. */
    val label: String
        get() = fillFactLabel(answeredTotal, questionsTotal)
}

/**
 * Подпись «сколько отвечено» — чистый факт, без процентов.
 *
 * Так выглядит отказ от метрики «процент заполненности»: в интерфейсе
 * остаётся «Отвечено 12 из 14 вопросов» вместо «заполнено на 86%».
 * Когда число вопросов неизвестно (старый сервер, битый кэш), вместо
 * выдуманного «0 из 0» пишется «нет данных о вопросах».
 */
fun fillFactLabel(answered: Int, questions: Int): String {

    val total = questions.coerceAtLeast(0)

    if (total <= 0) return "нет данных о вопросах"

    val answeredClamped = answered.coerceAtLeast(0).coerceAtMost(total)

    /*
     * Форма слова — общая с «Моими опросами»
     * ([SurveyFormatting.questionsWord]): «1 вопрос», «3 вопроса»,
     * «14 вопросов». Вторая копия правил разошлась бы при первой правке.
     */
    return "Отвечено $answeredClamped из $total " +
            SurveyFormatting.questionsWord(total)
}

/**
 * Статистика, посчитанная на устройстве по локальному кэшу
 * прохождений.
 *
 * Почему локально. Раньше экран ходил в `/api/statistics` и без сети
 * показывал серверный снимок или ошибку. Прохождения и так лежат на
 * устройстве (их видно на Главной), поэтому статистика считается из
 * них: экран работает сразу после установки, после перезапуска и без
 * сети, а сервер нужен только чтобы пополнить кэш.
 *
 * @param days          агрегированные дни текущего месяца (по всем опросам)
 * @param monthTitle    подпись календаря («Октябрь 2026»)
 * @param leadingBlanks пустых клеток перед первым числом месяца
 * @param answers       сколько отвечено из скольких вопросов (факт)
 * @param lastDateIso   дата последнего прохождения (для подписи «последнее»)
 */
data class OfflineStatistics(
    val cards: List<SurveyStatisticsCard> = emptyList(),
    val days: List<DayInfo> = emptyList(),
    val monthTitle: String = "",
    val leadingBlanks: Int = 0,
    val totalSubmissions: Int = 0,
    val completedSubmissions: Int = 0,
    val answers: AnswersFact = AnswersFact(0, 0),
    val lastDateIso: String? = null
) {

    /** Есть ли что показывать: без прохождений экран показывает пустое состояние. */
    val hasData: Boolean
        get() = totalSubmissions > 0
}

/**
 * Чистая агрегация офлайн-статистики.
 *
 * Правила:
 *  1. Прохождения группируются по `templateId`, а строки без шаблона
 *     (старый кэш) — по категории: одна карточка на опрос, а не на
 *     категорию, где бывает несколько шаблонов.
 *  2. Будущие прохождения (предзагрузка на несколько дней вперёд) в
 *     статистику не входят: это ещё не прохождение, и «просроченным»
 *     оно не является.
 *  3. День месяца: есть завершённое прохождение — [DayStatus.COMPLETED];
 *     иначе начатое без завершения — [DayStatus.PARTIAL]; иначе, если
 *     прохождение было назначено на прошедший день и не тронуто, —
 *     [DayStatus.MISSED]; иначе — [DayStatus.NONE] («нет данных»).
 *     Дни без сохранённых прохождений не красятся как пропущенные:
 *     назначений сервера на устройстве может не быть вовсе.
 *  4. Вместо «процента заполненности» (он убран из интерфейса) считается
 *     факт: сколько вопросов отвечено из скольких — сумма по всем
 *     попыткам. «Отвечено 12 из 14 вопросов» можно сверить с опросом,
 *     «86%» — нет.
 *
 * @param records  локальный кэш прохождений
 * @param month    текущий месяц (границы и отступ сетки)
 * @param todayIso «сегодня» — граница будущего и «пропущенных» дней
 */
fun buildOfflineStatistics(
    records: List<SurveyProgressRecord>,
    month: StatisticsCalendar.MonthRange,
    todayIso: String
): OfflineStatistics {

    val today = todayIso.trim().takeIf { it.isNotEmpty() } ?: return OfflineStatistics(
        monthTitle = month.title,
        leadingBlanks = month.leadingBlanks
    )

    /*
     * Будущие прохождения приходят предзагрузкой на PRELOAD_DAYS дней
     * вперёд. Их нельзя ни считать пройденными, ни помечать
     * пропущенными — они ещё не наступили.
     */
    val actual = records.filter { record ->
        StatisticsCalendar.dayNumber(record.dateIso) != null &&
                record.dateIso <= today
    }

    /*
     * v237: в «Прохождения» и карточки идут только попытки. Слоты,
     * созданные сервером заранее (предзагрузка на +3 дня) и ни разу не
     * открытые, — это расписание, а не прохождение. Календарь при этом
     * остаётся по всем строкам: пропущенный день он должен видеть.
     */
    val attempted = actual.filter { it.attempted }

    val cards = attempted
        .groupBy(::cardKey)
        .map { (key, group) -> buildCard(key, group) }
        .sortedWith(
            compareByDescending<SurveyStatisticsCard> { it.lastDateIso }
                .thenBy { it.title }
                .thenBy { it.key }
        )

    return OfflineStatistics(
        cards = cards,
        days = buildMonthDays(actual, month, today),
        monthTitle = month.title,
        leadingBlanks = month.leadingBlanks,
        totalSubmissions = attempted.size,
        completedSubmissions = attempted.count { it.completed },
        answers = AnswersFact(
            answeredTotal = answeredTotal(attempted),
            questionsTotal = questionsTotal(attempted)
        ),
        lastDateIso = attempted.maxOfOrNull { it.dateIso }
    )
}

// ── Карточки опросов ────────────────────────────────────────────────

/**
 * Статистика **за выбранный месяц** (v288).
 *
 * Отличие от [buildOfflineStatistics]: там агрегация считалась по всей
 * истории устройства, а месяц задавал только сетку календаря. Пациент
 * видел «Прохождений: 42» независимо от периода, и посмотреть прошлый
 * месяц было нельзя.
 *
 * Здесь строки кэша сначала отсекаются выбранным месяцем
 * ([StatisticsMonth.contains]), и дальше работает та же проверенная
 * агрегация: карточки опросов, сводка и календарь говорят об одном
 * периоде. Календарь строится **целиком** для любого месяца, включая
 * текущий (v289): дни после сегодняшнего — «нет данных», а не обрезка
 * месяца по сегодня.
 *
 * @param records  локальный кэш прохождений (все месяцы)
 * @param month    выбранный месяц
 * @param todayIso «сегодня» — граница будущего и «пропущенных» дней
 */
fun buildMonthStatistics(
    records: List<SurveyProgressRecord>,
    month: StatisticsMonth,
    todayIso: String
): OfflineStatistics {

    val range = monthRange(month = month, todayIso = todayIso)

    val monthRecords = records.filter { record -> month.contains(record.dateIso) }

    return buildOfflineStatistics(
        records = monthRecords,
        month = range,
        todayIso = todayIso
    ).copy(
        days = buildSelectedMonthDays(
            records = monthRecords,
            month = month,
            range = range,
            todayIso = todayIso
        )
    )
}

/**
 * Сетка дней выбранного месяца: от 1-го числа по последнее — **целиком**
 * (v289). До этой правки текущий месяц обрезался по сегодняшний день, и
 * сетка выглядела неполной: пациент не мог увидеть, что уже назначено на
 * конец месяца, и календарь обрывался посреди недели.
 *
 * Будущие дни получают «нет данных» ([DayStatus.NONE]): это не
 * «пропущено» и не «пройдено» — дня ещё не было. Правило живёт в
 * [dayStatus] (день позже сегодняшнего пропущенным не считается), здесь
 * важно только одно: строится весь месяц, а не его начало.
 */
private fun buildSelectedMonthDays(
    records: List<SurveyProgressRecord>,
    month: StatisticsMonth,
    @Suppress("UNUSED_PARAMETER") range: StatisticsCalendar.MonthRange,
    todayIso: String
): List<DayInfo> {

    val byDate = records.groupBy { record -> record.dateIso }

    return (1..month.dayCount).map { day ->

        val iso = "${month.key}-${day.toString().padStart(2, '0')}"

        DayInfo(
            isoDate = iso,
            dayOfMonth = day,
            status = dayStatus(
                recordsOfDay = byDate[iso].orEmpty(),
                dayIso = iso,
                todayIso = todayIso
            )
        )
    }
}

/**
 * Ключ группы: шаблон, если он известен (v179+), иначе категория.
 * Строки без шаблона не смешиваются с шаблонными: совпадение категории
 * не доказывает, что это тот же опрос.
 */
private fun cardKey(record: SurveyProgressRecord): String {

    val templateId = record.templateId?.trim().orEmpty()
    if (templateId.isNotEmpty()) return "template:$templateId"

    val category = record.category.trim()
    if (category.isNotEmpty()) return "category:$category"

    return "survey:${record.surveyId}"
}

private fun buildCard(
    key: String,
    group: List<SurveyProgressRecord>
): SurveyStatisticsCard {

    /*
     * Подпись берётся у самого свежего прохождения: название могло
     * появиться позже (старый кэш без title), и карточка не должна
     * оставаться безымянной из-за первой строки.
     */
    val latest = group.maxWith(
        compareBy({ it.dateIso }, { it.startedAt.orEmpty() })
    )

    val title = displayTitle(latest)

    return SurveyStatisticsCard(
        key = key,
        title = title,
        subtitle = displaySubtitle(latest, title),
        completedCount = group.count { it.completed },
        totalCount = group.size,
        answeredTotal = answeredTotal(group),
        questionsTotal = questionsTotal(group),
        lastDateIso = latest.dateIso
    )
}

/** Название опроса, иначе категория, иначе нейтральная подпись. */
private fun displayTitle(record: SurveyProgressRecord): String {

    record.title?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }

    record.category.trim().takeIf { it.isNotEmpty() }?.let { return it }

    return "Опрос"
}

/**
 * Вторая строка карточки: категория (если подпись — название) или тип
 * опроса. Не дублирует заголовок и не выдумывает данные.
 */
private fun displaySubtitle(
    record: SurveyProgressRecord,
    title: String
): String? {

    val hasOwnTitle = record.title?.trim()?.takeIf { it.isNotEmpty() } != null
    val category = record.category.trim()
    val typeLabel = record.typeLabel.trim()

    if (hasOwnTitle && category.isNotEmpty() && category != title) return category

    if (typeLabel.isNotEmpty() && typeLabel != title) return typeLabel

    return null
}

/** Сколько вопросов отвечено во всех прохождениях группы. */
private fun answeredTotal(group: List<SurveyProgressRecord>): Int =
    group.sumOf { record -> record.questionsAnswered.coerceAtLeast(0) }

/** Сколько вопросов было во всех прохождениях группы. */
private fun questionsTotal(group: List<SurveyProgressRecord>): Int =
    group.sumOf { record -> record.questionsTotal.coerceAtLeast(0) }

// ── Календарь месяца ────────────────────────────────────────────────

/**
 * Дни месяца с 1-го числа по сегодня: по всем опросам сразу, без
 * привязки к одной категории.
 */
private fun buildMonthDays(
    records: List<SurveyProgressRecord>,
    month: StatisticsCalendar.MonthRange,
    todayIso: String
): List<DayInfo> {

    val monthPrefix = month.fromIso.substring(0, 8)

    if (todayIso.length != 10 || !todayIso.startsWith(monthPrefix)) return emptyList()

    val lastDay = StatisticsCalendar.dayNumber(todayIso) ?: return emptyList()

    val byDate = records.groupBy { it.dateIso }

    return (1..lastDay).mapNotNull { day ->

        val iso = monthPrefix + day.toString().padStart(2, '0')

        DayInfo(
            isoDate = iso,
            dayOfMonth = day,
            status = dayStatus(
                recordsOfDay = byDate[iso].orEmpty(),
                dayIso = iso,
                todayIso = todayIso
            )
        )
    }
}

/**
 * Состояние дня по сохранённым прохождениям.
 *
 * «Пропущен» — только день, на который прохождение было назначено
 * (строка лежит в кэше) и который уже прошёл. Иначе «нет данных»:
 * пустой день не повод красить календарь красным.
 */
private fun dayStatus(
    recordsOfDay: List<SurveyProgressRecord>,
    dayIso: String,
    todayIso: String
): DayStatus {

    if (recordsOfDay.isEmpty()) return DayStatus.NONE

    if (recordsOfDay.any { it.completed }) return DayStatus.COMPLETED

    if (recordsOfDay.any { it.startedButNotFinished }) return DayStatus.PARTIAL

    return if (dayIso < todayIso) DayStatus.MISSED else DayStatus.NONE
}
