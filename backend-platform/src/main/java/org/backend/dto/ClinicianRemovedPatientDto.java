package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Пациент, убранный врачом из «моих» (GET /api/clinician/patients/removed).
 *
 * <p>«Удалённые» — не удалённые данные: пациент, его прохождения, ответы и
 * заметки остаются в базе. Это список тех, кого врач убрал из своего кабинета:
 * строки в {@code users.clinician_patients} нет, а в
 * {@code users.clinician_history} есть {@code patient_removed} — оттуда и
 * берётся дата. Восстановление возвращает пациента в «мои»
 * (POST .../restore).
 *
 * @param patientId   {@code users.users.id};
 * @param accountId   {@code users.accounts.id} аккаунта пациента; {@code null}
 *                    — связи с аккаунтом нет (старые/тестовые данные);
 * @param displayName имя, по которому пациент показывается: расшифрованные имя
 *                    и фамилия, иначе почта, иначе «Пациент»; если пациента
 *                    уже нет в базе — сохранённое в событии имя;
 * @param email       расшифрованная почта или {@code null};
 * @param removedAt   когда врач убрал пациента (последнее удаление);
 *                    {@code null} — дата неизвестна (события старше ленты)
 */
public record ClinicianRemovedPatientDto(
        UUID patientId,
        UUID accountId,
        String displayName,
        String email,
        OffsetDateTime removedAt
) {
}
