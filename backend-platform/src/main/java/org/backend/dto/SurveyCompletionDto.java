package org.backend.dto;

import java.time.OffsetDateTime;

/**
 * Ответ явного завершения прохождения
 * ({@code POST /api/surveys/{instanceId}/complete}).
 *
 * <p>Поле {@code status} всегда {@code completed}: вызов либо завершает
 * прохождение, либо возвращает уже завершённое (идемпотентность) — другого
 * исхода у {@code 200} нет. {@code 409} приходит, если прохождение отменено
 * ({@code abandoned}), {@code 404} — если оно чужое или не существует.
 *
 * @param status      {@code completed};
 * @param completedAt момент завершения ({@code survey_instances.completed_at})
 *                    в ISO-8601 с зоной. При повторном вызове не меняется;
 *                    {@code null} — только у битой строки «completed без
 *                    completed_at» (такие чинятся сохранением ответов).
 */
public record SurveyCompletionDto(
        String status,
        OffsetDateTime completedAt
) {
}
