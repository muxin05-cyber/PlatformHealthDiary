package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Пациент в кабинете врача (GET /api/clinician/patients).
 *
 * @param patientId     users.users.id — к нему привязаны прохождения;
 * @param accountId     users.accounts.id — аккаунт для входа;
 * @param displayName   расшифрованные имя и фамилия;
 * @param email         расшифрованная почта;
 * @param completed     сколько прохождений завершено;
 * @param total         сколько прохождений всего;
 * @param lastActivityAt последняя активность (завершение или начало);
 * @param lastSurveyTitle название последнего прохождения
 *                        ({@code survey_template_versions.title}) или {@code null},
 *                        если прохождений нет;
 * @param lastSurveyStatusCode реальный {@code survey_instances.status} последнего
 *                        прохождения ({@code active|partial|completed|abandoned})
 *                        или {@code null}, если прохождений нет;
 * @param addedAt         когда врач добавил пациента в «мои»
 *                        ({@code users.clinician_patients.added_at}, миграция 31);
 *                        {@code null} — это общий список
 *                        ({@code GET /api/clinician/patients/all}), а не «мои
 *                        пациенты»: в общем списке пары «врач + пациент» нет
 *                        по определению;
 * @param acceptedAt      «пациент у врача с …» (миграция 44): когда пациент
 *                        подтвердил добавление
 *                        ({@code responded_at}, для связей до миграции 44 —
 *                        {@code added_at}). В «Моих пациентах» значение всегда
 *                        заполнено, потому что в списке только принятые связи;
 *                        в общем списке — {@code null}, как и {@code addedAt}.
 */
public record ClinicianPatientDto(
        UUID patientId,
        UUID accountId,
        String displayName,
        String email,
        int completed,
        int total,
        OffsetDateTime lastActivityAt,
        String lastSurveyTitle,
        String lastSurveyStatusCode,
        OffsetDateTime addedAt,
        OffsetDateTime acceptedAt
) {
}
