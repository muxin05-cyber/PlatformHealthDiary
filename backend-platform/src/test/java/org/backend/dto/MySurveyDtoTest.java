package org.backend.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JSON «Моих опросов» остаётся аддитивным (v250): {@code recommendedTime}
 * добавлено последним полем {@link MySurveyDto}, поэтому старые клиенты
 * (в том числе Kotlin-DTO мобильного приложения, который это поле ещё не
 * знает) продолжают читать прежние поля, а новое просто не замечают.
 *
 * <p>Проверяется только сборка JSON без БД: значение поля берёт SQL
 * ({@code to_char(time_of_day,'HH24:MI')}), здесь важно, что оно уходит
 * строкой {@code "HH:mm"} и что {@code null} не ломает остальные поля.
 */
class MySurveyDtoTest {

    private static final UUID TEMPLATE =
            UUID.fromString("33333333-3333-3333-3333-333333333333");

    /** Как в Spring Boot: java.time — ISO-строкой, а не числами. */
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void recommendedTimeIsAddedAfterTheOldFields() {

        JsonNode json = mapper.valueToTree(dto("09:00"));

        // Прежние поля на месте и не переименованы.
        assertEquals(TEMPLATE.toString(), json.get("id").asText());
        assertEquals(TEMPLATE.toString(), json.get("templateId").asText());
        assertEquals("Дневник боли", json.get("title").asText());
        assertEquals("PENDING", json.get("status").asText());
        assertEquals("clinician", json.get("assignedBy").get("kind").asText());
        assertTrue(json.get("assignedAt").isTextual());
        assertEquals("09:00", json.get("recommendedTime").asText());

        // Новое поле — последнее в порядке сериализации: старые клиенты
        // читают прежние поля по именам, а не по позиции, но порядок
        // фиксируем, чтобы следующая вставка не оказалась в середине.
        String lastName = null;

        for (var it = json.fieldNames(); it.hasNext(); ) {
            lastName = it.next();
        }

        assertEquals("recommendedTime", lastName);
    }

    /** Время не задано (нет назначения или расписание без времени) — null. */
    @Test
    void missingRecommendedTimeIsNull() {

        JsonNode json = mapper.valueToTree(dto(null));

        assertTrue(json.get("recommendedTime").isNull());
        assertEquals("Дневник боли", json.get("title").asText());
    }

    private static MySurveyDto dto(String recommendedTime) {
        return new MySurveyDto(
                TEMPLATE,
                TEMPLATE,
                UUID.fromString("44444444-4444-4444-4444-444444444444"),
                123456,
                "Дневник боли",
                "Описание",
                "Боль",
                "Петрова А.",
                "public",
                true,
                "PENDING",
                5,
                1,
                OffsetDateTime.parse("2026-10-28T09:00:00+03:00"),
                null,
                AssignedByDto.clinician("Петрова А."),
                OffsetDateTime.parse("2026-10-28T09:00:00+03:00"),
                OffsetDateTime.parse("2026-10-27T09:00:00+03:00"),
                recommendedTime
        );
    }
}
