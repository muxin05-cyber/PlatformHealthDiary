package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Скрытый пациент в списке {@code GET /api/clinician/patients/hidden}.
 *
 * <p>Скрытие — личная настройка отображения у конкретного врача: пациент
 * пропадает из {@code GET /api/clinician/patients} и из аналитики этого
 * врача, но прохождения, ответы и заметки остаются, а другой врач видит
 * пациента как раньше.
 *
 * <p>Поля — те же, что у строки списка пациентов, без счётчиков прохождений
 * (список скрытых нужен, чтобы вернуть пациента, а не чтобы читать его
 * статистику).
 *
 * @param patientId   users.users.id пациента;
 * @param accountId   аккаунт пациента (первая связь по времени); {@code null} —
 *                    связи нет (старые/тестовые данные);
 * @param displayName «Имя Фамилия», иначе почта, иначе «Пациент» — то же
 *                    правило, что в списке кабинета;
 * @param email       расшифрованная почта; {@code null} — нет;
 * @param hiddenAt    когда врач скрыл пациента.
 */
public record ClinicianHiddenPatientDto(
        UUID patientId,
        UUID accountId,
        String displayName,
        String email,
        OffsetDateTime hiddenAt
) {
}
