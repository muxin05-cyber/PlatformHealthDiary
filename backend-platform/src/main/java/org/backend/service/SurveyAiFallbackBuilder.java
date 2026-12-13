package org.backend.service;

import org.backend.dto.PatientAiAnalysisDto;
import org.backend.dto.SurveyAiAnalysisDto;
import org.backend.dto.SurveyUsageAnalyticsDto;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Детерминированный разбор опроса — <b>без обращения к модели</b>.
 *
 * <h2>Зачем</h2>
 *
 * Модель — не единственный источник разбора. Числа уже посчитаны
 * ({@link SurveyFacts}, {@link PatientSurveyFacts}, {@link PatientAggregator}),
 * и по ним можно собрать честный текст: «за период N ответов от M
 * респондентов, среднее X, было A → стало B, в дни с «Да» показатель выше на
 * D». Такой разбор хуже формулировками, но он <b>есть всегда</b> — и это
 * лучше, чем экран с «Модель вернула пустой ответ».
 *
 * <p>Поэтому класс — последняя ступень {@link SurveyAiAnalysisService}: если
 * модель не дала текста ни с первого раза, ни после повтора с упрощённым
 * промптом, сервис отдаёт этот разбор. Тот же путь — при недоступности
 * модели (ошибка клиента LLM), кроме «LLM не настроена»: там по-прежнему 503,
 * чтобы проблему конфигурации было видно, а не прятать за текстом.
 *
 * <h2>Что попадает в текст</h2>
 *
 * <ul>
 *   <li>{@code summary} — 2–4 предложения с числами: объём и период, средние
 *       и доли по вопросам, самое заметное изменение, связь-«якорь»;</li>
 *   <li>{@code dynamics} — «было → стало» по ключевым вопросам (среднее или
 *       доля «Да»), плюс пропуски и отсутствие сравнения, если сравнивать
 *       нечего;</li>
 *   <li>{@code patterns} — 1–3 пункта из уже посчитанных связей: возраст,
 *       заболевания, совпадения по дням;</li>
 *   <li>{@code caveats} — {@link #AUTO_CAVEAT} первым пунктом и ограничения:
 *       мало данных, нет сравнения полупериодов, нет связей, недостаточно
 *       пациентов, нет числовых ответов;</li>
 *   <li>{@code markdown} — те же разделы, собранные
 *       {@link SurveyAiAnalysisService#markdown}.</li>
 * </ul>
 *
 * <p><b>Персональных данных нет по построению:</b> на вход приходят только
 * факты в объёме промпта (тексты вопросов из анкеты, ярлыки заболеваний
 * самого пациента в его разборе, подписи групп), а ФИО, контакты, даты
 * рождения и идентификаторы в фактах отсутствуют (см. javadoc
 * {@link SurveyFacts} и {@link PatientSurveyFacts}). Тексты вопросов — часть
 * опубликованного опроса, а не ответы пациента: свободные ответы в разбор не
 * попадают.
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами сервиса.
 */
public final class SurveyAiFallbackBuilder {

    /**
     * Пометка в {@code caveats}: текст собрал сервер, а не модель.
     *
     * <p>Врач должен видеть, что это не ответ ИИ: формулировки здесь — шаблон,
     * а не интерпретация. Ограничение идёт первым пунктом — его видно, не
     * читая весь список.
     */
    public static final String AUTO_CAVEAT =
            "Сформировано автоматически по данным опроса — модель ИИ недоступна";

    /** Последний caveat: разбор описательный, а не медицинское заключение. */
    public static final String MEDICAL_CAVEAT =
            "Разбор описательный: он не заменяет консультацию врача";

    /** Меньше этого числа ответов — caveat «мало данных». */
    static final int FEW_ANSWERS = 5;

    /** Сколько предложений в {@code summary}: 2–4 по требованию к разбору. */
    static final int MAX_SUMMARY_SENTENCES = 4;

    /** Сколько пунктов связей в {@code patterns}. */
    static final int MAX_PATTERNS = 3;

    /** Сколько конкретных фактов в разборе пациента по всем опросам. */
    static final int MAX_FACTS = 8;

    /** Сколько предположений в разборе пациента по всем опросам. */
    static final int MAX_HYPOTHESES = 3;

    /** Сколько ограничений в {@code caveats} вместе с {@link #AUTO_CAVEAT}. */
    static final int MAX_CAVEATS = 4;

    /** Сколько вопросов разворачивается в «было → стало». */
    static final int MAX_DYNAMICS_ROWS = 4;

    /** Предел длины подписи вопроса: текст вопроса бывает длинным. */
    static final int MAX_QUESTION_LABEL = 60;

    /** Русские названия месяцев: даты в разборе — «02–10 ноября». */
    private static final String[] MONTHS = {
            "января", "февраля", "марта", "апреля", "мая", "июня",
            "июля", "августа", "сентября", "октября", "ноября", "декабря"
    };

    private SurveyAiFallbackBuilder() {
    }

    // ── Общий разбор ────────────────────────────────────────────────

    /**
     * Разбор по всем пациентам из фактов.
     *
     * @param facts      факты {@link SurveyFacts} (объём, полупериоды, связи);
     * @param usage      аналитика использования — средние и распределения по
     *                   вопросам; {@code null} — нет
     * @param questions  вопросы версии — для расшифровки кодов в тексте;
     * @param aggregates агрегаты пациентов (возрастные группы, заболевания);
     * @param model      имя модели для поля {@code model} ответа API;
     * @param generatedAt когда разбор собран
     */
    public static SurveyAiAnalysisDto general(
            SurveyFacts.Facts facts,
            SurveyUsageAnalyticsDto usage,
            List<QuestionRow> questions,
            PatientAggregator.Aggregates aggregates,
            String model,
            Instant generatedAt
    ) {

        SurveyFacts.Facts data = facts == null ? SurveyFacts.Facts.empty() : facts;
        Map<String, String> texts = questionTexts(questions);

        List<String> summary = new ArrayList<>();
        List<String> dynamics = new ArrayList<>();
        List<String> patterns = new ArrayList<>();
        List<String> limitations = new ArrayList<>();

        // 1. Объём: без него числа ниже не с чем соотнести.
        summary.add(volume(data, usage));

        // 2. Средние и доли по вопросам — то, что модель называет
        // «наблюдениями с числами».
        List<String> observations = observations(usage);

        for (String observation : observations) {

            if (summary.size() >= MAX_SUMMARY_SENTENCES - 1) {
                break;
            }

            summary.add(observation);
        }

        // 3. Полупериоды: «было → стало» с числами по каждому вопросу.
        List<SurveyFacts.Halves> halves = data.halves() == null
                ? List.of()
                : data.halves();

        for (int index = 0; index < Math.min(halves.size(), MAX_DYNAMICS_ROWS); index++) {
            dynamics.add(halvesRow(halves.get(index), texts));
        }

        if (halves.isEmpty()) {
            dynamics.add("Сравнивать полупериоды нечего: в одной из половин меньше "
                    + SurveyFacts.MIN_GROUP_ANSWERS + " ответов или все ответы в один день.");
            limitations.add("Полупериоды не сравнены: в одной из половин меньше "
                    + SurveyFacts.MIN_GROUP_ANSWERS + " ответов.");
        } else if (summary.size() < MAX_SUMMARY_SENTENCES - 1) {
            // Заметное изменение — в сводку, если в ней ещё есть место.
            summary.add("Заметнее всего — " + halvesHighlight(halves.get(0), texts));
        }

        // 4. Связи: возраст и заболевания. Это ровно те перекрёстные
        // таблицы, которые модель пересказывает в «закономерностях».
        patterns.addAll(linkPatterns(data, texts));

        // 5. Ограничения: мало ответов, нет связей, мало пациентов.
        if (data.answers() < FEW_ANSWERS) {
            limitations.add("Мало данных: ответов " + data.answers()
                    + " — выводы предварительные.");
        }

        if (patterns.isEmpty()) {
            limitations.add("Связи с возрастом и заболеваниями не посчитаны: "
                    + "нужны числовые ответы минимум в двух группах.");
        }

        if (aggregates != null && aggregates.isThin()) {
            limitations.add("Пациентов меньше " + PatientAggregator.MIN_PATIENTS_FOR_CONCLUSIONS
                    + ": связи с возрастом и заболеваниями ненадёжны.");
        }

        List<String> caveats = caveats(limitations);

        String summaryText = sentence(summary);
        String dynamicsText = sentence(dynamics);

        return assemble(summaryText, dynamicsText, patterns, caveats, model, generatedAt);
    }

    // ── Разбор по одному пациенту ───────────────────────────────────

    /**
     * Разбор по одному пациенту из его фактов.
     *
     * @param facts       факты {@link PatientSurveyFacts} этого пациента;
     * @param model       имя модели для поля {@code model} ответа API;
     * @param generatedAt когда разбор собран
     */
    public static SurveyAiAnalysisDto forPatient(
            PatientSurveyFacts.Facts facts,
            String model,
            Instant generatedAt
    ) {

        PatientSurveyFacts.Facts data = facts == null
                ? PatientSurveyFacts.Facts.empty()
                : facts;

        List<String> summary = new ArrayList<>();
        List<String> dynamics = new ArrayList<>();
        List<String> patterns = new ArrayList<>();
        List<String> limitations = new ArrayList<>();

        // 1. Объём: прохождения, ответы, покрытие вопросов, период.
        StringBuilder volume = new StringBuilder("За ")
                .append(period(data.periodStart(), data.periodEnd()))
                .append(": прохождений ").append(data.instances())
                .append(" (завершено ").append(data.completed())
                .append("), ответов ").append(data.answers())
                .append(", вопросов с ответами ").append(data.answeredQuestions())
                .append(" из ").append(data.totalQuestions())
                .append('.');

        summary.add(volume.toString());

        // 2. Средние и доли по вопросам этого пациента.
        List<String> observations = observations(data.questions());

        for (String observation : observations) {

            if (summary.size() >= MAX_SUMMARY_SENTENCES - 1) {
                break;
            }

            summary.add(observation);
        }

        // 3. «Было → стало» по ключевым вопросам и пропуски.
        int rows = 0;
        boolean compared = false;

        for (PatientSurveyFacts.QuestionTrend trend : data.questions()) {

            if (trend.halves() == null) {
                continue;
            }

            compared = true;

            if (rows >= MAX_DYNAMICS_ROWS) {
                continue;
            }

            dynamics.add(trendRow(trend));
            rows++;
        }

        if (!compared) {
            dynamics.add("Сравнивать полупериоды нечего: в одной из половин меньше "
                    + PatientSurveyFacts.MIN_GROUP_ANSWERS + " ответов или период занимает один день.");
            limitations.add("Полупериоды не сравнены: в одной из половин меньше "
                    + PatientSurveyFacts.MIN_GROUP_ANSWERS + " ответов или период занимает один день.");
        } else if (summary.size() < MAX_SUMMARY_SENTENCES - 1) {
            summary.add("Заметнее всего — " + highlight(data.questions()));
        }

        String missed = missed(data.questions());

        if (missed != null) {
            dynamics.add(missed);
        }

        // 4. Совпадения по дням и связь с заболеваниями — уже посчитанные
        // средние, а не догадки.
        Map<String, String> texts = new LinkedHashMap<>();

        for (PatientSurveyFacts.QuestionTrend trend : data.questions()) {
            texts.put(trend.questionCode(), trend.questionText());
        }

        for (PatientSurveyFacts.Coincidence coincidence : data.coincidences()) {

            if (patterns.size() >= MAX_PATTERNS) {
                break;
            }

            patterns.add(coincidenceRow(coincidence, texts));
        }

        for (PatientSurveyFacts.DiseaseLink link : data.diseaseLinks()) {

            if (patterns.size() >= MAX_PATTERNS) {
                break;
            }

            patterns.add("При заболевании «" + safe(link.disease()) + "» среднее по "
                    + label(link.questionCode(), texts.get(link.questionCode())) + " — "
                    + number(link.average()) + " (" + link.answers() + " отв.).");
        }

        // 5. Ограничения этого пациента.
        if (data.answers() < FEW_ANSWERS) {
            limitations.add("Мало данных: ответов " + data.answers()
                    + " — выводы предварительные.");
        }

        if (data.periodStart() != null && data.periodStart().equals(data.periodEnd())) {
            limitations.add("Все ответы в один день: динамику по дням оценить нельзя.");
        }

        if (data.coincidences().isEmpty() && data.diseaseLinks().isEmpty()) {
            limitations.add("Связи не посчитаны: нужны дни и с «Да», и без «Да» "
                    + "и числовые ответы в обеих группах.");
        }

        List<String> caveats = caveats(limitations);

        String summaryText = sentence(summary);
        String dynamicsText = sentence(dynamics);

        return assemble(summaryText, dynamicsText, patterns, caveats, model, generatedAt);
    }

    // ── Разбор пациента по всем опросам ─────────────────────────────

    /**
     * Разбор по всем опросам одного пациента из его фактов
     * ({@link PatientAllSurveysFacts}) — последняя ступень общего разбора
     * пациента, если модель не дала текста.
     *
     * <p>Отличие от {@link #forPatient} — в том, что вопрос подписывается
     * названием опроса: код {@code Q2} в двух опросах означает разные вопросы,
     * и без названия текст разбора вводил бы в заблуждение.
     *
     * <p>Ответ раскладывается по тем же блокам, что и ответ модели:
     * {@code summary/overview} — объём и самые заметные числа; {@code
     * patterns/facts} — только посчитанные факты (средние, «было → стало»,
     * совпадения, средние при заболевании); {@code correlations/hypotheses} —
     * те же связи, переформулированные как осторожные предположения с меткой
     * «Предположение:»; {@code caveats} — ограничения. {@code dynamics} с
     * «было → стало» остаётся для старых клиентов, markdown собирается с
     * заголовками нового контракта.
     *
     * @param facts       факты по всем опросам пациента;
     * @param model       имя модели для поля {@code model} ответа API;
     * @param generatedAt когда разбор собран
     */
    public static SurveyAiAnalysisDto forPatientSurveys(
            PatientAllSurveysFacts.Facts facts,
            String model,
            Instant generatedAt
    ) {

        PatientAllSurveysFacts.Facts data = facts == null
                ? PatientAllSurveysFacts.Facts.empty()
                : facts;

        List<String> summary = new ArrayList<>();
        List<String> dynamics = new ArrayList<>();
        List<String> limitations = new ArrayList<>();

        // 1. Объём по всем опросам: без него числа ниже не с чем соотнести.
        summary.add("За " + period(data.periodStart(), data.periodEnd())
                + ": опросов с ответами " + data.surveysCount()
                + ", прохождений " + data.instances()
                + " (завершено " + data.completed() + ")"
                + ", ответов " + data.answers()
                + ", вопросов с ответами " + data.answeredQuestions() + ".");

        // 2. Наблюдения с числами — по разным опросам, а не по одному.
        for (String observation : observations(data)) {

            if (summary.size() >= MAX_SUMMARY_SENTENCES - 1) {
                break;
            }

            summary.add(observation);
        }

        // 3. «Было → стало» по ключевым вопросам и пропуски.
        int rows = 0;
        boolean compared = false;

        for (PatientAllSurveysFacts.SurveyInsight survey : data.surveys()) {

            for (PatientSurveyFacts.QuestionTrend trend : survey.facts().questions()) {

                if (trend.halves() == null) {
                    continue;
                }

                compared = true;

                if (rows >= MAX_DYNAMICS_ROWS) {
                    continue;
                }

                dynamics.add(surveyTrendRow(survey.titleLabel(), trend));
                rows++;
            }
        }

        if (!compared) {
            dynamics.add("Сравнивать полупериоды нечего: в одной из половин меньше "
                    + PatientSurveyFacts.MIN_GROUP_ANSWERS
                    + " ответов или период занимает один день.");
            limitations.add("Полупериоды не сравнены: в одной из половин меньше "
                    + PatientSurveyFacts.MIN_GROUP_ANSWERS
                    + " ответов или период занимает один день.");
        } else if (summary.size() < MAX_SUMMARY_SENTENCES - 1) {
            summary.add("Заметнее всего — " + surveyHighlight(data));
        }

        String missed = surveyMissed(data);

        if (missed != null) {
            dynamics.add(missed);
        }

        // 4. Факты: только уже посчитанные числа. Совпадения между опросами и
        // связь с заболеваниями — не догадки, а средние, поэтому они здесь.
        List<String> factLines = surveyFacts(data);

        // 5. Предположения: осторожная трактовка тех же связей. Причинность
        // по одному пациенту не доказывается — так и написано.
        List<String> hypothesisLines = surveyHypotheses(data);

        // 6. Ограничения этого пациента.
        if (data.answers() < FEW_ANSWERS) {
            limitations.add("Мало данных: ответов " + data.answers()
                    + " — выводы предварительные.");
        }

        if (data.periodStart() != null && data.periodStart().equals(data.periodEnd())) {
            limitations.add("Все ответы в один день: динамику по дням оценить нельзя.");
        }

        if (data.coincidences().isEmpty() && data.diseaseLinks().isEmpty()) {
            limitations.add("Связи не посчитаны: нужны дни и с «Да», и без «Да» "
                    + "в одном опросе и числовые ответы в другом в те же дни.");
        }

        List<String> caveats = caveats(limitations);

        String summaryText = sentence(summary);
        String dynamicsText = sentence(dynamics);

        return assemble(
                summaryText, dynamicsText, factLines, hypothesisLines, caveats,
                model, generatedAt, true);
    }

    /**
     * Конкретные факты общего разбора пациента: средние, доли «Да»,
     * «было → стало», совпадения между опросами и средние при заболевании.
     * Только числа — ни одного предположения.
     */
    private static List<String> surveyFacts(PatientAllSurveysFacts.Facts data) {

        List<String> facts = new ArrayList<>();

        for (PatientAllSurveysFacts.SurveyInsight survey : data.surveys()) {

            for (PatientSurveyFacts.QuestionTrend trend : survey.facts().questions()) {

                if (facts.size() >= MAX_FACTS) {
                    return List.copyOf(facts);
                }

                String name = "«" + safe(survey.titleLabel()) + "» " + trend.questionCode();

                if (SurveyFacts.KIND_AVERAGE.equals(trend.kind()) && trend.average() != null) {
                    facts.add("Среднее по " + name + " — " + number(trend.average())
                            + " (" + trend.answers() + " отв.).");
                } else if (SurveyFacts.KIND_YES_SHARE.equals(trend.kind())
                        && trend.yesShare() != null) {
                    facts.add("Доля «Да» по " + name + " — " + number(trend.yesShare())
                            + "% (" + trend.answers() + " отв.).");
                }

                if (facts.size() < MAX_FACTS && trend.halves() != null) {
                    facts.add(surveyTrendRow(survey.titleLabel(), trend));
                }
            }
        }

        for (PatientAllSurveysFacts.CrossCoincidence coincidence : data.coincidences()) {

            if (facts.size() >= MAX_FACTS) {
                return List.copyOf(facts);
            }

            facts.add(surveyCoincidenceRow(coincidence));
        }

        for (PatientAllSurveysFacts.DiseaseLink link : data.diseaseLinks()) {

            if (facts.size() >= MAX_FACTS) {
                return List.copyOf(facts);
            }

            facts.add("При заболевании «" + safe(link.disease()) + "» среднее по "
                    + link.questionCode() + " в опросе «" + safe(link.survey()) + "» — "
                    + number(link.average()) + " (" + link.answers() + " отв.).");
        }

        return List.copyOf(facts);
    }

    /**
     * Предположения общего разбора пациента: осторожная трактовка
     * посчитанных связей.
     *
     * <p>Каждый пункт начинается с «Предположение:» — это контракт поля
     * {@code hypotheses}: врач должен видеть, где факт, а где догадка. Текст
     * прямо говорит, что причинность по одному пациенту не доказана.
     */
    private static List<String> surveyHypotheses(PatientAllSurveysFacts.Facts data) {

        List<String> result = new ArrayList<>();

        for (PatientAllSurveysFacts.CrossCoincidence coincidence : data.coincidences()) {

            if (result.size() >= MAX_HYPOTHESES) {
                break;
            }

            result.add(PatientAiAnalysisDto.HYPOTHESIS_PREFIX
                    + "состояния в опросах «" + safe(coincidence.yesSurvey()) + "» и «"
                    + safe(coincidence.numericSurvey()) + "» могут быть связаны: в дни с «Да» по "
                    + coincidence.yesQuestionCode() + " среднее по "
                    + coincidence.numericQuestionCode() + " " + direction(coincidence.delta())
                    + " (" + number(coincidence.withAverage()) + " против "
                    + number(coincidence.otherAverage()) + "); по одному пациенту причинность "
                    + "не доказана.");
        }

        for (PatientAllSurveysFacts.DiseaseLink link : data.diseaseLinks()) {

            if (result.size() >= MAX_HYPOTHESES) {
                break;
            }

            result.add(PatientAiAnalysisDto.HYPOTHESIS_PREFIX
                    + "заболевание «" + safe(link.disease()) + "» может влиять на "
                    + link.questionCode() + " в опросе «" + safe(link.survey()) + "»: среднее — "
                    + number(link.average()) + ", но сравнивать не с чем — в разборе один "
                    + "пациент.");
        }

        return List.copyOf(result);
    }

    /**
     * Наблюдения по вопросам разных опросов: среднее по шкалам и доля «Да».
     * Больше двух не печатается — сводка это 2–4 предложения, а не отчёт по
     * всем анкетам.
     */
    private static List<String> observations(PatientAllSurveysFacts.Facts data) {

        List<String> result = new ArrayList<>();

        for (PatientAllSurveysFacts.SurveyInsight survey : data.surveys()) {

            for (PatientSurveyFacts.QuestionTrend trend : survey.facts().questions()) {

                if (result.size() >= 2) {
                    return result;
                }

                if (SurveyFacts.KIND_AVERAGE.equals(trend.kind()) && trend.average() != null) {
                    result.add("Среднее по " + trend.questionCode() + " в опросе «"
                            + safe(survey.titleLabel()) + "» — " + number(trend.average())
                            + " (" + trend.answers() + " отв.).");
                } else if (SurveyFacts.KIND_YES_SHARE.equals(trend.kind())
                        && trend.yesShare() != null) {
                    result.add("Доля «Да» по " + trend.questionCode() + " в опросе «"
                            + safe(survey.titleLabel()) + "» — " + number(trend.yesShare())
                            + "% (" + trend.answers() + " отв.).");
                }
            }
        }

        return result;
    }

    /** Строка «было → стало» с названием опроса. */
    private static String surveyTrendRow(String survey, PatientSurveyFacts.QuestionTrend trend) {

        SurveyFacts.Halves halves = trend.halves();

        StringBuilder out = new StringBuilder("«").append(safe(survey)).append("» ")
                .append(trend.questionCode()).append(": ");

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

        return out.append(", ").append(halves.direction()).append('.').toString();
    }

    /** Самое заметное изменение среди всех опросов — в сводку. */
    private static String surveyHighlight(PatientAllSurveysFacts.Facts data) {

        PatientSurveyFacts.QuestionTrend bestTrend = null;
        String bestSurvey = null;
        double bestDelta = 0;

        for (PatientAllSurveysFacts.SurveyInsight survey : data.surveys()) {

            for (PatientSurveyFacts.QuestionTrend trend : survey.facts().questions()) {

                SurveyFacts.Halves halves = trend.halves();

                if (halves == null) {
                    continue;
                }

                Double delta = halves.delta();

                double magnitude = delta == null ? 0 : Math.abs(delta);

                if (bestTrend == null || magnitude > bestDelta) {
                    bestTrend = trend;
                    bestSurvey = survey.titleLabel();
                    bestDelta = magnitude;
                }
            }
        }

        if (bestTrend == null) {
            return "изменения по вопросам ровные.";
        }

        SurveyFacts.Halves halves = bestTrend.halves();

        return "«" + safe(bestSurvey) + "» " + bestTrend.questionCode()
                + " (" + halves.direction()
                + (halves.delta() == null ? "" : ", дельта " + signed(halves.delta())) + ").";
    }

    /** «Пропущено 2 ответа: «Опрос» Q1, …», {@code null} — пропусков нет. */
    private static String surveyMissed(PatientAllSurveysFacts.Facts data) {

        List<String> parts = new ArrayList<>();

        for (PatientAllSurveysFacts.SurveyInsight survey : data.surveys()) {

            for (PatientSurveyFacts.QuestionTrend trend : survey.facts().questions()) {

                if (trend.missed() <= 0) {
                    continue;
                }

                parts.add("«" + safe(survey.titleLabel()) + "» " + trend.questionCode()
                        + " — " + trend.missed());

                if (parts.size() >= 3) {
                    return "Пропущено без ответа (ветвление или не задан): "
                            + String.join(", ", parts) + ".";
                }
            }
        }

        if (parts.isEmpty()) {
            return null;
        }

        return "Пропущено без ответа (ветвление или не задан): "
                + String.join(", ", parts) + ".";
    }

    /** Совпадение между опросами: «в дни с «Да» в одном — выше среднее в другом». */
    private static String surveyCoincidenceRow(PatientAllSurveysFacts.CrossCoincidence coincidence) {

        return "В дни с «Да» по " + coincidence.yesQuestionCode() + " в опросе «"
                + safe(coincidence.yesSurvey()) + "» среднее по "
                + coincidence.numericQuestionCode() + " в опросе «"
                + safe(coincidence.numericSurvey()) + "» " + direction(coincidence.delta())
                + " (" + number(coincidence.withAverage()) + " против "
                + number(coincidence.otherAverage()) + ", дней "
                + coincidence.withAnswers() + " и " + coincidence.otherAnswers() + ").";
    }

    /** «выше на 1.2», «ниже на 0.4», «такое же» — из разницы средних. */
    private static String direction(double delta) {

        double rounded = Math.round(delta * 10d) / 10d;

        if (rounded > 0) {
            return "выше на " + number(rounded);
        }

        if (rounded < 0) {
            return "ниже на " + number(Math.abs(rounded));
        }

        return "такое же";
    }

    // ── Наблюдения с числами ────────────────────────────────────────

    /** Объём данных по всем пациентам: период, ответы, респонденты, прохождения. */
    private static String volume(SurveyFacts.Facts data, SurveyUsageAnalyticsDto usage) {

        StringBuilder out = new StringBuilder("За ")
                .append(period(data.periodStart(), data.periodEnd()))
                .append(": ответов ").append(data.answers())
                .append(", респондентов ").append(data.respondents())
                .append(", вопросов с ответами ").append(data.answeredQuestions());

        SurveyUsageAnalyticsDto.Totals totals = usage == null ? null : usage.totals();

        if (totals != null) {
            out.append("; прохождений ").append(totals.instances())
                    .append(", завершено ").append(totals.completed());
        }

        return out.append('.').toString();
    }

    /**
     * Наблюдения по вопросам для общего разбора: средние по шкалам и самые
     * частые варианты. Ровно то, что модель должна была назвать числами.
     */
    private static List<String> observations(SurveyUsageAnalyticsDto usage) {

        List<String> result = new ArrayList<>();

        if (usage == null || usage.questions() == null) {
            return result;
        }

        for (SurveyUsageAnalyticsDto.QuestionUsage question : usage.questions()) {

            if (result.size() >= 2) {
                break;
            }

            if (question == null || question.answered() <= 0) {
                continue;
            }

            String name = label(null, question.text());

            if (question.stats() != null) {
                result.add("Среднее по " + name + " — " + number(question.stats().average())
                        + " (" + question.stats().answered() + " отв.).");
                continue;
            }

            String top = topVariant(question);

            if (top != null) {
                result.add("Самый частый вариант по " + name + " — " + top + ".");
            }
        }

        return result;
    }

    /** Самый частый вариант вопроса: «Да» — 75% (3 из 4). */
    private static String topVariant(SurveyUsageAnalyticsDto.QuestionUsage question) {

        if (question.distribution() == null || question.distribution().isEmpty()) {
            return null;
        }

        SurveyUsageAnalyticsDto.DistributionEntry best = null;
        int total = 0;

        for (SurveyUsageAnalyticsDto.DistributionEntry entry : question.distribution()) {

            if (entry == null) {
                continue;
            }

            total += entry.count();

            if (best == null || entry.count() > best.count()) {
                best = entry;
            }
        }

        if (best == null || total == 0) {
            return null;
        }

        return "«" + safe(best.label()) + "» — " + number(best.percent())
                + "% (" + best.count() + " из " + total + ")";
    }

    /**
     * Наблюдения по вопросам пациента: средние и доли «Да».
     *
     * <p>Печатаются не больше двух: сводка — это 2–4 предложения, а не отчёт
     * по всей анкете. Вопросы идут в порядке анкеты, то есть в том же, в
     * котором их видит врач.
     */
    private static List<String> observations(List<PatientSurveyFacts.QuestionTrend> questions) {

        List<String> result = new ArrayList<>();

        for (PatientSurveyFacts.QuestionTrend trend : questions) {

            if (result.size() >= 2) {
                break;
            }

            String name = label(trend.questionCode(), trend.questionText());

            if (SurveyFacts.KIND_AVERAGE.equals(trend.kind()) && trend.average() != null) {
                result.add("Среднее по " + name + " — " + number(trend.average())
                        + " (" + trend.answers() + " отв.).");
            } else if (SurveyFacts.KIND_YES_SHARE.equals(trend.kind()) && trend.yesShare() != null) {
                result.add("Доля «Да» по " + name + " — " + number(trend.yesShare())
                        + "% (" + trend.answers() + " отв.).");
            }
        }

        return result;
    }

    // ── «Было → стало» ──────────────────────────────────────────────

    /** Строка общего разбора: «среднее 3.5 → 5.5, дельта +2, рост». */
    private static String halvesRow(SurveyFacts.Halves halves, Map<String, String> texts) {

        String name = label(halves.questionCode(), texts.get(halves.questionCode()));

        StringBuilder out = new StringBuilder(name).append(": ");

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

        out.append(", ").append(halves.direction());

        if (!SurveyFacts.KIND_COUNTS.equals(halves.kind())) {
            out.append("; ответов ").append(halves.firstAnswers())
                    .append(" → ").append(halves.secondAnswers());
        }

        return out.append('.').toString();
    }

    /** Сводка «самое заметное изменение» по общему разбору. */
    private static String halvesHighlight(SurveyFacts.Halves halves, Map<String, String> texts) {

        String name = label(halves.questionCode(), texts.get(halves.questionCode()));

        Double delta = halves.delta();

        String change = delta == null ? halves.direction() : halves.direction() + ", дельта " + signed(delta);

        return name + " (" + change + ").";
    }

    /** Строка по пациенту: «среднее 3.5 → 5.5, дельта +2, рост; пропущено 1». */
    private static String trendRow(PatientSurveyFacts.QuestionTrend trend) {

        SurveyFacts.Halves halves = trend.halves();

        String name = label(trend.questionCode(), trend.questionText());

        StringBuilder out = new StringBuilder(name).append(": ");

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

        out.append(", ").append(halves.direction()).append('.');

        return out.toString();
    }

    /** Самое заметное изменение у пациента — в сводку, а не только в динамику. */
    private static String highlight(List<PatientSurveyFacts.QuestionTrend> questions) {

        PatientSurveyFacts.QuestionTrend best = null;
        double bestDelta = 0;

        for (PatientSurveyFacts.QuestionTrend trend : questions) {

            SurveyFacts.Halves halves = trend.halves();

            if (halves == null) {
                continue;
            }

            Double delta = halves.delta();

            double magnitude = delta == null ? 0 : Math.abs(delta);

            if (best == null || magnitude > bestDelta) {
                best = trend;
                bestDelta = magnitude;
            }
        }

        if (best == null) {
            return "изменения по вопросам ровные.";
        }

        SurveyFacts.Halves halves = best.halves();

        return label(best.questionCode(), best.questionText())
                + " (" + halves.direction()
                + (halves.delta() == null ? "" : ", дельта " + signed(halves.delta())) + ").";
    }

    /** «Пропущено 2 ответа: вопрос «…»», {@code null} — пропусков нет. */
    private static String missed(List<PatientSurveyFacts.QuestionTrend> questions) {

        List<String> parts = new ArrayList<>();

        for (PatientSurveyFacts.QuestionTrend trend : questions) {

            if (trend.missed() <= 0) {
                continue;
            }

            parts.add(label(trend.questionCode(), trend.questionText()) + " — " + trend.missed());

            if (parts.size() >= 3) {
                break;
            }
        }

        if (parts.isEmpty()) {
            return null;
        }

        return "Пропущено без ответа (ветвление или не задан): " + String.join(", ", parts) + ".";
    }

    // ── Связи ───────────────────────────────────────────────────────

    /** Пункты по связям общего разбора: возраст, заболевания. */
    private static List<String> linkPatterns(SurveyFacts.Facts data, Map<String, String> texts) {

        List<String> patterns = new ArrayList<>();

        for (SurveyFacts.GroupStat stat : data.ageLinks()) {

            if (patterns.size() >= MAX_PATTERNS) {
                break;
            }

            patterns.add("Среднее по " + label(stat.questionCode(), texts.get(stat.questionCode()))
                    + " в возрастной группе «" + safe(stat.groupLabel()) + "» — "
                    + number(stat.average()) + " (" + stat.answers() + " отв.).");
        }

        for (SurveyFacts.GroupStat stat : data.diseaseLinks()) {

            if (patterns.size() >= MAX_PATTERNS) {
                break;
            }

            patterns.add("Среднее по " + label(stat.questionCode(), texts.get(stat.questionCode()))
                    + " в группе «" + safe(stat.groupLabel()) + "» — "
                    + number(stat.average()) + " (" + stat.answers() + " отв.).");
        }

        return patterns;
    }

    /** Совпадение по дням: «в дни с «Да» выше на 1.2». */
    private static String coincidenceRow(
            PatientSurveyFacts.Coincidence coincidence,
            Map<String, String> texts
    ) {

        return "В дни с «Да» по " + label(coincidence.yesQuestionCode(), texts.get(coincidence.yesQuestionCode()))
                + " среднее по " + label(coincidence.numericQuestionCode(),
                texts.get(coincidence.numericQuestionCode()))
                + " " + direction(coincidence.delta())
                + " (" + number(coincidence.withAverage()) + " против "
                + number(coincidence.otherAverage()) + ", ответов "
                + coincidence.withAnswers() + " и " + coincidence.otherAnswers() + ").";
    }

    // ── Сборка ──────────────────────────────────────────────────────

    /** Caveats: автоматический разбор, до двух ограничений, медицинская оговорка. */
    private static List<String> caveats(List<String> limitations) {

        List<String> result = new ArrayList<>();
        result.add(AUTO_CAVEAT);

        for (String limitation : limitations) {

            if (result.size() >= MAX_CAVEATS - 1) {
                break;
            }

            if (limitation == null || limitation.isBlank() || result.contains(limitation)) {
                continue;
            }

            result.add(limitation);
        }

        result.add(MEDICAL_CAVEAT);

        return result;
    }

    /** Предложения в один абзац: {@code summary} и {@code dynamics} — сплошной текст. */
    private static String sentence(List<String> sentences) {

        List<String> cleaned = new ArrayList<>();

        for (String value : sentences) {

            if (value != null && !value.isBlank()) {
                cleaned.add(value.strip());
            }
        }

        String text = String.join(" ", cleaned);

        return text.length() > SurveyAiAnalysisService.MAX_TEXT_FIELD_LENGTH
                ? text.substring(0, SurveyAiAnalysisService.MAX_TEXT_FIELD_LENGTH)
                : text;
    }

    private static SurveyAiAnalysisDto assemble(
            String summary,
            String dynamics,
            List<String> patterns,
            List<String> caveats,
            String model,
            Instant generatedAt
    ) {
        return assemble(summary, dynamics, patterns, List.of(), caveats, model, generatedAt, false);
    }

    /**
     * Сборка разбора из фактов.
     *
     * @param patterns    факты ({@code patterns} — прежнее имя поля);
     * @param hypotheses  предположения ({@code correlations} — прежнее имя);
     * @param structured  {@code true} — markdown с заголовками нового контракта
     *                    («Общая картина / Факты / Предположения»), иначе
     *                    прежние («Кратко / Закономерности / Возможные связи»).
     */
    private static SurveyAiAnalysisDto assemble(
            String summary,
            String dynamics,
            List<String> patterns,
            List<String> hypotheses,
            List<String> caveats,
            String model,
            Instant generatedAt,
            boolean structured
    ) {

        OffsetDateTime generated = generatedAt == null
                ? OffsetDateTime.now()
                : OffsetDateTime.ofInstant(generatedAt, ZoneOffset.UTC);

        String dynamicsText = dynamics == null || dynamics.isBlank() ? null : dynamics;

        String markdown = structured
                ? SurveyAiAnalysisService.markdownStructured(summary, patterns, hypotheses, caveats)
                : SurveyAiAnalysisService.markdown(
                        summary, dynamicsText, patterns, hypotheses, caveats);

        return new SurveyAiAnalysisDto(
                generated,
                model,
                summary,
                dynamicsText,
                patterns,
                hypotheses,
                caveats,
                markdown
        );
    }

    // ── Мелочи ──────────────────────────────────────────────────────

    /** Коды вопросов → тексты: в тексте разбора врач видит вопрос, а не «Q3». */
    private static Map<String, String> questionTexts(List<QuestionRow> questions) {

        Map<String, String> result = new LinkedHashMap<>();

        if (questions == null) {
            return result;
        }

        for (QuestionRow question : questions) {

            if (question == null || question.questionCode() == null) {
                continue;
            }

            result.put(question.questionCode(), question.text());
        }

        return result;
    }

    /**
     * Подпись вопроса: «текст вопроса», если он есть, иначе код.
     *
     * <p>Текст обрезается: вопрос из пятидесяти слов в предложении сводки
     * нечитаем, а смысл теряется не в нём, а в числах.
     */
    private static String label(String code, String text) {

        if (text != null && !text.isBlank()) {

            String trimmed = text.strip().replaceAll("\\s+", " ");

            if (trimmed.length() > MAX_QUESTION_LABEL) {
                trimmed = trimmed.substring(0, MAX_QUESTION_LABEL).strip() + "…";
            }

            return "«" + trimmed + "»";
        }

        return "вопрос " + safe(code);
    }

    private static String safe(String value) {
        return value == null || value.isBlank() ? "—" : value.strip();
    }

    /**
     * Период словами: «02–10 ноября», «09.11.2026–10.12.2026».
     *
     * <p>Названия месяцев захардкожены: {@code Locale}-зависимый формат в
     * разборе дал бы «Nov 2» на английской машине, а текст разбора — всегда
     * русский.
     */
    static String period(LocalDate start, LocalDate end) {

        if (start == null) {
            return "период неизвестен";
        }

        if (end == null || end.isBefore(start) || end.equals(start)) {
            return start.getDayOfMonth() + " " + MONTHS[start.getMonthValue() - 1];
        }

        if (start.getYear() == end.getYear() && start.getMonth() == end.getMonth()) {
            return String.format(Locale.ROOT, "%02d–%02d %s",
                    start.getDayOfMonth(),
                    end.getDayOfMonth(),
                    MONTHS[start.getMonthValue() - 1]);
        }

        return String.format(Locale.ROOT, "%02d.%02d.%d–%02d.%02d.%d",
                start.getDayOfMonth(), start.getMonthValue(), start.getYear(),
                end.getDayOfMonth(), end.getMonthValue(), end.getYear());
    }

    /** Число без «.0»: «4.1», «4», «−0.4» — как в промпте и в UI. */
    static String number(double value) {

        double rounded = Math.round(value * 10d) / 10d;

        if (rounded == Math.rint(rounded)) {
            return Long.toString((long) rounded);
        }

        return String.valueOf(rounded);
    }

    /** Число со знаком «+» у роста: дельта читается однозначно. */
    static String signed(double value) {

        double rounded = Math.round(value * 10d) / 10d;

        if (rounded == 0) {
            return "0";
        }

        return rounded > 0 ? "+" + number(rounded) : number(rounded);
    }

    /** Число, которого может не быть: среднее по пустой половине. */
    private static String number(Double value) {
        return value == null ? "—" : number(value.doubleValue());
    }
}
