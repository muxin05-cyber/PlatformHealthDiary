package org.backend.service;

import org.backend.repository.SurveyUsageRepository.SurveyRow;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Промпт ИИ-разбора <b>одного пациента</b> по одному опросу
 * ({@code POST /api/analytics/surveys/{id}/ai-analysis?patientId=…}).
 *
 * <h2>Чем отличается от {@link SurveyAiPromptBuilder}</h2>
 *
 * <p>Общий разбор отвечает на вопрос «что показывают ответы всех респондентов
 * этого опроса». Здесь задача другая: <b>этот пациент</b> — его динамика,
 * совпадения между его вопросами и его профилем. Поэтому:
 *
 * <ul>
 *   <li>инструкция прямо говорит «анализируй одного пациента» и требует
 *       3–5 наблюдений с числами <b>по его данным</b>;</li>
 *   <li>нет блоков «сколько ответили все» и «возрастные группы»: они
 *       описывают других людей и к пациенту отношения не имеют;</li>
 *   <li>есть заголовок контекста «Пациент: возраст N, заболевания: …» —
 *       врач смотрит своего пациента, и возраст/заболевания нужны модели
 *       для интерпретации (ФИО при этом нет);</li>
 *   <li>нет советов «вывод о закономерностях делай осторожно из-за малой
 *       выборки по людям»: выборка здесь — дни и ответы одного человека,
 *       а не число пациентов.</li>
 * </ul>
 *
 * <h2>Что уходит в модель</h2>
 *
 * <ol>
 *   <li>название и описание опроса;</li>
 *   <li><b>профиль пациента</b>: «Пациент: возраст 45, заболевания: гипертония»,
 *       факт аллергий (без текста), город и явное «пол в базе не хранится»;</li>
 *   <li><b>объём по пациенту</b>: прохождений, завершено, ответов, вопросов с
 *       ответами, период ответов;</li>
 *   <li><b>динамика по каждому вопросу</b>: значения по дням (среднее, доля
 *       «Да», распределение), «было → стало» по половинам периода, пропуски
 *       (ветвление), тренд;</li>
 *   <li><b>совпадения по дням</b> и <b>связь с заболеваниями пациента</b> —
 *       уже посчитанные числа ({@link PatientSurveyFacts}).</li>
 * </ol>
 *
 * <h2>Чего в промпте нет</h2>
 *
 * <p>ФИО, e-mail, телефона, идентификаторов пациента и аккаунта, дат рождения
 * и свободных текстовых ответов. Профиль передаётся только медицинскими
 * фактами: возраст числом, заболевания, «аллергии указаны». Город — только
 * если похож на название населённого пункта (см. {@link PatientSurveyFacts}).
 * Готовый промпт дополнительно обезличивается {@link PromptRedactor}.
 *
 * <p>Границы входа: не больше {@value #MAX_QUESTIONS} вопросов,
 * {@value #MAX_DAYS_PER_QUESTION} дней на вопрос,
 * {@value #MAX_LABELS_PER_QUESTION} вариантов на день, до
 * {@value PatientSurveyFacts#MAX_COINCIDENCES} совпадений и
 * {@value PatientSurveyFacts#MAX_DISEASE_LINKS} связей с заболеваниями;
 * общая длина — не больше {@value #MAX_PROMPT_LENGTH} символов.
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами.
 */
public final class PatientAiPromptBuilder {

    /** Сколько вопросов попадает в промпт. */
    public static final int MAX_QUESTIONS = SurveyAiPromptBuilder.MAX_QUESTIONS;

    /** Сколько дней с ответами печатать на вопрос (остальное — «…»). */
    public static final int MAX_DAYS_PER_QUESTION = 10;

    /** Сколько вариантов печатать в дне и в распределении. */
    public static final int MAX_LABELS_PER_QUESTION = SurveyAiPromptBuilder.MAX_LABELS_PER_QUESTION;

    /** Предел длины промпта: защита от неограниченного входа в платную модель. */
    public static final int MAX_PROMPT_LENGTH = SurveyAiPromptBuilder.MAX_PROMPT_LENGTH;

    /** Метка усечения по длине. */
    static final String TRUNCATED_MARK = SurveyAiPromptBuilder.TRUNCATED_MARK;

    /**
     * Бюджет промпта: выше него набор данных сокращается.
     *
     * <p>Тот же смысл, что и у общего разбора
     * ({@link SurveyAiPromptBuilder#MAX_PROMPT_BUDGET}): длинный вход модель
     * обрывает, ответ приходит недописанным JSON, и разбор оказывается пустым.
     */
    public static final int MAX_PROMPT_BUDGET = SurveyAiPromptBuilder.MAX_PROMPT_BUDGET;

    /**
     * Сколько данных печатать: полный набор или сжатый под
     * {@link #MAX_PROMPT_BUDGET}.
     *
     * @param questions         вопросов в блоке динамики;
     * @param daysPerQuestion   дней ряда на вопрос;
     * @param labelsPerQuestion вариантов распределения на вопрос.
     */
    record Limits(int questions, int daysPerQuestion, int labelsPerQuestion) {

        /** Полный набор — прежнее поведение промпта. */
        static final Limits FULL = new Limits(
                MAX_QUESTIONS, MAX_DAYS_PER_QUESTION, MAX_LABELS_PER_QUESTION);

        /** Сжатый набор: пять вопросов, четыре дня ряда, четыре варианта. */
        static final Limits COMPACT = new Limits(5, 4, 4);
    }

    /**
     * Системная инструкция: роль, правила и JSON-контракт ответа.
     *
     * <p>Требования задания, зашитые в текст: «анализируй одного пациента»;
     * «3–5 наблюдений с числами»; «не выдумывай — если данных мало, укажи,
     * чего именно мало»; ответ — строгий JSON. Запрет на «недостаточно данных»
     * при наличии чисел сохранён от общего разбора: модель пользовалась этой
     * фразой вместо разбора.
     */
    public static final String SYSTEM_INSTRUCTION = """
            [СИСТЕМНАЯ ИНСТРУКЦИЯ]
            Ты — врач-аналитик. Тебе дают факты ОДНОГО пациента по одному медицинскому опросу:
            его профиль (возраст, хронические заболевания, факт аллергий), объём его ответов,
            динамику по вопросам по дням, сравнение первой и второй половины периода,
            совпадения по дням и пропуски вопросов.
            Задача — разбор строго по этим числам ИМЕННО ЭТОГО ПАЦИЕНТА:
            — 3–5 конкретных наблюдений с числами: что показали его ответы. Например: «средняя
              интенсивность головной боли выросла с 4,1 до 5,3», «доля ответов «Да» упала с 62% до 41%»,
              «в дни, когда головная боль = «Да», усталость была выше на 1,2 балла»;
            — 1–3 закономерности: совпадения между вопросами этого пациента и связь с его
              хроническими заболеваниями из профиля;
            — ограничения: если данных мало, прямо укажи, ЧЕГО именно мало (мало прохождений,
              нет числовых ответов, нет дней с «Да», ответов на вопрос нет из-за ветвления и т. п.).
            Правила:
            — опирайся только на числа из фактов; ничего не выдумывай, не пересчитывай и не округляй произвольно;
            — не ставь диагнозы, не назначай лечение и обследования, не делай выводов за пределами опроса;
            — не придумывай ФИО, почту, телефон, пол, город или точный возраст, которых нет в фактах;
            — НЕ ПИШИ «недостаточно данных для разбора», «мало данных для выводов» и похожие фразы,
              если в фактах есть хотя бы одно число: работай с тем, что есть, а недостаточность
              отметь в caveats;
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
            [КОНЕЦ ИНСТРУКЦИИ]
            """;

    private PatientAiPromptBuilder() {
    }

    /**
     * Промпт целиком: инструкция первой, данные — после неё.
     *
     * @param survey шапка опроса (название, описание);
     * @param facts  факты по одному пациенту ({@link PatientSurveyFacts});
     *               {@code null} — пустые блоки
     */
    public static String build(SurveyRow survey, PatientSurveyFacts.Facts facts) {
        return build(survey, facts, Limits.FULL, MAX_PROMPT_LENGTH);
    }

    private static String build(
            SurveyRow survey,
            PatientSurveyFacts.Facts facts,
            Limits limits,
            int maxLength
    ) {

        PatientSurveyFacts.Facts data = facts == null
                ? PatientSurveyFacts.Facts.empty()
                : facts;

        StringBuilder out = new StringBuilder();

        appendSurvey(out, survey);
        appendPatient(out, data.patient());
        appendVolume(out, data);
        appendQuestions(out, data, limits);
        appendLinks(out, data);

        out.append("\nОтветь ТОЛЬКО JSON-объектом по схеме из инструкции: без markdown-ограждений, "
                + "без текста вокруг и без вложенных строк-JSON.");

        return limit(SYSTEM_INSTRUCTION, out.toString(), maxLength);
    }

    /**
     * Сжатый промпт по пациенту: вызывается сервисом, если полный промпт
     * больше {@link #MAX_PROMPT_BUDGET}. Инструкция сохраняется целиком,
     * данные урезаются по {@link Limits#COMPACT}.
     */
    public static String buildCompact(SurveyRow survey, PatientSurveyFacts.Facts facts) {
        return build(survey, facts, Limits.COMPACT, MAX_PROMPT_BUDGET);
    }

    // ── Опрос ───────────────────────────────────────────────────────

    private static void appendSurvey(StringBuilder out, SurveyRow survey) {

        out.append("ОПРОС\n");

        if (survey != null) {
            out.append("Название: ").append(text(survey.title())).append('\n');

            String description = survey.description();

            if (description != null && !description.isBlank()) {
                out.append("Описание: ").append(trim(description, 1000)).append('\n');
            }
        }

        out.append('\n');
    }

    // ── Профиль пациента ────────────────────────────────────────────

    /**
     * Заголовок контекста: «Пациент: возраст N, заболевания: …» и факты
     * профиля.
     *
     * <p>ФИО в заголовке нет и быть не может: в факты оно не попадает.
     * Город печатается названием, только если он похож на населённый пункт
     * (см. {@link PatientSurveyFacts.PatientProfile#place()}), иначе — фактом
     * «указан (текст не передаётся)».
     */
    private static void appendPatient(StringBuilder out, PatientSurveyFacts.PatientProfile patient) {

        PatientSurveyFacts.PatientProfile data = patient == null
                ? PatientSurveyFacts.PatientProfile.empty()
                : patient;

        out.append("ПАЦИЕНТ (данные этого пациента; ФИО, почты и телефона здесь нет)\n")
                .append("Пациент: возраст ").append(data.ageLabel())
                .append(", заболевания: ").append(diseases(data))
                .append('\n');

        out.append("Аллергии: ").append(data.allergiesFilled()
                ? "указаны (текст не передаётся)"
                : "не указаны");

        out.append("; город: ");

        if (data.place() != null) {
            out.append(trim(data.place(), PatientSurveyFacts.MAX_PLACE_LENGTH));
        } else if (data.placeFilled()) {
            out.append("указан (текст не передаётся)");
        } else {
            out.append("не указан");
        }

        out.append("; пол: в базе не хранится — не упоминай его и не предполагай.\n\n");
    }

    private static String diseases(PatientSurveyFacts.PatientProfile patient) {

        if (patient.diseases().isEmpty()) {
            return "не указаны";
        }

        return String.join(", ", patient.diseases());
    }

    // ── Объём по пациенту ───────────────────────────────────────────

    private static void appendVolume(StringBuilder out, PatientSurveyFacts.Facts facts) {

        out.append("ОБЪЁМ ДАННЫХ (только этот пациент)\n");

        if (facts.periodStart() == null || facts.periodEnd() == null) {
            out.append("Ответов этого пациента по опросу нет.\n\n");
            return;
        }

        long days = ChronoUnit.DAYS.between(facts.periodStart(), facts.periodEnd()) + 1;

        out.append("Прохождений: ").append(facts.instances())
                .append("; завершено: ").append(facts.completed())
                .append("; ответов: ").append(facts.answers())
                .append("; вопросов с ответами: ").append(facts.answeredQuestions())
                .append(" из ").append(facts.totalQuestions())
                .append("; период ответов: ").append(facts.periodStart())
                .append(" … ").append(facts.periodEnd())
                .append(" (").append(days).append(" дн.)")
                .append('\n');

        out.append('\n');
    }

    // ── Динамика по вопросам ────────────────────────────────────────

    private static void appendQuestions(
            StringBuilder out,
            PatientSurveyFacts.Facts facts,
            Limits limits
    ) {

        out.append("ВОПРОСЫ: ДИНАМИКА ПО ДНЯМ\n");

        if (facts.questions().isEmpty()) {
            out.append("Вопросов с ответами нет.\n\n");
            return;
        }

        int limit = Math.min(facts.questions().size(), limits.questions());

        for (int index = 0; index < limit; index++) {

            PatientSurveyFacts.QuestionTrend trend = facts.questions().get(index);

            out.append(index + 1).append(". [").append(text(trend.type())).append("] ")
                    .append(trend.questionCode()).append(" «").append(trim(trend.questionText(), 300))
                    .append("» — ответов: ").append(trend.answers());

            if (trend.missed() > 0) {
                out.append("; пропущено (ветвление/не задан): ").append(trend.missed());
            }

            out.append('\n');

            String overall = overall(trend, limits);

            if (overall != null) {
                out.append("   ").append(overall).append('\n');
            }

            String days = days(trend, limits);

            if (days != null) {
                out.append("   по дням: ").append(days).append('\n');
            }

            appendHalves(out, trend);
            appendTrend(out, trend);
        }

        out.append('\n');
    }

    /** Итог по вопросу: среднее / доля «Да» / распределение. */
    private static String overall(PatientSurveyFacts.QuestionTrend trend, Limits limits) {

        if (SurveyFacts.KIND_AVERAGE.equals(trend.kind())) {
            return trend.average() == null
                    ? "числовых ответов нет"
                    : "среднее за период: " + number(trend.average())
                            + " (" + trend.answers() + " отв.)";
        }

        if (SurveyFacts.KIND_YES_SHARE.equals(trend.kind())) {

            String share = trend.yesShare() == null
                    ? "доля «Да» не считается: нет текстовых подписей"
                    : "доля «Да» за период: " + number(trend.yesShare()) + "%";

            String distribution = distribution(trend, limits);

            return distribution == null ? share : share + "; " + distribution;
        }

        String distribution = distribution(trend, limits);

        return distribution == null ? null : distribution;
    }

    /** Распределение по подписям за весь период (по дням уже посчитано). */
    private static String distribution(PatientSurveyFacts.QuestionTrend trend, Limits limits) {

        Map<String, Integer> counts = new LinkedHashMap<>();

        for (PatientSurveyFacts.DayValue day : trend.days()) {
            for (PatientSurveyFacts.LabelCount label : day.distribution()) {
                counts.merge(label.label(), label.count(), Integer::sum);
            }
        }

        if (counts.isEmpty()) {
            return null;
        }

        int total = 0;

        for (Integer count : counts.values()) {
            total += count;
        }

        List<String> parts = new ArrayList<>();
        int printed = 0;

        for (Map.Entry<String, Integer> entry : counts.entrySet()) {

            if (printed >= limits.labelsPerQuestion()) {
                parts.add("ещё " + (counts.size() - printed) + " вариантов");
                break;
            }

            int percent = total == 0 ? 0 : Math.round(entry.getValue() * 100f / total);

            parts.add(trim(entry.getKey(), 80) + " — " + entry.getValue() + " (" + percent + "%)");
            printed++;
        }

        return "распределение: " + String.join("; ", parts);
    }

    /**
     * Значения по дням.
     *
     * <p>Печатаются только дни с ответами: нулевые дни у одного пациента
     * ничего не добавляют, а период и число дней с ответами видны из объёма.
     * Если дней больше {@value #MAX_DAYS_PER_QUESTION}, показываются первые и
     * последние: начало периода и то, что происходит сейчас.
     */
    private static String days(PatientSurveyFacts.QuestionTrend trend, Limits limits) {

        List<PatientSurveyFacts.DayValue> days = trend.days();

        if (days.isEmpty()) {
            return null;
        }

        List<String> parts = new ArrayList<>();

        int maxDays = limits.daysPerQuestion();

        int head = days.size() <= maxDays
                ? days.size()
                : maxDays / 2;

        for (int index = 0; index < head; index++) {
            parts.add(day(days.get(index), trend.kind(), limits));
        }

        if (days.size() > maxDays) {

            parts.add("…");

            for (int index = days.size() - (maxDays - head); index < days.size(); index++) {
                parts.add(day(days.get(index), trend.kind(), limits));
            }
        }

        return String.join("; ", parts)
                + "; дней с ответами " + days.size()
                + (days.size() > maxDays ? " (показаны не все)" : "");
    }

    private static String day(PatientSurveyFacts.DayValue day, String kind, Limits limits) {

        if (SurveyFacts.KIND_AVERAGE.equals(kind)) {
            return day.date() + " = " + (day.average() == null ? "—" : number(day.average()))
                    + " (" + day.answers() + " отв.)";
        }

        List<String> parts = new ArrayList<>();

        for (PatientSurveyFacts.LabelCount label : day.distribution()) {

            if (parts.size() >= limits.labelsPerQuestion()) {
                break;
            }

            parts.add(trim(label.label(), 60) + "=" + label.count());
        }

        if (SurveyFacts.KIND_YES_SHARE.equals(kind) && day.yesShare() != null) {
            parts.add("доля «Да» " + number(day.yesShare()) + "%");
        }

        if (parts.isEmpty()) {
            return day.date() + ": " + day.answers() + " отв.";
        }

        return day.date() + ": " + String.join(", ", parts);
    }

    /** «Было → стало» по половинам периода. */
    private static void appendHalves(StringBuilder out, PatientSurveyFacts.QuestionTrend trend) {

        SurveyFacts.Halves halves = trend.halves();

        if (halves == null) {
            out.append("   было → стало: сравнивать нечего (в одной из половин меньше ")
                    .append(PatientSurveyFacts.MIN_GROUP_ANSWERS)
                    .append(" ответов или период занимает один день)\n");
            return;
        }

        out.append("   было → стало: ");

        if (SurveyFacts.KIND_AVERAGE.equals(halves.kind())) {
            out.append("среднее ").append(number(halves.firstValue()))
                    .append(" → ").append(number(halves.secondValue()));
        } else if (SurveyFacts.KIND_YES_SHARE.equals(halves.kind())) {
            out.append("доля «Да» ").append(number(halves.firstValue())).append("%")
                    .append(" → ").append(number(halves.secondValue())).append('%');
        } else {
            out.append("ответов ").append(halves.firstAnswers())
                    .append(" → ").append(halves.secondAnswers());
        }

        Double delta = halves.delta();

        if (delta != null) {
            out.append(", дельта ").append(signed(delta));
        }

        out.append(", направление: ").append(halves.direction());

        if (!SurveyFacts.KIND_COUNTS.equals(halves.kind())) {
            out.append(", ответов ").append(halves.firstAnswers())
                    .append(" → ").append(halves.secondAnswers());
        }

        out.append('\n');
    }

    /** Тренд по дням: наклон и направление. */
    private static void appendTrend(StringBuilder out, PatientSurveyFacts.QuestionTrend trend) {

        if (trend.trendPerDay() == null) {
            out.append("   тренд: ").append(trend.trend()).append('\n');
            return;
        }

        out.append("   тренд: ").append(trend.trend())
                .append(", ").append(signed(trend.trendPerDay())).append(" в день")
                .append('\n');
    }

    // ── Совпадения и заболевания ────────────────────────────────────

    /**
     * Блок «связи внутри пациента»: совпадения по дням и заболевания.
     *
     * <p>Числа уже посчитаны ({@link PatientSurveyFacts}); модель их
     * интерпретирует, а не считает сама.
     */
    private static void appendLinks(StringBuilder out, PatientSurveyFacts.Facts facts) {

        out.append("СВЯЗИ ВНУТРИ ПАЦИЕНТА (уже посчитанные средние)\n");

        out.append("Совпадения по дням:\n");

        if (facts.coincidences().isEmpty()) {
            out.append("не посчитаны: нужны дни и с «Да», и без «Да», и ответы на числовой вопрос в обеих группах\n");
        } else {
            for (PatientSurveyFacts.Coincidence coincidence : facts.coincidences()) {
                out.append(coincidence.yesQuestionCode()).append(" «Да» → ")
                        .append(coincidence.numericQuestionCode()).append(": в дни с «Да» среднее ")
                        .append(number(coincidence.withAverage()))
                        .append(" (").append(coincidence.withAnswers()).append(" отв.), ")
                        .append("в остальные дни ").append(number(coincidence.otherAverage()))
                        .append(" (").append(coincidence.otherAnswers()).append(" отв.), разница ")
                        .append(signed(coincidence.delta()))
                        .append('\n');
            }
        }

        out.append("Заболевания пациента и средние:\n");

        if (facts.diseaseLinks().isEmpty()) {
            out.append(facts.patient().diseases().isEmpty()
                            ? "заболеваний в профиле нет\n"
                            : "связей нет: нужны ответы на числовые вопросы\n");
        } else {
            for (PatientSurveyFacts.DiseaseLink link : facts.diseaseLinks()) {
                out.append(link.disease()).append(" — ")
                        .append(link.questionCode()).append(" среднее ")
                        .append(number(link.average()))
                        .append(" (").append(link.answers()).append(" отв.)")
                        .append('\n');
            }
        }

        out.append('\n');
    }

    // ── Мелочи ──────────────────────────────────────────────────────
    //
    // Форматирование чисел и обрезку текста делят с общим разбором пациента
    // по всем опросам (PatientAllSurveysPromptBuilder): «4.1» и «+0.9» должны
    // читаться моделью одинаково в обоих промптах, поэтому второй копии этих
    // функций нет.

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

    static String text(String value) {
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

    /** Дельта со знаком «+» у роста: «+0,9» читается моделью однозначно. */
    static String signed(Double delta) {

        if (delta == null) {
            return "0";
        }

        String value = number(delta);

        return delta > 0 ? "+" + value : value;
    }

    /** Число без «.0»: модель читает «3.5» и «3» одинаково, но короче. */
    static String number(double value) {

        if (value == Math.rint(value)) {
            return Long.toString((long) value);
        }

        return String.valueOf(Math.round(value * 10d) / 10d);
    }

    /** Число, которого может не быть (среднее по пустой группе). */
    static String number(Double value) {
        return value == null ? "—" : number(value.doubleValue());
    }
}
