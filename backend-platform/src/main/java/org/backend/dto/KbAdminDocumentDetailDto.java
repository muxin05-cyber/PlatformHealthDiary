package org.backend.dto;

import java.util.List;

/**
 * Карточка документа для проверки администратором: метаданные плюс чанки.
 *
 * Чанки — канонические {@link KbChunkDto} в порядке {@code ordinal}: по ним
 * администратор видит, как документ нарезан и с каким провенансом, прежде чем
 * одобрить или вернуть источник.
 */
public record KbAdminDocumentDetailDto(
        KbAdminDocumentDto document,
        List<KbChunkDto> chunks
) {
}
