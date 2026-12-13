package org.backend.service;

import org.backend.dto.DataSufficiencyDto;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Оценка достаточности данных для ИИ-разбора пациента
 * ({@code AiDataSufficiency}).
 *
 * <p>Проверяется шкала «мало / средне / много» на трёх наборах фактов, вклад
 * каждого показателя, частичные баллы, пороги уровня и причины.
 */
class AiDataSufficiencyTest {

    private static final PatientSurveyFacts.PatientProfile FILLED =
            new PatientSurveyFacts.PatientProfile(
                    45, List.of("гипертония"), true, true, "Казань");

    private static final PatientSurveyFacts.PatientProfile EMPTY_PROFILE =
            PatientSurveyFacts.PatientProfile.empty();

    /** Ноль ответов: оценка 0, low, одна причина — разбор появится позже. */
    @Test
    void noAnswersScoreZeroAndLow() {

        DataSufficiencyDto sufficiency = AiDataSufficiency.of(null);

        assertEquals(0, sufficiency.score());
        assertEquals(DataSufficiencyDto.LEVEL_LOW, sufficiency.level());
        assertEquals(0, sufficiency.answers());
        assertEquals(0, sufficiency.passages());
        assertEquals(0, sufficiency.surveys());
        assertEquals(0, sufficiency.daysWithData());
        assertEquals(0, sufficiency.periodDays());
        assertEquals(List.of("ответов нет: разбор появится после первого прохождения"),
                sufficiency.reasons());

        assertEquals(sufficiency, AiDataSufficiency.of(PatientAllSurveysFacts.Facts.empty()));
    }

    /**
     * Мало данных: три ответа за один день, профиль пуст. Оценка низкая, и в
     * причинах видно каждое слабое место — врач понимает, чего ждать.
     */
    @Test
    void fewAnswersGiveLowLevelAndExplainWhatIsMissing() {

        DataSufficiencyDto sufficiency = AiDataSufficiency.of(
                facts(EMPTY_PROFILE, 3, 2, 1, 1,
                        LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 1)));

        // 3/40×45 = 3, 2/10×15 = 3, 1/3×15 = 5, 1/14×15 = 1, профиль 0.
        assertEquals(12, sufficiency.score());
        assertEquals(DataSufficiencyDto.LEVEL_LOW, sufficiency.level());

        assertTrue(sufficiency.reasons().contains(
                "мало ответов: 3 (для полной оценки нужно 40)"));
        assertTrue(sufficiency.reasons().contains("мало прохождений: 2 (нужно 10)"));
        assertTrue(sufficiency.reasons().contains("мало опросов с ответами: 1 (нужно 3)"));
        assertTrue(sufficiency.reasons().contains("мало дней с данными: 1 (нужно 14)"));
        assertTrue(sufficiency.reasons().contains("в профиле не указан возраст"));
        assertTrue(sufficiency.reasons().contains("в профиле не указаны заболевания"));
        assertTrue(sufficiency.reasons().contains(
                "все ответы за один день: динамику оценить нельзя"));
    }

    /**
     * Средне: 18 ответов за 4 дня по двум опросам, профиль заполнен — 56
     * баллов. Ровно этот набор приходит из интеграционного теста.
     */
    @Test
    void mediumAnswersGiveMediumLevel() {

        DataSufficiencyDto sufficiency = AiDataSufficiency.of(
                facts(FILLED, 18, 8, 2, 4,
                        LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 7)));

        // 18/40×45 = 20, 8/10×15 = 12, 2/3×15 = 10, 4/14×15 = 4, профиль 10.
        assertEquals(56, sufficiency.score());
        assertEquals(DataSufficiencyDto.LEVEL_MEDIUM, sufficiency.level());
        assertEquals(7, sufficiency.periodDays());
        assertEquals(4, sufficiency.daysWithData());
        assertFalse(sufficiency.reasons().contains("в профиле не указан возраст"),
                "возраст заполнен — этой причины нет");
        assertFalse(sufficiency.reasons().contains(ENOUGH_REASON),
                "до полного набора данных ещё далеко");
    }

    /** Много данных: 40 ответов за 14 дней по трём опросам, профиль заполнен — 100. */
    @Test
    void fullDataGivesHundredAndHighLevel() {

        DataSufficiencyDto sufficiency = AiDataSufficiency.of(
                facts(FILLED, 40, 10, 3, 14,
                        LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 14)));

        assertEquals(100, sufficiency.score());
        assertEquals(DataSufficiencyDto.LEVEL_HIGH, sufficiency.level());
        assertEquals(List.of(ENOUGH_REASON), sufficiency.reasons());
    }

    /** Больше полного порога баллов не добавляет: шкала заканчивается на 100. */
    @Test
    void excessDataDoesNotExceedHundred() {

        DataSufficiencyDto sufficiency = AiDataSufficiency.of(
                facts(FILLED, 500, 200, 50, 300,
                        LocalDate.of(2025, 1, 1), LocalDate.of(2026, 1, 1)));

        assertEquals(100, sufficiency.score());
        assertEquals(DataSufficiencyDto.LEVEL_HIGH, sufficiency.level());
    }

    /** Частичный вклад показателя — линейный, с округлением до целого. */
    @Test
    void partialPointsAreLinearAndRounded() {

        assertEquals(0, AiDataSufficiency.points(0, 40, 45));
        assertEquals(23, AiDataSufficiency.points(20, 40, 45), "22.5 округляется вверх");
        assertEquals(45, AiDataSufficiency.points(40, 40, 45));
        assertEquals(45, AiDataSufficiency.points(80, 40, 45), "сверх порога не считается");
        assertEquals(3, AiDataSufficiency.points(2, 10, 15), "2/10×15 = 3");
    }

    /** Один опрос без дней с данными не даёт «много» даже при анкете из 40 ответов. */
    @Test
    void daysAndSurveysKeepScoreFromBeingHigh() {

        DataSufficiencyDto sufficiency = AiDataSufficiency.of(
                facts(EMPTY_PROFILE, 40, 10, 1, 1,
                        LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 1)));

        // 45 + 15 + 5 + 1 + 0 + 0 = 66 — medium, а не high.
        assertEquals(66, sufficiency.score());
        assertEquals(DataSufficiencyDto.LEVEL_MEDIUM, sufficiency.level());
        assertTrue(sufficiency.reasons().contains("мало дней с данными: 1 (нужно 14)"));
        assertTrue(sufficiency.reasons().contains("мало опросов с ответами: 1 (нужно 3)"));
    }

    // ── Подготовка ──────────────────────────────────────────────────

    private static final String ENOUGH_REASON = AiDataSufficiency.ENOUGH_REASON;

    private static PatientAllSurveysFacts.Facts facts(
            PatientSurveyFacts.PatientProfile patient,
            int answers,
            int passages,
            int surveys,
            int daysWithData,
            LocalDate from,
            LocalDate to
    ) {
        return new PatientAllSurveysFacts.Facts(
                patient,
                surveys,
                passages,
                passages,
                answers,
                answers,
                daysWithData,
                from,
                to,
                List.of(),
                List.of(),
                List.of(),
                List.of()
        );
    }
}
