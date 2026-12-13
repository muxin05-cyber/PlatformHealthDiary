package org.backend.service;

import org.backend.dto.SurveyAiAnalysisDto;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Промпт общего ИИ-разбора пациента по всем опросам
 * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
 *
 * <p>Проверяется то, что увидит модель: инструкция задания («анализ пациента по
 * всем опросам», 3–5 наблюдений с числами, 1–3 закономерности, ограничения,
 * без ФИО/почты/телефона и свободных ответов), названия опросов у вопросов
 * (коды в разных опросах повторяются), «было → стало», совпадения по дням
 * между опросами, заболевания и бюджет сжатого промпта.
 */
class PatientAllSurveysPromptBuilderTest {

    private static final UUID TEMPLATE_A = UUID.fromString("aaaaaaaa-0000-0000-0000-00000000000a");
    private static final UUID TEMPLATE_B = UUID.fromString("aaaaaaaa-0000-0000-0000-00000000000b");

    private static final String TITLE_A = "Дневник боли";
    private static final String TITLE_B = "Сон и усталость";

    @Test
    void promptStartsWithInstructionAndCarriesAllSurveys() {

        String prompt = PatientAllSurveysPromptBuilder.build(facts());

        assertTrue(prompt.startsWith(PatientAllSurveysPromptBuilder.SYSTEM_INSTRUCTION),
                "инструкция — первым блоком");
        assertTrue(prompt.contains("[КОНЕЦ ИНСТРУКЦИИ]"),
                "по маркеру строится упрощённый повторный промпт");

        assertTrue(prompt.contains("Пациент: возраст 45, заболевания: гипертония"));
        assertTrue(prompt.contains("ОБЪЁМ ДАННЫХ (все опросы пациента)"));
        assertTrue(prompt.contains("Опросов с ответами: 2"));
        assertTrue(prompt.contains("прохождений: 8"));
        assertTrue(prompt.contains("период ответов: 2026-11-01 … 2026-11-05"));

        assertTrue(prompt.contains("1. «" + TITLE_A + "» — ответов: 8; "
                + "вопросов с ответами: 2 из 3"));
        assertTrue(prompt.contains("2. «" + TITLE_B + "» — ответов: 4"));
    }

    /** Динамика по дням, «было → стало» и пропуски — по каждому опросу. */
    @Test
    void questionBlocksCarryDynamicsHalvesAndMisses() {

        String prompt = PatientAllSurveysPromptBuilder.build(facts());

        assertTrue(prompt.contains("[scale] Q2 «Интенсивность усталости» — ответов: 4; "
                + "пропущено (ветвление/не задан): 3"));
        assertTrue(prompt.contains("по дням: 2026-11-01 = 6 (1 отв.); 2026-11-02 = 7 (1 отв.)"));
        assertTrue(prompt.contains("было → стало: среднее 6.5 → 3.5, дельта -3, "
                + "направление: снижение"));
        assertTrue(prompt.contains("тренд: снижение"));
    }

    /** Совпадения между опросами и дни-пересечения — отдельным блоком. */
    @Test
    void crossSurveyCoincidencesArePrintedWithSurveyNames() {

        String prompt = PatientAllSurveysPromptBuilder.build(facts());

        assertTrue(prompt.contains("СОВПАДЕНИЯ МЕЖДУ ОПРОСАМИ"));
        assertTrue(prompt.contains("Дней, когда ответы были по нескольким опросам: 1"));
        assertTrue(prompt.contains("- 2026-11-02: " + TITLE_A + ", " + TITLE_B));
        assertTrue(prompt.contains(TITLE_A + " Q1 «Да» → " + TITLE_B + " Q1: "
                + "в дни с «Да» среднее 6.5 (2 дн.), в остальные дни 3.5 (2 дн.), разница +3"));
    }

    /** Заболевания пациента и средние — рядом с числовыми вопросами. */
    @Test
    void diseaseLinksArePrinted() {

        String prompt = PatientAllSurveysPromptBuilder.build(facts());

        assertTrue(prompt.contains("ЗАБОЛЕВАНИЯ ПАЦИЕНТА И СРЕДНИЕ"));
        assertTrue(prompt.contains("гипертония — " + TITLE_A + " Q2 среднее 5 (4 отв.)"));
    }

    /**
     * В промпте нет персональных данных и свободных ответов: в фактах их нет,
     * а инструкция прямо запрещает модели их придумывать. Заодно проверяется
     * жёсткая структура ответа и запрет выдумывать источники.
     */
    @Test
    void instructionForbidsPersonalDataFreeTextAndInventedSources() {

        String prompt = PatientAllSurveysPromptBuilder.build(facts());

        assertTrue(prompt.contains("ФИО, почты и телефона здесь нет"));
        assertTrue(prompt.contains("свободных текстовых ответов пациента в фактах нет"));
        assertTrue(prompt.contains("3–5 конкретных наблюдений"));
        assertTrue(prompt.contains("1–3 предположения"));
        assertTrue(prompt.contains("ограничения"));

        // Жёсткая структура: ровно четыре поля, источников в контракте нет.
        assertTrue(prompt.contains(
                "{\"overview\":\"...\",\"facts\":[\"...\"],\"hypotheses\":[\"...\"],"
                        + "\"caveats\":[\"...\"]}"));
        assertTrue(prompt.contains("Каждый пункт начинается\n  ровно со слова «Предположение:»")
                        || prompt.contains("Каждый пункт начинается ровно со слова «Предположение:»")
                        || prompt.contains("«Предположение:»"),
                "гипотезы обязаны быть помечены");
        assertTrue(prompt.contains("поле sources заполняет сервер"));
        assertTrue(prompt.contains("выдумывать источники запрещено"));

        assertEquals(-1, prompt.indexOf("Меня зовут"),
                "свободный ответ пациента в промпт не попадает");
    }

    /** Сжатая сборка: инструкция целиком, данные — в пределах бюджета. */
    @Test
    void compactPromptKeepsInstructionWithinBudget() {

        String prompt = PatientAllSurveysPromptBuilder.buildCompact(facts());

        assertTrue(prompt.startsWith(PatientAllSurveysPromptBuilder.SYSTEM_INSTRUCTION));
        assertTrue(prompt.length() <= PatientAllSurveysPromptBuilder.MAX_PROMPT_BUDGET,
                "промпт больше бюджета модель обрывает");
    }

    /** Пустые факты: блоки честно говорят, что ответов нет. */
    @Test
    void emptyFactsGiveHonestBlocks() {

        String prompt = PatientAllSurveysPromptBuilder.build(PatientAllSurveysFacts.Facts.empty());

        assertTrue(prompt.contains("Ответов этого пациента нет ни по одному опросу."));
        assertTrue(prompt.contains("Опросов с ответами нет."));
    }

    /**
     * Последняя ступень, если модель не дала текста: детерминированный разбор
     * по фактам (без модели) — общая картина с числами, факты, помеченные
     * предположения и caveat «сформировано автоматически».
     */
    @Test
    void fallbackIsBuiltFromFactsWithoutModel() {

        SurveyAiAnalysisDto analysis = SurveyAiFallbackBuilder.forPatientSurveys(
                facts(), "stub-model", java.time.Instant.parse("2026-11-30T12:00:00Z"));

        assertTrue(analysis.summary().contains("опросов с ответами 2"));
        assertTrue(analysis.summary().contains("ответов 12"));
        assertTrue(analysis.dynamics().contains("Дневник боли"));

        assertFalse(analysis.patterns().isEmpty(), "факты с числами — в patterns/facts");
        assertTrue(analysis.patterns().stream()
                        .anyMatch(item -> item.contains("Среднее по") || item.contains("среднее")),
                "факты — это числа, а не догадки: " + analysis.patterns());
        assertTrue(analysis.patterns().stream()
                        .anyMatch(item -> item.contains("Сон и усталость")),
                "совпадение между опросами — посчитанный факт");

        assertFalse(analysis.correlations().isEmpty(), "предположения заполнены");
        assertTrue(analysis.correlations().stream()
                        .allMatch(item -> item.startsWith("Предположение: ")),
                "каждое предположение помечено: " + analysis.correlations());

        assertEquals(SurveyAiFallbackBuilder.AUTO_CAVEAT, analysis.caveats().get(0));
        assertEquals("stub-model", analysis.model());
        assertEquals(java.time.OffsetDateTime.parse("2026-11-30T12:00:00Z"),
                analysis.generatedAt());

        assertFalse(analysis.markdown() == null || analysis.markdown().isBlank());
        assertTrue(analysis.markdown().contains("## Общая картина"));
        assertTrue(analysis.markdown().contains("## Факты"));
        assertTrue(analysis.markdown().contains("## Предположения"));
        assertTrue(analysis.markdown().contains("## Ограничения"));
    }

    // ── Подготовка ──────────────────────────────────────────────────

    private static PatientAllSurveysFacts.Facts facts() {

        PatientSurveyFacts.PatientProfile patient = new PatientSurveyFacts.PatientProfile(
                45, List.of("гипертония"), true, true, "Казань");

        PatientSurveyFacts.Facts surveyA = new PatientSurveyFacts.Facts(
                patient,
                4, 4, 8, 2, 3,
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 5),
                List.of(
                        progress("Q1", "Была ли головная боль?", "choice",
                                SurveyFacts.KIND_YES_SHARE, 4, 0, null, 50.0,
                                SurveyFacts.DIRECTION_FLAT, null),
                        progress("Q2", "Интенсивность усталости", "scale",
                                SurveyFacts.KIND_AVERAGE, 4, 3, 5.0, null,
                                SurveyFacts.DIRECTION_DOWN, -0.5)
                ),
                List.of(),
                List.of()
        );

        PatientSurveyFacts.Facts surveyB = new PatientSurveyFacts.Facts(
                patient,
                4, 4, 4, 1, 1,
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 5),
                List.of(
                        progress("Q1", "Часов сна", "scale",
                                SurveyFacts.KIND_AVERAGE, 4, 0, 6.5, null,
                                SurveyFacts.DIRECTION_DOWN, -0.4)
                ),
                List.of(),
                List.of()
        );

        return new PatientAllSurveysFacts.Facts(
                patient,
                2, 8, 8, 12, 3, 4,
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 5),
                List.of(
                        new PatientAllSurveysFacts.SurveyInsight(TEMPLATE_A, TITLE_A, surveyA),
                        new PatientAllSurveysFacts.SurveyInsight(TEMPLATE_B, TITLE_B, surveyB)
                ),
                List.of(new PatientAllSurveysFacts.OverlapDay(
                        LocalDate.of(2026, 11, 2), List.of(TITLE_A, TITLE_B))),
                List.of(new PatientAllSurveysFacts.CrossCoincidence(
                        TITLE_A, "Q1", TITLE_B, "Q1", 6.5, 2, 3.5, 2)),
                List.of(new PatientAllSurveysFacts.DiseaseLink(
                        TITLE_A, "Q2", "гипертония", 5.0, 4))
        );
    }

    private static PatientSurveyFacts.QuestionTrend progress(
            String code,
            String text,
            String type,
            String kind,
            int answers,
            int missed,
            Double average,
            Double yesShare,
            String trend,
            Double perDay
    ) {

        List<PatientSurveyFacts.DayValue> days = List.of(
                new PatientSurveyFacts.DayValue(
                        LocalDate.of(2026, 11, 1), 1, 6.0, 100.0, List.of()),
                new PatientSurveyFacts.DayValue(
                        LocalDate.of(2026, 11, 2), 1, 7.0, 100.0, List.of())
        );

        SurveyFacts.Halves halves = SurveyFacts.KIND_COUNTS.equals(kind)
                ? null
                : new SurveyFacts.Halves(code, kind, 2, 2, 6.5, 3.5);

        return new PatientSurveyFacts.QuestionTrend(
                code, text, type, kind, answers, missed, average, yesShare,
                days, halves, trend, perDay);
    }
}
