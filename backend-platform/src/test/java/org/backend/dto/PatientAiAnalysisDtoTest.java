package org.backend.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JSON общего разбора пациента по всем опросам: <b>аддитивный</b> контракт и
 * инвариант «старые поля = новые».
 *
 * <p>Проверяется ровно то, на что опираются клиенты:
 *
 * <ul>
 *   <li>прежние поля ({@code summary}, {@code dynamics}, {@code patterns},
 *       {@code correlations}, {@code caveats}, {@code markdown},
 *       {@code surveysCount}, {@code from}, {@code to}) остались на месте и
 *       под теми же именами;</li>
 *   <li>новые блоки ({@code overview}, {@code facts}, {@code hypotheses},
 *       {@code dataSufficiency}, {@code sources}) добавлены <b>в конец</b>;</li>
 *   <li>{@code summary = overview}, {@code patterns = facts},
 *       {@code correlations = hypotheses} — старый клиент видит тот же разбор;</li>
 *   <li>гипотезы помечены «Предположение:»;</li>
 *   <li>у источников ровно два поля {@code title}/{@code note} — ни URL, ни
 *       DOI, ни авторов, которые модель могла бы выдумать.</li>
 * </ul>
 */
class PatientAiAnalysisDtoTest {

    /** Как в Spring Boot: java.time — ISO-строкой, а не числами. */
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private static DataSufficiencyDto sufficiency() {
        return new DataSufficiencyDto(
                56, "medium", 18, 8, 2, 4, 7,
                List.of("мало ответов: 18 (для полной оценки нужно 40)")
        );
    }

    private static List<SurveyDataSourceDto> sources() {
        return List.of(
                new SurveyDataSourceDto(
                        SurveyDataSourceDto.GENERAL_TITLE,
                        "внешние источники не цитировались"),
                new SurveyDataSourceDto(
                        "Гайдлайн по головной боли",
                        "Документ базы знаний опроса «Дневник боли»")
        );
    }

    @Test
    void oldFieldsKeepTheirNamesAndNewBlocksAreAddedAtTheEnd() {

        PatientAiAnalysisDto dto = new PatientAiAnalysisDto(
                OffsetDateTime.parse("2026-11-30T20:00:00Z"),
                "GigaChat",
                "Сводка по двум опросам.",
                "Динамика.",
                List.of("Средняя боль 4,1 из 10"),
                List.of("Возможная связь сна и боли"),
                List.of("Ограничение"),
                "## Кратко\n\nСводка по двум опросам.",
                2,
                LocalDate.of(2026, 11, 2),
                LocalDate.of(2026, 11, 30),
                null,
                null,
                null,
                sufficiency(),
                sources()
        );

        JsonNode json = mapper.valueToTree(dto);

        // Прежние поля — те же имена, те же значения.
        assertEquals("2026-11-30T20:00:00Z", json.get("generatedAt").asText());
        assertEquals("GigaChat", json.get("model").asText());
        assertEquals("Сводка по двум опросам.", json.get("summary").asText());
        assertEquals("Динамика.", json.get("dynamics").asText());
        assertEquals("Средняя боль 4,1 из 10", json.get("patterns").get(0).asText());
        assertEquals("Ограничение", json.get("caveats").get(0).asText());
        assertTrue(json.get("markdown").isTextual());
        assertEquals(2, json.get("surveysCount").asInt());
        assertEquals("2026-11-02", json.get("from").asText());
        assertEquals("2026-11-30", json.get("to").asText());

        // Новые блоки: overview/facts/hypotheses — те же значения.
        assertEquals("Сводка по двум опросам.", json.get("overview").asText());
        assertEquals("Средняя боль 4,1 из 10", json.get("facts").get(0).asText());
        assertEquals("Предположение: Возможная связь сна и боли",
                json.get("hypotheses").get(0).asText());
        assertEquals(json.get("correlations").get(0).asText(),
                json.get("hypotheses").get(0).asText(),
                "correlations = hypotheses: старый клиент видит то же");

        JsonNode data = json.get("dataSufficiency");
        assertEquals(56, data.get("score").asInt());
        assertEquals("medium", data.get("level").asText());
        assertEquals(18, data.get("answers").asInt());
        assertEquals(8, data.get("passages").asInt());
        assertEquals(2, data.get("surveys").asInt());
        assertEquals(4, data.get("daysWithData").asInt());
        assertEquals(7, data.get("periodDays").asInt());
        assertEquals(1, data.get("reasons").size());

        JsonNode firstSource = json.get("sources").get(0);
        assertEquals(SurveyDataSourceDto.GENERAL_TITLE, firstSource.get("title").asText());
        assertTrue(firstSource.get("note").isTextual());
        assertEquals(2, firstSource.size(), "у источника только title и note");

        String[] names = new String[16];
        int index = 0;

        for (var it = json.fieldNames(); it.hasNext(); ) {
            names[index++] = it.next();
        }

        assertEquals("caveats", names[6]);
        assertEquals("markdown", names[7]);
        assertEquals("surveysCount", names[8]);
        assertEquals("from", names[9]);
        assertEquals("to", names[10]);
        assertEquals("overview", names[11], "новые блоки — в конце: старый разбор не сдвинулся");
        assertEquals("facts", names[12]);
        assertEquals("hypotheses", names[13]);
        assertEquals("dataSufficiency", names[14]);
        assertEquals("sources", names[15]);
    }

    /** Ответа нет: объём нулевой, периода нет — поля остаются в JSON. */
    @Test
    void noAnswersHaveZeroCountAndNoPeriod() {

        PatientAiAnalysisDto dto = PatientAiAnalysisDto.of(
                new SurveyAiAnalysisDto(
                        OffsetDateTime.parse("2026-11-30T20:00:00Z"),
                        "stub-model",
                        "Пока нет ответов этого пациента",
                        null,
                        List.of(),
                        List.of(),
                        List.of("Ответов пока нет"),
                        "Пока нет ответов этого пациента"
                ),
                0,
                null,
                null,
                DataSufficiencyDto.empty(),
                List.of(new SurveyDataSourceDto(
                        SurveyDataSourceDto.NO_DATA_TITLE, "Модель не вызывалась"))
        );

        JsonNode json = mapper.valueToTree(dto);

        assertEquals(0, json.get("surveysCount").asInt());
        assertTrue(json.get("from").isNull());
        assertTrue(json.get("to").isNull());
        assertEquals("stub-model", json.get("model").asText());
        assertEquals("Пока нет ответов этого пациента", json.get("summary").asText());
        assertEquals("Пока нет ответов этого пациента", json.get("overview").asText());
        assertTrue(json.get("caveats").get(0).isTextual());
        assertFalse(json.get("caveats").isEmpty());
        assertTrue(json.get("facts").isEmpty());
        assertTrue(json.get("hypotheses").isEmpty());

        assertEquals(0, json.get("dataSufficiency").get("score").asInt());
        assertEquals("low", json.get("dataSufficiency").get("level").asText());
        assertEquals(0, json.get("dataSufficiency").get("periodDays").asInt());
        assertEquals(SurveyDataSourceDto.NO_DATA_TITLE,
                json.get("sources").get(0).get("title").asText());
    }

    /** Конструктор защищает от {@code null}: клиент не увидит null вместо массива. */
    @Test
    void nullListsBecomeEmptyArraysAndDefaultSufficiency() {

        PatientAiAnalysisDto dto = new PatientAiAnalysisDto(
                null, null, null, null, null, null, null, null, 0, null, null,
                null, null, null, null, null);

        JsonNode json = mapper.valueToTree(dto);

        assertTrue(json.get("patterns").isArray());
        assertTrue(json.get("correlations").isArray());
        assertTrue(json.get("caveats").isArray());
        assertTrue(json.get("facts").isArray());
        assertTrue(json.get("hypotheses").isArray());
        assertTrue(json.get("sources").isArray());
        assertEquals(0, json.get("patterns").size());

        JsonNode data = json.get("dataSufficiency");
        assertEquals(0, data.get("score").asInt());
        assertEquals("low", data.get("level").asText());
        assertFalse(data.get("reasons").isEmpty(), "причина нулевой оценки видна клиенту");
    }

    /**
     * Гипотезы помечаются один раз: модель могла уже написать «Возможно, …»,
     * а fallback — «Предположение: …». Двойной метки быть не должно.
     */
    @Test
    void hypothesesAreMarkedExactlyOnce() {

        PatientAiAnalysisDto dto = new PatientAiAnalysisDto(
                null, "GigaChat", "Обзор данных пациента.", null,
                List.of(), List.of(), List.of(), null, 1, null, null,
                "Обзор данных пациента.",
                List.of("Средняя боль 4,1 из 10"),
                List.of(
                        "Возможно, сон связан с болью",
                        "Связь с возрастом",
                        "Предположение: заболевание может влиять на усталость"
                ),
                sufficiency(),
                sources()
        );

        assertEquals(
                List.of(
                        "Возможно, сон связан с болью",
                        "Предположение: Связь с возрастом",
                        "Предположение: заболевание может влиять на усталость"
                ),
                dto.hypotheses()
        );

        assertEquals(dto.hypotheses(), dto.correlations(), "прежнее имя = новое значение");
        assertEquals(dto.facts(), dto.patterns());
        assertEquals(dto.overview(), dto.summary());
    }

    /** Уровень выводится из оценки, если пришёл неизвестный. */
    @Test
    void levelIsDerivedFromScoreWhenUnknown() {

        assertEquals("low", new DataSufficiencyDto(39, null, 0, 0, 0, 0, 0, List.of()).level());
        assertEquals("medium", new DataSufficiencyDto(40, "что-то", 0, 0, 0, 0, 0, List.of()).level());
        assertEquals("medium", new DataSufficiencyDto(69, null, 0, 0, 0, 0, 0, List.of()).level());
        assertEquals("high", new DataSufficiencyDto(70, null, 0, 0, 0, 0, 0, List.of()).level());
        assertEquals(100, new DataSufficiencyDto(500, null, 0, 0, 0, 0, 0, List.of()).score(),
                "оценка не выходит за шкалу");
        assertEquals(0, new DataSufficiencyDto(-5, null, 0, 0, 0, 0, 0, List.of()).score());
    }
}
