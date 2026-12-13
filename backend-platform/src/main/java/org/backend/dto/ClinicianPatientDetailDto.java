package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Карточка пациента в кабинете врача
 * (GET /api/clinician/patients/{patientId}).
 *
 * Плоские поля — те же, что в списке ({@link ClinicianPatientDto}), плюс
 * медицинский профиль из {@code ProfileDto}. Профиль возвращается как есть,
 * без повторной расшифровки: {@link org.backend.service.ProfileService} уже
 * отдаёт открытые значения и сам решает, что считать пустым.
 *
 * <p>Карточка доступна только при подтверждённой пациентом связи
 * (миграция 44): до {@code approve} все врачебные эндпоинты по пациенту
 * отвечают {@code 403}.
 *
 * @param patientId      users.users.id — к нему привязаны прохождения;
 * @param accountId      users.accounts.id — аккаунт для входа (null, если
 *                       связи account_patient_links нет);
 * @param displayName    расшифрованные имя и фамилия;
 * @param email          расшифрованная почта;
 * @param completed      сколько прохождений завершено;
 * @param total          сколько прохождений всего;
 * @param lastActivityAt последняя активность (завершение или начало);
 * @param profile        профиль пациента (возраст, город, болезни, аллергии,
 *                       лекарства, заметки); null — профиль недоступен;
 * @param addedAt        когда врач отправил пациенту первый запрос
 *                       ({@code added_at}, миграция 31/44);
 * @param acceptedAt     «пациент у врача с …»: когда пациент подтвердил связь
 *                       ({@code responded_at}, для связей до миграции 44 —
 *                       {@code added_at}); null — карточка открыта не по
 *                       «моим пациентам» (в текущем API такого нет, но поле
 *                       допускает отсутствие связи).
 */
public record ClinicianPatientDetailDto(
        UUID patientId,
        UUID accountId,
        String displayName,
        String email,
        int completed,
        int total,
        OffsetDateTime lastActivityAt,
        ProfileDto profile,
        OffsetDateTime addedAt,
        OffsetDateTime acceptedAt
) {
}
