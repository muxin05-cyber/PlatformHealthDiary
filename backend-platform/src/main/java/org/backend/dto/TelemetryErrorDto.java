package org.backend.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Принятый отчёт об ошибке для ручного разбора
 * ({@code GET /api/telemetry/errors}, миграция 41, роль {@code superadmin}).
 *
 * <p>Поля — те же, что в {@code ops.telemetry_errors}, но уже после очистки:
 * {@code message}/{@code stack} замаскированы и обрезаны при приёме,
 * {@code ipHash} — SHA-256 от адреса с солью, а не адрес. Сырых PII в ответе
 * нет, поэтому панель не может случайно показать их в интерфейсе.
 *
 * <p>{@code breadcrumbs} отдаётся как JSON-массив ({@link JsonNode}), чтобы не
 * терять поля, которых сервер не знает: содержимое писал он сам, но
 * сохраняем форму «[{"at":…,"name":…,"detail":…}]» без пересборки в DTO.
 */
public record TelemetryErrorDto(
        UUID id,
        OffsetDateTime receivedAt,
        String clientHash,
        String appVersion,
        Integer versionCode,
        String platform,
        String osVersion,
        String device,
        String kind,
        String errorType,
        String message,
        String stack,
        OffsetDateTime occurredAt,
        JsonNode breadcrumbs,
        String ipHash
) {
}
