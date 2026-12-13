package org.backend.service;

import org.backend.dto.DataSufficiencyDto;
import org.backend.dto.PatientAiAnalysisDto;
import org.backend.dto.SurveyAiAnalysisDto;
import org.backend.dto.SurveyDataSourceDto;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Разбор нового JSON-контракта ИИ-разбора пациента: {@code overview},
 * {@code facts}, {@code hypotheses}, {@code caveats}.
 *
 * <p>Проверяется главное различие, которого раньше не было: наблюдение и
 * предположение — разные блоки. Факты не получают метки, гипотезы получают
 * «Предположение:», markdown собирается с заголовками нового контракта.
 * Прежний контракт ({@code summary}/{@code patterns}/{@code correlations})
 * продолжает разбираться как раньше — ради старых клиентов и упрощённого
 * повтора.
 */
class SurveyAiAnalysisStructuredTest {

    private static final Instant GENERATED = Instant.parse("2026-11-30T12:00:00Z");

    private static final String OVERVIEW =
            "За две недели у пациента 18 ответов по двум опросам: средняя боль 4,1 из 10, "
                    + "в дни с головной болью сон короче. Данных немного, но динамика видна.";

    private static final String FACT_PAIN = "Средняя интенсивность боли 4,1 из 10 (8 отв.).";

    private static final String FACT_SLEEP =
            "В дни с головной болью сон короче на 1,3 часа (5,1 против 6,4).";

    @Test
    void overviewFactsHypothesesAreSeparated() {

        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse("""
                {
                  "overview": "%s",
                  "facts": ["%s", "%s"],
                  "hypotheses": ["Сон и головная боль могут быть связаны"],
                  "caveats": ["Мало дней с данными: 4"]
                }
                """.formatted(OVERVIEW, FACT_PAIN, FACT_SLEEP), "GigaChat", GENERATED);

        // Для старых клиентов — те же значения под прежними именами.
        assertEquals(OVERVIEW, analysis.summary().strip());
        assertEquals(List.of(FACT_PAIN, FACT_SLEEP), analysis.patterns());
        assertEquals(
                List.of("Предположение: Сон и головная боль могут быть связаны"),
                analysis.correlations());

        assertNull(analysis.dynamics(), "в новом контракте dynamics не заполняется");

        // Markdown собран сервером с заголовками нового контракта.
        assertTrue(analysis.markdown().contains("## Общая картина"));
        assertTrue(analysis.markdown().contains("## Факты"));
        assertTrue(analysis.markdown().contains("## Предположения"));
        assertTrue(analysis.markdown().contains("## Ограничения"));
        assertTrue(analysis.markdown().contains(FACT_PAIN));
        assertTrue(analysis.markdown().contains("Предположение: Сон и головная боль"));
    }

    /** Прежний ответ модели разбирается по-прежнему и не превращается в новый. */
    @Test
    void oldContractStillWorksAndIsNotRelabelled() {

        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse("""
                {
                  "summary": "Ответов мало, но динамика ровная за две недели наблюдений.",
                  "dynamics": "Средний балл вырос с 3,2 до 3,9 за две недели.",
                  "patterns": ["Рост числа ответов к концу периода"],
                  "correlations": ["Связь с возрастом"],
                  "caveats": ["Выборка маленькая"]
                }
                """, "GigaChat", GENERATED);

        assertEquals(List.of("Рост числа ответов к концу периода"), analysis.patterns());
        assertEquals(List.of("Связь с возрастом"), analysis.correlations(),
                "прежнее поле correlations не помечается: это старый контракт");
        assertTrue(analysis.markdown().contains("## Кратко"));
        assertTrue(analysis.markdown().contains("## Закономерности"));
        assertTrue(analysis.markdown().contains("## Возможные связи"));
        assertFalse(analysis.markdown().contains("## Факты"),
                "старый разбор не выдаёт себя за новый");
    }

    /**
     * Модель не может подсунуть источники: поля {@code sources} в разборе нет,
     * а итоговый DTO собирает источники сервер. Выдуманная статья не попадает
     * в ответ, даже если модель её написала.
     */
    @Test
    void modelCannotInjectSources() {

        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse("""
                {
                  "overview": "%s",
                  "facts": ["%s"],
                  "hypotheses": ["Сон и боль могут быть связаны"],
                  "caveats": ["Мало дней с данными"],
                  "sources": [
                    {"title": "Fake Journal 2020", "note": "doi:10.1000/fake"},
                    {"title": "https://example.org/study", "note": "PMID 12345"}
                  ]
                }
                """.formatted(OVERVIEW, FACT_PAIN), "GigaChat", GENERATED);

        List<SurveyDataSourceDto> serverSources =
                SurveyAnalysisSources.of("GigaChat", List.of());

        PatientAiAnalysisDto patient = PatientAiAnalysisDto.of(
                analysis,
                2,
                LocalDate.of(2026, 11, 1),
                LocalDate.of(2026, 11, 15),
                new DataSufficiencyDto(56, "medium", 18, 8, 2, 4, 15,
                        List.of("мало ответов: 18")),
                serverSources
        );

        assertEquals(serverSources, patient.sources());
        assertFalse(patient.sources().stream()
                        .anyMatch(source -> source.title().contains("Fake")
                                || source.note().contains("doi")
                                || source.note().contains("http")),
                "в источники попадает только собранное сервером");
    }

    /** Гипотезу, уже помеченную моделью, сервер второй раз не помечает. */
    @Test
    void alreadyMarkedHypothesisIsNotDoubled() {

        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse("""
                {
                  "overview": "%s",
                  "facts": ["%s"],
                  "hypotheses": ["Предположение: связь может быть обратной"],
                  "caveats": ["Мало данных"]
                }
                """.formatted(OVERVIEW, FACT_PAIN), "GigaChat", GENERATED);

        assertEquals(List.of("Предположение: связь может быть обратной"),
                analysis.correlations());
    }

    /** Markdown модели не перезаписывается серверным. */
    @Test
    void modelMarkdownWins() {

        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse("""
                {
                  "overview": "%s",
                  "facts": ["%s"],
                  "hypotheses": ["Сон и боль связаны"],
                  "caveats": ["Мало данных"],
                  "markdown": "## Свой разбор\\n\\nТекст разбора модели, а не сервера."
                }
                """.formatted(OVERVIEW, FACT_PAIN), "GigaChat", GENERATED);

        assertEquals("## Свой разбор\n\nТекст разбора модели, а не сервера.", analysis.markdown());
    }

    /** Пустые списки — не повод терять разбор: остаётся общая картина. */
    @Test
    void overviewAloneKeepsTheAnalysis() {

        SurveyAiAnalysisDto analysis = SurveyAiAnalysisService.parse("""
                {"overview": "%s", "facts": [], "hypotheses": [], "caveats": []}
                """.formatted(OVERVIEW), "GigaChat", GENERATED);

        assertEquals(OVERVIEW, analysis.summary().strip());
        assertTrue(analysis.patterns().isEmpty());
        assertTrue(analysis.correlations().isEmpty());
        assertTrue(analysis.markdown().contains("## Общая картина"),
                "общая картина — это уже разбор");
        assertFalse(analysis.markdown().contains("## Факты"),
                "пустые разделы не печатаются");
    }
}
