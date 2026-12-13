package org.backend.service;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Промпт общего ИИ-разбора <b>одного пациента по всем его опросам</b>
 * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
 *
 * <h2>Чем отличается от {@link PatientAiPromptBuilder}</h2>
 *
 * <p>Тот промпт описывает один опрос: «его динамику по этому опросу». Здесь
 * задача шире — <b>картина пациента целиком</b>: несколько опросов, их
 * названия и объём, динамика по вопросам каждого, совпадения по дням
 * <b>между разными опросами</b> и связь с заболеваниями/возрастом из профиля.
 * Поэтому:
 *
 * <ul>
 *   <li>инструкция прямо говорит «анализ пациента по всем опросам» и требует
 *       жёсткой структуры ответа: <b>{@code overview}</b> (2–4 предложения),
 *       <b>{@code facts}</b> (3–5 наблюдений только с числами),
 *       <b>{@code hypotheses}</b> (1–3 предположения с меткой
 *       «Предположение:») и <b>{@code caveats}</b> (ограничения). Смешивать
 *       факты с гипотезами запрещено; источники модель не заполняет вовсе —
 *       их собирает сервер;</li>
 *   <li>блок «ОПРОСЫ» перечисляет опросы с названиями: код {@code Q1} в двух
 *       опросах — разные вопросы, и без названия модель перепутала бы их;</li>
 *   <li>есть блок «СОВПАДЕНИЯ МЕЖДУ ОПРОСАМИ»: дни, когда пациент отвечал в
 *       нескольких опросах, и уже посчитанные средние «в дни с «Да» в одном
 *       опросе → числовой вопрос в другом» — то, чего не видно в разборе по
 *       отдельному опросу;</li>
 *   <li>нет советов «вывод о закономерностях делай осторожно из-за малой
 *       выборки по людям»: выборка — дни и ответы одного человека.</li>
 * </ul>
 *
 * <h2>Что уходит в модель</h2>
 *
 * <ol>
 *   <li><b>профиль пациента</b>: «Пациент: возраст 45, заболевания:
 *       гипертония», факт аллергий (без текста), город, явное «пол в базе не
 *       хранится»;</li>
 *   <li><b>объём по всем опросам</b>: опросов с ответами, прохождений,
 *       завершено, ответов, вопросов с ответами, период ответов;</li>
 *   <li><b>по каждому опросу</b>: название, объём, период и динамика по
 *       вопросам — значения по дням, «было → стало», пропуски, тренд;</li>
 *   <li><b>совпадения между опросами</b> и <b>дни с несколькими опросами</b>;</li>
 *   <li><b>заболевания пациента и средние</b> числовых вопросов.</li>
 * </ol>
 *
 * <h2>Чего в промпте нет</h2>
 *
 * <p>ФИО, e-mail, телефона, идентификаторов пациента и аккаунта, дат рождения и
 * <b>свободных текстовых ответов</b>: пациент мог написать там что угодно.
 * Профиль передаётся только медицинскими фактами (возраст числом, заболевания,
 * «аллергии указаны»); город — только если похож на название населённого пункта
 * (см. {@link PatientSurveyFacts}). Готовый промпт дополнительно обезличивается
 * {@link PromptRedactor}. Названий документов базы знаний в промпте тоже нет:
 * они перечисляются только в ответе ({@code sources}) и только как названия —
 * иначе модель приняла бы их за прочитанную литературу и начала бы цитировать.
 *
 * <p>Границы входа: {@value #MAX_SURVEYS} опросов, по
 * {@value #MAX_QUESTIONS_PER_SURVEY} вопросов на опрос,
 * {@value #MAX_DAYS_PER_QUESTION} дней на вопрос,
 * {@value #MAX_LABELS_PER_DAY} вариантов на день; общая длина — не больше
 * {@value #MAX_PROMPT_LENGTH} символов. Инструкция заканчивается маркером
 * {@link #INSTRUCTION_END}: по нему сервис строит упрощённый повторный промпт
 * (всё после маркера — данные).
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами.
 */
public final class PatientAllSurveysPromptBuilder {

    /** Сколько опросов печатается (считаются все — см. факты). */
    public static final int MAX_SURVEYS = PatientAllSurveysFacts.MAX_SURVEYS;

    /** Сколько вопросов одного опроса печатается. */
    public static final int MAX_QUESTIONS_PER_SURVEY = 5;

    /** Сколько дней с ответами печатать на вопрос (остальное — «…»). */
    public static final int MAX_DAYS_PER_QUESTION = 6;

    /** Сколько вариантов печатать в дне и в распределении. */
    public static final int MAX_LABELS_PER_DAY = SurveyAiPromptBuilder.MAX_LABELS_PER_QUESTION;

    /** Предел длины промпта: защита от неограниченного входа в платную модель. */
    public static final int MAX_PROMPT_LENGTH = SurveyAiPromptBuilder.MAX_PROMPT_LENGTH;

    /** Бюджет промпта: выше него набор данных сокращается. */
    public static final int MAX_PROMPT_BUDGET = SurveyAiPromptBuilder.MAX_PROMPT_BUDGET;

    /** Метка усечения по длине. */
    static final String TRUNCATED_MARK = SurveyAiPromptBuilder.TRUNCATED_MARK;

    /**
     * Маркер конца инструкции. По нему
     * {@link SurveyAiAnalysisService#simplifiedPrompt} берёт из промпта только
     * данные — повтор с упрощённой инструкцией не должен ещё раз съедать
     * бюджет на ту же инструкцию.
     */
    static final String INSTRUCTION_END = SurveyAiAnalysisService.INSTRUCTION_END;

    /**
     * Сколько данных печатать: полный набор или сжатый под
     * {@link #MAX_PROMPT_BUDGET}.
     *
     * @param surveys           опросов в блоке;
     * @param questionsPerSurvey вопросов на опрос;
     * @param daysPerQuestion   дней ряда на вопрос;
     * @param labelsPerDay      вариантов распределения.
     */
    record Limits(int surveys, int questionsPerSurvey, int daysPerQuestion, int labelsPerDay) {

        /** Полный набор. */
        static final Limits FULL = new Limits(
                MAX_SURVEYS, MAX_QUESTIONS_PER_SURVEY, MAX_DAYS_PER_QUESTION, MAX_LABELS_PER_DAY);

        /** Сжатый набор: три опроса, три вопроса, три дня, три варианта. */
        static final Limits COMPACT = new Limits(3, 3, 3, 3);
    }

    /**
     * Системная инструкция: роль, правила и JSON-контракт ответа.
     *
     * <p>Структура ответа жёсткая: {@code overview} (общая картина),
     * {@code facts} (только числа из данных), {@code hypotheses} (только
     * предположения с явной меткой) и {@code caveats} (ограничения). Смешивать
     * факты с гипотезами запрещено: врач должен видеть, где наблюдение, а где
     * догадка.
     *
     * <p>Источники модель не заполняет вовсе — поля {@code sources} в контракте
     * нет. Их собирает сервер ({@link SurveyAnalysisSources}) из названий
     * документов базы знаний и оговорки «внешние источники не цитировались»;
     * просьба «перечисли литературу» дала бы правдоподобные выдуманные ссылки.
     */
    public static final String SYSTEM_INSTRUCTION = """
            [СИСТЕМНАЯ ИНСТРУКЦИЯ]
            Ты — врач-аналитик. Тебе дают факты ОДНОГО пациента, собранные по ВСЕМ его
            медицинским опросам: профиль (возраст, хронические заболевания, факт аллергий),
            объём ответов, по каждому опросу — динамику вопросов по дням, сравнение первой и
            второй половины периода и пропуски, а также совпадения по дням МЕЖДУ РАЗНЫМИ
            опросами.
            Задача — общий разбор пациента по всем опросам, строго по этим числам.
            Верни ТОЛЬКО JSON-объект: без markdown-ограждений (```json и ```), без текста до и
            после него, без вложенных строк-JSON — значения полей это обычный текст, а не
            JSON-строка внутри строки. Поля ровно такие и никакие другие:
            {"overview":"...","facts":["..."],"hypotheses":["..."],"caveats":["..."]}
            — overview — общая картина: 2–4 предложения связного текста, что видно по данным
              пациента в целом (объём, период, главное изменение, главное совпадение);
            — facts — 3–5 конкретных наблюдений ТОЛЬКО с числами из данных: «средняя
              интенсивность боли 4,1 из 10», «доля ответов «Да» упала с 62% до 41%», «в дни,
              когда головная боль = «Да» в одном опросе, усталость в другом была выше на 1,2
              балла». Здесь только наблюдения из чисел, а не догадки;
            — hypotheses — 1–3 предположения о возможных связях. Каждый пункт начинается
              ровно со слова «Предположение:» и формулируется осторожно («возможно», «может
              указывать»): причинность по одному пациенту не доказана;
            — caveats — ограничения: если данных мало, прямо укажи, ЧЕГО именно мало (мало
              прохождений, опрос пройден один раз, нет числовых ответов, нет дней с «Да»,
              ответов на вопрос нет из-за ветвления, нет совпадений между опросами и т. п.).
            Правила:
            — опирайся только на числа из фактов; ничего не выдумывай, не пересчитывай и не округляй произвольно;
            — не ставь диагнозы, не назначай лечение и обследования, не делай выводов за пределами опросов;
            — не придумывай ФИО, почту, телефон, пол, город или точный возраст, которых нет в фактах;
            — свободных текстовых ответов пациента в фактах нет: не цитируй их и не придумывай;
            — НЕ ПИШИ «недостаточно данных для разбора», «мало данных для выводов» и похожие фразы,
              если в фактах есть хотя бы одно число: работай с тем, что есть, а недостаточность
              отметь в caveats;
            — не указывай источники, литературу, ссылки, DOI, статьи и названия документов:
              внешние источники тебе не передавались, а поле sources заполняет сервер;
              выдумывать источники запрещено;
            — не пересказывай весь отчёт, а выделяй главное.
            Требования к тексту: весь текст — по-русски, обычными предложениями со словами.
            Строки и элементы из одних символов-разделителей (·, :, [, ], |, …, —) запрещены:
            каждое поле — связная фраза, а не последовательность знаков.
            [КОНЕЦ ИНСТРУКЦИИ]
            """;

    private PatientAllSurveysPromptBuilder() {
    }

    /**
     * Промпт целиком: инструкция первой, данные — после неё.
     *
     * @param facts факты по всем опросам пациента
     *              ({@link PatientAllSurveysFacts}); {@code null} — пустые блоки
     */
    public static String build(PatientAllSurveysFacts.Facts facts) {
        return build(facts, Limits.FULL, MAX_PROMPT_LENGTH);
    }

    /**
     * Сжатый промпт: вызывается сервисом, если полный больше
     * {@link #MAX_PROMPT_BUDGET}. Инструкция сохраняется целиком — от неё
     * зависит JSON-контракт ответа, — урезаются только данные.
     */
    public static String buildCompact(PatientAllSurveysFacts.Facts facts) {
        return build(facts, Limits.COMPACT, MAX_PROMPT_BUDGET);
    }

    private static String build(
            PatientAllSurveysFacts.Facts facts,
            Limits limits,
            int maxLength
    ) {

        PatientAllSurveysFacts.Facts data = facts == null
                ? PatientAllSurveysFacts.Facts.empty()
                : facts;

        StringBuilder out = new StringBuilder();

        appendPatient(out, data);
        appendVolume(out, data);
        appendSurveys(out, data, limits);
        appendCrossLinks(out, data);
        appendDiseaseLinks(out, data);

        out.append("\nОтветь ТОЛЬКО JSON-объектом по схеме из инструкции: без markdown-ограждений, "
                + "без текста вокруг и без вложенных строк-JSON.");

        return limit(SYSTEM_INSTRUCTION, out.toString(), maxLength);
    }

    // ── Профиль пациента ────────────────────────────────────────────

    /** Заголовок контекста: возраст, заболевания, аллергии, город, пол. */
    private static void appendPatient(StringBuilder out, PatientAllSurveysFacts.Facts facts) {

        PatientSurveyFacts.PatientProfile patient = facts.patient();

        out.append("ПАЦИЕНТ (данные этого пациента; ФИО, почты и телефона здесь нет)\n")
                .append("Пациент: возраст ").append(patient.ageLabel())
                .append(", заболевания: ")
                .append(patient.diseases().isEmpty()
                        ? "не указаны"
                        : String.join(", ", patient.diseases()))
                .append('\n');

        out.append("Аллергии: ").append(patient.allergiesFilled()
                ? "указаны (текст не передаётся)"
                : "не указаны");

        out.append("; город: ");

        if (patient.place() != null) {
            out.append(PatientAiPromptBuilder.trim(patient.place(), PatientSurveyFacts.MAX_PLACE_LENGTH));
        } else if (patient.placeFilled()) {
            out.append("указан (текст не передаётся)");
        } else {
            out.append("не указан");
        }

        out.append("; пол: в базе не хранится — не упоминай его и не предполагай.\n\n");
    }

    // ── Объём по всем опросам ───────────────────────────────────────

    private static void appendVolume(StringBuilder out, PatientAllSurveysFacts.Facts facts) {

        out.append("ОБЪЁМ ДАННЫХ (все опросы пациента)\n");

        if (facts.periodStart() == null || facts.periodEnd() == null) {
            out.append("Ответов этого пациента нет ни по одному опросу.\n\n");
            return;
        }

        long days = ChronoUnit.DAYS.between(facts.periodStart(), facts.periodEnd()) + 1;

        out.append("Опросов с ответами: ").append(facts.surveysCount())
                .append("; прохождений: ").append(facts.instances())
                .append("; завершено: ").append(facts.completed())
                .append("; ответов: ").append(facts.answers())
                .append("; вопросов с ответами: ").append(facts.answeredQuestions())
                .append("; период ответов: ").append(facts.periodStart())
                .append(" … ").append(facts.periodEnd())
                .append(" (").append(days).append(" дн.)")
                .append('\n');

        out.append('\n');
    }

    // ── Опросы и их вопросы ─────────────────────────────────────────

    private static void appendSurveys(
            StringBuilder out,
            PatientAllSurveysFacts.Facts facts,
            Limits limits
    ) {

        out.append("ОПРОСЫ (динамика по дням, «было → стало», пропуски)\n");

        if (facts.surveys().isEmpty()) {
            out.append("Опросов с ответами нет.\n\n");
            return;
        }

        int limit = Math.min(facts.surveys().size(), limits.surveys());

        for (int index = 0; index < limit; index++) {

            PatientAllSurveysFacts.SurveyInsight survey = facts.surveys().get(index);
            PatientSurveyFacts.Facts surveyFacts = survey.facts();

            out.append(index + 1).append(". «").append(survey.titleLabel()).append("» — ответов: ")
                    .append(surveyFacts.answers())
                    .append("; вопросов с ответами: ").append(surveyFacts.answeredQuestions())
                    .append(" из ").append(surveyFacts.totalQuestions())
                    .append("; прохождений: ").append(surveyFacts.instances())
                    .append(" (завершено ").append(surveyFacts.completed()).append(')');

            if (surveyFacts.periodStart() != null && surveyFacts.periodEnd() != null) {
                out.append("; период: ").append(surveyFacts.periodStart())
                        .append(" … ").append(surveyFacts.periodEnd());
            }

            out.append('\n');

            int questions = Math.min(surveyFacts.questions().size(), limits.questionsPerSurvey());

            for (int question = 0; question < questions; question++) {
                appendQuestion(out, surveyFacts.questions().get(question),
                        index + 1, question + 1, limits);
            }

            if (surveyFacts.questions().size() > questions) {
                out.append("   ещё вопросов с ответами: ")
                        .append(surveyFacts.questions().size() - questions)
                        .append(" (не показаны)\n");
            }
        }

        if (facts.surveys().size() > limit) {
            out.append("… ещё опросов с ответами: ")
                    .append(facts.surveys().size() - limit)
                    .append(" (считаны в объёме выше, не показаны)\n");
        }

        out.append('\n');
    }

    private static void appendQuestion(
            StringBuilder out,
            PatientSurveyFacts.QuestionTrend trend,
            int surveyNumber,
            int questionNumber,
            Limits limits
    ) {

        out.append("   ").append(surveyNumber).append('.').append(questionNumber)
                .append(" [").append(PatientAiPromptBuilder.text(trend.type())).append("] ")
                .append(trend.questionCode()).append(" «")
                .append(PatientAiPromptBuilder.trim(trend.questionText(), 300))
                .append("» — ответов: ").append(trend.answers());

        if (trend.missed() > 0) {
            out.append("; пропущено (ветвление/не задан): ").append(trend.missed());
        }

        out.append('\n');

        String overall = overall(trend, limits);

        if (overall != null) {
            out.append("      ").append(overall).append('\n');
        }

        String days = days(trend, limits);

        if (days != null) {
            out.append("      по дням: ").append(days).append('\n');
        }

        appendHalves(out, trend);
        appendTrend(out, trend);
    }

    /** Итог по вопросу: среднее / доля «Да» / распределение. */
    private static String overall(PatientSurveyFacts.QuestionTrend trend, Limits limits) {

        if (SurveyFacts.KIND_AVERAGE.equals(trend.kind())) {
            return trend.average() == null
                    ? "числовых ответов нет"
                    : "среднее за период: " + PatientAiPromptBuilder.number(trend.average())
                            + " (" + trend.answers() + " отв.)";
        }

        if (SurveyFacts.KIND_YES_SHARE.equals(trend.kind())) {

            String share = trend.yesShare() == null
                    ? "доля «Да» не считается: нет текстовых подписей"
                    : "доля «Да» за период: "
                            + PatientAiPromptBuilder.number(trend.yesShare()) + "%";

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

            if (printed >= limits.labelsPerDay()) {
                parts.add("ещё " + (counts.size() - printed) + " вариантов");
                break;
            }

            int percent = total == 0 ? 0 : Math.round(entry.getValue() * 100f / total);

            parts.add(PatientAiPromptBuilder.trim(entry.getKey(), 80)
                    + " — " + entry.getValue() + " (" + percent + "%)");
            printed++;
        }

        return "распределение: " + String.join("; ", parts);
    }

    /**
     * Значения по дням. Печатаются только дни с ответами; если дней больше
     * {@value #MAX_DAYS_PER_QUESTION}, показываются первые и последние — начало
     * периода и то, что происходит сейчас.
     */
    private static String days(PatientSurveyFacts.QuestionTrend trend, Limits limits) {

        List<PatientSurveyFacts.DayValue> days = trend.days();

        if (days.isEmpty()) {
            return null;
        }

        List<String> parts = new ArrayList<>();

        int maxDays = limits.daysPerQuestion();

        int head = days.size() <= maxDays ? days.size() : maxDays / 2;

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
            return day.date() + " = "
                    + (day.average() == null ? "—" : PatientAiPromptBuilder.number(day.average()))
                    + " (" + day.answers() + " отв.)";
        }

        List<String> parts = new ArrayList<>();

        for (PatientSurveyFacts.LabelCount label : day.distribution()) {

            if (parts.size() >= limits.labelsPerDay()) {
                break;
            }

            parts.add(PatientAiPromptBuilder.trim(label.label(), 60) + "=" + label.count());
        }

        if (SurveyFacts.KIND_YES_SHARE.equals(kind) && day.yesShare() != null) {
            parts.add("доля «Да» " + PatientAiPromptBuilder.number(day.yesShare()) + "%");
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
            out.append("      было → стало: сравнивать нечего (в одной из половин меньше ")
                    .append(PatientSurveyFacts.MIN_GROUP_ANSWERS)
                    .append(" ответов или период занимает один день)\n");
            return;
        }

        out.append("      было → стало: ");

        if (SurveyFacts.KIND_AVERAGE.equals(halves.kind())) {
            out.append("среднее ").append(PatientAiPromptBuilder.number(halves.firstValue()))
                    .append(" → ").append(PatientAiPromptBuilder.number(halves.secondValue()));
        } else if (SurveyFacts.KIND_YES_SHARE.equals(halves.kind())) {
            out.append("доля «Да» ").append(PatientAiPromptBuilder.number(halves.firstValue()))
                    .append("% → ").append(PatientAiPromptBuilder.number(halves.secondValue()))
                    .append('%');
        } else {
            out.append("ответов ").append(halves.firstAnswers())
                    .append(" → ").append(halves.secondAnswers());
        }

        Double delta = halves.delta();

        if (delta != null) {
            out.append(", дельта ").append(PatientAiPromptBuilder.signed(delta));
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
            out.append("      тренд: ").append(trend.trend()).append('\n');
            return;
        }

        out.append("      тренд: ").append(trend.trend())
                .append(", ").append(PatientAiPromptBuilder.signed(trend.trendPerDay()))
                .append(" в день")
                .append('\n');
    }

    // ── Связи: между опросами и с заболеваниями ─────────────────────

    /**
     * Блок «связи между опросами»: дни-пересечения и совпадения «в дни с «Да»
     * в одном опросе → числовой вопрос в другом». Числа уже посчитаны
     * ({@link PatientAllSurveysFacts}) — модель их интерпретирует, а не считает.
     */
    private static void appendCrossLinks(
            StringBuilder out,
            PatientAllSurveysFacts.Facts facts
    ) {

        out.append("СОВПАДЕНИЯ МЕЖДУ ОПРОСАМИ (уже посчитанные средние)\n");

        out.append("Дней, когда ответы были по нескольким опросам: ")
                .append(facts.overlapDays().size()).append('\n');

        int printedDays = 0;

        for (PatientAllSurveysFacts.OverlapDay day : facts.overlapDays()) {

            if (printedDays >= PatientAllSurveysFacts.MAX_OVERLAP_DAYS) {

                out.append("… ещё дней: ")
                        .append(facts.overlapDays().size() - printedDays)
                        .append('\n');

                break;
            }

            out.append("- ").append(day.date()).append(": ")
                    .append(String.join(", ", day.surveyTitles())).append('\n');

            printedDays++;
        }

        out.append("Совпадения по дням:\n");

        if (facts.coincidences().isEmpty()) {
            out.append("не посчитаны: нужны дни с «Да» и без «Да» в одном опросе и числовые "
                    + "ответы в другом опросе в те же дни\n");
        } else {
            for (PatientAllSurveysFacts.CrossCoincidence coincidence : facts.coincidences()) {
                out.append(coincidence.yesSurvey()).append(' ')
                        .append(coincidence.yesQuestionCode()).append(" «Да» → ")
                        .append(coincidence.numericSurvey()).append(' ')
                        .append(coincidence.numericQuestionCode())
                        .append(": в дни с «Да» среднее ")
                        .append(PatientAiPromptBuilder.number(coincidence.withAverage()))
                        .append(" (").append(coincidence.withAnswers()).append(" дн.), ")
                        .append("в остальные дни ")
                        .append(PatientAiPromptBuilder.number(coincidence.otherAverage()))
                        .append(" (").append(coincidence.otherAnswers()).append(" дн.), разница ")
                        .append(PatientAiPromptBuilder.signed(coincidence.delta()))
                        .append('\n');
            }
        }

        out.append('\n');
    }

    /** Заболевания пациента и средние по опросам. */
    private static void appendDiseaseLinks(StringBuilder out, PatientAllSurveysFacts.Facts facts) {

        out.append("ЗАБОЛЕВАНИЯ ПАЦИЕНТА И СРЕДНИЕ\n");

        if (facts.diseaseLinks().isEmpty()) {
            out.append(facts.patient().diseases().isEmpty()
                            ? "заболеваний в профиле нет\n"
                            : "связей нет: нужны ответы на числовые вопросы\n");
            out.append('\n');
            return;
        }

        for (PatientAllSurveysFacts.DiseaseLink link : facts.diseaseLinks()) {
            out.append(link.disease()).append(" — ").append(link.survey()).append(' ')
                    .append(link.questionCode()).append(" среднее ")
                    .append(PatientAiPromptBuilder.number(link.average()))
                    .append(" (").append(link.answers()).append(" отв.)")
                    .append('\n');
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
}
