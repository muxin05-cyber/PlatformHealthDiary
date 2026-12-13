package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Врач в списке «Мои врачи» пациента — {@code GET /api/patients/doctors}
 * (миграция 44).
 *
 * <p>Список собирается из {@code users.clinician_patients} по пациенту:
 * подтверждённые связи ({@code accepted}) и ещё не отвеченные запросы
 * ({@code pending}). Отклонённые ({@code declined}) в список не попадают: это
 * уже «не мои врачи», и врач к данным доступа не имеет.
 *
 * @param doctorAccountId {@code users.accounts.id} врача;
 * @param name            имя и фамилия из профиля врача; «Врач», если профиль
 *                        не заполнен;
 * @param clinic          место работы из профиля врача; {@code null} — не указано;
 * @param specialty       специальность (профессия) из профиля врача;
 *                        {@code null} — не указано;
 * @param since           «пациент у врача с …»: когда связь стала
 *                        подтверждённой ({@code responded_at}, а для связей,
 *                        существовавших до миграции 44, — {@code added_at});
 *                        {@code null} — запрос ещё не подтверждён;
 * @param pending         {@code true} — запрос ждёт ответа пациента
 *                        ({@code status = 'pending'}), врач данных не видит;
 *                        {@code false} — связь подтверждена.
 */
public record PatientDoctorDto(
        UUID doctorAccountId,
        String name,
        String clinic,
        String specialty,
        OffsetDateTime since,
        boolean pending
) {
}
