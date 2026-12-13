package org.backend.dto;

import java.time.OffsetDateTime;

/** Тело запроса на создание кода доступа; оба поля необязательны. */
public record AccessCodeRequestDto(
        OffsetDateTime expiresAt,
        Integer maxUses
) {
}
