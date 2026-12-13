package org.backend.service;

import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientSurveyAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientSurveyInstanceRow;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * Факты по <b>всем опросам одного пациента</b> для общего ИИ-разбора пациента
 * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
 *
 * <p>Проверяется то, чего нет у разбора по одному опросу: объём и период по
 * нескольким опросам, совпадения по дням <b>между разными опросами</b>,
 * дни-пересечения, пропуски по версии вопроса, связь с заболеваниями и
 * объединение вопросов старой версии. Отдельно закреплено, что разбор без
 * ответов остаётся пустым (модель тогда не вызывается) и что свободный
 * текстовый ответ не становится ни распределением, ни долей «Да».
 */
class PatientAllSurveysFactsTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    private static final UUID PATIENT = UUID.fromString("cccccccc-0000-0000-0000-000000000001");

    private static final UUID TEMPLATE_A = UUID.fromString("aaaaaaaa-0000-0000-0000-00000000000a");
    private static final UUID TEMPLATE_B = UUID.fromString("aaaaaaaa-0000-0000-0000-00000000000b");
    private static final UUID TEMPLATE_C = UUID.fromString("aaaaaaaa-0000-0000-0000-00000000000c");

    private static final UUID VERSION_A = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000001");
    private static final UUID VERSION_B = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");

    private static final UUID A_Q1 = UUID.fromString("dddddddd-0000-0000-0000-000000000001");
    private static final UUID A_Q2 = UUID.fromString("dddddddd-0000-0000-0000-000000000002");
    private static final UUID A_Q3 = UUID.fromString("dddddddd-0000-0000-0000-000000000003");
    private static final UUID B_Q1 = UUID.fromString("dddddddd-0000-0000-0000-000000000004");

    private static final String TITLE_A = "Дневник боли";
    private static final String TITLE_B = "Сон и усталость";
    private static final String TITLE_C = "Опрос без ответов";

    private static final List<QuestionRow> A_QUESTIONS = List.of(
            new QuestionRow(A_Q1, "Q1", 1, "Была ли головная боль?", "choice"),
            new QuestionRow(A_Q2, "Q2", 2, "Интенсивность усталости", "scale"),
            new QuestionRow(A_Q3, "Q3", 3, "Комментарий", "text")
    );

    private static final List<QuestionRow> B_QUESTIONS = List.of(
            new QuestionRow(B_Q1, "Q1", 1, "Часов сна", "scale")
    );

    private final CryptoService crypto = mock(CryptoService.class);

    // ── Несколько опросов ───────────────────────────────────────────

    /** Объём, период и вопросы считаются по всем опросам, а не по одному. */
    @Test
    void volumeIsCountedAcrossAllSurveys() {

        PatientAllSurveysFacts.Facts facts = facts();

        assertEquals(2, facts.surveysCount(), "оба опроса с ответами");
        assertEquals(12, facts.answers());
        assertEquals(8, facts.instances());
        assertEquals(8, facts.completed());
        assertEquals(3, facts.answeredQuestions(), "Q1, Q2 в первом опросе и Q1 во втором");
        assertEquals(4, facts.daysWithData(), "ответы были в четыре разных дня");
        assertEquals(5, facts.periodDays(), "01–05 ноября включительно");
        assertEquals(LocalDate.of(2026, 11, 1), facts.periodStart());
        assertEquals(LocalDate.of(2026, 11, 5), facts.periodEnd());

        assertEquals(2, facts.surveys().size());
        assertEquals(TITLE_A, facts.surveys().get(0).titleLabel(), "свежие опросы первыми");
        assertEquals(TITLE_B, facts.surveys().get(1).titleLabel());

        PatientSurveyFacts.Facts first = facts.surveys().get(0).facts();

        assertEquals(8, first.answers());
        assertEquals(2, first.answeredQuestions());
        assertEquals(3, first.totalQuestions(), "включая вопрос без ответов");
        assertEquals(2, first.questions().size(), "в динамике только вопросы с ответами");
        assertEquals(4, first.instances());
        assertFalse(facts.isEmpty());
    }

    /** Дни, в которые отвечали в двух опросах сразу, — факт «в один день». */
    @Test
    void overlapDaysAreOnlyDaysWithSeveralSurveys() {

        PatientAllSurveysFacts.Facts facts = facts();

        assertEquals(4, facts.overlapDays().size());

        PatientAllSurveysFacts.OverlapDay first = facts.overlapDays().get(0);

        assertEquals(LocalDate.of(2026, 11, 1), first.date());
        assertEquals(List.of(TITLE_A, TITLE_B), first.surveyTitles());
    }

    /**
     * Совпадение <b>между разными опросами</b>: в дни, когда головная боль =
     * «Да» в первом опросе, сон во втором короче (5 против 8.5).
     */
    @Test
    void crossSurveyCoincidenceIsComputed() {

        PatientAllSurveysFacts.Facts facts = facts();

        assertEquals(1, facts.coincidences().size());

        PatientAllSurveysFacts.CrossCoincidence coincidence = facts.coincidences().get(0);

        assertEquals(TITLE_A, coincidence.yesSurvey());
        assertEquals("Q1", coincidence.yesQuestionCode());
        assertEquals(TITLE_B, coincidence.numericSurvey());
        assertEquals("Q1", coincidence.numericQuestionCode());
        assertEquals(5.0, coincidence.withAverage(), "дни с «Да»: сон 5 и 5");
        assertEquals(2, coincidence.withAnswers());
        assertEquals(8.5, coincidence.otherAverage(), "остальные дни: сон 8 и 9");
        assertEquals(2, coincidence.otherAnswers());
        assertEquals(-3.5, coincidence.delta());
    }

    /**
     * Совпадения внутри одного опроса сюда не попадают: их печатает разбор по
     * одному опросу, и второй раз они дублировали бы закономерности.
     */
    @Test
    void coincidenceInsideOneSurveyIsNotRepeated() {

        // «Да» и числовой вопрос в одном опросе, второго опроса нет.
        PatientAllSurveysFacts.Facts facts = facts(
                List.of(
                        choice(TEMPLATE_A, TITLE_A, VERSION_A, A_Q1, "Q1",
                                "Была ли головная боль?", 1, "choice", "Да", "2026-11-01"),
                        numeric(TEMPLATE_A, TITLE_A, VERSION_A, A_Q2, "Q2",
                                "Интенсивность усталости", 2, "scale", 6, "2026-11-01"),
                        choice(TEMPLATE_A, TITLE_A, VERSION_A, A_Q1, "Q1",
                                "Была ли головная боль?", 1, "choice", "Нет", "2026-11-02"),
                        numeric(TEMPLATE_A, TITLE_A, VERSION_A, A_Q2, "Q2",
                                "Интенсивность усталости", 2, "scale", 3, "2026-11-02")
                ),
                List.of(
                        instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-01"),
                        instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-02")
                ),
                List.of(definitionA()),
                null,
                null,
                List.of()
        );

        assertTrue(facts.coincidences().isEmpty(), "пары внутри одного опроса — не сюда");
        assertTrue(facts.overlapDays().isEmpty(), "дни одного опроса — не пересечение");
        assertEquals(1, facts.surveysCount());
    }

    /** Совпадения нет, если числовой вопрос другого опроса отвечен в другие дни. */
    @Test
    void coincidenceNeedsSameDaysInBothSurveys() {

        PatientAllSurveysFacts.Facts facts = facts(
                List.of(
                        choice(TEMPLATE_A, TITLE_A, VERSION_A, A_Q1, "Q1",
                                "Была ли головная боль?", 1, "choice", "Да", "2026-11-01"),
                        choice(TEMPLATE_A, TITLE_A, VERSION_A, A_Q1, "Q1",
                                "Была ли головная боль?", 1, "choice", "Нет", "2026-11-02"),
                        numeric(TEMPLATE_B, TITLE_B, VERSION_B, B_Q1, "Q1",
                                "Часов сна", 1, "scale", 5, "2026-11-08"),
                        numeric(TEMPLATE_B, TITLE_B, VERSION_B, B_Q1, "Q1",
                                "Часов сна", 1, "scale", 8, "2026-11-09")
                ),
                List.of(),
                List.of(definitionA(), definitionB()),
                null,
                null,
                List.of()
        );

        assertTrue(facts.coincidences().isEmpty(), "общих дней нет");
        assertTrue(facts.overlapDays().isEmpty());
        assertEquals(2, facts.surveysCount());
    }

    // ── Пропуски и версии ───────────────────────────────────────────

    /**
     * Пропуск считается по прохождениям версии вопроса: вопрос отвечен в двух
     * прохождениях из четырёх — пропущено два.
     */
    @Test
    void missedCountsInstancesOfTheQuestionVersion() {

        PatientAllSurveysFacts.Facts facts = facts(
                List.of(
                        numeric(TEMPLATE_A, TITLE_A, VERSION_A, A_Q2, "Q2",
                                "Интенсивность усталости", 2, "scale", 6, "2026-11-01"),
                        numeric(TEMPLATE_A, TITLE_A, VERSION_A, A_Q2, "Q2",
                                "Интенсивность усталости", 2, "scale", 7, "2026-11-02")
                ),
                List.of(
                        instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-01"),
                        instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-02"),
                        instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-03"),
                        instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-04")
                ),
                List.of(definitionA()),
                null,
                null,
                List.of()
        );

        PatientSurveyFacts.QuestionTrend trend = facts.surveys().get(0).facts().questions().get(0);

        assertEquals("Q2", trend.questionCode());
        assertEquals(2, trend.answers());
        assertEquals(2, trend.missed());
    }

    /**
     * Ответы на вопрос, которого нет в последней опубликованной версии, не
     * теряются: метаданные приходят из строки ответа.
     */
    @Test
    void answersOfOldVersionAreMergedWithPublishedQuestions() {

        PatientAllSurveysFacts.Facts facts = facts(
                List.of(
                        numeric(TEMPLATE_A, TITLE_A, VERSION_A, A_Q2, "Q2",
                                "Интенсивность усталости", 2, "scale", 6, "2026-11-01")
                ),
                List.of(),
                List.of(new PatientAllSurveysFacts.SurveyDefinition(
                        TEMPLATE_A, TITLE_A, VERSION_A,
                        List.of(new QuestionRow(A_Q1, "Q1", 1, "Была ли головная боль?", "choice")))),
                null,
                null,
                List.of()
        );

        PatientSurveyFacts.Facts survey = facts.surveys().get(0).facts();

        assertEquals(1, survey.answers(), "ответ старой версии посчитан");
        assertEquals(2, survey.totalQuestions(), "вопрос версии + вопрос из ответа");
        assertEquals("Q2", survey.questions().get(0).questionCode());
    }

    // ── Профиль и заболевания ───────────────────────────────────────

    /** «У пациента гипертония; среднее по Q2 в опросе — 5». */
    @Test
    void diseaseLinksUsePatientProfile() {

        PatientAllSurveysFacts.Facts facts = facts(
                standardAnswers(),
                standardInstances(),
                List.of(definitionA(), definitionB()),
                new PatientBirthdayRow(PATIENT, LocalDate.of(1980, 6, 15)),
                new PatientProfileRow(PATIENT, "45", "Казань", "пенициллин", null),
                List.of(new PatientDiseaseRow(PATIENT, "Гипертония"))
        );

        assertEquals(46, facts.patient().ageYears(), "дата рождения точнее ручного поля");
        assertEquals(List.of("гипертония"), facts.patient().diseases());
        assertTrue(facts.patient().allergiesFilled());
        assertEquals("Казань", facts.patient().place());
        assertFalse(facts.patient().toString().contains("пенициллин"),
                "текст аллергий в факты не попадает");

        assertFalse(facts.diseaseLinks().isEmpty());

        PatientAllSurveysFacts.DiseaseLink link = facts.diseaseLinks().get(0);

        assertEquals("гипертония", link.disease());
        assertEquals(TITLE_A, link.survey());
        assertEquals("Q2", link.questionCode());
        assertEquals(5.0, link.average(), "числа 6, 7, 3 и 4");
        assertEquals(4, link.answers());
        assertTrue(facts.hasLinks());
    }

    // ── Пустые данные ───────────────────────────────────────────────

    @Test
    void noAnswersGivesEmptyFacts() {

        PatientAllSurveysFacts.Facts facts = facts(null, null, null, null, null, null);

        assertTrue(facts.isEmpty());
        assertEquals(0, facts.surveysCount());
        assertEquals(0, facts.answers());
        assertEquals(0, facts.daysWithData());
        assertEquals(0, facts.periodDays());
        assertNull(facts.periodStart());
        assertNull(facts.periodEnd());
        assertTrue(facts.surveys().isEmpty());
        assertTrue(facts.overlapDays().isEmpty());
        assertTrue(facts.coincidences().isEmpty());
        assertTrue(facts.diseaseLinks().isEmpty());
        assertFalse(facts.hasLinks());
        assertEquals("неизвестен", facts.patient().ageLabel());
        assertNotNull(PatientAllSurveysFacts.Facts.empty());
    }

    /** Опрос без ответов не занимает место в фактах и не считается в объёме. */
    @Test
    void surveyWithoutAnswersIsSkipped() {

        PatientAllSurveysFacts.Facts facts = facts(
                standardAnswers(),
                standardInstances(),
                List.of(
                        definitionA(),
                        definitionB(),
                        new PatientAllSurveysFacts.SurveyDefinition(
                                TEMPLATE_C, TITLE_C, null, List.of())
                ),
                null,
                null,
                List.of()
        );

        assertEquals(2, facts.surveysCount());
        assertTrue(facts.surveys().stream()
                .noneMatch(survey -> TITLE_C.equals(survey.titleLabel())));
    }

    // ── Подготовка ──────────────────────────────────────────────────

    private PatientAllSurveysFacts.Facts facts() {
        return facts(standardAnswers(), standardInstances(),
                List.of(definitionA(), definitionB()), null, null, List.of());
    }

    private PatientAllSurveysFacts.Facts facts(
            List<PatientSurveyAnswerRow> answers,
            List<PatientSurveyInstanceRow> instances,
            List<PatientAllSurveysFacts.SurveyDefinition> surveys,
            PatientBirthdayRow birthday,
            PatientProfileRow profile,
            List<PatientDiseaseRow> diseases
    ) {
        return PatientAllSurveysFacts.build(
                answers,
                instances,
                surveys,
                birthday,
                profile,
                diseases,
                TODAY,
                ZONE,
                crypto
        );
    }

    private static PatientAllSurveysFacts.SurveyDefinition definitionA() {
        return new PatientAllSurveysFacts.SurveyDefinition(
                TEMPLATE_A, TITLE_A, VERSION_A, A_QUESTIONS);
    }

    private static PatientAllSurveysFacts.SurveyDefinition definitionB() {
        return new PatientAllSurveysFacts.SurveyDefinition(
                TEMPLATE_B, TITLE_B, VERSION_B, B_QUESTIONS);
    }

    /** В обоих опросах пациент отвечал в одни и те же четыре дня. */
    private static List<PatientSurveyAnswerRow> standardAnswers() {

        return List.of(
                choice(TEMPLATE_A, TITLE_A, VERSION_A, A_Q1, "Q1",
                        "Была ли головная боль?", 1, "choice", "Да", "2026-11-01"),
                numeric(TEMPLATE_A, TITLE_A, VERSION_A, A_Q2, "Q2",
                        "Интенсивность усталости", 2, "scale", 6, "2026-11-01"),
                choice(TEMPLATE_A, TITLE_A, VERSION_A, A_Q1, "Q1",
                        "Была ли головная боль?", 1, "choice", "Да", "2026-11-02"),
                numeric(TEMPLATE_A, TITLE_A, VERSION_A, A_Q2, "Q2",
                        "Интенсивность усталости", 2, "scale", 7, "2026-11-02"),
                choice(TEMPLATE_A, TITLE_A, VERSION_A, A_Q1, "Q1",
                        "Была ли головная боль?", 1, "choice", "Нет", "2026-11-04"),
                numeric(TEMPLATE_A, TITLE_A, VERSION_A, A_Q2, "Q2",
                        "Интенсивность усталости", 2, "scale", 3, "2026-11-04"),
                choice(TEMPLATE_A, TITLE_A, VERSION_A, A_Q1, "Q1",
                        "Была ли головная боль?", 1, "choice", "Нет", "2026-11-05"),
                numeric(TEMPLATE_A, TITLE_A, VERSION_A, A_Q2, "Q2",
                        "Интенсивность усталости", 2, "scale", 4, "2026-11-05"),

                numeric(TEMPLATE_B, TITLE_B, VERSION_B, B_Q1, "Q1",
                        "Часов сна", 1, "scale", 5, "2026-11-01"),
                numeric(TEMPLATE_B, TITLE_B, VERSION_B, B_Q1, "Q1",
                        "Часов сна", 1, "scale", 5, "2026-11-02"),
                numeric(TEMPLATE_B, TITLE_B, VERSION_B, B_Q1, "Q1",
                        "Часов сна", 1, "scale", 8, "2026-11-04"),
                numeric(TEMPLATE_B, TITLE_B, VERSION_B, B_Q1, "Q1",
                        "Часов сна", 1, "scale", 9, "2026-11-05")
        );
    }

    private static List<PatientSurveyInstanceRow> standardInstances() {

        return List.of(
                instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-01"),
                instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-02"),
                instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-04"),
                instance(TEMPLATE_A, TITLE_A, VERSION_A, "2026-11-05"),
                instance(TEMPLATE_B, TITLE_B, VERSION_B, "2026-11-01"),
                instance(TEMPLATE_B, TITLE_B, VERSION_B, "2026-11-02"),
                instance(TEMPLATE_B, TITLE_B, VERSION_B, "2026-11-04"),
                instance(TEMPLATE_B, TITLE_B, VERSION_B, "2026-11-05")
        );
    }

    private static PatientSurveyAnswerRow numeric(
            UUID template,
            String title,
            UUID version,
            UUID question,
            String code,
            String text,
            int order,
            String type,
            double value,
            String day
    ) {
        return new PatientSurveyAnswerRow(
                template, title, version, question, code, text, type, order,
                "number", null, value, null, at(day));
    }

    private static PatientSurveyAnswerRow choice(
            UUID template,
            String title,
            UUID version,
            UUID question,
            String code,
            String text,
            int order,
            String type,
            String label,
            String day
    ) {
        return new PatientSurveyAnswerRow(
                template, title, version, question, code, text, type, order,
                "text", label, null, null, at(day));
    }

    private static PatientSurveyInstanceRow instance(
            UUID template,
            String title,
            UUID version,
            String day
    ) {
        return new PatientSurveyInstanceRow(
                UUID.randomUUID(), template, title, version, "completed", 3, 3,
                at(day), at(day));
    }

    private static OffsetDateTime at(String day) {
        return OffsetDateTime.of(LocalDate.parse(day).atTime(12, 0), ZoneOffset.UTC);
    }
}
