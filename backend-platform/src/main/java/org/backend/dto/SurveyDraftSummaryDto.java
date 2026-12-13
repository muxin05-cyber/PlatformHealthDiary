package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Короткая карточка опроса для списка в конструкторе.
 *
 * @param id         surveys.survey_templates.id — идентичность опроса;
 * @param versionId  surveys.survey_template_versions.id — редактируемая редакция;
 * @param status     draft | published | retired — статус этой редакции;
 * @param questions  количество вопросов в редакции (для карточки «9 вопросов»);
 * @param sections   количество разделов.
 * @param hasDraft   есть ли открытый черновик: он и есть будущая редакция;
 * @param publishedVersionNumber номер действующей опубликованной версии
 *                   («Опубликован · готовится v2»), null — публикации ещё нет;
 * @param accessLevel surveys.survey_templates.access_level ('public', 'closed'):
 *                   от него зависит текст предупреждения перед публикацией;
 * @param publicId   публичный 6-значный ID (v176): его диктуют пациенту и
 *                   показывают в карточке опроса; значение не меняется.
 * @param unchanged  v234: {@code true} — присланное определение совпало с
 *                   действующей опубликованной версией, поэтому ничего не
 *                   записано и новая версия не создана. В этом ответе
 *                   {@code status = published}, {@code versionNumber} —
 *                   номер действующей версии, {@code hasDraft = false};
 *                   клиент показывает «Изменений нет — новая версия не
 *                   создана» вместо «Опрос сохранён». В остальных ответах —
 *                   {@code false}.
 */
public record SurveyDraftSummaryDto(
        UUID id,
        UUID versionId,
        int versionNumber,
        String title,
        String status,
        int questions,
        int sections,
        OffsetDateTime updatedAt,
        boolean hasDraft,
        Integer publishedVersionNumber,
        String accessLevel,
        int publicId,
        boolean unchanged
) {
}
