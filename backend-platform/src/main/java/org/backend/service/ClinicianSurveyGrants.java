package org.backend.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Постоянный доступ врача к закрытому опросу (grant) — «ввёл код один раз».
 *
 * Механика v176: код закрытого опроса нужен пациенту каждый раз (код
 * расходуется на новое назначение), а врачу — один раз, чтобы получить
 * возможность назначать этот опрос своим пациентам. Врачебный ввод кода
 * создаёт строку {@code surveys.clinician_survey_grants} и **не**
 * увеличивает {@code used_count}: код не расходуется.
 *
 * Создатель опроса имеет доступ без grant (проверяется по
 * {@code created_by_account_id}), поэтому для своего опроса строка не
 * обязательна — {@link #grant} в этом случае просто идемпотентно создаёт её.
 * Отзыв или удаление кода доступ не отбирает: {@code source_code_id} —
 * ON DELETE SET NULL, это след «каким кодом выдан», а не ключ.
 */
@Component
public class ClinicianSurveyGrants {

    private final JdbcTemplate jdbc;

    public ClinicianSurveyGrants(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Есть ли у врача постоянный доступ к закрытому опросу. */
    public boolean hasGrant(UUID accountId, UUID templateId) {

        if (accountId == null || templateId == null) {
            return false;
        }

        Integer found = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM surveys.clinician_survey_grants
                         WHERE account_id = ? AND template_id = ?
                        """,
                Integer.class,
                accountId,
                templateId
        );

        return found != null && found > 0;
    }

    /**
     * Выдать доступ (идемпотентно).
     *
     * @return {@code true}, если строка создана этим вызовом, {@code false} —
     *         доступ уже был; повторный ввод кода не ошибка
     */
    public boolean grant(UUID accountId, UUID templateId, UUID sourceCodeId) {

        List<UUID> inserted = jdbc.query("""
                        INSERT INTO surveys.clinician_survey_grants
                            (account_id, template_id, source_code_id)
                        VALUES (?, ?, ?)
                        ON CONFLICT (account_id, template_id) DO NOTHING
                        RETURNING account_id
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                accountId,
                templateId,
                sourceCodeId
        );

        return !inserted.isEmpty();
    }
}
