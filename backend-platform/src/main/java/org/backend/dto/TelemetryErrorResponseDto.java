package org.backend.dto;

import java.util.UUID;

/**
 * Ответ на принятый отчёт об ошибке: {@code 202 Accepted {"id":"<uuid>"}}
 * ({@code POST /api/telemetry/errors}, миграция 41).
 *
 * <p>Тело — только идентификатор: по нему поддержка находит строку в
 * {@code ops.telemetry_errors}, если тестировщик пришлёт скриншот или время
 * падения. Приложения его не хранит.
 */
public record TelemetryErrorResponseDto(UUID id) {
}
