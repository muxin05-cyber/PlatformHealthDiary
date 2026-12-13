package org.backend.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Связь accountId → patientId через users.account_patient_links.
 * Мобильный клиент везде передаёт accountId; данные пациентов
 * (прохождения, ответы, чат) привязаны к users.users.id.
 * Если связи нет (старые/тестовые данные) — считаем id совпадающим.
 */
@Component
public class PatientResolver {

    private final JdbcTemplate jdbc;

    public PatientResolver(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID resolvePatientId(UUID accountId) {
        List<UUID> patientIds = jdbc.query(
                "SELECT patient_id FROM users.account_patient_links " +
                        "WHERE account_id = ? ORDER BY created_at LIMIT 1",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                accountId
        );

        return patientIds.isEmpty() ? accountId : patientIds.get(0);
    }
}
