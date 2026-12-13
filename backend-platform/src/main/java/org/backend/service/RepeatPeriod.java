package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Locale;

/**
 * Период, через который адаптивный опрос снова проходится целиком (v253).
 *
 * <h2>Где живёт</h2>
 *
 * <p>Режим ({@code meta.repeatMode}) и порог повтора — свойства шаблона и
 * вопросов, а период — свойство определения версии: плоские ключи {@code meta}
 * {@code repeatPeriod} ({@code days | weekly | monthly}, отсутствие ключа —
 * {@code days}), {@code repeatWeekday} (1…7, ISO: Пн=1 … Вс=7, только для
 * {@code weekly}) и {@code repeatMonthDay} (1…31, только для {@code monthly}).
 * Колонок в БД нет: новых миграций период не требует, старые определения
 * читаются как {@code days}.
 *
 * <p>Конструктор v252 при {@code touched:true} присылает все пять ключей
 * режима сразу, поэтому нерелевантные периоду значения здесь просто не
 * используются: в {@code days} — weekday и monthDay, в {@code weekly} —
 * cycleDays и monthDay, в {@code monthly} — cycleDays и weekday.
 *
 * <h2>Нормализация — молчаливая, как в конструкторе</h2>
 *
 * <p>Правила те же, что у {@code hdRepeatNormalizePeriod/Weekday/MonthDay} в
 * веб-сессии: неизвестный или отсутствующий период — {@code days} (прежнее
 * поведение v246/v250), weekday вне 1…7 — 1, monthDay вне 1…31 — 1. Битое
 * значение читается как отсутствие ключа, {@code 400} из-за периода не
 * возвращается: это не данные запроса конструктора, а уже опубликованное
 * определение, и мусор в нём не должен ронять создание прохождения или
 * менять расписание молча. Проверка payload при сохранении черновика —
 * по-прежнему {@link SurveyRepeatSettings#fromMeta}.
 *
 * <p>{@code cycleDays} — только для {@code days} и берётся из
 * {@link SurveyRepeatSettings#cycleDays()} (колонка {@code repeat_cycle_days},
 * она уже провалидирована CHECK и {@link SurveyRepeatSettings#of}), а не из
 * {@code meta.repeatCycleDays}: у шаблона одно значение, и именно его
 * конструктор показывает врачу.
 *
 * <h2>Как из периода получается дата следующего полного</h2>
 *
 * <p>См. {@link SurveyRepeatSelector#nextFullAt}: для {@code days} —
 * {@code lastFullAt.plusDays(cycleDays)} (без изменений с v246), для
 * {@code weekly} — ближайшая дата с нужным днём недели <b>строго после</b>
 * последнего полного, для {@code monthly} — ближайшее нужное число
 * <b>строго после</b> него; числа, которого в месяце нет (31 в феврале),
 * заменяются последним днём месяца.
 */
public record RepeatPeriod(String mode, int cycleDays, int weekday, int monthDay) {

    /** Период «каждые N дней»: значение по умолчанию и поведение до v253. */
    public static final String DAYS = "days";

    /** Период «раз в неделю, в выбранный день»: {@link #weekday}. */
    public static final String WEEKLY = "weekly";

    /** Период «раз в месяц, в выбранное число»: {@link #monthDay}. */
    public static final String MONTHLY = "monthly";

    public static final int MIN_WEEKDAY = 1;
    public static final int MAX_WEEKDAY = 7;
    public static final int MIN_MONTH_DAY = 1;
    public static final int MAX_MONTH_DAY = 31;

    /** Значения по умолчанию для отсутствующих ключей (совпадают с клиентом). */
    public static final int DEFAULT_WEEKDAY = MIN_WEEKDAY;
    public static final int DEFAULT_MONTH_DAY = MIN_MONTH_DAY;

    /** Период по умолчанию: каждые {@link SurveyRepeatSettings#DEFAULT_CYCLE_DAYS} дней. */
    public static final RepeatPeriod DEFAULT = new RepeatPeriod(
            DAYS,
            SurveyRepeatSettings.DEFAULT_CYCLE_DAYS,
            DEFAULT_WEEKDAY,
            DEFAULT_MONTH_DAY
    );

    /** Период «каждые {@code cycleDays} дней»: прежнее поведение, только с нужным циклом. */
    public static RepeatPeriod days(int cycleDays) {
        return new RepeatPeriod(DAYS, cycleDays, DEFAULT_WEEKDAY, DEFAULT_MONTH_DAY);
    }

    /** Период из настроек шаблона без определения: только дни (старое поведение). */
    public static RepeatPeriod of(SurveyRepeatSettings settings) {
        return of(null, settings);
    }

    /**
     * Период из блока {@code meta} определения версии.
     *
     * <p>Читаются оба места, как и в {@link SurveyRepeatSettings#fromMeta}:
     * плоские ключи {@code meta.repeatPeriod / repeatWeekday / repeatMonthDay}
     * и объект {@code meta.repeat} (ключи {@code period / weekday / monthDay});
     * плоский ключ главнее. {@code cycleDays} берётся из настроек шаблона.
     *
     * @param meta     блок {@code meta} определения; {@code null} — нет данных
     * @param settings настройки шаблона или {@code null} — тогда цикл по
     *                 умолчанию
     */
    public static RepeatPeriod of(JsonNode meta, SurveyRepeatSettings settings) {

        int cycleDays = settings == null
                ? SurveyRepeatSettings.DEFAULT_CYCLE_DAYS
                : settings.cycleDays();

        JsonNode repeat = meta == null ? null : meta.path("repeat");
        boolean hasRepeatObject = repeat != null && repeat.isObject();

        String period = normalizePeriod(text(
                meta == null ? null : meta.path("repeatPeriod"),
                hasRepeatObject ? repeat.path("period") : null
        ));

        int weekday = normalizeWeekday(intOrNull(
                meta == null ? null : meta.path("repeatWeekday"),
                hasRepeatObject ? repeat.path("weekday") : null
        ));

        int monthDay = normalizeMonthDay(intOrNull(
                meta == null ? null : meta.path("repeatMonthDay"),
                hasRepeatObject ? repeat.path("monthDay") : null
        ));

        return new RepeatPeriod(period, cycleDays, weekday, monthDay);
    }

    /** Период «раз в неделю»: полный опрос по выбранному дню недели. */
    public boolean weekly() {
        return WEEKLY.equals(mode);
    }

    /** Период «раз в месяц»: полный опрос по выбранному числу. */
    public boolean monthly() {
        return MONTHLY.equals(mode);
    }

    /** Период «каждые N дней»: значение по умолчанию, в том числе для старых определений. */
    public boolean daily() {
        return !weekly() && !monthly();
    }

    /** Период в допустимых значениях; всё остальное — {@link #DAYS}. */
    static String normalizePeriod(String value) {

        String text = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);

        if (WEEKLY.equals(text) || MONTHLY.equals(text)) {
            return text;
        }

        return DAYS;
    }

    /** ISO-день недели 1…7; невалидное или отсутствующее значение — 1 (понедельник). */
    static int normalizeWeekday(Integer value) {

        if (value == null || value < MIN_WEEKDAY || value > MAX_WEEKDAY) {
            return DEFAULT_WEEKDAY;
        }

        return value;
    }

    /** Число месяца 1…31; невалидное или отсутствующее значение — 1. */
    static int normalizeMonthDay(Integer value) {

        if (value == null || value < MIN_MONTH_DAY || value > MAX_MONTH_DAY) {
            return DEFAULT_MONTH_DAY;
        }

        return value;
    }

    /** Первое непустое текстовое значение из двух узлов; иначе {@code null}. */
    private static String text(JsonNode primary, JsonNode secondary) {

        String value = textOf(primary);

        return value != null ? value : textOf(secondary);
    }

    private static String textOf(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        String text = node.asText("").trim();
        return text.isEmpty() ? null : text;
    }

    /**
     * Первое заданное целое из двух узлов. Нечисловое, дробное или
     * отсутствующее значение — {@code null}, то есть «ключ не задан»: период
     * не 400-ит, а нормализуется.
     */
    private static Integer intOrNull(JsonNode primary, JsonNode secondary) {

        Integer value = intOf(primary);

        return value != null ? value : intOf(secondary);
    }

    private static Integer intOf(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        if (node.isIntegralNumber()) {
            return node.canConvertToInt() ? node.asInt() : null;
        }

        if (node.isNumber()) {
            double value = node.asDouble();
            return Double.isFinite(value) && value == Math.rint(value)
                    && value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE
                    ? (int) value
                    : null;
        }

        String text = node.asText("").trim();

        if (text.isEmpty()) {
            return null;
        }

        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
