package com.example.healthdiary.core.util

import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Даты опросов.
 *
 * В базе дата хранится в ISO (`yyyy-MM-dd`): только такой формат
 * корректно сортируется строкой. Раньше использовался `dd.MM.yyyy`,
 * и «01.02.2026» вставал раньше «31.01.2026».
 *
 * Для человека дата по-прежнему выводится как `dd.MM.yyyy`.
 * java.time недоступен на API 24, поэтому SimpleDateFormat.
 *
 * Разбор строгий (isLenient = false): иначе SimpleDateFormat
 * молча принимает мусор и «десятое февраля» превращается в
 * случайную дату.
 */
object DateFormats {

    const val ISO_PATTERN = "yyyy-MM-dd"
    const val DISPLAY_PATTERN = "dd.MM.yyyy"
    const val TIME_PATTERN = "HH:mm"

    /** Компактная дата-время для подписей: «25.10, 14:30». */
    const val SHORT_DATE_TIME_PATTERN = "dd.MM, HH:mm"

    /**
     * Момент с миллисекундами и смещением: «2026-10-24T09:00:00.000+03:00».
     * В таком виде `answeredAt` ответа принимает сервер.
     */
    const val INSTANT_PATTERN = "yyyy-MM-dd'T'HH:mm:ss.SSSXXX"

    /** Момент в UTC, как его присылает сервер: `2026-10-24T06:00:00Z`. */
    private const val UTC_MOMENT_PATTERN = "yyyy-MM-dd'T'HH:mm:ss'Z'"

    /** Момент со смещением: `2026-10-24T09:00:00+03:00`. */
    private const val OFFSET_MOMENT_PATTERN = "yyyy-MM-dd'T'HH:mm:ssZ"

    /**
     * Минимальная длина разбираемого момента (`2026-10-24T06:00`).
     * Короче — заведомо не момент, разбор не нужен.
     */
    private const val MIN_MOMENT_LENGTH = 16

    /** Названия месяцев для подписи календаря (январь … декабрь). */
    private val MONTH_NAMES = listOf(
        "Январь", "Февраль", "Март", "Апрель", "Май", "Июнь",
        "Июль", "Август", "Сентябрь", "Октябрь", "Ноябрь", "Декабрь"
    )

    /*
     * SimpleDateFormat создаётся на каждый вызов — заметно дорого,
     * когда даты форматируются в списках карточек. Держим готовые
     * экземпляры в ThreadLocal: SimpleDateFormat не потокобезопасен,
     * а ThreadLocal обходится без блокировок.
     */
    private val isoFormatter = ThreadLocal.withInitial {
        SimpleDateFormat(ISO_PATTERN, Locale.US)
    }

    private val displayFormatter = ThreadLocal.withInitial {
        SimpleDateFormat(DISPLAY_PATTERN, Locale.US)
    }

    private val timeFormatter = ThreadLocal.withInitial {
        SimpleDateFormat(TIME_PATTERN, Locale.US)
    }

    private val shortDateTimeFormatter = ThreadLocal.withInitial {
        SimpleDateFormat(SHORT_DATE_TIME_PATTERN, Locale.US)
    }

    private val strictIso = ThreadLocal.withInitial {
        SimpleDateFormat(ISO_PATTERN, Locale.US).apply { isLenient = false }
    }

    private val strictDisplay = ThreadLocal.withInitial {
        SimpleDateFormat(DISPLAY_PATTERN, Locale.US).apply { isLenient = false }
    }

    private val instantFormatter = ThreadLocal.withInitial {
        SimpleDateFormat(INSTANT_PATTERN, Locale.US)
    }

    /*
     * Разбор момента сервера: два готовых разборщика (UTC и смещение)
     * вместо создания `SimpleDateFormat` на каждый вызов. Строки
     * «последнее прохождение» и «начат в» рисуются в списках карточек,
     * то есть разбор идёт десятки раз за кадр, а `new SimpleDateFormat`
     * с загрузкой данных локали — самая дорогая часть разбора.
     * Шаблон содержит все поля, поэтому состояние между разборами
     * не переносится.
     */
    private val momentUtc = ThreadLocal.withInitial {
        momentFormat(UTC_MOMENT_PATTERN)
    }

    private val momentOffset = ThreadLocal.withInitial {
        momentFormat(OFFSET_MOMENT_PATTERN)
    }

    private fun momentFormat(pattern: String): SimpleDateFormat =
        SimpleDateFormat(pattern, Locale.US).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone("UTC")
        }

    /**
     * `ThreadLocal.get()` возвращает платформенный тип, поэтому без
     * проверки компилятор требует `!!`. Значения создаются в
     * `withInitial` и `null` не бывают — проверка с сообщением
     * заменяет `!!` без потери смысла.
     */
    private fun formatter(local: ThreadLocal<SimpleDateFormat>): SimpleDateFormat =
        requireNotNull(local.get()) { "Формат даты не создан" }

    /*
     * Регулярки нормализации момента — один раз на процесс, а не на
     * каждый разбор: `Regex("…")` компилирует шаблон, а разбор идёт
     * на каждую подпись даты в списках карточек (десятки раз за кадр).
     */
    private val SECONDS_MISSING = Regex("T(\\d{2}:\\d{2})(?=[+Z-]|$)")
    private val FRACTION = Regex("\\.\\d+")
    private val OFFSET_COLON = Regex("([+-]\\d{2}):(\\d{2})$")

    fun isoOf(timestamp: Long): String =
        formatter(isoFormatter).format(Date(timestamp))

    fun todayIso(now: Long = AppClock.now()): String =
        isoOf(now)

    /**
     * Компактные дата и время: «25.10, 14:30».
     *
     * Нужны подписи сохранённого снимка статистики: без даты кэш
     * читался бы как свежие данные.
     */
    fun shortDateTime(timestamp: Long): String =
        formatter(shortDateTimeFormatter).format(Date(timestamp))

    /**
     * Момент с миллисекундами и смещением часового пояса устройства:
     * «2026-10-24T09:00:00.000+03:00».
     *
     * Такой формат ждёт сервер в поле `answeredAt` ответа. Разбор и
     * вывод — в одном месте ([INSTANT_PATTERN]), чтобы клиент и сервер
     * не разошлись в формате.
     */
    fun isoInstant(timestamp: Long): String =
        formatter(instantFormatter).format(Date(timestamp))

    /**
     * Приводит дату к ISO. Понимает и `dd.MM.yyyy`, и уже ISO;
     * на нераспознанной строке возвращает запасную дату
     * (по умолчанию — сегодня).
     */
    fun normalizeToIso(
        value: String,
        fallback: Long = AppClock.now()
    ): String {

        val trimmed = value.trim()

        parseStrict(ISO_PATTERN, trimmed)?.let { return isoOf(it.time) }
        parseStrict(DISPLAY_PATTERN, trimmed)?.let { return isoOf(it.time) }

        return isoOf(fallback)
    }

    fun isoToDisplay(iso: String): String {

        val date = parseStrict(ISO_PATTERN, iso.trim()) ?: return iso

        return formatter(displayFormatter).format(date)
    }

    /**
     * Приводит ISO-8601 момент к виду, который принимает строгий
     * `SimpleDateFormat` с секундами: «2026-10-24T09:00+03:00» →
     * «2026-10-24T09:00:00+03:00».
     *
     * Сервер форматирует момент через `ISO_OFFSET_DATE_TIME`, который
     * опускает секунды и доли, когда они нулевые. Три шага:
     *  1. достраиваем недостающие «:00» секунд (якорь `T`, смотрим
     *     вперёд на `+`, `Z`, `-` или конец строки — иначе шаблон
     *     зацепил бы минуты смещения `+03:00` и испортил их);
     *  2. отрезаем доли секунды (`.123456`) — строгий разбор их
     *     не примет;
     *  3. убираем двоеточие в смещении (`+03:00` → `+0300`) — таков
     *     формат `SimpleDateFormat`, в том числе для отрицательных
     *     смещений (`-03:00` → `-0300`).
     */
    private fun normalizeIsoSeconds(value: String): String =
        value
            .replace(SECONDS_MISSING, "T$1:00")
            .replace(FRACTION, "")
            .replace(OFFSET_COLON, "$1$2")

    /**
     * Время начала прохождения «ЧЧ:ММ» из полного ISO-момента
     * (`2026-10-24T06:00:00Z`). Показывается в часовом поясе устройства:
     * сервер хранит момент, а пациент читает расписание в своём времени.
     * `null` — если строка не разбирается (старый сервер без startedAt
     * или битые данные): тогда карточка показывает только дату.
     */
    fun timeOfIso(iso: String?): String? {

        val parsed = parseIsoMoment(iso) ?: return null

        return formatter(timeFormatter).format(parsed)
    }

    /**
     * Момент из ISO-8601 (`2026-10-25T17:00:00Z`) как «25.10, 20:00»
     * в часовом поясе устройства — компактная подпись последнего
     * прохождения в «Моих опросах».
     *
     * Разбор тот же, что у [timeOfIso]: сервер отдаёт UTC, иногда с
     * долями секунды, а java.time на API 24 недоступен.
     * `null` — строка не разбирается (нет прохождения или старый
     * сервер): карточка тогда не показывает дату вовсе.
     */
    fun dateTimeOfIso(iso: String?): String? {

        val parsed = parseIsoMoment(iso) ?: return null

        return formatter(shortDateTimeFormatter).format(parsed)
    }

    /**
     * Момент из ISO-8601 строки сервера (Unix-время, мс).
     *
     * Нужен истории Советчика: сервер отдаёт `timeCreation`
     * (`2026-11-06T12:00:00.123456+03:00`), а сообщения нужно
     * упорядочить и сравнить с локальными, у которых время — `Long`.
     *
     * Разбор тот же, что у [timeOfIso]: доли секунды и двоеточие
     * в смещении отрезаются, потому что java.time на API 24
     * недоступен, а `SimpleDateFormat` строгий. Если устройство
     * в другой зоне, момент всё равно один и тот же: смещение в
     * строке учитывается, результат не зависит от зоны устройства.
     *
     * @return миллисекунды либо `null`, если строка не разбирается
     *         (сервер старого формата или битые данные)
     */
    fun epochMillisOfIso(iso: String?): Long? =
        parseIsoMoment(iso)?.time

    /**
     * Только дата из ISO-момента (`2026-11-05T17:00:00Z`) — «05.11.2026»
     * в часовом поясе устройства.
     *
     * Нужна подписи «Первое прохождение: …»: пациент помнит день, а не
     * секунды. Разбор тот же, что у [dateTimeOfIso] (UTC, без долей
     * секунды), но результат — без времени. `null` — строка не
     * разбирается (нет прохождения или старый сервер).
     */
    fun dateOfIso(iso: String?): String? {

        val parsed = parseIsoMoment(iso) ?: return null

        return formatter(displayFormatter).format(parsed)
    }

    /**
     * Разбор полного ISO-момента сервера (`2026-10-24T09:00:00+03:00`,
     * `2026-10-24T06:00:00Z`, `2026-11-06T12:00:00.123456+03:00`).
     *
     * Единственное место этого разбора: до него те же пятнадцать строк
     * копировались в [timeOfIso], [dateTimeOfIso], [epochMillisOfIso] и
     * [dateOfIso], и правка в одном из них расходилась с остальными.
     * Здесь же два готовых разборщика из ThreadLocal вместо создания
     * `SimpleDateFormat` на каждый вызов (функции зовутся в списках
     * карточек, то есть десятки раз за кадр).
     *
     * @return момент либо `null`, если строка короче момента или не
     *         разбирается (старый сервер, битые данные)
     */
    private fun parseIsoMoment(iso: String?): Date? {

        val value = iso?.trim().orEmpty()
        if (value.length < MIN_MOMENT_LENGTH) return null

        // Доли секунды (сервер иногда отдаёт микросекунды) отрезаем:
        // строгий разбор иначе не примет строку.
        val normalized = normalizeIsoSeconds(value)

        val format = if (normalized.endsWith("Z")) {
            momentUtc
        } else {
            momentOffset
        }

        return try {
            formatter(format).parse(normalized)
        } catch (_: ParseException) {
            null
        }
    }

    /**
     * Конец указанного дня (23:59:59.999) — крайний срок прохождения
     * опроса этого дня.
     */
    fun endOfDayMillis(iso: String): Long? {

        val date = parseStrict(ISO_PATTERN, iso.trim()) ?: return null

        return Calendar.getInstance().apply {
            time = date
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
    }

    fun isSameOrBefore(valueIso: String, referenceIso: String): Boolean =
        valueIso <= referenceIso

    /**
     * День недели ISO-даты: 0 = понедельник … 6 = воскресенье.
     *
     * Нужен календарю статистики, чтобы поставить пустые клетки перед
     * первым числом месяца. `null` — дата не разбирается (тогда
     * календарь не строится, а не показывает чужую сетку).
     */
    fun weekdayIndex(iso: String): Int? {

        val date = parseStrict(ISO_PATTERN, iso.trim()) ?: return null

        val dayOfWeek = Calendar.getInstance().apply { time = date }
            .get(Calendar.DAY_OF_WEEK)

        /*
         * Calendar: воскресенье = 1 … суббота = 7. Переводим в ISO:
         * понедельник = 0.
         */
        return (dayOfWeek + 5) % 7
    }

    /**
     * Название месяца с годом по ISO-дате: «Октябрь 2026» — подпись
     * календаря статистики.
     *
     * Названия месяцев заданы списком, а не через `SimpleDateFormat
     * "LLLL"`: разметка `L` есть не во всех версиях Android, а её
     * результат зависит от системной локали и CLDR. Интерфейс
     * приложения русскоязычный, поэтому подпись должна быть
     * предсказуемой при любой настройке устройства.
     */
    fun monthTitle(iso: String): String {

        val date = parseStrict(ISO_PATTERN, iso.trim()) ?: return iso

        val calendar = Calendar.getInstance().apply { time = date }

        val month = calendar.get(Calendar.MONTH).coerceIn(MONTH_NAMES.indices)
        val year = calendar.get(Calendar.YEAR)

        return "${MONTH_NAMES[month]} $year"
    }

    /**
     * ISO-дата через [days] дней (отрицательное — назад).
     *
     * Нужна предзагрузке опросов: клиент запрашивает у сервера
     * диапазон `from…to`, а не только сегодня. Считаем через
     * Calendar, потому что java.time недоступен на API 24.
     * На нераспознанной строке возвращает сегодня, сдвинутое на
     * тот же срок, — запрос не должен падать из-за битой даты.
     */
    fun plusDaysIso(
        iso: String,
        days: Int,
        fallback: Long = AppClock.now()
    ): String {

        val date = parseStrict(ISO_PATTERN, iso.trim()) ?: Date(fallback)

        val shifted = Calendar.getInstance().apply {
            time = date
            add(Calendar.DAY_OF_MONTH, days)
        }

        return isoOf(shifted.timeInMillis)
    }

    private fun parseStrict(pattern: String, value: String): Date? {

        if (value.length != pattern.length) return null

        val parser = when (pattern) {
            ISO_PATTERN -> formatter(strictIso)
            DISPLAY_PATTERN -> formatter(strictDisplay)
            else -> SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
        }

        return try {
            parser.parse(value)
        } catch (_: ParseException) {
            null
        }
    }
}
