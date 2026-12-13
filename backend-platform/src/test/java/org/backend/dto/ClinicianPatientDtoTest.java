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
 * JSON списка пациентов кабинета остаётся аддитивным (v186): в конец
 * {@link ClinicianPatientDto} добавлены {@code lastSurveyTitle} и
 * {@code lastSurveyStatusCode}, поэтому старые клиенты продолжают читать
 * прежние поля, а новый UI показывает название и статус последнего
 * прохождения. Отсутствие прохождений — честный {@code null}, а не
 * выдуманный статус.
 *
 * <p>Миграция 31 добавила последним полем {@code addedAt} — «когда врач
 * добавил пациента в «мои»». Прежние поля сохранили имена и порядок, поэтому
 * веб, написанный до переделки, продолжает читать свой набор.
 */
class ClinicianPatientDtoTest {

    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    /** Как в Spring Boot: java.time — ISO-строкой, а не числами. */
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void lastSurveyIsAddedAfterTheOldFields() {
        ClinicianPatientDto dto = new ClinicianPatientDto(
                PATIENT,
                ACCOUNT,
                "Анна Петрова",
                "anna@example.ru",
                3,
                4,
                OffsetDateTime.parse("2026-10-28T09:20:00+03:00"),
                "Дневник боли",
                "completed",
                OffsetDateTime.parse("2026-11-01T08:00:00+03:00"),
                OffsetDateTime.parse("2026-11-02T10:00:00+03:00")
        );

        JsonNode json = mapper.valueToTree(dto);

        // Прежние поля на месте и не переименованы.
        assertEquals(PATIENT.toString(), json.get("patientId").asText());
        assertEquals(ACCOUNT.toString(), json.get("accountId").asText());
        assertEquals("Анна Петрова", json.get("displayName").asText());
        assertEquals("anna@example.ru", json.get("email").asText());
        assertEquals(3, json.get("completed").asInt());
        assertEquals(4, json.get("total").asInt());
        assertTrue(json.get("lastActivityAt").isTextual());

        // Поля v186 идут сразу за прежними, в прежнем порядке.
        assertEquals("Дневник боли", json.get("lastSurveyTitle").asText());
        assertEquals("completed", json.get("lastSurveyStatusCode").asText());

        String[] names = new String[11];
        int index = 0;
        for (var it = json.fieldNames(); it.hasNext(); ) {
            names[index++] = it.next();
        }
        assertEquals("lastSurveyTitle", names[names.length - 4]);
        assertEquals("lastSurveyStatusCode", names[names.length - 3]);

        // Поле миграции 31 — дата добавления; миграция 44 добавила последним
        // acceptedAt («пациент у врача с …»), чтобы старый клиент его не ждал.
        assertEquals("addedAt", names[names.length - 2]);
        assertEquals("acceptedAt", names[names.length - 1]);
        assertTrue(json.get("addedAt").isTextual());
        assertEquals("2026-11-02T10:00:00+03:00", json.get("acceptedAt").asText());
    }

    /** Прохождений нет — поля остаются в JSON, но со значением null. */
    @Test
    void patientWithoutSurveysHasNullLastSurvey() {
        ClinicianPatientDto dto = new ClinicianPatientDto(
                PATIENT, ACCOUNT, "Анна Петрова", null, 0, 0, null, null, null, null, null
        );

        JsonNode json = mapper.valueToTree(dto);

        assertEquals(0, json.get("total").asInt());
        assertTrue(json.get("lastActivityAt").isNull());
        assertTrue(json.get("lastSurveyTitle").isNull());
        assertTrue(json.get("lastSurveyStatusCode").isNull());
        assertTrue(json.get("addedAt").isNull(), "Общий список: пары «врач + пациент» нет");
        assertTrue(json.get("acceptedAt").isNull(), "Общий список: связи и согласия нет");
        assertEquals(11, json.size());
    }
}
