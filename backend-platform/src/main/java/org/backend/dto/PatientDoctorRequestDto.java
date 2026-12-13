package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Запрос врача на добавление пациента в его кабинет —
 * {@code GET /api/patients/doctor-requests} (миграция 44).
 *
 * <p>Врач больше не добавляет пациента молча: {@code POST
 * /api/clinician/patients/{patientId}/mine} создаёт запрос
 * ({@code status = 'pending'}), а пациент решает, пускать ли врача к своим
 * данным. Пока запрос не подтверждён, врач видит пациента только в списке
 * «Запросы» (имя и дата), а все врачебные эндпоинты по пациенту отвечают
 * {@code 403}.
 *
 * @param requestId       {@code users.clinician_patients.id} — по нему
 *                        пациент подтверждает или отклоняет запрос;
 *                        повторная отправка запроса не меняет id;
 * @param doctorAccountId {@code users.accounts.id} врача, отправившего запрос;
 * @param doctorName      имя и фамилия врача из его профиля
 *                        ({@code users.doctor_profiles}); если профиль не
 *                        заполнен — «Врач» (без выдуманных данных);
 * @param clinic          место работы из профиля врача; {@code null} — не
 *                        указано;
 * @param specialty       специальность (профессия) из профиля врача;
 *                        {@code null} — не указано;
 * @param requestedAt     когда запрос отправлен
 *                        ({@code users.clinician_patients.requested_at});
 * @param dataScopes      какие данные пациента откроются врачу после
 *                        подтверждения: {@code profile} (профиль: возраст,
 *                        город, болезни, аллергии, лекарства),
 *                        {@code surveys} (назначенные и пройденные опросы),
 *                        {@code answers} (ответы на вопросы),
 *                        {@code dynamics} (динамика и статистика).
 *                        Список — предупреждение пациенту, а не фильтр: после
 *                        подтверждения открываются все перечисленные данные.
 */
public record PatientDoctorRequestDto(
        UUID requestId,
        UUID doctorAccountId,
        String doctorName,
        String clinic,
        String specialty,
        OffsetDateTime requestedAt,
        List<String> dataScopes
) {

    /**
     * Области данных, которые открываются врачу после подтверждения.
     *
     * <p>Одна константа на всех запросах: содержимое — часть контракта
     * (клиент показывает его как предупреждение), а не вычисляемое поле.
     */
    public static final List<String> DATA_SCOPES =
            List.of("profile", "surveys", "answers", "dynamics");
}
