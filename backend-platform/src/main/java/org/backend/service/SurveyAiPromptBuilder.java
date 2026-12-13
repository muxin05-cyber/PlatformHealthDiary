package org.backend.service;

import org.backend.dto.QuestionDynamicsDto;
import org.backend.dto.SurveyUsageAnalyticsDto;
import org.backend.repository.SurveyUsageRepository.SurveyRow;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Промпт для ИИ-разбора опроса ({@code POST /api/analytics/surveys/{id}/ai-analysis}).
 *
 * <h2>Что уходит в LLM</h2>
 *
 * <ol>
 *   <li>название, описание и инструкция опроса;</li>
 *   <li><b>объём данных</b>: период ответов, число ответов, уникальных
 *       респондентов, вопросов с ответами, прохождений всего/завершено;</li>
 *   <li>вопросы последней опубликованной версии с типом и статистикой
 *       ответов (доли по вариантам, средние и медианы для шкал);</li>
 *   <li>динамика за 30 дней: сколько прохождений начато/завершено по дням и
 *       ряд по каждому из выбранных вопросов;</li>
 *   <li><b>сравнение полупериодов</b>: «было → стало», дельта и направление
 *       по каждому вопросу ({@link SurveyFacts});</li>
 *   <li><b>связи</b>: средний числовой ответ по возрастным группам и по
 *       наличию заболевания — уже посчитанные факты;</li>
 *   <li>обезличенные агрегаты о пациентах: возрастные группы, частоты
 *       хронических заболеваний и заполненность профиля (только счётчики).</li>
 * </ol>
 *
 * <h2>Что НЕ уходит (персональные данные)</h2>
 *
 * <ul>
 *   <li>имена, e-mail, телефоны, идентификаторы аккаунтов и пациентов —
 *       промпт строится только из агрегатов;</li>
 *   <li><b>свободные текстовые ответы</b> ({@code lastValues} в аналитике
 *       использования): в них пациент мог написать что угодно, включая имя и
 *       телефон, и никакая эвристика не сделает их безопасными. Для разбора
 *       достаточно количества ответивших;</li>
 *   <li><b>содержимое профиля</b> — место проживания, аллергии и заметки о
 *       здоровье: уходят только счётчики заполненности, по той же причине;</li>
 *   <li>пол: его нет в схеме (см. {@link PatientAggregator}), и промпт прямо
 *       запрещает модели его домысливать.</li>
 * </ul>
 *
 * <p>Дополнительная страховка — {@code PromptRedactor} в сервисе: если в
 * описании опроса кто-то оставил e-mail, телефон или подписанное ФИО, они
 * превращаются в метки ещё до отправки.
 *
 * <h2>Границы входа</h2>
 *
 * Промпт не «раздувается»: не больше {@value #MAX_QUESTIONS} вопросов и
 * {@value #MAX_DYNAMIC_QUESTIONS} рядов динамики, не больше
 * {@value #MAX_LABELS_PER_QUESTION} вариантов и {@value #MAX_DISEASES}
 * заболеваний, блок фактов ограничен {@value SurveyFacts#MAX_FACTS_LENGTH}
 * символами, дни с нулевой активностью в тексте не перечисляются (они и так
 * известны модели из формулировки «дней с ответами N из 30»), а общая длина
 * ограничена {@value #MAX_PROMPT_LENGTH} символами.
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами
 * ({@code SurveyAiAnalysisServiceTest} проверяет готовый промпт через
 * записывающий LLM-стаб).
 */
public final class SurveyAiPromptBuilder {

    /** Сколько вопросов попадает в промпт. */
    public static final int MAX_QUESTIONS = 10;

    /** Для скольких вопросов добавляется ряд динамики. */
    public static final int MAX_DYNAMIC_QUESTIONS = 6;

    /** Сколько вариантов ответа показывать на вопрос. */
    public static final int MAX_LABELS_PER_QUESTION = 8;

    /** Сколько ярлыков заболеваний показывать (столько же в агрегаторе). */
    public static final int MAX_DISEASES = PatientAggregator.MAX_DISEASES;

    /** Предел длины промпта: защита от неограниченного входа в платную модель. */
    public static final int MAX_PROMPT_LENGTH = 12_000;

    /**
     * Бюджет, выше которого промпт сокращается упреждающе.
     *
     * <p>Восемь килобайт — не предел запроса, а запас: длинный вход модель
     * урезает сама (обрывает ответ на середине JSON), и тогда на экране
     * появляется пустой разбор. Поэтому при превышении бюджета данные
     * пересобираются по {@link Limits#COMPACT}: меньше вопросов, короче ряды,
     * целые вместо десятых, короткие описание и инструкция.
     */
    public static final int MAX_PROMPT_BUDGET = 8_000;

    /** Ряд обрезается по длине? Метка в промпте. */
    static final String TRUNCATED_MARK = "\n…(данные усечены)";

    /**
     * Сколько данных печатать: полный набор или сжатый под
     * {@link #MAX_PROMPT_BUDGET}.
     *
     * @param questions          вопросов в блоке «ВОПРОСЫ И ОТВЕТЫ»;
     * @param dynamicQuestions   рядов в блоке «ДИНАМИКА ПО ВОПРОСАМ»;
     * @param labelsPerQuestion  вариантов на вопрос;
     * @param surveyText         символов описания и инструкции опроса;
     * @param roundNumbers       печатать средние целыми (сжатый режим);
     * @param daysPerRow         дней ряда на вопрос в блоке динамики.
     */
    record Limits(
            int questions,
            int dynamicQuestions,
            int labelsPerQuestion,
            int surveyText,
            boolean roundNumbers,
            int daysPerRow
    ) {

        /** Полный набор — прежнее поведение промпта. */
        static final Limits FULL = new Limits(
                MAX_QUESTIONS, MAX_DYNAMIC_QUESTIONS, MAX_LABELS_PER_QUESTION,
                2000, false, Integer.MAX_VALUE);

        /**
         * Сжатый набор для промпта больше {@link #MAX_PROMPT_BUDGET}: пять
         * вопросов, три ряда динамики, четыре варианта, десять дней ряда,
         * короткие тексты и целые числа. Смысл разбора сохраняется — это всё
         * те же факты, но без «хвоста» анкеты.
         */
        static final Limits COMPACT = new Limits(5, 3, 4, 500, true, 10);
    }


    /**
     * Системная инструкция: роль, правила и JSON-контракт ответа.
     *
     * <p>«Не ставь диагнозы» — требование задания; запрет на домысливание пола
     * и персональных данных — следствие того, что вход обезличен.
     *
     * <p><b>Главное правило — числа, а не «нет данных».</b> Раньше инструкция
     * прямо разрешала ответ {@code {"summary":"Недостаточно данных для
     * разбора"}}, и модель пользовалась этим, даже когда в промпте были
     * распределения, средние и связи. Теперь такой ответ <b>запрещён</b>, если
     * в фактах есть хотя бы одно число: нужны 3–5 наблюдений с числами
     * (например, «средняя интенсивность выросла с 4,1 до 5,3») и 1–3
     * закономерности. Сообщение о нехватке данных допустимо только при
     * полностью отсутствующих ответах — а этот случай сервис вообще не
     * отправляет в модель ({@code SurveyAiAnalysisService.NO_ANSWERS_SUMMARY}).
     *
     * <p>Отдельный блок «требования к тексту» остаётся после случая, когда
     * модель вернула не разбор, а его скелет из одних разделителей
     * ({@code ", · : · , · :[ · , · ]"}): такой ответ отсекается и на сервере
     * ({@code SurveyAiAnalysisService.meaningful}), но проще его не допускать.
     */
    public static final String SYSTEM_INSTRUCTION = """
            [СИСТЕМНАЯ ИНСТРУКЦИЯ]
            Ты — врач-аналитик. Тебе дают обезличенные ФАКТЫ медицинского опроса: описание и вопросы,
            распределения ответов, динамику за 30 дней, сравнение первой и второй половины периода,
            уже посчитанные связи с возрастом и хроническими заболеваниями, агрегаты о пациентах.
            Задача — разбор строго по этим числам:
            — 3–5 конкретных наблюдений с числами: что именно показали ответы. Например: «средняя
              интенсивность головной боли выросла с 4,1 до 5,3», «доля ответов «Да» упала с 62% до 41%»,
              «самый частый вариант — «Нет» (73%, 19 из 26 ответов)»;
            — 1–3 закономерности или связи из готовых перекрёстных таблиц: например, «у пациентов 45–54
              средний балл 6,2 против 4,5 в группе до 18»;
            — ограничения: малая выборка, пропущенные поля, отсутствие пола, разная заполненность.
            Правила:
            — не ставь диагнозы, не назначай лечение и обследования, не делай выводов о конкретном человеке;
            — опирайся только на числа из фактов; ничего не выдумывай, не пересчитывай и не округляй произвольно;
            — НЕ ПИШИ «недостаточно данных для разбора», «мало данных для выводов» или похожие фразы,
              если в фактах есть хотя бы одно число: это запрещённый ответ. Работай с тем, что есть,
              а недостаточность выборки отметь в caveats;
            — сообщение о нехватке данных допустимо только в одном случае — если ответов ноль;
            — персональных данных в фактах нет: не придумывай имена, пол, город, точный возраст;
            — если данных мало, скажи об этом в caveats, но наблюдения по числам дай всё равно;
            — не пересказывай весь отчёт, а выделяй главное.
            Верни ТОЛЬКО JSON-объект: без markdown-ограждений (```json и ```), без текста до и после него,
            без вложенных строк-JSON — значения полей это обычный текст, а не JSON-строка внутри строки.
            Поля ровно такие и никакие другие:
            {"summary":"...","dynamics":"...","patterns":["..."],"correlations":["..."],"caveats":["..."],"markdown":"..."}
            summary и dynamics — сплошной текст (переводы строк как \\n внутри JSON, без списков),
            patterns, correlations и caveats — массивы коротких строк, по одному тезису в элементе.
            Требования к тексту: весь текст — по-русски, обычными предложениями со словами.
            Строки и элементы из одних символов-разделителей (·, :, [, ], |, …, —) запрещены:
            каждое поле — связная фраза, а не последовательность знаков.
            Единственный случай, когда разбор невозможен, — в фактах ноль ответов: тогда верни ровно
            {"summary":"Пока нет ответов для анализа"} и больше ничего.
            [КОНЕЦ ИНСТРУКЦИИ]
            """;

    private SurveyAiPromptBuilder() {
    }

    /**
     * Промпт целиком: инструкция первой, данные — после неё.
     *
     * @param survey     шапка опроса из БД (название, описание, инструкция);
     * @param usage      отчёт аналитики использования (сводка, вопросы);
     * @param dynamics   ряды динамики по выбранным вопросам;
     * @param aggregates агрегаты пациентов;
     * @param facts      конкретные факты: объём, полупериоды, связи
     *                   ({@link SurveyFacts}); {@code null} — блоков нет
     */
    public static String build(
            SurveyRow survey,
            SurveyUsageAnalyticsDto usage,
            List<QuestionDynamicsDto> dynamics,
            PatientAggregator.Aggregates aggregates,
            SurveyFacts.Facts facts
    ) {
        return build(survey, usage, dynamics, aggregates, facts, Limits.FULL, MAX_PROMPT_LENGTH);
    }

    /**
     * Тот же разбор, но сжатый: вызывается сервисом, если полный промпт
     * больше {@link #MAX_PROMPT_BUDGET}. Инструкция сохраняется целиком (от
     * неё зависит JSON-контракт ответа), данные урезаются по
     * {@link Limits#COMPACT}, а готовый промпт гарантированно короче бюджета.
     */
    public static String buildCompact(
            SurveyRow survey,
            SurveyUsageAnalyticsDto usage,
            List<QuestionDynamicsDto> dynamics,
            PatientAggregator.Aggregates aggregates,
            SurveyFacts.Facts facts
    ) {
        return build(survey, usage, dynamics, aggregates, facts, Limits.COMPACT, MAX_PROMPT_BUDGET);
    }

    private static String build(
            SurveyRow survey,
            SurveyUsageAnalyticsDto usage,
            List<QuestionDynamicsDto> dynamics,
            PatientAggregator.Aggregates aggregates,
            SurveyFacts.Facts facts,
            Limits limits,
            int maxLength
    ) {

        StringBuilder data = new StringBuilder();

        appendSurvey(data, survey, usage, limits);
        appendVolume(data, usage, facts, limits);
        appendQuestions(data, usage, limits);
        appendTimeline(data, usage);
        appendDynamics(data, dynamics, limits);
        appendFacts(data, facts, limits);
        appendPatients(data, aggregates);

        data.append("\nОтветь ТОЛЬКО JSON-объектом по схеме из инструкции: без markdown-ограждений, "
                + "без текста вокруг и без вложенных строк-JSON.");

        return limit(SYSTEM_INSTRUCTION, data.toString(), maxLength);
    }

    // ── Опрос ───────────────────────────────────────────────────────

    private static void appendSurvey(
            StringBuilder out,
            SurveyRow survey,
            SurveyUsageAnalyticsDto usage,
            Limits limits
    ) {

        out.append("ОПРОС\n");

        if (survey != null) {
            out.append("Название: ").append(text(survey.title())).append('\n');
        }

        String description = survey == null ? null : survey.description();

        if (description != null && !description.isBlank()) {
            out.append("Описание: ").append(trim(description, limits.surveyText())).append('\n');
        }

        String instruction = survey == null ? null : survey.instruction();

        if (instruction != null && !instruction.isBlank()) {
            out.append("Инструкция пациенту: ").append(trim(instruction, limits.surveyText())).append('\n');
        }

        if (survey != null && survey.respondent() != null) {
            out.append("Респонденты: ").append(survey.respondent()).append('\n');
        }

        SurveyUsageAnalyticsDto.Totals totals = usage == null ? null : usage.totals();

        if (totals != null) {
            out.append("Назначений активно: ").append(totals.assignments())
                    .append("; пациентов с прохождениями: ").append(totals.patients())
                    .append("; прохождений: ").append(totals.instances())
                    .append("; завершено: ").append(totals.completed())
                    .append("; доля завершения: ").append(percent(totals.completionRate()))
                    .append("; средняя заполненность: ").append(percent(totals.averageFill()))
                    .append('\n');
        }

        out.append('\n');
    }

    // ── Объём данных ────────────────────────────────────────────────

    /**
     * Сколько и за какой период: период ответов, ответы, уникальные
     * респонденты, вопросы с ответами, прохождения.
     *
     * <p>Это первое, что модель должна увидеть после шапки: без «ответов N,
     * респондентов M, период D» она не может оценить, насколько числа весомы,
     * и уходит в «данных мало» даже при полном промпте цифр.
     */
    private static void appendVolume(
            StringBuilder out,
            SurveyUsageAnalyticsDto usage,
            SurveyFacts.Facts facts,
            Limits limits
    ) {

        SurveyFacts.Facts data = facts == null ? SurveyFacts.Facts.empty() : facts;

        out.append("ОБЪЁМ ДАННЫХ\n");

        if (data.periodStart() == null || data.periodEnd() == null) {
            out.append("Период ответов: ответов нет\n\n");
            return;
        }

        long days = ChronoUnit.DAYS.between(data.periodStart(), data.periodEnd()) + 1;

        out.append("Период ответов: ").append(data.periodStart())
                .append(" … ").append(data.periodEnd())
                .append(" (").append(days).append(" дн.)")
                .append("; ответов: ").append(data.answers())
                .append("; уникальных респондентов: ").append(data.respondents())
                .append("; вопросов с ответами: ").append(data.answeredQuestions())
                .append(" из ").append(shownQuestions(usage, limits))
                .append('\n');

        SurveyUsageAnalyticsDto.Totals totals = usage == null ? null : usage.totals();

        if (totals != null) {
            out.append("Прохождений всего: ").append(totals.instances())
                    .append("; завершено: ").append(totals.completed())
                    .append('\n');
        }

        out.append('\n');
    }

    /** Сколько вопросов печатается в блоке «ВОПРОСЫ И ОТВЕТЫ». */
    private static int shownQuestions(SurveyUsageAnalyticsDto usage, Limits limits) {

        if (usage == null || usage.questions() == null) {
            return 0;
        }

        return Math.min(usage.questions().size(), limits.questions());
    }

    // ── Вопросы и ответы ────────────────────────────────────────────

    /**
     * Вопросы с распределениями и числовой статистикой.
     *
     * <p>Свободные текстовые ответы не печатаются (см. javadoc класса):
     * для текстового вопроса сообщается только «ответили N».
     */
    private static void appendQuestions(
            StringBuilder out,
            SurveyUsageAnalyticsDto usage,
            Limits limits
    ) {

        List<SurveyUsageAnalyticsDto.QuestionUsage> questions =
                usage == null || usage.questions() == null ? List.of() : usage.questions();

        out.append("ВОПРОСЫ И ОТВЕТЫ\n");

        if (questions.isEmpty()) {
            out.append("Вопросов нет (опрос ещё не опубликован).\n\n");
            return;
        }

        int limit = Math.min(questions.size(), limits.questions());

        for (int index = 0; index < limit; index++) {

            SurveyUsageAnalyticsDto.QuestionUsage question = questions.get(index);

            out.append(index + 1).append(". [").append(text(question.type())).append("] ")
                    .append(trim(question.text(), 500))
                    .append(" — ответили: ").append(question.answered()).append('\n');

            if (question.distribution() != null && !question.distribution().isEmpty()) {
                appendDistribution(out, question.distribution(), limits);
            }

            if (question.stats() != null) {
                SurveyUsageAnalyticsDto.QuestionStats stats = question.stats();

                out.append("   среднее: ").append(number(stats.average(), limits))
                        .append(", медиана: ").append(number(stats.median(), limits))
                        .append(", мин: ").append(number(stats.min(), limits))
                        .append(", макс: ").append(number(stats.max(), limits))
                        .append(", числовых ответов: ").append(stats.answered())
                        .append('\n');
            }
        }

        if (questions.size() > limit) {
            out.append("(ещё ").append(questions.size() - limit)
                    .append(" вопросов не показаны: ограничение входа)\n");
        }

        out.append('\n');
    }

    private static void appendDistribution(
            StringBuilder out,
            List<SurveyUsageAnalyticsDto.DistributionEntry> distribution,
            Limits limits
    ) {

        out.append("   варианты: ");

        int limit = Math.min(distribution.size(), limits.labelsPerQuestion());

        for (int index = 0; index < limit; index++) {

            SurveyUsageAnalyticsDto.DistributionEntry entry = distribution.get(index);

            if (index > 0) {
                out.append("; ");
            }

            out.append(trim(entry.label(), 120))
                    .append(" — ").append(entry.count())
                    .append(" (").append(number(entry.percent())).append("%)");
        }

        if (distribution.size() > limit) {
            out.append("; ещё ").append(distribution.size() - limit).append(" вариантов");
        }

        out.append('\n');
    }

    // ── Активность по дням ──────────────────────────────────────────

    /**
     * Начатые и завершённые прохождения по дням.
     *
     * Дни без активности не печатаются: в графике они всё равно нули, а в
     * промпте это тридцать строк «0/0».
     */
    private static void appendTimeline(StringBuilder out, SurveyUsageAnalyticsDto usage) {

        List<SurveyUsageAnalyticsDto.TimelinePoint> timeline =
                usage == null || usage.timeline() == null ? List.of() : usage.timeline();

        out.append("АКТИВНОСТЬ ПО ДНЯМ (последние ").append(timeline.size()).append(" дней)\n");

        int printed = 0;
        int zeroDays = 0;

        for (SurveyUsageAnalyticsDto.TimelinePoint point : timeline) {

            if (point.started() == 0 && point.completed() == 0) {
                zeroDays++;
                continue;
            }

            out.append(point.date())
                    .append(": начато ").append(point.started())
                    .append(", завершено ").append(point.completed())
                    .append('\n');

            printed++;
        }

        if (printed == 0) {
            out.append("Активности не было ни в один день.\n");
        } else if (zeroDays > 0) {
            out.append("Дней без активности: ").append(zeroDays).append('\n');
        }

        out.append('\n');
    }

    // ── Динамика по вопросам ────────────────────────────────────────

    /**
     * Ряд по вопросу: для шкал — средние по дням, для вариантов — счётчики по
     * дням, для текста — только итог.
     *
     * Печатаются только дни с ответами: нулевые дни видны по «дней с
     * ответами N из 30».
     */
    private static void appendDynamics(
            StringBuilder out,
            List<QuestionDynamicsDto> dynamics,
            Limits limits
    ) {

        List<QuestionDynamicsDto> rows = dynamics == null ? List.of() : dynamics;

        out.append("ДИНАМИКА ПО ВОПРОСАМ\n");

        if (rows.isEmpty()) {
            out.append("Рядов динамики нет.\n\n");
            return;
        }

        int limit = Math.min(rows.size(), limits.dynamicQuestions());

        for (int index = 0; index < limit; index++) {

            QuestionDynamicsDto row = rows.get(index);

            out.append(row.questionCode()).append(" [").append(row.kind())
                    .append("] за ").append(row.days()).append(" дней\n");

            if (SurveyUsageDynamicsService.KIND_SCALE.equals(row.kind())
                    || SurveyUsageDynamicsService.KIND_NUMBER.equals(row.kind())) {
                appendNumericDynamics(out, row, limits);
            } else if (row.series() != null && !row.series().isEmpty()) {
                appendSeriesDynamics(out, row, limits);
            } else {
                appendTextDynamics(out, row);
            }
        }

        if (rows.size() > limit) {
            out.append("(ещё ").append(rows.size() - limit)
                    .append(" вопросов без динамики: ограничение входа)\n");
        }

        out.append('\n');
    }

    private static void appendNumericDynamics(
            StringBuilder out,
            QuestionDynamicsDto row,
            Limits limits
    ) {

        List<QuestionDynamicsDto.Bucket> buckets = row.buckets() == null ? List.of() : row.buckets();

        List<String> parts = new ArrayList<>();
        int answeredDays = 0;

        for (QuestionDynamicsDto.Bucket bucket : buckets) {

            if (bucket.answers() == 0 || bucket.average() == null) {
                continue;
            }

            answeredDays++;

            // В сжатом режиме печатается не больше limits.daysPerRow() дней:
            // ряд из тридцати дней на каждый вопрос — самая тяжёлая часть
            // промпта.
            if (parts.size() < limits.daysPerRow()) {
                parts.add(bucket.date() + " = " + number(bucket.average(), limits)
                        + " (" + bucket.answers() + ")");
            }
        }

        if (parts.isEmpty()) {
            out.append("   ответов за окно нет\n");
            return;
        }

        out.append("   средние по дням (среднее (ответов)): ")
                .append(String.join(", ", parts))
                .append("; дней с ответами ").append(answeredDays)
                .append(" из ").append(row.days())
                .append(answeredDays > parts.size()
                        ? " (показаны первые " + parts.size() + ")"
                        : "")
                .append('\n');
    }

    /**
     * Ряд по вариантам: по дням печатаются только дни с ответами.
     *
     * <p>Если среди вариантов есть «Да» (вопрос {@code yes_no} или выбор с
     * такой подписью), к дню добавляется <b>доля «Да»</b>: модель хуже считает
     * проценты сама, а требование задания — «число ответов и доля «Да» по
     * дням».
     */
    private static void appendSeriesDynamics(
            StringBuilder out,
            QuestionDynamicsDto row,
            Limits limits
    ) {

        List<String> dates = row.buckets() == null
                ? List.of()
                : row.buckets().stream().map(QuestionDynamicsDto.Bucket::date).toList();

        int limit = Math.min(row.series().size(), limits.labelsPerQuestion());

        int yesIndex = yesSeriesIndex(row.series(), limit);

        // Дни с ответами: их же печатаем (нулевые дни не перечисляем).
        List<String> dayParts = new ArrayList<>();
        int answeredDays = 0;

        for (int dayIndex = 0; dayIndex < dates.size(); dayIndex++) {

            List<String> optionParts = new ArrayList<>();
            int total = 0;
            int yes = 0;

            for (int seriesIndex = 0; seriesIndex < limit; seriesIndex++) {

                QuestionDynamicsDto.Series series = row.series().get(seriesIndex);
                int count = series.points() == null || dayIndex >= series.points().size()
                        ? 0
                        : series.points().get(dayIndex).count();

                total += count;

                if (seriesIndex == yesIndex) {
                    yes = count;
                }

                if (count > 0) {
                    optionParts.add(trim(series.label(), 80) + "=" + count);
                }
            }

            if (optionParts.isEmpty()) {
                continue;
            }

            if (yesIndex >= 0 && total > 0) {
                optionParts.add("доля «Да» " + Math.round(yes * 100d / total) + "%");
            }

            answeredDays++;

            // В сжатом режиме печатается не больше limits.daysPerRow() дней,
            // но число дней с ответами остаётся честным.
            if (dayParts.size() < limits.daysPerRow()) {
                dayParts.add(dates.get(dayIndex) + ": " + String.join(", ", optionParts));
            }
        }

        if (dayParts.isEmpty()) {
            out.append("   ответов за окно нет\n");
            return;
        }

        out.append("   по дням: ").append(String.join("; ", dayParts))
                .append("; дней с ответами ").append(answeredDays)
                .append(" из ").append(row.days())
                .append(answeredDays > dayParts.size() ? " (показаны первые " + dayParts.size() + ")" : "")
                .append('\n');
    }

    /** Индекс серии «Да» среди первых {@code limit} вариантов; -1 — её нет. */
    private static int yesSeriesIndex(List<QuestionDynamicsDto.Series> series, int limit) {

        if (series == null) {
            return -1;
        }

        for (int index = 0; index < limit; index++) {

            String label = series.get(index).label();

            if (label == null) {
                continue;
            }

            String normalized = label.trim().toLowerCase(Locale.ROOT).replace('ё', 'е');

            if ("да".equals(normalized) || "yes".equals(normalized)) {
                return index;
            }
        }

        return -1;
    }

    private static void appendTextDynamics(StringBuilder out, QuestionDynamicsDto row) {

        List<QuestionDynamicsDto.Bucket> buckets = row.buckets() == null ? List.of() : row.buckets();

        int answers = 0;
        int answeredDays = 0;

        for (QuestionDynamicsDto.Bucket bucket : buckets) {
            answers += bucket.answers();

            if (bucket.answers() > 0) {
                answeredDays++;
            }
        }

        out.append("   свободные ответы: всего ").append(answers)
                .append(", дней с ответами ").append(answeredDays)
                .append(" из ").append(row.days())
                .append(" (текст ответов не передаётся)\n");
    }

    // ── Полупериоды и связи ─────────────────────────────────────────

    /**
     * Блок фактов целиком: сравнение полупериодов и связи.
     *
     * <p>Ограничение {@link SurveyFacts#MAX_FACTS_LENGTH} применяется к блоку
     * <b>вместе</b>: два самостоятельных лимита по 8 КБ раздули бы промпт и
     * вытеснили блок пациентов. Факты компактны, а если их больше лимита —
     * хвост (обычно дальние связи) отсекается с меткой «данные усечены».
     */
    private static void appendFacts(StringBuilder out, SurveyFacts.Facts facts, Limits limits) {

        StringBuilder block = new StringBuilder();

        appendHalves(block, facts, limits);
        appendLinks(block, facts, limits);

        out.append(limited(block.toString())).append('\n');
    }

    /**
     * Сравнение первой и второй половины периода: «было → стало», дельта,
     * направление.
     *
     * <p>Модель плохо выводит динамику из тридцати строк по дням, а готовое
     * «среднее 3,2 → 4,1 (+0,9, рост)» — это ровно тот факт, из которого
     * получается наблюдение с числами. Сравнение попадает сюда, только если
     * в каждой половине есть ответы (порог — {@link SurveyFacts#MIN_GROUP_ANSWERS}).
     */
    private static void appendHalves(StringBuilder out, SurveyFacts.Facts facts, Limits limits) {

        List<SurveyFacts.Halves> rows = facts == null ? List.of() : facts.halves();

        out.append("СРАВНЕНИЕ ПЕРВОЙ И ВТОРОЙ ПОЛОВИНЫ ПЕРИОДА (было → стало)\n");

        if (rows.isEmpty()) {
            out.append("Сравнивать нечего: в одной из половин меньше ")
                    .append(SurveyFacts.MIN_GROUP_ANSWERS)
                    .append(" ответов или период занимает один день.\n\n");
            return;
        }

        for (SurveyFacts.Halves row : rows) {

            out.append(row.questionCode()).append(": ");

            if (SurveyFacts.KIND_AVERAGE.equals(row.kind())) {
                out.append("среднее ").append(number(row.firstValue(), limits))
                        .append(" → ").append(number(row.secondValue(), limits));
            } else if (SurveyFacts.KIND_YES_SHARE.equals(row.kind())) {
                out.append("доля «Да» ").append(number(row.firstValue(), limits)).append("%")
                        .append(" → ").append(number(row.secondValue(), limits)).append('%');
            } else {
                out.append("ответов ").append(row.firstAnswers())
                        .append(" → ").append(row.secondAnswers());
            }

            Double delta = row.delta();

            if (delta != null) {
                out.append(", дельта ").append(signed(delta, limits));
            }

            out.append(", направление: ").append(row.direction());

            if (!SurveyFacts.KIND_COUNTS.equals(row.kind())) {
                out.append(", ответов ").append(row.firstAnswers())
                        .append(" → ").append(row.secondAnswers());
            }

            out.append('\n');
        }

        out.append('\n');
    }

    /**
     * Связи «возраст/заболевание → средний ответ».
     *
     * <p>Это уже посчитанные средние: модель их интерпретирует, а не считает
     * сама. Группы с малым числом ответов в факты не попадают
     * ({@link SurveyFacts#MIN_GROUP_ANSWERS}), поэтому модель не делает выводов
     * по одному человеку.
     */
    private static void appendLinks(StringBuilder out, SurveyFacts.Facts facts, Limits limits) {

        out.append("СВЯЗИ (уже посчитанные средние по группам; «без заболевания» — "
                + "заболевание не указано в профиле)\n");

        if (facts == null || !facts.hasLinks()) {
            out.append("Связей не посчитано: нужно не меньше ")
                    .append(SurveyFacts.MIN_GROUP_ANSWERS)
                    .append(" ответов в каждой группе.\n\n");
            return;
        }

        Map<String, List<SurveyFacts.GroupStat>> ageByQuestion = linksByQuestion(facts.ageLinks());
        Map<String, List<SurveyFacts.GroupStat>> diseaseByQuestion = linksByQuestion(facts.diseaseLinks());

        appendLinkLines(out, ageByQuestion, "среднее по возрастным группам", limits);
        appendLinkLines(out, diseaseByQuestion, "среднее при заболевании", limits);

        out.append('\n');
    }

    /** Связи в порядке вопросов: код вопроса → группы. */
    private static Map<String, List<SurveyFacts.GroupStat>> linksByQuestion(
            List<SurveyFacts.GroupStat> links
    ) {

        Map<String, List<SurveyFacts.GroupStat>> result = new LinkedHashMap<>();

        for (SurveyFacts.GroupStat link : links) {
            result.computeIfAbsent(link.questionCode(), ignored -> new ArrayList<>()).add(link);
        }

        return result;
    }

    /** Строки связей одного вида: «Q2 — среднее …: группа — 4.5 (3 отв.); …». */
    private static void appendLinkLines(
            StringBuilder out,
            Map<String, List<SurveyFacts.GroupStat>> byQuestion,
            String title,
            Limits limits
    ) {

        for (Map.Entry<String, List<SurveyFacts.GroupStat>> entry : byQuestion.entrySet()) {

            List<String> values = new ArrayList<>();

            for (SurveyFacts.GroupStat link : entry.getValue()) {
                values.add(link.groupLabel()
                        + " — " + number(link.average(), limits)
                        + " (" + link.answers() + " отв.)");
            }

            out.append(entry.getKey()).append(" — ").append(title).append(": ")
                    .append(String.join("; ", values)).append('\n');
        }
    }

    /** Блок фактов ограничивается по длине: промпт не растёт линейно анкете. */
    private static String limited(String value) {

        if (value.length() <= SurveyFacts.MAX_FACTS_LENGTH) {
            return value;
        }

        return value.substring(0, SurveyFacts.MAX_FACTS_LENGTH - TRUNCATED_MARK.length())
                + TRUNCATED_MARK;
    }

    /** Дельта со знаком «+» у роста: «+0,9» читается моделью однозначно. */
    private static String signed(Double delta, Limits limits) {

        if (delta == null) {
            return "0";
        }

        String value = number(delta, limits);

        return delta > 0 ? "+" + value : value;
    }

    // ── Пациенты ────────────────────────────────────────────────────

    /**
     * Обезличенные агрегаты: сколько опрошено, возрастные группы,
     * заболевания и заполненность профиля.
     *
     * <p>«Опрошено пациентов: N; из них с заполненным профилем: M» — прямая
     * подсказка модели, насколько достоверны связи с возрастом: связи по 3
     * пациентам из 40 — это ограничение, и оно видно из чисел, а не из
     * догадки.
     *
     * <p>Содержимое свободных полей профиля (место проживания, аллергии,
     * заметки) в промпт не уходит — только счётчики заполненности: пациент мог
     * написать там что угодно, включая имя и телефон.
     *
     * <p>Пол не выводится: в схеме такого поля нет, и промпт прямо запрещает
     * модели его домысливать.
     */
    private static void appendPatients(StringBuilder out, PatientAggregator.Aggregates aggregates) {

        PatientAggregator.Aggregates data = aggregates == null
                ? PatientAggregator.Aggregates.empty()
                : aggregates;

        PatientAggregator.ProfileFill fill = data.profileFill() == null
                ? PatientAggregator.ProfileFill.empty()
                : data.profileFill();

        out.append("ПАЦИЕНТЫ (только агрегаты, без имён и контактов)\n")
                .append("Опрошено пациентов: ").append(data.patients())
                .append("; из них с заполненным профилем: ").append(fill.filled())
                .append(" (возраст: ").append(fill.age())
                .append(", место проживания: ").append(fill.place())
                .append(", аллергии: ").append(fill.allergies())
                .append(", заметки о здоровье: ").append(fill.notes())
                .append("; содержимое этих полей не передаётся)")
                .append("; без возраста: ").append(data.unknownAge())
                .append('\n');

        if (data.ageGroups().isEmpty()) {
            out.append("Возрастные группы: данных нет\n");
        } else {
            List<String> groups = new ArrayList<>();

            for (PatientAggregator.AgeGroup group : data.ageGroups()) {
                groups.add(group.label() + ": " + group.patients());
            }

            out.append("Возрастные группы: ").append(String.join("; ", groups)).append('\n');
        }

        if (data.diseases().isEmpty()) {
            out.append("Хронические заболевания: данных нет\n");
        } else {
            List<String> diseases = new ArrayList<>();

            for (PatientAggregator.DiseaseCount disease : data.diseases()) {
                diseases.add(disease.label() + ": " + disease.patients());
            }

            out.append("Хронические заболевания (пациентов с упоминанием): ")
                    .append(String.join("; ", diseases));

            if (data.diseaseVariants() > data.diseases().size()) {
                out.append("; ещё ").append(data.diseaseVariants() - data.diseases().size())
                        .append(" ярлыков");
            }

            out.append("; всего упоминаний: ").append(data.diseaseMentions()).append('\n');
        }

        out.append("Пол: в базе не хранится — не упоминай его и не предполагай.\n");

        if (data.isThin()) {
            out.append("ВНИМАНИЕ: данных мало (")
                    .append(data.patients())
                    .append(" пациентов) — скажи об этом в ограничениях, выводы о закономерностях делай осторожно.\n");
        }

        out.append('\n');
    }

    // ── Мелочи ──────────────────────────────────────────────────────

    /** Обрезка промпта: инструкция сохраняется целиком, усекается блок данных. */
    private static String limit(String instruction, String data, int maxLength) {

        String separator = "\n";
        int budget = maxLength - instruction.length() - separator.length();

        if (data.length() <= budget) {
            return instruction + separator + data;
        }

        int keep = Math.max(0, budget - TRUNCATED_MARK.length());

        return instruction + separator + data.substring(0, keep) + TRUNCATED_MARK;
    }

    private static String text(String value) {
        return value == null ? "—" : value.trim();
    }

    /** Обрезка свободного текста по границе слова. */
    static String trim(String value, int maxLength) {

        if (value == null) {
            return "";
        }

        String trimmed = value.trim();

        if (trimmed.length() <= maxLength) {
            return trimmed;
        }

        int cut = trimmed.lastIndexOf(' ', maxLength);

        return (cut > 0 ? trimmed.substring(0, cut) : trimmed.substring(0, maxLength)) + "…";
    }

    /** Доля 0..1 → «75%»; проценты в промпте без долей после запятой. */
    private static String percent(double fraction) {
        return Math.round(fraction * 100) + "%";
    }

    /** Число без «.0»: модель читает «3.5» и «3» одинаково, но короче. */
    private static String number(double value) {

        if (value == Math.rint(value)) {
            return Long.toString((long) value);
        }

        return String.valueOf(Math.round(value * 10d) / 10d);
    }

    /**
     * Число в объёме выбранного набора: в сжатом режиме — целым.
     *
     * <p>Округление до целого экономит десятки символов на каждом среднем и
     * дельте, а для модели «среднее 4» и «среднее 4.1» — одно и то же
     * наблюдение. Полный режим сохраняет десятые: врач читает разбор, и
     * «выросло с 4.1 до 5.3» информативнее, чем «с 4 до 5».
     */
    private static String number(double value, Limits limits) {

        if (limits != null && limits.roundNumbers()) {
            return Long.toString(Math.round(value));
        }

        return number(value);
    }

    /** Число, которого может не быть (например, среднее по пустой группе). */
    private static String number(Double value) {
        return value == null ? "—" : number(value.doubleValue());
    }

    /** Число, которого может не быть, с учётом набора (сжатый режим). */
    private static String number(Double value, Limits limits) {
        return value == null ? "—" : number(value.doubleValue(), limits);
    }
}
