package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.remote.dto.StatisticsHistoryItemDto
import java.util.Locale

/**
 * Одно завершённое прохождение в истории статистики.
 *
 * История — отдельный от сводки срез: сводка говорит «сколько и как
 * часто», история — «что именно я проходил и когда». Основная
 * статистика после серверной правки считается только по опросам,
 * которые лежат в «Моих опросах», а здесь остаются прохождения опросов,
 * которые больше не актуальны: удалённых пациентом ([removed]) и с
 * истёкшим сроком назначения ([expired]). Ответы и результаты никуда
 * не делись — пропал только сам опрос из активного списка.
 *
 * Модель без Android и без DTO: подписи и порядок проверяются
 * юнит-тестами (`StatisticsHistoryTest`), экран их только рисует.
 *
 * @param templateId     шаблон опроса (null — у старого сервера)
 * @param title          подпись карточки: название опроса либо категория
 * @param category       категория, если она не совпадает с подписью
 * @param completedAtIso момент завершения в ISO-8601 как пришёл с сервера
 * @param answers        сколько вопросов отвечено
 * @param total          сколько вопросов в опросе
 * @param removed        опрос удалён пациентом из «Моих опросов»
 * @param expired        у назначения прошла дата окончания: прохождение
 *        больше не актуально (поле может не прийти — тогда `false`)
 */
data class StatisticsHistoryEntry(
    val templateId: String?,
    val title: String,
    val category: String?,
    val completedAtIso: String?,
    val answers: Int,
    val total: Int,
    val removed: Boolean,
    val expired: Boolean = false
) {

    /** «4 из 10 ответов» — строка карточки. */
    val answersLabel: String
        get() = historyAnswersLabel(answers, total)

    /** Дата прохождения «05.11.2026»; пустая строка — даты нет. */
    val dateLabel: String
        get() = historyDateLabel(completedAtIso)

    /**
     * Вторая строка карточки — категория. `null`, если сервер её не
     * прислал или она уже стоит заголовком: дублировать подпись
     * дважды незачем.
     */
    val categoryLabel: String?
        get() = category?.takeIf { it.isNotEmpty() && it != title }
}

/**
 * Строка сервера → запись истории.
 *
 * Пустые поля не отбрасывают прохождение: пациент прошёл опрос, и
 * карточка с датой и числом ответов полезнее, чем ничего. Единственная
 * подстановка — заголовок: название, иначе категория, иначе «Опрос».
 * Так же поступает офлайн-статистика при сборке карточек опросов.
 */
fun StatisticsHistoryItemDto.toHistoryEntry(): StatisticsHistoryEntry {

    val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
    val cleanCategory = category?.trim()?.takeIf { it.isNotEmpty() }

    return StatisticsHistoryEntry(
        templateId = templateId?.trim()?.takeIf { it.isNotEmpty() },
        title = cleanTitle ?: cleanCategory ?: "Опрос",
        category = cleanCategory,
        completedAtIso = completedAt?.trim()?.takeIf { it.isNotEmpty() },
        answers = (answers ?: 0).coerceAtLeast(0),
        total = (total ?: 0).coerceAtLeast(0),
        removed = removed == true,
        expired = expired == true
    )
}

/**
 * Порядок истории: новые сверху.
 *
 * Сервер уже отдаёт историю в этом порядке, но клиент сортирует сам:
 * порядок карточек не должен зависеть от версии сервера — то же
 * правило, что у «Моих опросов» ([com.example.healthdiary.feature.surveys.domain.SurveyFormatting.sortMySurveys]).
 * Сравнивается момент, а не строка ISO: у сервера смещение может быть
 * разным (`+03:00` и `+04:00` на стыке перевода часов), и строковый
 * порядок поставил бы соседние записи на час не туда. Записи без даты
 * уходят вниз, а не разрывают список.
 */
fun sortHistory(
    entries: List<StatisticsHistoryEntry>
): List<StatisticsHistoryEntry> =
    entries.sortedWith(
        compareByDescending<StatisticsHistoryEntry> {
            historyEpochMillis(it.completedAtIso)
        }
            .thenBy { it.title.lowercase(Locale.ROOT) }
            .thenBy { it.templateId.orEmpty() }
    )

/**
 * Момент прохождения в миллисекундах.
 *
 * Нужен порядку карточек. Понимает обе формы от сервера: дату без
 * времени (`YYYY-MM-DD`, конец дня) и момент с секундами или без них.
 * `null` — дата не пришла или не разобралась: такие записи в списке
 * стоят последними.
 */
fun historyEpochMillis(iso: String?): Long? {

    val value = iso?.trim().orEmpty()
    if (value.isEmpty()) return null

    if (value.length == DateFormats.ISO_PATTERN.length) {
        return DateFormats.endOfDayMillis(value)
    }

    return DateFormats.epochMillisOfIso(withSeconds(value))
}

/**
 * Подпись «N из M ответов».
 *
 * Слово согласуется с общим числом вопросов: «1 из 1 ответа»,
 * «4 из 10 ответов», «3 из 21 ответа». Форма «ответов» устраивает
 * и ноль, и любое число, оканчивающееся на 5–9.
 */
fun historyAnswersLabel(answers: Int, total: Int): String {

    val answered = answers.coerceAtLeast(0)
    val questions = total.coerceAtLeast(0)

    return "$answered из $questions ${historyAnswersWord(questions)}"
}

/** «ответ», «ответа», «ответов» — форма слова для числа вопросов. */
fun historyAnswersWord(count: Int): String {

    val mod100 = count % 100
    val mod10 = count % 10

    return when {
        mod100 in 11..14 -> "ответов"
        mod10 == 1 -> "ответа"
        else -> "ответов"
    }
}

/**
 * Дата прохождения «05.11.2026».
 *
 * Сервер форматирует момент через `ISO_OFFSET_DATE_TIME`: секунды и
 * доли опускаются, если они нулевые (`2026-10-24T09:00+03:00`).
 * `DateFormats` разбирает момент строго и с секундами, поэтому
 * недостающее достраивается здесь; старый ответ мог быть просто датой
 * (`YYYY-MM-DD`) — обе формы разбираются. Пустая строка — дата не
 * пришла или не разобралась: строку в карточке тогда не рисуем, а не
 * печатаем мусор.
 */
fun historyDateLabel(iso: String?): String {

    val value = iso?.trim().orEmpty()
    if (value.isEmpty()) return ""

    if (value.length == DateFormats.ISO_PATTERN.length) {
        return DateFormats.isoToDisplay(value)
    }

    return DateFormats.dateOfIso(withSeconds(value)).orEmpty()
}

/**
 * Подпись периода прохождения: «Период: 01.10.2026 — 05.11.2026».
 *
 * Период — от самой ранней до самой поздней даты завершения среди
 * прохождений опроса. Сравнивается момент, а печатается дата в поясе
 * устройства: два прохождения в один день (разные часы) дают одну
 * подпись, а не «05.11.2026 — 05.11.2026».
 *
 * Пустая строка — ни одна дата не пришла или не разобралась: тогда
 * строку в карточке не рисуем. Неразобранные значения просто
 * пропускаются, остальные даты периода сохраняются, поэтому битая
 * дата в ответе не отнимает период у всей карточки.
 */
fun historyPeriodLabel(isoValues: List<String?>): String {

    val dated = isoValues.mapNotNull { iso ->
        val millis = historyEpochMillis(iso) ?: return@mapNotNull null

        val label = historyDateLabel(iso)

        if (label.isEmpty()) null else millis to label
    }

    if (dated.isEmpty()) return ""

    val earliest = dated.minByOrNull { it.first }?.second ?: return ""
    val latest = dated.maxByOrNull { it.first }?.second ?: return ""

    return if (earliest == latest) {
        "Период: $earliest"
    } else {
        "Период: $earliest — $latest"
    }
}

/**
 * Дополняет момент до секунд: «…T09:00+03:00» → «…T09:00:00+03:00».
 *
 * Доли секунды и двоеточие в смещении `DateFormats` отрезает сам,
 * поэтому здесь трогается только пропущенная часть «ss».
 *
 * Якорь `T` обязателен: без него шаблон «поймал» бы и минуты смещения
 * (`+03:00`) и испортил бы его. Дефис в классе символов стоит в конце
 * (`[+Z-]`) — иначе `[+-Z]` стал бы диапазоном `+`…`Z`, куда входят
 * цифры и двоеточие, и «09:00:00» превратилось бы в «09:00:00:00».
 */
private fun withSeconds(value: String): String {

    if (value.length < MIN_MOMENT_LENGTH) return value

    return Regex("T(\\d{2}:\\d{2})(?=[+Z-]|$)")
        .replace(value, "T$1:00")
}

/** «2026-10-24T09:00Z» — самый короткий момент со временем. */
private const val MIN_MOMENT_LENGTH = 16

