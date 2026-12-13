package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Карточка опроса в пациентском каталоге.
 *
 * @param id          surveys.survey_templates.id;
 * @param category    подпись категории (category_label) или код;
 * @param questions   количество вопросов в действующей опубликованной версии;
 * @param taken       есть ли у пациента активное назначение на этот шаблон.
 */
public record CatalogItemDto(
        UUID id,
        String title,
        String description,
        String category,
        int questions,
        OffsetDateTime updatedAt,
        boolean taken
) {
}
