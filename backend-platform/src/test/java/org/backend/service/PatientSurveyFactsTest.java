package org.backend.service;

import org.backend.repository.SurveyAnalyticsRepository.PatientAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientDiseaseRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientInstanceRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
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
 * Факты по одному пациенту для ИИ-разбора
 * ({@code POST /api/analytics/surveys/{id}/ai-analysis?patientId=…}).
 *
 * <p>Проверяется то, чего нет у общего разбора: динамика <b>одного</b>
 * человека по дням, «было → стало», пропуски по версиям прохождений, тренд,
 * совпадения «день с «Да» → выше среднее», связь с заболеваниями пациента и
 * профиль (возраст, аллергии-факт, город). Отдельно закреплено, что
 * свободный текст ответа не становится ни распределением, ни долей «Да».
 */
class PatientSurveyFactsTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    private static final UUID VERSION = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    private static final UUID OTHER_VERSION = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");

    private static final UUID Q_YES_NO = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000001");
    private static final UUID Q_SCALE = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
    private static final UUID Q_TEXT = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000003");

    private static final UUID PATIENT = UUID.fromString("cccccccc-0000-0000-0000-000000000001");

    private static final List<QuestionRow> QUESTIONS = List.of(
            new QuestionRow(Q_YES_NO, "Q1", 1, "Была ли головная боль?", "choice"),
            new QuestionRow(Q_SCALE, "Q2", 2, "Интенсивность усталости", "scale"),
            new QuestionRow(Q_TEXT, "Q3", 3, "Комментарий", "text")
    );

    private final CryptoService crypto = mock(CryptoService.class);

    // ── Объём ───────────────────────────────────────────────────────

    @Test
    void volumeCountsInstancesCompletedAnswersAndPeriod() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(
                        numeric(Q_SCALE, 4.0, "2026-11-02"),
                        numeric(Q_SCALE, 6.0, "2026-11-09")
                ),
                List.of(
                        instance(VERSION, "completed"),
                        instance(VERSION, "completed"),
                        instance(VERSION, "active")
                ),
                null,
                null,
                List.of()
        );

        assertEquals(3, facts.instances());
        assertEquals(2, facts.completed());
        assertEquals(2, facts.answers());
        assertEquals(1, facts.answeredQuestions());
        assertEquals(3, facts.totalQuestions(), "все вопросы версии, а не только отвеченные");
        assertEquals(LocalDate.of(2026, 11, 2), facts.periodStart());
        assertEquals(LocalDate.of(2026, 11, 9), facts.periodEnd());
        assertFalse(facts.isEmpty());
    }

    @Test
    void answersOfOtherVersionsAreIgnored() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(new PatientAnswerRow(
                        PATIENT,
                        UUID.fromString("dddddddd-0000-0000-0000-000000000009"),
                        "text",
                        "чужой вопрос",
                        null,
                        null,
                        OffsetDateTime.of(2026, 11, 2, 12, 0, 0, 0, ZoneOffset.UTC))),
                List.of(),
                null,
                null,
                List.of()
        );

        assertEquals(0, facts.answers(), "вопрос чужой версии в факты не входит");
        assertTrue(facts.isEmpty());
    }

    @Test
    void emptyDataGivesEmptyFacts() {

        PatientSurveyFacts.Facts facts = facts(null, null, null, null, null);

        assertTrue(facts.isEmpty());
        assertEquals(0, facts.answers());
        assertNull(facts.periodStart());
        assertTrue(facts.questions().isEmpty());
        assertTrue(facts.coincidences().isEmpty());
        assertTrue(facts.diseaseLinks().isEmpty());
        assertFalse(facts.hasLinks());
        assertEquals("неизвестен", facts.patient().ageLabel());
    }

    // ── Динамика по вопросу ─────────────────────────────────────────

    /**
     * Шкала: средние по дням, «было → стало» и тренд. Период 01–09 ноября,
     * середина — 5-е: первая половина 4 и 6 (среднее 5), вторая 5 и 7
     * (среднее 6) — рост.
     */
    @Test
    void scaleQuestionGetsDailyAverageHalvesAndTrend() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(
                        numeric(Q_SCALE, 4.0, "2026-11-01"),
                        numeric(Q_SCALE, 6.0, "2026-11-02"),
                        numeric(Q_SCALE, 5.0, "2026-11-08"),
                        numeric(Q_SCALE, 7.0, "2026-11-09")
                ),
                List.of(instance(VERSION, "completed")),
                null,
                null,
                List.of()
        );

        PatientSurveyFacts.QuestionTrend trend = facts.questions().get(0);

        assertEquals("Q2", trend.questionCode());
        assertEquals(SurveyFacts.KIND_AVERAGE, trend.kind());
        assertEquals(4, trend.answers());
        assertEquals(5.5, trend.average(), "среднее за период");
        assertEquals(4, trend.days().size(), "только дни с ответами");
        assertEquals(4.0, trend.days().get(0).average());
        assertEquals(7.0, trend.days().get(3).average());

        assertNotNull(trend.halves());
        assertEquals(5.0, trend.halves().firstValue());
        assertEquals(6.0, trend.halves().secondValue());
        assertEquals(1.0, trend.halves().delta());
        assertEquals(SurveyFacts.DIRECTION_UP, trend.halves().direction());

        assertEquals(SurveyFacts.DIRECTION_UP, trend.trend());
        assertNotNull(trend.trendPerDay());
        assertTrue(trend.trendPerDay() > 0, "наклон вверх");
    }

    /** Вопрос с вариантами: распределение по дням и доля «Да» за период. */
    @Test
    void choiceQuestionGetsYesShareAndDistributionPerDay() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(
                        text(Q_YES_NO, "Да", "2026-11-01"),
                        text(Q_YES_NO, "Да", "2026-11-02"),
                        text(Q_YES_NO, "Нет", "2026-11-08")
                ),
                List.of(instance(VERSION, "completed")),
                null,
                null,
                List.of()
        );

        PatientSurveyFacts.QuestionTrend trend = facts.questions().get(0);

        assertEquals(SurveyFacts.KIND_YES_SHARE, trend.kind());
        assertEquals(66.7, trend.yesShare(), "доля «Да» в процентах");
        assertEquals(3, trend.days().size());
        assertEquals("Да", trend.days().get(0).distribution().get(0).label());
        assertEquals(1, trend.days().get(0).distribution().get(0).count());
        assertEquals("Нет", trend.days().get(2).distribution().get(0).label());
    }

    /** Свободный текст: подписей нет, распределения нет, содержимое не уходит. */
    @Test
    void freeTextAnswerDoesNotBecomeDistributionOrYesShare() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(text(Q_TEXT, "Да; Меня зовут Иван Петров", "2026-11-02")),
                List.of(instance(VERSION, "completed")),
                null,
                null,
                List.of()
        );

        PatientSurveyFacts.QuestionTrend trend = facts.questions().get(0);

        assertEquals("Q3", trend.questionCode());
        assertEquals(SurveyFacts.KIND_COUNTS, trend.kind());
        assertNull(trend.yesShare(), "свободный текст не считается «Да»");
        assertTrue(trend.days().get(0).distribution().isEmpty(),
                "текст ответа не становится распределением");
        assertFalse(facts.toString().contains("Иван Петров"),
                "содержимое свободного ответа в факты не попадает");
    }

    // ── Совпадения по дням ──────────────────────────────────────────

    /**
     * «В дни, когда головная боль = «Да», усталость выше»: в дни с «Да»
     * среднее 6,5, в дни с «Нет» — 3,5, разница +3.
     */
    @Test
    void coincidenceComparesAveragesOnYesAndOtherDays() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(
                        text(Q_YES_NO, "Да", "2026-11-01"),
                        numeric(Q_SCALE, 6.0, "2026-11-01"),
                        text(Q_YES_NO, "Да", "2026-11-02"),
                        numeric(Q_SCALE, 7.0, "2026-11-02"),
                        text(Q_YES_NO, "Нет", "2026-11-03"),
                        numeric(Q_SCALE, 3.0, "2026-11-03"),
                        text(Q_YES_NO, "Нет", "2026-11-04"),
                        numeric(Q_SCALE, 4.0, "2026-11-04")
                ),
                List.of(instance(VERSION, "completed")),
                null,
                null,
                List.of()
        );

        assertEquals(1, facts.coincidences().size());

        PatientSurveyFacts.Coincidence coincidence = facts.coincidences().get(0);

        assertEquals("Q1", coincidence.yesQuestionCode());
        assertEquals("Q2", coincidence.numericQuestionCode());
        assertEquals(6.5, coincidence.withAverage());
        assertEquals(2, coincidence.withAnswers());
        assertEquals(3.5, coincidence.otherAverage());
        assertEquals(2, coincidence.otherAnswers());
        assertEquals(3.0, coincidence.delta(), "в дни с «Да» выше на 3 балла");
        assertTrue(facts.hasLinks());
    }

    /**
     * День, когда вопрос с «Да» не отвечен, не попадает ни в одну группу:
     * «не отвечено» — не «Нет», и приписывать его второй группе значило бы
     * выдумывать данные.
     */
    @Test
    void unansweredDayIsNotCountedAsNo() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(
                        text(Q_YES_NO, "Да", "2026-11-01"),
                        numeric(Q_SCALE, 6.0, "2026-11-01"),
                        numeric(Q_SCALE, 9.0, "2026-11-02"),
                        text(Q_YES_NO, "Нет", "2026-11-03"),
                        numeric(Q_SCALE, 3.0, "2026-11-03")
                ),
                List.of(instance(VERSION, "completed")),
                null,
                null,
                List.of()
        );

        PatientSurveyFacts.Coincidence coincidence = facts.coincidences().get(0);

        assertEquals(1, coincidence.withAnswers());
        assertEquals(1, coincidence.otherAnswers(), "день без ответа не стал «Нет»");
        assertEquals(6.0, coincidence.withAverage());
        assertEquals(3.0, coincidence.otherAverage());
    }

    /** Совпадение без дней с «Да» не выдумывается. */
    @Test
    void noCoincidenceWhenThereAreNoYesDays() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(
                        text(Q_YES_NO, "Нет", "2026-11-01"),
                        numeric(Q_SCALE, 6.0, "2026-11-01"),
                        text(Q_YES_NO, "Нет", "2026-11-02"),
                        numeric(Q_SCALE, 7.0, "2026-11-02")
                ),
                List.of(instance(VERSION, "completed")),
                null,
                null,
                List.of()
        );

        assertTrue(facts.coincidences().isEmpty());
    }

    // ── Заболевания пациента ────────────────────────────────────────

    /** Ярлыки заболеваний нормализуются и дедуплицируются, средние — по пациенту. */
    @Test
    void diseaseLinksUsePatientDiseasesAndQuestionAverage() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(
                        numeric(Q_SCALE, 6.0, "2026-11-01"),
                        numeric(Q_SCALE, 4.0, "2026-11-02")
                ),
                List.of(instance(VERSION, "completed")),
                null,
                null,
                List.of(
                        new PatientDiseaseRow(PATIENT, "Гипертония"),
                        new PatientDiseaseRow(PATIENT, "гипертония "),
                        new PatientDiseaseRow(PATIENT, "Диабет 2 типа")
                )
        );

        assertEquals(List.of("гипертония", "диабет 2 типа"), facts.patient().diseases());
        assertEquals(2, facts.diseaseLinks().size());

        PatientSurveyFacts.DiseaseLink link = facts.diseaseLinks().get(0);

        assertEquals("гипертония", link.disease());
        assertEquals("Q2", link.questionCode());
        assertEquals(5.0, link.average());
        assertEquals(2, link.answers());
    }

    // ── Пропуски и версии ───────────────────────────────────────────

    /**
     * «Пропущено» считается только по прохождениям последней версии:
     * прохождение старой версии — другая анкета, а не пропуск.
     */
    @Test
    void missedCountsOnlyInstancesOfThePublishedVersion() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(numeric(Q_SCALE, 5.0, "2026-11-02")),
                List.of(
                        instance(VERSION, "completed"),
                        instance(VERSION, "completed"),
                        instance(OTHER_VERSION, "completed")
                ),
                null,
                null,
                List.of()
        );

        PatientSurveyFacts.QuestionTrend trend = facts.questions().get(0);

        assertEquals(1, trend.answers());
        assertEquals(1, trend.missed(), "2 прохождения версии − 1 ответ");
        assertEquals(3, facts.instances(), "объём — все прохождения опроса");
    }

    // ── Профиль ─────────────────────────────────────────────────────

    @Test
    void birthdayWinsOverManualAge() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(numeric(Q_SCALE, 5.0, "2026-11-02")),
                List.of(instance(VERSION, "completed")),
                new PatientBirthdayRow(PATIENT, LocalDate.of(1981, 11, 30)),
                new PatientProfileRow(PATIENT, "30", null, null, null),
                List.of()
        );

        assertEquals(45, facts.patient().ageYears(), "дата рождения точнее ручного поля");
        assertEquals("45", facts.patient().ageLabel());
    }

    @Test
    void manualAgeIsUsedWhenBirthdayIsMissing() {

        PatientSurveyFacts.Facts facts = facts(
                List.of(numeric(Q_SCALE, 5.0, "2026-11-02")),
                List.of(instance(VERSION, "completed")),
                null,
                new PatientProfileRow(PATIENT, "45 лет", null, null, null),
                List.of()
        );

        assertEquals(45, facts.patient().ageYears());
    }

    @Test
    void allergiesAreAFactWithoutText() {

        PatientSurveyFacts.PatientProfile patient = facts(
                List.of(numeric(Q_SCALE, 5.0, "2026-11-02")),
                List.of(instance(VERSION, "completed")),
                null,
                new PatientProfileRow(PATIENT, "45", null, "пенициллин", null),
                List.of()
        ).patient();

        assertTrue(patient.allergiesFilled());
        assertFalse(patient.toString().contains("пенициллин"),
                "текст аллергий в факты не попадает");
    }

    /**
     * Город уходит строкой, только если похож на населённый пункт. Адрес
     * (цифры, запятые) — только факт «указан»: свободное поле могло содержать
     * полный адрес.
     */
    @Test
    void placeIsPassedOnlyWhenItLooksLikeACity() {

        PatientSurveyFacts.PatientProfile city = facts(
                List.of(numeric(Q_SCALE, 5.0, "2026-11-02")),
                List.of(instance(VERSION, "completed")),
                null,
                new PatientProfileRow(PATIENT, "45", "  Казань  ", null, null),
                List.of()
        ).patient();

        assertTrue(city.placeFilled());
        assertEquals("Казань", city.place());

        PatientSurveyFacts.PatientProfile address = facts(
                List.of(numeric(Q_SCALE, 5.0, "2026-11-02")),
                List.of(instance(VERSION, "completed")),
                null,
                new PatientProfileRow(PATIENT, "45", "Казань, ул. Ленина 5, кв 3", null, null),
                List.of()
        ).patient();

        assertTrue(address.placeFilled(), "поле заполнено");
        assertNull(address.place(), "адрес строкой не передаётся");

        PatientSurveyFacts.PatientProfile empty = facts(
                List.of(numeric(Q_SCALE, 5.0, "2026-11-02")),
                List.of(instance(VERSION, "completed")),
                null,
                new PatientProfileRow(PATIENT, "45", "   ", null, null),
                List.of()
        ).patient();

        assertFalse(empty.placeFilled());
        assertNull(empty.place());
    }

    // ── Подготовка ──────────────────────────────────────────────────

    private PatientSurveyFacts.Facts facts(
            List<PatientAnswerRow> answers,
            List<PatientInstanceRow> instances,
            PatientBirthdayRow birthday,
            PatientProfileRow profile,
            List<PatientDiseaseRow> diseases
    ) {
        return PatientSurveyFacts.build(
                QUESTIONS,
                answers,
                instances,
                VERSION,
                birthday,
                profile,
                diseases,
                TODAY,
                ZONE,
                crypto
        );
    }

    private static PatientAnswerRow numeric(UUID question, double value, String day) {
        return new PatientAnswerRow(
                PATIENT,
                question,
                "number",
                null,
                value,
                null,
                OffsetDateTime.of(LocalDate.parse(day).atTime(12, 0), ZoneOffset.UTC)
        );
    }

    private static PatientAnswerRow text(UUID question, String value, String day) {
        return new PatientAnswerRow(
                PATIENT,
                question,
                "text",
                value,
                null,
                null,
                OffsetDateTime.of(LocalDate.parse(day).atTime(12, 0), ZoneOffset.UTC)
        );
    }

    private static PatientInstanceRow instance(UUID versionId, String status) {
        return new PatientInstanceRow(
                UUID.randomUUID(),
                versionId,
                status,
                3,
                "completed".equals(status) ? 3 : 1,
                OffsetDateTime.of(TODAY.minusDays(3).atTime(9, 0), ZoneOffset.UTC),
                "completed".equals(status)
                        ? OffsetDateTime.of(TODAY.minusDays(3).atTime(9, 10), ZoneOffset.UTC)
                        : null
        );
    }
}
