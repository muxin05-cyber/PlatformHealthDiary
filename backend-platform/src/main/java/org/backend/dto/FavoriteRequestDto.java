package org.backend.dto;

import java.util.UUID;

/**
 * Тело запроса «добавить в избранное» (`POST /api/clinician/favorites`).
 *
 * Ввод кода доступа врачом (`POST /api/clinician/surveys/redeem-code`)
 * принимает тот же {@code {code}} в {@link RedeemRequestDto}: тело у обоих
 * пациентского и врачебного ввода кода одинаковое.
 */
public record FavoriteRequestDto(UUID templateId) {
}
