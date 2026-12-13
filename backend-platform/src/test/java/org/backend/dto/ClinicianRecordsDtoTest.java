package org.backend.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Контракт JSON новых DTO кабинета врача (v194).
 *
 * Клиент без сборщика не знает Java-классов: он читает ответы как объекты
 * JS, поэтому имена полей и формат дат — часть договора. Тест фиксирует:
 * профиль врача отдаётся теми же именами, что локальный
 * {@code creatorProfile} (включая {@code photo}), {@code updatedAt} —
 * число, {@code createdAt} — ISO-8601, {@code nextVisitDate} у заметки и у
 * списка может быть {@code null}, а частичный PUT принимает только
 * присланные поля.
 * Паролей, токенов и служебных колонок в JSON нет.
 */
class ClinicianRecordsDtoTest {

    /** Как в Spring Boot: даты строками ISO-8601, а не массивами. */
    private static final ObjectMapper JSON = new ObjectMapper()
            .findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void doctorProfileUsesCreatorProfileFieldNames() throws Exception {
        DoctorProfileDto profile = new DoctorProfileDto();
        profile.setFirstName("Анна");
        profile.setLastName("Петрова");
        profile.setProfession("Кардиолог");
        profile.setPosition("Заведующая");
        profile.setWorkplace("Клиника №1");
        profile.setCity("Москва");
        profile.setEmail("anna@clinic.ru");
        profile.setPhone("+7 900 000-00-00");
        profile.setBio("О практике");
        profile.setPhoto("data:image/png;base64,AAA");
        profile.setUpdatedAt(1_790_000_000_000L);

        JsonNode node = JSON.readTree(JSON.writeValueAsString(profile));

        for (String field : List.of(
                "firstName", "lastName", "profession", "position", "workplace",
                "city", "email", "phone", "bio", "photo", "updatedAt"
        )) {
            assertTrue(node.has(field), "Нет поля " + field + " в " + node);
        }

        assertEquals("data:image/png;base64,AAA", node.get("photo").asText());
        assertEquals(1_790_000_000_000L, node.get("updatedAt").asLong());

        // Служебных полей аккаунта в ответе быть не должно.
        for (String forbidden : List.of("accountId", "password", "token", "emailHash")) {
            assertFalse(node.has(forbidden), "Лишнее поле " + forbidden);
        }
    }

    /** Частичный PUT: неприсланные поля остаются null («не менять»). */
    @Test
    void doctorProfileReadsOnlyProvidedFields() throws Exception {
        DoctorProfileDto profile = JSON.readValue(
                "{\"photo\":\"data:image/png;base64,AA\"}",
                DoctorProfileDto.class
        );

        assertEquals("data:image/png;base64,AA", profile.getPhoto());
        assertNull(profile.getFirstName(), "Поле не пришло — не менять");
        assertNull(profile.getBio());
        assertEquals(0L, profile.getUpdatedAt());
    }

    /** Ответ вкладки «Заметки»: ISO-дата заметки, nullable дата приёма и дата в заметке. */
    @Test
    void notesJsonKeepsIsoDatesAndNullableVisit() throws Exception {
        UUID id = UUID.fromString("33333333-3333-3333-3333-333333333333");
        ClinicianNotesDto dto = new ClinicianNotesDto(
                List.of(
                        new ClinicianNoteDto(
                                id,
                                "Контроль через месяц",
                                OffsetDateTime.parse("2026-10-30T12:30:00+03:00"),
                                LocalDate.parse("2026-11-12")
                        ),
                        new ClinicianNoteDto(
                                UUID.fromString("44444444-4444-4444-4444-444444444444"),
                                "Без даты приёма",
                                OffsetDateTime.parse("2026-10-29T09:00:00+03:00"),
                                null
                        )
                ),
                null
        );

        JsonNode node = JSON.readTree(JSON.writeValueAsString(dto));

        assertEquals(id.toString(), node.at("/notes/0/id").asText());
        assertEquals("Контроль через месяц", node.at("/notes/0/text").asText());
        assertEquals("2026-10-30T12:30:00+03:00", node.at("/notes/0/createdAt").asText());
        /* v197: дата приёма — ISO-дата без времени и часового пояса
           (<input type="date"> на клиенте), отсутствие — null. */
        assertEquals("2026-11-12", node.at("/notes/0/nextVisitDate").asText());
        assertTrue(node.at("/notes/1/nextVisitDate").isNull(), "Дата не указана — null");
        assertTrue(node.get("nextVisitDate").isNull(), "Дата приёма не назначена — null");
    }
}
