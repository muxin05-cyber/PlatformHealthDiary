package org.backend.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JSON кабинета врача остаётся аддитивным (v185): {@code assignedByMe}
 * добавлено в конец {@link ClinicianPatientSurveyDto}, поэтому старые
 * клиенты продолжают читать прежние поля, а карточка пациента
 * ({@link ClinicianPatientDetailDto}) отдаёт профиль вложенным объектом,
 * а не плоской россыпью полей.
 */
class ClinicianPatientDetailDtoTest {

    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    /** Как в Spring Boot: java.time — ISO-строкой, а не числами. */
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void assignedByMeIsAddedAfterTheOldFields() {
        ClinicianPatientSurveyDto dto = new ClinicianPatientSurveyDto(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Дневник боли",
                "2026-10-28",
                "COMPLETED",
                "completed",
                2,
                3,
                "patient",
                OffsetDateTime.parse("2026-10-28T09:00:00+03:00"),
                OffsetDateTime.parse("2026-10-28T09:20:00+03:00"),
                true,
                "full",
                100
        );

        JsonNode json = mapper.valueToTree(dto);

        // Прежние поля на месте и не переименованы.
        assertEquals("Дневник боли", json.get("title").asText());
        assertEquals("2026-10-28", json.get("date").asText());
        assertEquals(3, json.get("questionsTotal").asInt());
        assertEquals("patient", json.get("respondentCode").asText());
        assertTrue(json.get("startedAt").isTextual());
        assertTrue(json.get("assignedByMe").asBoolean());

        // Новые поля — в конце в порядке сериализации: repeatType (миграция 35)
        // добавлен после assignedByMe, completionPercent — после repeatType.
        // Ветвящийся опрос: отвечено 2 из 3, но он завершён — 100.
        assertEquals("full", json.get("repeatType").asText());
        assertEquals(100, json.get("completionPercent").asInt());

        String[] names = new String[14];
        int index = 0;
        for (var it = json.fieldNames(); it.hasNext(); ) {
            names[index++] = it.next();
        }
        assertEquals("assignedByMe", names[names.length - 3]);
        assertEquals("repeatType", names[names.length - 2]);
        assertEquals("completionPercent", names[names.length - 1]);
    }

    @Test
    void detailCarriesProfileAsNestedObject() {
        ProfileDto profile = new ProfileDto();
        profile.setFirstName("Анна");
        profile.setAge("34");
        profile.setChronicDiseases(List.of("Мигрень"));

        ClinicianPatientDetailDto dto = new ClinicianPatientDetailDto(
                PATIENT,
                ACCOUNT,
                "Анна Петрова",
                "anna@example.ru",
                1,
                2,
                OffsetDateTime.parse("2026-10-28T09:00:00+03:00"),
                profile,
                OffsetDateTime.parse("2026-11-01T08:00:00+03:00"),
                OffsetDateTime.parse("2026-11-02T10:00:00+03:00")
        );

        JsonNode json = mapper.valueToTree(dto);

        assertEquals(PATIENT.toString(), json.get("patientId").asText());
        assertEquals(ACCOUNT.toString(), json.get("accountId").asText());
        assertEquals("Анна Петрова", json.get("displayName").asText());
        assertEquals(2, json.get("total").asInt());
        assertEquals("34", json.get("profile").get("age").asText());
        assertEquals("Мигрень", json.get("profile").get("chronicDiseases").get(0).asText());

        // Миграция 44: «пациент с …» и дата первого запроса — аддитивные поля
        // в конце карточки, чтобы старые читатели не сломались.
        assertTrue(json.get("addedAt").isTextual());
        assertEquals("2026-11-02T10:00:00+03:00", json.get("acceptedAt").asText());
    }

    /** Профиля нет (нет связи с аккаунтом) — поле отсутствует, JSON валиден. */
    @Test
    void detailWithoutProfileServesTheRestOfTheCard() {
        ClinicianPatientDetailDto dto = new ClinicianPatientDetailDto(
                PATIENT, null, "Пациент", null, 0, 0, null, null, null, null
        );

        JsonNode json = mapper.valueToTree(dto);

        assertEquals("Пациент", json.get("displayName").asText());
        assertEquals(0, json.get("total").asInt());
        assertTrue(json.get("profile").isNull());
        assertFalse(json.get("lastActivityAt").isTextual());
    }
}
