package org.backend.dto;

import org.backend.model.SurveyProgressRules;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Прохождение пациента в списке кабинета
 * (GET /api/clinician/patients/{patientId}/surveys).
 *
 * @param id                 surveys.survey_instances.id;
 * @param templateId         шаблон, по которому создано прохождение;
 * @param title              название опроса;
 * @param date               дата прохождения yyyy-MM-dd (зона кабинета);
 * @param status             словарь клиента: COMPLETED | PENDING;
 * @param statusCode         реальный статус БД: active | partial | completed | abandoned;
 * @param questionsAnswered  сколько вопросов отвечено;
 * @param questionsTotal     сколько вопросов всего;
 * @param respondentCode     кто заполняет: patient | clinician | mixed;
 * @param startedAt          момент начала (ISO-8601 с зоной);
 * @param completedAt        момент завершения, если завершено;
 * @param assignedByMe       true — опрос назначил текущий врач (есть активное
 *                           назначение с его {@code assigned_by_account_id});
 *                           false — выбрано пациентом самостоятельно или
 *                           назначено другим врачом. Поле аддитивное: старые
 *                           клиенты его просто не читают.
 * @param repeatType         тип прохождения (миграция 35): {@code full} —
 *                           полный набор вопросов, {@code focused} — короткое
 *                           прохождение по «слабым» вопросам адаптивного
 *                           режима. Поле аддитивное (в конце записи), старые
 *                           клиенты его не читают.
 * @param completionPercent  процент прохождения, 0..100, посчитанный сервером
 *                           правилом {@link SurveyProgressRules}: завершённый
 *                           опрос — 100 независимо от числа ответов (при
 *                           ветвлении пациент не видит пропущенные вопросы и
 *                           ответить на них не может), неначатый — 0, иначе
 *                           {@code questionsAnswered / questionsTotal × 100}.
 *                           Поле аддитивное (в конце записи): кабинет и
 *                           мобильный кабинет читают его вместо собственного
 *                           расчёта, старые клиенты продолжают считать сами.
 */
public record ClinicianPatientSurveyDto(
        UUID id,
        UUID templateId,
        String title,
        String date,
        String status,
        String statusCode,
        int questionsAnswered,
        int questionsTotal,
        String respondentCode,
        OffsetDateTime startedAt,
        OffsetDateTime completedAt,
        boolean assignedByMe,
        String repeatType,
        int completionPercent
) {
}
