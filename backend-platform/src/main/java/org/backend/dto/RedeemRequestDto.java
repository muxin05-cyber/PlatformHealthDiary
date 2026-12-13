package org.backend.dto;

/** Ввод кода доступа пациентом (POST /api/surveys/redeem). */
public record RedeemRequestDto(String code) {
}
