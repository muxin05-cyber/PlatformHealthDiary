package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;

import java.util.Locale;

/**
 * Настройки режима повторных прохождений опроса
 * ({@code surveys.survey_templates.repeat_mode / repeat_cycle_days /
 * repeat_low_score_percent / repeat_low_score_absolute}, миграции 35 и 38).
 *
 * <p>Режим — свойство шаблона, а не версии: после публикации новой редакции
 * расписание пациента обязано продолжить работать по тем же правилам.
 *
 * <p>{@link #MODE_STANDARD} — поведение до миграции: каждое прохождение
 * полное. {@link #MODE_ADAPTIVE} — после полного прохождения следующие
 * короткие (только вопросы, прошедшие порог повтора), а раз в
 * {@code repeatCycleDays} дней снова полное. По умолчанию режим выключен:
 * и в БД, и здесь.
 *
 * <p>Цикл в днях — не единственный период полного прохождения: с v253
 * конструктор умеет «раз в неделю» и «раз в месяц», и эти ключи живут в
 * определении версии ({@code definition.meta}), а не в колонках шаблона.
 * Разбор периода и момент следующего полного — {@link RepeatPeriod} и
 * {@link SurveyRepeatSelector#nextFullAt}; здесь остаются только режим,
 * цикл в днях и пороги для старых определений.
 *
 * <h2>Порог: у вопроса, а шаблонный — только для старых определений (v250)</h2>
 *
 * <p>С конструктора v249 порог задаётся <b>у каждого вопроса</b>
 * ({@code question.repeatThreshold}, целое 0…100 %; правило и оба режима —
 * в {@link SurveyRepeatSelector}): вопрос повторяется, если его балл
 * <b>не ниже</b> своего порога.
 *
 * <p>{@code repeat_low_score_percent} шаблона ({@link #lowScorePercent})
 * остаётся ради опросов, опубликованных <b>до v249</b>: у их вопросов поля
 * нет, и отбор повторяет прежнее правило v246 — «вопрос <b>слабее</b> порога
 * шаблона». Переворачивать это правило молча нельзя: у уже опубликованного
 * опроса поменялся бы состав каждого повторного прохождения. Конструктор
 * v249 шаблонный порог больше не присылает, поэтому у новых опросов здесь
 * остаётся значение по умолчанию (50 %) — на новые опросы оно не влияет.
 *
 * <h2>Абсолютный порог (миграция 38)</h2>
 *
 * <p>{@code repeat_low_score_absolute} ({@link #lowScoreAbsolute}) — порог
 * «низкого» балла в <b>абсолютных</b> единицах шкалы вопроса («меньше 3»), а
 * не в процентах от максимума. {@code null} (значение по умолчанию и у всех
 * шаблонов, созданных до миграции 38) — режим процентов: работает прежняя
 * логика, поведение опубликованных опросов не меняется. Число 0…1000 —
 * вопрос считается слабым, когда его абсолютный балл (значение/сумма по
 * {@link SurveyQuestionScore} <b>без</b> деления на максимум) <b>строго
 * меньше</b> порога; процент при этом игнорируется (приоритет абсолютного).
 *
 * <p>Разбор payload конструктора ({@link #fromMeta}) переносит правила
 * проверки в одно место: неизвестный режим, нечисловой цикл или порог вне
 * диапазона — {@code 400} с понятным текстом, а не молчаливая подстановка.
 * Поля читаются из объекта {@code meta.repeat} и из плоских ключей
 * {@code meta.repeatMode / repeatCycleDays / repeatLowScorePercent /
 * repeatLowScoreAbsolute}; плоские главнее (их проще прислать совместимому
 * клиенту). Отсутствующее поле берётся из {@code fallback}: при создании
 * опроса — значения по умолчанию, при сохранении — текущие значения шаблона,
 * чтобы клиент, ещё не знающий о настройке, не сбрасывал её на каждом
 * сохранении.
 *
 * <p>У абсолютного порога, в отличие от процента, есть третье состояние —
 * «очистить»: явный {@code null} в payload возвращает опрос в режим
 * процентов (процент при этом не трогается). Пустая строка, отрицательное
 * число, дробь, нечисловой текст и значение больше 1000 — {@code 400}:
 * молча превращать опечатку в «порог выключен» значило бы менять состав
 * повторных прохождений без ведома врача.
 */
public record SurveyRepeatSettings(
        String mode,
        int cycleDays,
        int lowScorePercent,
        Integer lowScoreAbsolute
) {

    /** Режим «как раньше»: каждое прохождение — полный набор вопросов. */
    public static final String MODE_STANDARD = "standard";

    /** Адаптивный режим: полное → короткие по слабым вопросам → снова полное. */
    public static final String MODE_ADAPTIVE = "adaptive";

    public static final int DEFAULT_CYCLE_DAYS = 7;
    public static final int DEFAULT_LOW_SCORE_PERCENT = 50;

    public static final int MIN_CYCLE_DAYS = 1;
    public static final int MAX_CYCLE_DAYS = 365;
    public static final int MIN_LOW_SCORE_PERCENT = 1;
    public static final int MAX_LOW_SCORE_PERCENT = 100;

    /**
     * Границы абсолютного порога: 0 — «слабым считается любой балл строго ниже
     * нуля», то есть ужесточение до предела (обычно не нужно, но не ошибка);
     * 1000 — не методическая граница, а защита от опечатки в единицах шкалы.
     */
    public static final int MIN_LOW_SCORE_ABSOLUTE = 0;
    public static final int MAX_LOW_SCORE_ABSOLUTE = 1000;

    /**
     * Тип порога у вопроса (v255, {@code question.repeatThresholdMode}):
     * {@code "percent"} — доля максимума, {@code "absolute"} — балл в единицах
     * шкалы. Оба поля необязательны: без {@code repeatThreshold} вопрос
     * судится общим порогом шаблона.
     */
    public static final String QUESTION_THRESHOLD_MODE_PERCENT = "percent";
    public static final String QUESTION_THRESHOLD_MODE_ABSOLUTE = "absolute";

    /**
     * Границы порога у вопроса. Процент — 1..100: 0 % (значение v249
     * «повторять всегда») остаётся допустимым только для определений без
     * {@code repeatThresholdMode}, чтобы сохранение опросов, опубликованных
     * конструктором v249–v254, не падало на старых данных. Абсолютный балл —
     * 0..1000, как у колонки шаблона.
     */
    public static final int MIN_QUESTION_THRESHOLD_PERCENT = 1;
    public static final int MAX_QUESTION_THRESHOLD_PERCENT = 100;
    public static final int MIN_QUESTION_THRESHOLD_ABSOLUTE = 0;
    public static final int MAX_QUESTION_THRESHOLD_ABSOLUTE = 1000;

    /** Верхняя граница процента для legacy-определений без режима (v249). */
    public static final int MIN_LEGACY_QUESTION_THRESHOLD_PERCENT = 0;

    /** Значения по умолчанию: режим выключен, порог — в процентах (50 %). */
    public static final SurveyRepeatSettings DEFAULT =
            new SurveyRepeatSettings(
                    MODE_STANDARD, DEFAULT_CYCLE_DAYS, DEFAULT_LOW_SCORE_PERCENT, null);

    /**
     * Настройки без абсолютного порога (режим процентов). Короткая форма для
     * кода и тестов, которые о миграции 38 не знают: {@code null} в
     * {@link #lowScoreAbsolute} — ровно «проценты».
     */
    public SurveyRepeatSettings(String mode, int cycleDays, int lowScorePercent) {
        this(mode, cycleDays, lowScorePercent, null);
    }

    /**
     * Режим адаптивный. Регистр и пробелы не значимы (в БД CHECK пропускает
     * только нижний регистр, но чтение не должно зависеть от этого).
     */
    public boolean adaptive() {
        return MODE_ADAPTIVE.equalsIgnoreCase(mode == null ? "" : mode.trim());
    }

    /** Задан абсолютный порог: процент от максимума при отборе игнорируется. */
    public boolean absoluteThreshold() {
        return lowScoreAbsolute != null;
    }

    /**
     * Значения из БД. Пустые/битые значения (ручная правка в обход CHECK,
     * старые строки) заменяются значениями по умолчанию: создание
     * прохождения не должно падать из-за настройки.
     */
    public static SurveyRepeatSettings of(String mode, Integer cycleDays, Integer lowScorePercent) {
        return of(mode, cycleDays, lowScorePercent, null);
    }

    /**
     * Значения из БД вместе с абсолютным порогом (миграция 38).
     *
     * <p>{@code null} в {@code lowScoreAbsolute} — режим процентов. Значение
     * вне 0..1000 читается как {@code null}: это ручная правка в обход CHECK
     * или дрейф данных, и создание прохождения из-за неё падать не должно.
     */
    public static SurveyRepeatSettings of(
            String mode,
            Integer cycleDays,
            Integer lowScorePercent,
            Integer lowScoreAbsolute
    ) {

        String normalizedMode = normalizeMode(mode);

        int cycle = cycleDays == null ? DEFAULT_CYCLE_DAYS : cycleDays;
        int percent = lowScorePercent == null ? DEFAULT_LOW_SCORE_PERCENT : lowScorePercent;
        Integer absolute = lowScoreAbsolute;

        if (cycle < MIN_CYCLE_DAYS || cycle > MAX_CYCLE_DAYS) {
            cycle = DEFAULT_CYCLE_DAYS;
        }

        if (percent < MIN_LOW_SCORE_PERCENT || percent > MAX_LOW_SCORE_PERCENT) {
            percent = DEFAULT_LOW_SCORE_PERCENT;
        }

        if (absolute != null
                && (absolute < MIN_LOW_SCORE_ABSOLUTE || absolute > MAX_LOW_SCORE_ABSOLUTE)) {
            absolute = null;
        }

        return new SurveyRepeatSettings(normalizedMode, cycle, percent, absolute);
    }

    /**
     * Есть ли в определении хоть одно поле режима. Нужно сохранению
     * черновика: клиент, ещё не знающий о режиме, не присылает ни одного
     * ключа — тогда настройку шаблона (её мог задать врач) не трогаем.
     */
    public static boolean present(JsonNode meta) {

        if (meta == null || !meta.isObject()) {
            return false;
        }

        if (meta.path("repeat").isObject()) {
            return true;
        }

        return !meta.path("repeatMode").isMissingNode()
                || !meta.path("repeatCycleDays").isMissingNode()
                || !meta.path("repeatLowScorePercent").isMissingNode()
                || !meta.path("repeatLowScoreAbsolute").isMissingNode();
    }

    /**
     * Прислан ли абсолютный порог <b>явно</b> (миграция 38), включая явный
     * {@code null} — команду «вернуться к процентам».
     *
     * <p>Нужно сохранению черновика: {@code COALESCE} не различает
     * «ключа не было» (оставить как есть) и «ключ есть, значение null»
     * (очистить). У процента такого состояния нет — он {@code NOT NULL};
     * поэтому там хватает {@code COALESCE}.
     */
    public static boolean absoluteSpecified(JsonNode meta) {

        if (meta == null || !meta.isObject()) {
            return false;
        }

        if (!meta.path("repeatLowScoreAbsolute").isMissingNode()) {
            return true;
        }

        return meta.path("repeat").isObject()
                && !meta.path("repeat").path("lowScoreAbsolute").isMissingNode();
    }

    /**
     * Настройки из определения конструктора.
     *
     * <p>Читаются оба места: {@code meta.repeat} (объект) и плоские ключи
     * {@code meta.repeatMode / repeatCycleDays / repeatLowScorePercent /
     * repeatLowScoreAbsolute}; плоский ключ главнее. Поле, которого нет ни
     * там, ни там, берётся из {@code fallback}. Значения проверяются: режим —
     * только {@code standard|adaptive}, цикл — 1..365, процент — 1..100,
     * абсолютный порог — 0..1000 или {@code null}.
     *
     * @param meta     блок {@code meta} определения; {@code null} — нет данных
     * @param fallback значения для отсутствующих полей; {@code null} —
     *                 {@link #DEFAULT}
     * @throws org.backend.exception.ApiException {@code 400} на некорректном значении:
     *                                            это данные запроса конструктора
     */
    public static SurveyRepeatSettings fromMeta(JsonNode meta, SurveyRepeatSettings fallback) {

        SurveyRepeatSettings base = fallback == null ? DEFAULT : fallback;

        if (meta == null || !meta.isObject()) {
            return base;
        }

        JsonNode repeat = meta.path("repeat");
        boolean hasRepeatObject = repeat.isObject();

        String mode = firstText(
                meta.path("repeatMode"),
                hasRepeatObject ? repeat.path("mode") : null
        );
        Integer cycleDays = firstInt(
                meta.path("repeatCycleDays"),
                hasRepeatObject ? repeat.path("cycleDays") : null,
                "repeat_cycle_days"
        );
        Integer lowScorePercent = firstInt(
                meta.path("repeatLowScorePercent"),
                hasRepeatObject ? repeat.path("lowScorePercent") : null,
                "repeat_low_score_percent"
        );
        AbsoluteThreshold absolute = firstAbsolute(
                meta.path("repeatLowScoreAbsolute"),
                hasRepeatObject ? repeat.path("lowScoreAbsolute") : null
        );

        String resolvedMode = mode == null ? base.mode() : requireMode(mode);
        int resolvedCycle = cycleDays == null ? base.cycleDays() : requireCycleDays(cycleDays);
        int resolvedPercent = lowScorePercent == null
                ? base.lowScorePercent()
                : requireLowScorePercent(lowScorePercent);

        /*
         * Три состояния: ключа нет — остаётся значение шаблона (fallback),
         * явный null — возврат к процентам, число — новый абсолютный порог.
         */
        Integer resolvedAbsolute = absolute.specified()
                ? requireLowScoreAbsolute(absolute.value())
                : base.lowScoreAbsolute();

        return new SurveyRepeatSettings(
                resolvedMode, resolvedCycle, resolvedPercent, resolvedAbsolute);
    }

    /**
     * Проверка порогов повтора <b>у вопросов</b> определения (v255) — до
     * записи в БД, вместе с остальными пределами payload.
     *
     * <p>У вопроса два необязательных поля:
     * {@code repeatThresholdMode} ({@code "percent"} | {@code "absolute"}) и
     * {@code repeatThreshold}. Некорректное значение — {@code 400}:
     * молча превращать опечатку в «порог выключен» значило бы менять состав
     * повторных прохождений без ведома врача, а тихо сохранять неработающую
     * настройку — обманывать его ожидания.
     *
     * <ul>
     *   <li>тип — только {@code percent} / {@code absolute};</li>
     *   <li>порог — целое число (число или строка с числом): в процентах
     *       1..100, в абсолютных единицах 0..1000;</li>
     *   <li>определения <b>без</b> {@code repeatThresholdMode} (конструктор
     *       v249–v254) читаются по правилу обратной совместимости: это
     *       процент, допустимы 0..100 — {@code 0 %} значило «повторять
     *       всегда», и такие опросы должны сохраняться как раньше;</li>
     *   <li>нет поля, оно {@code null} или пустое — «своего порога нет»,
     *       действует общий порог шаблона; режим {@code "absolute"} без числа
     *       — тоже допустимое состояние (отбор не падает, вопрос переходит к
     *       общему правилу).</li>
     * </ul>
     *
     * @param survey нормализованный объект опроса ({@code questions[]})
     * @throws org.backend.exception.ApiException {@code 400} на некорректном
     *                                            значении порога вопроса
     */
    public static void validateQuestionThresholds(JsonNode survey) {

        if (survey == null || !survey.isObject()) {
            return;
        }

        JsonNode questions = survey.path("questions");

        if (!questions.isArray()) {
            return;
        }

        int index = 0;

        for (JsonNode question : questions) {
            index++;

            if (question == null || !question.isObject()) {
                continue;
            }

            String mode = questionThresholdModeOf(question, index);
            JsonNode threshold = question.path("repeatThreshold");

            if (threshold.isMissingNode() || threshold.isNull()) {
                continue;
            }

            String text = threshold.isTextual() ? threshold.asText("").trim() : "";

            if (threshold.isTextual() && text.isEmpty()) {
                continue;
            }

            Integer value = thresholdValueOf(threshold, index);

            if (value == null) {
                throw invalidQuestionThreshold(
                        index,
                        "не целое число",
                        mode
                );
            }

            int min;
            int max;

            if (QUESTION_THRESHOLD_MODE_ABSOLUTE.equals(mode)) {
                min = MIN_QUESTION_THRESHOLD_ABSOLUTE;
                max = MAX_QUESTION_THRESHOLD_ABSOLUTE;
            } else if (QUESTION_THRESHOLD_MODE_PERCENT.equals(mode)) {
                min = MIN_QUESTION_THRESHOLD_PERCENT;
                max = MAX_QUESTION_THRESHOLD_PERCENT;
            } else {
                /* Определение до v255: процент, 0 % — «повторять всегда». */
                min = MIN_LEGACY_QUESTION_THRESHOLD_PERCENT;
                max = MAX_QUESTION_THRESHOLD_PERCENT;
            }

            if (value < min || value > max) {
                throw invalidQuestionThreshold(
                        index,
                        value + " вне диапазона " + min + ".." + max,
                        mode
                );
            }
        }
    }

    /** Тип порога вопроса или {@code null}; всё, кроме двух значений, — 400. */
    private static String questionThresholdModeOf(JsonNode question, int index) {

        JsonNode node = question.path("repeatThresholdMode");

        if (node.isMissingNode() || node.isNull()) {
            return null;
        }

        String text = node.asText("").trim().toLowerCase(Locale.ROOT);

        if (text.isEmpty()) {
            return null;
        }

        if (QUESTION_THRESHOLD_MODE_PERCENT.equals(text)) {
            return QUESTION_THRESHOLD_MODE_PERCENT;
        }

        if (QUESTION_THRESHOLD_MODE_ABSOLUTE.equals(text)) {
            return QUESTION_THRESHOLD_MODE_ABSOLUTE;
        }

        throw ApiErrors.badRequest(
                "Некорректный тип порога повтора у вопроса №" + index
                        + " (repeatThresholdMode): " + text
                        + ". Допустимо: " + QUESTION_THRESHOLD_MODE_PERCENT
                        + ", " + QUESTION_THRESHOLD_MODE_ABSOLUTE
        );
    }

    /**
     * Целое значение {@code repeatThreshold} или {@code null}, если это не
     * целое: число, числовая строка. Дробь, текст, объект, массив и булево —
     * {@code null} (вызывающий превращает это в {@code 400}).
     */
    private static Integer thresholdValueOf(JsonNode node, int index) {

        if (node.isBoolean() || node.isObject() || node.isArray()) {
            return null;
        }

        if (node.isIntegralNumber()) {
            if (!node.canConvertToInt()) {
                throw invalidQuestionThreshold(index, "слишком большое число", null);
            }

            return node.asInt();
        }

        if (node.isNumber()) {
            double value = node.asDouble();

            if (!Double.isFinite(value) || value != Math.rint(value)) {
                return null;
            }

            return thresholdIntOf(value, index);
        }

        String text = node.asText("").trim();
        String normalized = text.replace(',', '.');

        try {
            double parsed = Double.parseDouble(normalized);

            if (!Double.isFinite(parsed) || parsed != Math.rint(parsed)) {
                return null;
            }

            return thresholdIntOf(parsed, index);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Целое из double: выход за границы {@code int} — 400 на этом поле. */
    private static Integer thresholdIntOf(double value, int index) {

        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw invalidQuestionThreshold(index, "слишком большое число", null);
        }

        return (int) value;
    }

    /** 400 «Некорректный порог повтора у вопроса №N». */
    private static ApiException invalidQuestionThreshold(
            int index, String reason, String mode
    ) {

        return ApiErrors.badRequest(
                "Некорректный порог повтора у вопроса №" + index
                        + " (repeatThreshold): " + reason
                        + ". Ожидалось целое число: в процентах "
                        + MIN_QUESTION_THRESHOLD_PERCENT + ".."
                        + MAX_QUESTION_THRESHOLD_PERCENT
                        + ", в абсолютных единицах "
                        + MIN_QUESTION_THRESHOLD_ABSOLUTE + ".."
                        + MAX_QUESTION_THRESHOLD_ABSOLUTE
                        + (mode == null
                        ? " (без repeatThresholdMode допустимы 0..100 — совместимость с v249)"
                        : "")
        );
    }

    /** Первое непустое текстовое значение из двух узлов; иначе {@code null}. */
    private static String firstText(JsonNode primary, JsonNode secondary) {

        String text = textOf(primary);

        if (text != null) {
            return text;
        }

        return textOf(secondary);
    }

    private static String textOf(JsonNode node) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        String text = node.asText("").trim();
        return text.isEmpty() ? null : text;
    }

    /**
     * Первое заданное целое из двух узлов. Нечисловое значение — {@code 400}
     * (это данные запроса), а не молчаливый пропуск: иначе конструктор
     * сохранил бы настройку, которая никогда не сработает.
     */
    private static Integer firstInt(JsonNode primary, JsonNode secondary, String field) {

        Integer value = intOf(primary, field);

        if (value != null) {
            return value;
        }

        return intOf(secondary, field);
    }

    /**
     * Абсолютный порог из двух узлов: «не прислан», «прислан null» или
     * «прислан числом». Первый заданный узел главнее — как у остальных
     * полей режима.
     */
    private static AbsoluteThreshold firstAbsolute(JsonNode primary, JsonNode secondary) {

        if (primary != null && !primary.isMissingNode()) {
            return new AbsoluteThreshold(true, absoluteValue(primary));
        }

        if (secondary != null && !secondary.isMissingNode()) {
            return new AbsoluteThreshold(true, absoluteValue(secondary));
        }

        return new AbsoluteThreshold(false, null);
    }

    /**
     * Значение абсолютного порога из узла. {@code null} — разрешённое
     * состояние «вернуться к процентам»; всё остальное, кроме целого числа,
     * — {@code 400}.
     */
    private static Integer absoluteValue(JsonNode node) {

        if (node == null || node.isNull()) {
            return null;
        }

        if (node.isBoolean() || node.isObject() || node.isArray()) {
            throw invalidAbsolute(node.asText(""));
        }

        if (node.isNumber()) {
            double value = node.asDouble();

            if (!Double.isFinite(value) || value != Math.rint(value)) {
                throw invalidAbsolute(node.asText(""));
            }

            return intOfDouble(value, node.asText(""));
        }

        String text = node.asText("").trim();

        if (text.isEmpty()) {
            throw ApiErrors.badRequest(
                    "Некорректное значение настройки повторных прохождений "
                            + "repeat_low_score_absolute: пустое значение. "
                            + "Чтобы вернуться к порогу в процентах, пришлите null"
            );
        }

        double parsed;

        try {
            parsed = Double.parseDouble(text.replace(',', '.'));
        } catch (NumberFormatException e) {
            throw invalidAbsolute(text);
        }

        if (!Double.isFinite(parsed) || parsed != Math.rint(parsed)) {
            throw invalidAbsolute(text);
        }

        return intOfDouble(parsed, text);
    }

    /** Целое из double с проверкой диапазона {@code int}: иначе — {@code 400}. */
    private static int intOfDouble(double value, String source) {

        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw invalidAbsolute(source);
        }

        return (int) value;
    }

    private static ApiException invalidAbsolute(String value) {
        return ApiErrors.badRequest(
                "Некорректное значение настройки повторных прохождений "
                        + "repeat_low_score_absolute: " + value
                        + ". Ожидалось целое число от " + MIN_LOW_SCORE_ABSOLUTE
                        + " до " + MAX_LOW_SCORE_ABSOLUTE + " или null (порог в процентах)"
        );
    }

    private static Integer intOf(JsonNode node, String field) {

        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }

        if (node.isIntegralNumber()) {
            return node.asInt();
        }

        if (node.isNumber() && node.asDouble() == Math.rint(node.asDouble())) {
            return (int) node.asDouble();
        }

        String text = node.asText("").trim();

        if (text.isEmpty()) {
            return null;
        }

        try {
            return (int) Double.parseDouble(text.replace(',', '.'));
        } catch (NumberFormatException e) {
            throw ApiErrors.badRequest(
                    "Некорректное значение настройки повторных прохождений "
                            + field + ": ожидалось целое число"
            );
        }
    }

    private static String normalizeMode(String mode) {

        String value = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);

        if (value.isEmpty()) {
            return MODE_STANDARD;
        }

        if (!MODE_STANDARD.equals(value) && !MODE_ADAPTIVE.equals(value)) {
            // Битое значение в БД (в обход CHECK) не ломает создание
            // прохождения: считается, что режим выключен.
            return MODE_STANDARD;
        }

        return value;
    }

    private static String requireMode(String mode) {

        String value = mode.trim().toLowerCase(Locale.ROOT);

        if (!MODE_STANDARD.equals(value) && !MODE_ADAPTIVE.equals(value)) {
            throw ApiErrors.badRequest(
                    "Неизвестный режим повторных прохождений: " + mode
                            + ". Допустимо: " + MODE_STANDARD + ", " + MODE_ADAPTIVE
            );
        }

        return value;
    }

    private static int requireCycleDays(int cycleDays) {

        if (cycleDays < MIN_CYCLE_DAYS || cycleDays > MAX_CYCLE_DAYS) {
            throw ApiErrors.badRequest(
                    "Некорректный период повторного прохождения: " + cycleDays
                            + ". Допустимо от " + MIN_CYCLE_DAYS + " до " + MAX_CYCLE_DAYS + " дней"
            );
        }

        return cycleDays;
    }

    private static int requireLowScorePercent(int percent) {

        if (percent < MIN_LOW_SCORE_PERCENT || percent > MAX_LOW_SCORE_PERCENT) {
            throw ApiErrors.badRequest(
                    "Некорректный порог низкого балла: " + percent
                            + ". Допустимо от " + MIN_LOW_SCORE_PERCENT
                            + " до " + MAX_LOW_SCORE_PERCENT + " процентов"
            );
        }

        return percent;
    }

    /**
     * Абсолютный порог в допустимом диапазоне. {@code null} — допустимое
     * значение (режим процентов), а не ошибка.
     */
    private static Integer requireLowScoreAbsolute(Integer absolute) {

        if (absolute == null) {
            return null;
        }

        if (absolute < MIN_LOW_SCORE_ABSOLUTE || absolute > MAX_LOW_SCORE_ABSOLUTE) {
            throw ApiErrors.badRequest(
                    "Некорректное значение настройки повторных прохождений "
                            + "repeat_low_score_absolute: " + absolute
                            + ". Допустимо от " + MIN_LOW_SCORE_ABSOLUTE
                            + " до " + MAX_LOW_SCORE_ABSOLUTE
                            + " (или null — вернуться к порогу в процентах)"
            );
        }

        return absolute;
    }

    /**
     * Разобранный абсолютный порог: прислан ли ключ и какое значение.
     * {@code value == null} при {@code specified == true} — «вернуться к
     * процентам».
     */
    private record AbsoluteThreshold(boolean specified, Integer value) {
    }
}
