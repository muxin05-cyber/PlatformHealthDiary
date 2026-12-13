package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Тело анонимного отчёта об ошибках тестового мобильного приложения
 * ({@code POST /api/telemetry/errors}, миграция 41).
 *
 * <p>Контракт задаёт мобильное приложение, поэтому имена полей — его:
 * <pre>
 * { "clientId":"&lt;анонимный хэш установки&gt;", "appVersion":"1.27", "versionCode":28,
 *   "platform":"android", "osVersion":"13", "device":"HUAWEI nova 11",
 *   "kind":"crash"|"error"|"anr"|"log",
 *   "errorType":"java.lang.NullPointerException", "message":"…",
 *   "stack":"…", "occurredAt":"2026-11-22T12:00:00Z",
 *   "breadcrumbs":[ {"at":"2026-11-22T11:59:58Z","name":"screen:home","detail":null} ] }
 * </pre>
 *
 * <p>Все поля, кроме {@code kind}, необязательны: приложение может не знать
 * модель устройства или упасть до заполнения контекста. Неизвестные поля
 * игнорируются (Spring Boot по умолчанию не падает на лишних свойствах) —
 * клиент может добавлять своё, не ломая приём.
 *
 * <p>{@code clientId} — хэш установки, а не телефон и не аккаунт: сервер
 * хранит его в {@code ops.telemetry_errors.client_hash} только для группировки
 * повторов. PII ({@code message}/{@code stack}) очищает сервер до записи
 * (см. {@code TelemetrySanitizer}).
 *
 * <p>{@code occurredAt} объявлен как {@link OffsetDateTime}: кривое время в
 * отчёте даёт 400 «Некорректный JSON» ещё при разборе тела, а не тихо
 * превращается в {@code null}.
 */
public record TelemetryErrorRequestDto(
        String clientId,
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
        List<Breadcrumb> breadcrumbs
) {

    /**
     * Одно событие перед ошибкой: что происходило на экране/в коде.
     *
     * @param at     время события на устройстве (может отсутствовать)
     * @param name   короткое имя события ({@code screen:home}, {@code tap:…})
     * @param detail подробность события (может быть {@code null})
     */
    public record Breadcrumb(
            OffsetDateTime at,
            String name,
            String detail
    ) {
    }
}
