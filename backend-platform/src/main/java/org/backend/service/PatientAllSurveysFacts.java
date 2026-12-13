package org.backend.service;

import org.backend.repository.SurveyAnalyticsRepository.PatientAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientInstanceRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientSurveyAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientSurveyInstanceRow;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;
import org.backend.security.CryptoService;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Факты по <b>всем опросам одного пациента</b> для общего ИИ-разбора пациента
 * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
 *
 * <h2>Чем отличается от {@link PatientSurveyFacts}</h2>
 *
 * <p>{@link PatientSurveyFacts} описывает <b>один опрос</b>: его вопросы, его
 * дни, совпадения внутри него. Здесь задача другая — картина пациента целиком,
 * когда он проходил разные опросы. Поэтому:
 *
 * <ul>
 *   <li><b>опросов много:</b> факты собираются по каждому опросу с ответами
 *       (название, объём, период) и по всем сразу (суммарный объём, общий
 *       период);</li>
 *   <li><b>совпадения — между опросами:</b> «в дни, когда в опросе «Дневник
 *       боли» головная боль = «Да», в опросе «Сон и усталость» усталость в
 *       среднем выше на 1,2 балла». Это то, чего не видно ни в одном разборе
 *       по отдельному опросу; пары внутри одного опроса считает
 *       {@link PatientSurveyFacts} (второй раз они здесь не повторяются);</li>
 *   <li><b>дни с несколькими опросами:</b> сколько дней пациент отвечал сразу
 *       в двух и более опросах — контекст, без которого «в один день» не
 *       проверить;</li>
 *   <li><b>пропуски — по версии вопроса:</b> «вопрос не отвечен в
 *       прохождении» считается по прохождениям той версии, к которой
 *       относится вопрос (ветвление, адаптивный набор, опрос заброшен);</li>
 *   <li><b>связь с заболеваниями/возрастом:</b> заболевания и возраст — одно
 *       свойство человека, а не опроса, поэтому профиль считается один раз
 *       ({@link PatientSurveyFacts#profile}) и печатается рядом со средними
 *       числовых вопросов по каждому опросу.</li>
 * </ul>
 *
 * <h2>Почему расчёт по опросу переиспользует {@link PatientSurveyFacts}</h2>
 *
 * <p>Динамика по дням, «было → стало», пропуски, тренд, распределения и доля
 * «Да» — уже проверенные правила одного опроса. Второй копии этих формул в
 * проекте быть не должно: расхождение в порогах дало бы два разных ответа на
 * один и тот же вопрос. Поэтому на каждый опрос вызывается
 * {@link PatientSurveyFacts#build}, а этот класс складывает результаты и
 * добавляет то, что видно только на нескольких опросах (совпадения между ними,
 * дни-пересечения, суммарный объём).
 *
 * <h2>Что не уходит в промпт</h2>
 *
 * <p>ФИО, e-mail, телефон, идентификаторы и свободные текстовые ответы: в
 * {@link Facts} их нет. Свободный ответ не становится ни распределением, ни
 * долей «Да» — у вопросов без вариантов подписей нет (см.
 * {@link SurveyAnswerValues#DISTRIBUTION_TYPES}).
 *
 * <h2>Ограничения объёма</h2>
 *
 * <p>Печатаются не все опросы и вопросы (см. {@link #MAX_SURVEYS}): у пациента
 * с десятком опросов промпт рос бы линейно по анкете. Считаются при этом все —
 * счётчики в {@link Facts} полные, ограничение только на печать
 * ({@link PatientAllSurveysPromptBuilder}).
 *
 * <p>Класс без Spring и без состояния — покрыт unit-тестами
 * ({@code PatientAllSurveysFactsTest}).
 */
public final class PatientAllSurveysFacts {

    /** Сколько опросов печатается в промпте (считаются все). */
    public static final int MAX_SURVEYS = 5;

    /** Сколько совпадений между опросами печатается. */
    public static final int MAX_CROSS_COINCIDENCES = 6;

    /** Сколько дней-пересечений печатается. */
    public static final int MAX_OVERLAP_DAYS = 6;

    /** Сколько связей «заболевание → среднее» печатается. */
    public static final int MAX_DISEASE_LINKS = PatientSurveyFacts.MAX_DISEASE_LINKS;

    /** Сколько вопросов одного опроса попадает в факты. */
    public static final int MAX_QUESTIONS_PER_SURVEY = PatientSurveyFacts.MAX_QUESTIONS;

    private PatientAllSurveysFacts() {
    }

    /**
     * Факты по всем опросам пациента.
     *
     * @param answers   последние ответы пациента по всем опросам
     *                  ({@code findPatientSurveyAnswers});
     * @param instances прохождения пациента по всем опросам
     *                  ({@code findPatientSurveyInstances});
     * @param surveys   опросы, которые нужно разобрать: название, последняя
     *                  опубликованная версия и её вопросы; опрос без ответов
     *                  пациента пропускается;
     * @param birthday  дата рождения; {@code null} — нет;
     * @param profile   строка профиля (значения как в БД); {@code null} — нет;
     * @param diseases  заболевания пациента (значения как в БД);
     * @param today     сегодня в зоне расписания;
     * @param zone      зона расписания — по ней считается день ответа;
     * @param crypto    ключ приложения; {@code null} — без расшифровки
     */
    public static Facts build(
            List<PatientSurveyAnswerRow> answers,
            List<PatientSurveyInstanceRow> instances,
            List<SurveyDefinition> surveys,
            PatientBirthdayRow birthday,
            PatientProfileRow profile,
            List<PatientDiseaseRow> diseases,
            LocalDate today,
            ZoneId zone,
            CryptoService crypto
    ) {

        Map<UUID, List<PatientSurveyAnswerRow>> answersBySurvey = new LinkedHashMap<>();

        for (PatientSurveyAnswerRow row : answers == null ? List.<PatientSurveyAnswerRow>of() : answers) {

            if (row == null || row.templateId() == null) {
                continue;
            }

            answersBySurvey.computeIfAbsent(row.templateId(), ignored -> new ArrayList<>()).add(row);
        }

        Map<UUID, List<PatientSurveyInstanceRow>> instancesBySurvey = new LinkedHashMap<>();

        for (PatientSurveyInstanceRow row
                : instances == null ? List.<PatientSurveyInstanceRow>of() : instances) {

            if (row == null || row.templateId() == null) {
                continue;
            }

            instancesBySurvey.computeIfAbsent(row.templateId(), ignored -> new ArrayList<>()).add(row);
        }

        PatientSurveyFacts.PatientProfile patient =
                PatientSurveyFacts.profile(birthday, profile, diseases, today, crypto);

        List<SurveyInsight> insights = new ArrayList<>();

        for (SurveyDefinition survey : surveys == null ? List.<SurveyDefinition>of() : surveys) {

            if (survey == null || survey.templateId() == null) {
                continue;
            }

            List<PatientSurveyAnswerRow> rows = answersBySurvey.get(survey.templateId());

            if (rows == null || rows.isEmpty()) {
                continue;
            }

            PatientSurveyFacts.Facts facts = PatientSurveyFacts.build(
                    questions(survey, rows),
                    answerRows(rows),
                    instanceRows(instancesBySurvey.get(survey.templateId())),
                    survey.publishedVersionId(),
                    birthday,
                    profile,
                    diseases,
                    today,
                    zone,
                    crypto
            );

            if (facts.isEmpty()) {
                continue;
            }

            insights.add(new SurveyInsight(survey.templateId(), survey.title(), facts));
        }

        /*
         * Свежие опросы первыми: разбор открывают, чтобы увидеть, что
         * происходит сейчас. При равном последнем дне порядок — по названию,
         * чтобы ответ модели не зависел от порядка строк в БД.
         */
        insights.sort(Comparator
                .comparing(PatientAllSurveysFacts::lastDay,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(SurveyInsight::titleLabel));

        int instanceCount = 0;
        int completed = 0;
        int answerCount = 0;
        int answeredQuestions = 0;

        LocalDate start = null;
        LocalDate end = null;

        for (SurveyInsight insight : insights) {

            instanceCount += insight.facts().instances();
            completed += insight.facts().completed();
            answerCount += insight.facts().answers();
            answeredQuestions += insight.facts().answeredQuestions();

            start = earlier(start, insight.facts().periodStart());
            end = later(end, insight.facts().periodEnd());
        }

        return new Facts(
                patient,
                insights.size(),
                instanceCount,
                completed,
                answerCount,
                answeredQuestions,
                daysWithData(answersBySurvey, zone),
                start,
                end,
                insights,
                overlapDays(insights),
                crossCoincidences(insights),
                diseaseLinks(insights, patient)
        );
    }

    /**
     * Сколько разных дней содержат хотя бы один ответ, — компонент оценки
     * достаточности данных ({@code AiDataSufficiency}).
     *
     * <p>Считается по времени ответа в зоне расписания, а не по датам
     * прохождений: день — это когда пациент ответил, а не когда открыл анкету.
     * Ответы без времени ответа не образуют день.
     */
    private static int daysWithData(
            Map<UUID, List<PatientSurveyAnswerRow>> answersBySurvey,
            ZoneId zone
    ) {

        ZoneId answerZone = zone == null ? ZoneOffset.UTC : zone;

        Set<LocalDate> days = new LinkedHashSet<>();

        for (List<PatientSurveyAnswerRow> rows : answersBySurvey.values()) {

            for (PatientSurveyAnswerRow row : rows) {

                if (row != null && row.answeredAt() != null) {
                    days.add(row.answeredAt().atZoneSameInstant(answerZone).toLocalDate());
                }
            }
        }

        return days.size();
    }

    /** Последний день с ответами опроса — для порядка «свежие первыми». */
    private static LocalDate lastDay(SurveyInsight insight) {
        return insight.facts().periodEnd();
    }

    // ── Вопросы опроса ──────────────────────────────────────────────

    /**
     * Вопросы опроса для фактов: вопросы последней опубликованной версии плюс
     * вопросы, на которые пациент отвечал в других версиях.
     *
     * <p>Зачем объединение: ответы старой версии не должны исчезать из разбора
     * только потому, что шаблон обновили. Вопросы старой версии в
     * {@link PatientSurveyFacts} не попадают (там вход — вопросы версии), а
     * метаданные для них берутся из строки ответа (JOIN в
     * {@code findPatientSurveyAnswers}).
     */
    private static List<QuestionRow> questions(
            SurveyDefinition survey,
            List<PatientSurveyAnswerRow> rows
    ) {

        Map<UUID, QuestionRow> byId = new LinkedHashMap<>();

        for (QuestionRow question
                : survey.publishedQuestions() == null ? List.<QuestionRow>of() : survey.publishedQuestions()) {

            if (question != null && question.questionId() != null) {
                byId.put(question.questionId(), question);
            }
        }

        for (PatientSurveyAnswerRow row : rows) {

            if (row.questionId() == null || row.questionCode() == null) {
                continue;
            }

            byId.putIfAbsent(row.questionId(), new QuestionRow(
                    row.questionId(),
                    row.questionCode(),
                    row.questionOrder(),
                    row.questionText(),
                    row.questionType()
            ));
        }

        List<QuestionRow> result = new ArrayList<>(byId.values());

        result.sort(Comparator.comparingInt(QuestionRow::orderNumber));

        return result;
    }

    /** Строки ответов в форме {@link PatientSurveyFacts} (пациент там не нужен). */
    private static List<PatientAnswerRow> answerRows(List<PatientSurveyAnswerRow> rows) {

        List<PatientAnswerRow> result = new ArrayList<>(rows.size());

        for (PatientSurveyAnswerRow row : rows) {
            result.add(new PatientAnswerRow(
                    null,
                    row.questionId(),
                    row.answerKind(),
                    row.valueText(),
                    row.valueNumber(),
                    row.valueDate(),
                    row.answeredAt()
            ));
        }

        return result;
    }

    /** Строки прохождений в форме {@link PatientSurveyFacts}. */
    private static List<PatientInstanceRow> instanceRows(List<PatientSurveyInstanceRow> rows) {

        if (rows == null || rows.isEmpty()) {
            return List.of();
        }

        List<PatientInstanceRow> result = new ArrayList<>(rows.size());

        for (PatientSurveyInstanceRow row : rows) {
            result.add(new PatientInstanceRow(
                    row.instanceId(),
                    row.versionId(),
                    row.status(),
                    row.questionsTotal(),
                    row.questionsAnswered(),
                    row.startedAt(),
                    row.completedAt()
            ));
        }

        return result;
    }

    // ── Дни-пересечения ─────────────────────────────────────────────

    /**
     * Дни, в которые пациент отвечал в двух и более опросах, — «в один день
     * головная боль в одном опросе и усталость в другом». Дни одного опроса
     * сюда не входят: это не пересечение.
     */
    private static List<OverlapDay> overlapDays(List<SurveyInsight> insights) {

        Map<LocalDate, Set<String>> titlesByDay = new LinkedHashMap<>();

        for (SurveyInsight insight : insights) {

            Set<LocalDate> days = new LinkedHashSet<>();

            for (PatientSurveyFacts.QuestionTrend trend : insight.facts().questions()) {
                for (PatientSurveyFacts.DayValue day : trend.days()) {
                    days.add(day.date());
                }
            }

            for (LocalDate day : days) {
                titlesByDay.computeIfAbsent(day, ignored -> new LinkedHashSet<>())
                        .add(insight.titleLabel());
            }
        }

        List<OverlapDay> result = new ArrayList<>();

        for (Map.Entry<LocalDate, Set<String>> entry : titlesByDay.entrySet()) {

            if (entry.getValue().size() < 2) {
                continue;
            }

            result.add(new OverlapDay(entry.getKey(), List.copyOf(entry.getValue())));
        }

        result.sort(Comparator.comparing(OverlapDay::date));

        return result;
    }

    // ── Совпадения между опросами ───────────────────────────────────

    /**
     * Совпадения по дням <b>между разными опросами</b>: для каждой пары
     * «вопрос с «Да» из опроса A × числовой вопрос из опроса B» средние в дни
     * с «Да» и в остальные отвеченные дни.
     *
     * <p>Пары внутри одного опроса не считаются: их печатает разбор по одному
     * опросу ({@link PatientSurveyFacts.Coincidence}), и второй раз они только
     * дублировали бы закономерности. День, в котором на вопрос с «Да» не
     * ответили, не входит ни в одну группу: «не отвечено» — не «нет».
     */
    private static List<CrossCoincidence> crossCoincidences(List<SurveyInsight> insights) {

        List<CrossCoincidence> result = new ArrayList<>();

        for (SurveyInsight yesSurvey : insights) {

            for (PatientSurveyFacts.QuestionTrend yes : yesSurvey.facts().questions()) {

                if (!SurveyFacts.KIND_YES_SHARE.equals(yes.kind())) {
                    continue;
                }

                Map<LocalDate, Boolean> yesDays = yesDays(yes);

                if (!yesDays.containsValue(Boolean.TRUE)) {
                    continue;
                }

                for (SurveyInsight numericSurvey : insights) {

                    if (numericSurvey.templateId().equals(yesSurvey.templateId())) {
                        continue;
                    }

                    for (PatientSurveyFacts.QuestionTrend numeric
                            : numericSurvey.facts().questions()) {

                        if (result.size() >= MAX_CROSS_COINCIDENCES) {
                            return result;
                        }

                        if (!SurveyFacts.KIND_AVERAGE.equals(numeric.kind())) {
                            continue;
                        }

                        CrossCoincidence coincidence =
                                coincidence(yesSurvey, yes, yesDays, numericSurvey, numeric);

                        if (coincidence != null) {
                            result.add(coincidence);
                        }
                    }
                }
            }
        }

        return result;
    }

    /**
     * День → был ли в этот день ответ «Да». Дни, когда вопрос не отвечен или
     * ответ без подписей, в карту не попадают: обе группы совпадения должны
     * состоять из отвеченных дней.
     */
    private static Map<LocalDate, Boolean> yesDays(PatientSurveyFacts.QuestionTrend trend) {

        Map<LocalDate, Boolean> result = new LinkedHashMap<>();

        for (PatientSurveyFacts.DayValue day : trend.days()) {

            if (day.yesShare() == null) {
                continue;
            }

            result.put(day.date(), day.yesShare() > 0);
        }

        return result;
    }

    /** Одна пара «вопрос с «Да» × числовой вопрос другого опроса». */
    private static CrossCoincidence coincidence(
            SurveyInsight yesSurvey,
            PatientSurveyFacts.QuestionTrend yes,
            Map<LocalDate, Boolean> yesDays,
            SurveyInsight numericSurvey,
            PatientSurveyFacts.QuestionTrend numeric
    ) {

        List<Double> with = new ArrayList<>();
        List<Double> without = new ArrayList<>();

        for (PatientSurveyFacts.DayValue day : numeric.days()) {

            if (day.average() == null) {
                continue;
            }

            Boolean dayYes = yesDays.get(day.date());

            if (dayYes == null) {
                continue;
            }

            if (dayYes) {
                with.add(day.average());
            } else {
                without.add(day.average());
            }
        }

        if (with.isEmpty() || without.isEmpty()) {
            return null;
        }

        return new CrossCoincidence(
                yesSurvey.titleLabel(),
                yes.questionCode(),
                numericSurvey.titleLabel(),
                numeric.questionCode(),
                round1(average(with)),
                with.size(),
                round1(average(without)),
                without.size()
        );
    }

    // ── Заболевания ─────────────────────────────────────────────────

    /**
     * «У пациента гипертония; в опросе «…» среднее по Q2 — 5,1».
     *
     * <p>Связь односторонняя: заболевания берутся из профиля, а не выводятся
     * из ответов — диагноз по опросу не ставится.
     */
    private static List<DiseaseLink> diseaseLinks(
            List<SurveyInsight> insights,
            PatientSurveyFacts.PatientProfile patient
    ) {

        if (patient == null || patient.diseases().isEmpty()) {
            return List.of();
        }

        List<DiseaseLink> result = new ArrayList<>();

        for (SurveyInsight insight : insights) {

            for (PatientSurveyFacts.QuestionTrend trend : insight.facts().questions()) {

                if (!SurveyFacts.KIND_AVERAGE.equals(trend.kind()) || trend.average() == null) {
                    continue;
                }

                for (String disease : patient.diseases()) {

                    if (result.size() >= MAX_DISEASE_LINKS) {
                        return result;
                    }

                    result.add(new DiseaseLink(
                            insight.titleLabel(),
                            trend.questionCode(),
                            disease,
                            trend.average(),
                            trend.answers()
                    ));
                }
            }
        }

        return result;
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private static LocalDate earlier(LocalDate current, LocalDate candidate) {

        if (candidate == null) {
            return current;
        }

        return current == null || candidate.isBefore(current) ? candidate : current;
    }

    private static LocalDate later(LocalDate current, LocalDate candidate) {

        if (candidate == null) {
            return current;
        }

        return current == null || candidate.isAfter(current) ? candidate : current;
    }

    private static double average(List<Double> values) {

        double sum = 0;

        for (Double value : values) {
            sum += value;
        }

        return sum / values.size();
    }

    private static double round1(double value) {
        return SurveyUsageMath.round1(value);
    }

    /**
     * Опрос, который входит в общий разбор пациента.
     *
     * @param templateId         {@code surveys.survey_templates.id};
     * @param title              название опроса;
     * @param publishedVersionId последняя опубликованная версия; {@code null} —
     *                           опубликованной версии нет (только черновик);
     * @param publishedQuestions вопросы этой версии (для кодов, текстов и
     *                           типов вопросов, а также для пропусков).
     */
    public record SurveyDefinition(
            UUID templateId,
            String title,
            UUID publishedVersionId,
            List<QuestionRow> publishedQuestions
    ) {

        public SurveyDefinition {
            publishedQuestions = publishedQuestions == null
                    ? List.of()
                    : List.copyOf(publishedQuestions);
        }
    }

    /**
     * Опрос в фактах пациента: название и уже посчитанные факты по нему.
     *
     * @param templateId опрос;
     * @param title      название из шаблона;
     * @param facts      факты одного опроса ({@link PatientSurveyFacts});
     *                   ответов у пациента по нему нет — опрос в факты не
     *                   попадает.
     */
    public record SurveyInsight(UUID templateId, String title, PatientSurveyFacts.Facts facts) {

        public SurveyInsight {
            facts = facts == null ? PatientSurveyFacts.Facts.empty() : facts;
        }

        /** Название для текста разбора: без пустого «null» и пустых строк. */
        public String titleLabel() {
            return title == null || title.isBlank() ? "опрос без названия" : title.strip();
        }

        /** Последний день с ответами опроса; {@code null} — ответов нет. */
        public LocalDate lastDay() {
            return facts.periodEnd();
        }
    }

    /**
     * День, в который пациент отвечал в нескольких опросах.
     *
     * @param date         день (в зоне расписания);
     * @param surveyTitles названия опросов этого дня (два и более).
     */
    public record OverlapDay(LocalDate date, List<String> surveyTitles) {

        public OverlapDay {
            surveyTitles = surveyTitles == null ? List.of() : List.copyOf(surveyTitles);
        }
    }

    /**
     * Совпадение по дням между <b>разными</b> опросами.
     *
     * @param yesSurvey          опрос вопроса с «Да»;
     * @param yesQuestionCode    код вопроса с «Да»;
     * @param numericSurvey      опрос числового вопроса;
     * @param numericQuestionCode код числового вопроса;
     * @param withAverage        среднее числового вопроса в дни с «Да»;
     * @param withAnswers        таких дней;
     * @param otherAverage       среднее в остальные отвеченные дни;
     * @param otherAnswers       таких дней.
     */
    public record CrossCoincidence(
            String yesSurvey,
            String yesQuestionCode,
            String numericSurvey,
            String numericQuestionCode,
            double withAverage,
            int withAnswers,
            double otherAverage,
            int otherAnswers
    ) {

        /** Разница «в дни с Да» − «в остальные дни»; «+» — в дни с «Да» выше. */
        public double delta() {
            return round1(withAverage - otherAverage);
        }
    }

    /**
     * «Заболевание пациента → среднее числового вопроса опроса».
     *
     * @param survey       название опроса;
     * @param questionCode код числового вопроса;
     * @param disease      ярлык заболевания из профиля;
     * @param average      среднее ответов пациента;
     * @param answers      сколько ответов.
     */
    public record DiseaseLink(String survey, String questionCode, String disease,
                              double average, int answers) {
    }

    /**
     * Факты по всем опросам пациента.
     *
     * @param patient           профиль пациента (возраст, заболевания, факты
     *                          профиля);
     * @param surveysCount      опросов с ответами (в пределах
     *                          {@link PatientAllSurveysFacts#MAX_SURVEYS} не
     *                          ограничено — это счётчик, ограничение на печать);
     * @param instances         прохождений всего (все опросы);
     * @param completed         из них завершено;
     * @param answers           ответов всего;
     * @param answeredQuestions вопросов с ответами всего;
     * @param daysWithData      разных дней, в которые пациент ответил хотя бы
     *                          на один вопрос (зона расписания);
     * @param periodStart       первый день с ответами; {@code null} — ответов нет;
     * @param periodEnd         последний день с ответами;
     * @param surveys           опросы с ответами, свежие первыми;
     * @param overlapDays       дни, в которые отвечали в двух и более опросах;
     * @param coincidences      совпадения по дням между разными опросами;
     * @param diseaseLinks      «заболевание пациента → среднее вопроса».
     */
    public record Facts(
            PatientSurveyFacts.PatientProfile patient,
            int surveysCount,
            int instances,
            int completed,
            int answers,
            int answeredQuestions,
            int daysWithData,
            LocalDate periodStart,
            LocalDate periodEnd,
            List<SurveyInsight> surveys,
            List<OverlapDay> overlapDays,
            List<CrossCoincidence> coincidences,
            List<DiseaseLink> diseaseLinks
    ) {

        public Facts {
            patient = patient == null ? PatientSurveyFacts.PatientProfile.empty() : patient;
            surveys = surveys == null ? List.of() : List.copyOf(surveys);
            overlapDays = overlapDays == null ? List.of() : List.copyOf(overlapDays);
            coincidences = coincidences == null ? List.of() : List.copyOf(coincidences);
            diseaseLinks = diseaseLinks == null ? List.of() : List.copyOf(diseaseLinks);
        }

        /** Данных нет вовсе: разбирать нечего, модель не вызывается. */
        public static Facts empty() {
            return new Facts(
                    PatientSurveyFacts.PatientProfile.empty(), 0, 0, 0, 0, 0, 0,
                    null, null, List.of(), List.of(), List.of(), List.of());
        }

        /** true — у пациента нет ни одного ответа ни по одному опросу. */
        public boolean isEmpty() {
            return answers == 0;
        }

        /** Длина периода разбора в днях включительно; {@code 0} — ответов нет. */
        public int periodDays() {

            if (periodStart == null || periodEnd == null) {
                return 0;
            }

            return (int) ChronoUnit.DAYS.between(periodStart, periodEnd) + 1;
        }

        /** Есть ли совпадения между опросами или связь с заболеваниями. */
        public boolean hasLinks() {
            return !coincidences.isEmpty() || !diseaseLinks.isEmpty();
        }
    }
}
