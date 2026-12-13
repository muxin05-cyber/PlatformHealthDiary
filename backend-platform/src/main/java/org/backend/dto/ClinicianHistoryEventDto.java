package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Событие ленты кабинета врача (GET /api/clinician/history, миграция 31).
 *
 * <p>Лента — не аудит безопасности, а «что происходило по моим пациентам»:
 * пациент добавлен в «мои» / убран / восстановлен, добавлена заметка, пройден
 * опрос, пациент отменил опрос. События пишутся в
 * {@code users.clinician_history} и переживают удаление пациента: тогда
 * {@code patient.id} равен {@code null}, а имя приходит из
 * {@code details.displayName} — сохранённое на момент события.
 *
 * @param id      идентификатор события; сортировка ленты идёт по времени, id
 *                нужен клиенту как ключ списка;
 * @param type    {@code patient_added | patient_removed | patient_restored |
 *                note_added | survey_completed | survey_removed} — тот же
 *                набор, что в CHECK {@code clinician_history_event_type_check};
 * @param at      когда произошло событие (серверное время, ISO-8601);
 * @param patient о ком событие: {@code id} — {@code users.users.id} или
 *                {@code null} (пациент удалён из базы), {@code displayName} —
 *                имя, по которому событие показывается в ленте;
 * @param summary готовая строка для ленты (собирается сервером, чтобы клиент
 *                не повторял правила склонений и форматирования);
 * @param details те же данные машинно-читаемо: {@code displayName},
 *                {@code noteId} и {@code preview} у заметки, {@code surveyTitle}
 *                и {@code instanceId} у пройденного опроса, {@code surveyTitle}
 *                и {@code templateId} у отменённого, {@code addedAt} и т. п.
 *                Набор ключей зависит от типа события.
 */
public record ClinicianHistoryEventDto(
        UUID id,
        String type,
        OffsetDateTime at,
        Patient patient,
        String summary,
        Map<String, Object> details
) {

    /**
     * Пациент события.
     *
     * @param id          {@code users.users.id}; {@code null} — пациента в базе
     *                    больше нет, показывается только сохранённое имя;
     * @param displayName имя на момент события (расшифрованное текущее, если
     *                    пациент ещё существует; иначе сохранённое в details)
     */
    public record Patient(UUID id, String displayName) {
    }
}
