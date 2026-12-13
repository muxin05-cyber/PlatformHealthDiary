package org.backend.dto;

import java.util.Map;
import java.util.UUID;

/**
 * Результат назначения опроса пациенту: «взять себе», ввод кода,
 * назначение врачом. Форма ответа одинаковая во всех трёх случаях.
 *
 * @param assignmentId surveys.survey_assignments.id;
 * @param schedule     расписание в модели конструктора:
 *                     {@code mode, time, days, monthDay, custom, timezone}.
 */
public record AssignmentResultDto(
        UUID assignmentId,
        UUID templateId,
        String title,
        Map<String, Object> schedule
) {
}
