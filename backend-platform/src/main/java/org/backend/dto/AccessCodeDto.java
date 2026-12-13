package org.backend.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/**
 * Код доступа к опросу. Врач видит сам код, чтобы передать пациенту.
 *
 * @param expiresAt null — бессрочный;
 * @param maxUses   null — без ограничения числа пациентов;
 * @param usedCount сколько раз код уже привёл к созданию назначения.
 */
public record AccessCodeDto(
        String code,
        @JsonProperty("isActive") boolean isActive,
        OffsetDateTime expiresAt,
        Integer maxUses,
        int usedCount,
        OffsetDateTime createdAt
) {
}
