package org.backend.service;

import org.backend.repository.SurveyAnalyticsRepository.PatientAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Факты для ИИ-разбора: объём, полупериоды, связи «возраст/заболевание →
 * среднее».
 *
 * <p>Проверяется именно счёт: модель получает готовые числа, а не сырые
 * ответы. Пороги ({@value SurveyFacts#MIN_GROUP_ANSWERS} ответа в группе)
 * тоже проверяются: вывод по одному человеку — не закономерность.
 */
class SurveyFactsTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    private static final UUID Q_CHOICE = UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111");
    private static final UUID Q_SCALE = UUID.fromString("bbbbbbbb-2222-2222-2222-222222222222");
    private static final UUID Q_YES_NO = UUID.fromString("cccccccc-3333-3333-3333-333333333333");

    private static final UUID P_ONE = UUID.fromString("11111111-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID P_TWO = UUID.fromString("22222222-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID P_THREE = UUID.fromString("33333333-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID P_FOUR = UUID.fromString("44444444-aaaa-aaaa-aaaa-aaaaaaaaaaaa");

    private final CryptoService crypto = mock(CryptoService.class);

    private static final List<QuestionRow> QUESTIONS = List.of(
            new QuestionRow(Q_CHOICE, "Q1", 1, "Как вы себя чувствуете?", "choice"),
            new QuestionRow(Q_SCALE, "Q2", 2, "Интенсивность головной боли", "scale"),
            new QuestionRow(Q_YES_NO, "Q3", 3, "Была ли головная боль вчера?", "yes_no")
    );

    // ── Объём ───────────────────────────────────────────────────────

    @Test
    void volumeCountsAnswersRespondentsAndPeriod() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                QUESTIONS,
                List.of(
                        numeric(P_ONE, Q_SCALE, 4.0, "2026-11-02"),
                        numeric(P_ONE, Q_SCALE, 6.0, "2026-11-09"),
                        text(P_TWO, Q_CHOICE, "Нет", "2026-11-04")
                ),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(3, facts.answers());
        assertEquals(2, facts.respondents(), "уникальные респонденты, а не ответы");
        assertEquals(2, facts.answeredQuestions());
        assertEquals(LocalDate.of(2026, 11, 2), facts.periodStart());
        assertEquals(LocalDate.of(2026, 11, 9), facts.periodEnd());
        assertFalse(facts.isEmpty());
    }

    @Test
    void answersOfUnknownQuestionsAreIgnored() {
        UUID foreign = UUID.fromString("dddddddd-9999-9999-9999-999999999999");

        SurveyFacts.Facts facts = SurveyFacts.build(
                QUESTIONS,
                List.of(numeric(P_ONE, foreign, 5.0, "2026-11-02")),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(0, facts.answers(), "вопрос чужой версии в факты не входит");
        assertTrue(facts.isEmpty());
    }

    @Test
    void emptyDataGivesEmptyFacts() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                QUESTIONS, null, null, null, null, TODAY, crypto);

        assertTrue(facts.isEmpty());
        assertEquals(0, facts.answers());
        assertEquals(0, facts.respondents());
        assertNull(facts.periodStart());
        assertTrue(facts.halves().isEmpty());
        assertTrue(facts.ageLinks().isEmpty());
        assertTrue(facts.diseaseLinks().isEmpty());
        assertFalse(facts.hasLinks());
    }

    // ── Полупериоды ─────────────────────────────────────────────────

    /**
     * Период 01–10 ноября: середина — 6-е. Среднее по шкале растёт,
     * число ответов в каждой половине ≥ 2 — факт есть.
     */
    @Test
    void scaleAverageIsComparedBetweenHalves() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 4.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 3.0, "2026-11-03"),
                        numeric(P_THREE, Q_SCALE, 5.0, "2026-11-06"),
                        numeric(P_FOUR, Q_SCALE, 6.0, "2026-11-08"),
                        numeric(P_ONE, Q_SCALE, 5.0, "2026-11-10")
                ),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        SurveyFacts.Halves halves = facts.halves().get(0);

        assertEquals("Q2", halves.questionCode());
        assertEquals(SurveyFacts.KIND_AVERAGE, halves.kind());
        assertEquals(3, halves.firstAnswers());
        assertEquals(2, halves.secondAnswers());
        assertEquals(4.0, halves.firstValue(), 0.001);
        assertEquals(5.5, halves.secondValue(), 0.001);
        assertEquals(1.5, halves.delta(), 0.001);
        assertEquals(SurveyFacts.DIRECTION_UP, halves.direction());
    }

    /** Снижение тоже называется своим словом, а не «ростом». */
    @Test
    void fallingAverageIsReportedAsDecrease() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 8.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 7.0, "2026-11-03"),
                        numeric(P_ONE, Q_SCALE, 5.0, "2026-11-08"),
                        numeric(P_TWO, Q_SCALE, 4.0, "2026-11-10")
                ),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(SurveyFacts.DIRECTION_DOWN, facts.halves().get(0).direction());
        assertEquals(-3.0, facts.halves().get(0).delta(), 0.001);
    }

    /** Одинаковые средние — «без изменений», а не «рост 0». */
    @Test
    void equalAveragesAreFlat() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 5.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 5.0, "2026-11-03"),
                        numeric(P_ONE, Q_SCALE, 5.0, "2026-11-08"),
                        numeric(P_TWO, Q_SCALE, 5.0, "2026-11-10")
                ),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(SurveyFacts.DIRECTION_FLAT, facts.halves().get(0).direction());
    }

    /** Для «Да/Нет» сравнивается доля «Да», в процентах. */
    @Test
    void yesShareIsComparedBetweenHalves() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(new QuestionRow(Q_YES_NO, "Q3", 1, "Была ли головная боль?", "yes_no")),
                List.of(
                        text(P_ONE, Q_YES_NO, "Да", "2026-11-02"),
                        text(P_TWO, Q_YES_NO, "Нет", "2026-11-03"),
                        text(P_THREE, Q_YES_NO, "Нет", "2026-11-04"),
                        text(P_ONE, Q_YES_NO, "Да", "2026-11-08"),
                        text(P_TWO, Q_YES_NO, "Да", "2026-11-09")
                ),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        SurveyFacts.Halves halves = facts.halves().get(0);

        assertEquals(SurveyFacts.KIND_YES_SHARE, halves.kind());
        assertEquals(33.33, halves.firstValue(), 0.01, "1 «Да» из 3");
        assertEquals(100.0, halves.secondValue(), 0.01, "2 «Да» из 2");
        assertEquals(SurveyFacts.DIRECTION_UP, halves.direction());
    }

    /**
     * Один ответ в половине — сравнения нет: «было 4, стало 6» по одному
     * ответу выдаёт шум за динамику.
     */
    @Test
    void oneAnswerInHalfIsNotCompared() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 4.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 5.0, "2026-11-03"),
                        numeric(P_ONE, Q_SCALE, 9.0, "2026-11-10")
                ),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertTrue(facts.halves().isEmpty(), "во второй половине один ответ — не сравниваем");
        assertEquals(3, facts.answers(), "ответы при этом посчитаны");
    }

    /** Весь период — один день: сравнивать половины не с чем. */
    @Test
    void oneDayPeriodIsNotCompared() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 4.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 6.0, "2026-11-02"),
                        numeric(P_THREE, Q_SCALE, 5.0, "2026-11-02"),
                        numeric(P_FOUR, Q_SCALE, 7.0, "2026-11-02")
                ),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertTrue(facts.halves().isEmpty());
    }

    /** Шифротекст в значении тоже расшифровывается — «Да» считается. */
    @Test
    void encryptedYesLabelIsDecrypted() {
        String encrypted = "0123456789abcdef:AAAAAAAAAAAAAAAA:BBBBBBBBBBBBBBBBB";
        when(crypto.decrypt(encrypted)).thenReturn("Да");

        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(new QuestionRow(Q_YES_NO, "Q3", 1, "Была ли боль?", "yes_no")),
                List.of(
                        text(P_ONE, Q_YES_NO, encrypted, "2026-11-02"),
                        text(P_TWO, Q_YES_NO, encrypted, "2026-11-03"),
                        text(P_ONE, Q_YES_NO, "Нет", "2026-11-08"),
                        text(P_TWO, Q_YES_NO, "Нет", "2026-11-10")
                ),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(100.0, facts.halves().get(0).firstValue(), 0.01);
        assertEquals(0.0, facts.halves().get(0).secondValue(), 0.01);
    }

    // ── Связи ───────────────────────────────────────────────────────

    /** Средний ответ по возрастным группам: только группы с ≥ 2 ответами. */
    @Test
    void averageIsCountedPerAgeGroup() {
        String encryptedAge = "0123456789abcdef:CCCCCCCCCCCCCCCC:DDDDDDDDDDDDDDDD";
        when(crypto.decrypt(encryptedAge)).thenReturn("50");

        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 6.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 4.0, "2026-11-03"),
                        numeric(P_THREE, Q_SCALE, 1.0, "2026-11-04")
                ),
                List.of(
                        new PatientBirthdayRow(P_ONE, TODAY.minusYears(50)),
                        new PatientBirthdayRow(P_THREE, TODAY.minusYears(25))
                ),
                List.of(new PatientProfileRow(P_TWO, encryptedAge, null, null, null)),
                List.of(),
                TODAY,
                crypto
        );

        assertEquals(List.of(
                new SurveyFacts.GroupStat("Q2", "45–54", 5.0, 2)
        ), facts.ageLinks(), "два пациента 45–54; одиночный ответ 25–34 не в счёт");
        assertFalse(facts.ageLinks().toString().contains("25–34"));
    }

    /** Группа «неизвестен» в связи не попадает: это не возраст. */
    @Test
    void unknownAgeIsNotAGroupForLinks() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 6.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 4.0, "2026-11-03")
                ),
                List.of(),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertTrue(facts.ageLinks().isEmpty());
    }

    /** Средний ответ «есть заболевание / без заболевания» при ≥ 2 в обеих группах. */
    @Test
    void averageIsComparedByDiseasePresence() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 6.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 4.0, "2026-11-03"),
                        numeric(P_THREE, Q_SCALE, 5.0, "2026-11-04"),
                        numeric(P_FOUR, Q_SCALE, 3.0, "2026-11-05")
                ),
                List.of(),
                List.of(),
                List.of(
                        new PatientDiseaseRow(P_ONE, "Гипертония"),
                        new PatientDiseaseRow(P_THREE, "гипертония ")
                ),
                TODAY,
                crypto
        );

        assertEquals(List.of(
                new SurveyFacts.GroupStat("Q2", SurveyFacts.DISEASE_YES, 5.5, 2),
                new SurveyFacts.GroupStat("Q2", SurveyFacts.DISEASE_NO, 3.5, 2)
        ), facts.diseaseLinks());
    }

    /** Если в одной из групп меньше двух ответов, связь не выдаётся. */
    @Test
    void diseaseLinkNeedsTwoAnswersInBothGroups() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 6.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 4.0, "2026-11-03"),
                        numeric(P_THREE, Q_SCALE, 5.0, "2026-11-04")
                ),
                List.of(),
                List.of(),
                List.of(new PatientDiseaseRow(P_ONE, "Гипертония")),
                TODAY,
                crypto
        );

        assertTrue(facts.diseaseLinks().isEmpty());
    }

    /** Вопрос не числовой: связи по среднему для него не строятся. */
    @Test
    void onlyNumericQuestionsGetAverageLinks() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(new QuestionRow(Q_CHOICE, "Q1", 1, "Как дела?", "choice")),
                List.of(
                        text(P_ONE, Q_CHOICE, "5", "2026-11-02"),
                        text(P_TWO, Q_CHOICE, "4", "2026-11-03")
                ),
                List.of(
                        new PatientBirthdayRow(P_ONE, TODAY.minusYears(40)),
                        new PatientBirthdayRow(P_TWO, TODAY.minusYears(41))
                ),
                List.of(),
                List.of(),
                TODAY,
                crypto
        );

        assertTrue(facts.ageLinks().isEmpty(), "choice — не шкала");
    }

    // ── ПДн ─────────────────────────────────────────────────────────

    /** В фактах нет идентификаторов пациентов: только группы и числа. */
    @Test
    void factsContainNoPatientIdentifiers() {
        SurveyFacts.Facts facts = SurveyFacts.build(
                List.of(scaleQuestion()),
                List.of(
                        numeric(P_ONE, Q_SCALE, 6.0, "2026-11-02"),
                        numeric(P_TWO, Q_SCALE, 4.0, "2026-11-03")
                ),
                List.of(
                        new PatientBirthdayRow(P_ONE, TODAY.minusYears(50)),
                        new PatientBirthdayRow(P_TWO, TODAY.minusYears(51))
                ),
                List.of(),
                List.of(new PatientDiseaseRow(P_ONE, "Гипертония")),
                TODAY,
                crypto
        );

        String text = facts.toString();

        assertFalse(text.contains(P_ONE.toString()));
        assertFalse(text.contains(P_TWO.toString()));
        assertFalse(text.contains(TODAY.minusYears(50).toString()), "дата рождения не выходит наружу");
        assertFalse(text.contains("Гипертония") || text.contains("гипертония"),
                "ярлык заболевания в связях не печатается — только «есть/нет»");
        assertNotNull(facts.halves());
    }

    // ── Служебное ───────────────────────────────────────────────────

    private static QuestionRow scaleQuestion() {
        return new QuestionRow(Q_SCALE, "Q2", 1, "Интенсивность головной боли", "scale");
    }

    private static PatientAnswerRow numeric(UUID patientId, UUID questionId, double value, String day) {
        return new PatientAnswerRow(
                patientId,
                questionId,
                "number",
                null,
                value,
                null,
                moment(day)
        );
    }

    private static PatientAnswerRow text(UUID patientId, UUID questionId, String value, String day) {
        return new PatientAnswerRow(
                patientId,
                questionId,
                "text",
                value,
                null,
                null,
                moment(day)
        );
    }

    private static OffsetDateTime moment(String day) {
        return LocalDate.parse(day).atTime(12, 0).atOffset(ZoneOffset.UTC);
    }
}
