package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Запрос пациенту в кабинете врача — {@code GET /api/clinician/patients/requests}
 * (миграция 44).
 *
 * <p>Отдельный список, а не строка «Моих пациентов»: до подтверждения врач не
 * видит ни карточки, ни опросов, ни ответов пациента, поэтому и показывать
 * здесь нечего, кроме имени и даты запроса. Почту и медицинские данные не
 * отдаём: пациент ещё не дал согласия, а имя нужно, чтобы врач понимал, кого
 * он пригласил (сам он его выбирал из общего списка).
 *
 * @param requestId   {@code users.clinician_patients.id} — тот же id, который
 *                    пациент подтверждает или отклоняет;
 * @param patientId   {@code users.users.id} пациента;
 * @param displayName имя пациента по общему правилу кабинета (имя и фамилия,
 *                    иначе почта, иначе «Пациент»);
 * @param requestedAt когда запрос отправлен ({@code requested_at});
 *                    у связей, существовавших до миграции 44, — дата
 *                    добавления ({@code added_at}).
 */
public record ClinicianPatientRequestDto(
        UUID requestId,
        UUID patientId,
        String displayName,
        OffsetDateTime requestedAt
) {
}
