package org.backend.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.backend.dto.TelemetryErrorDto;
import org.backend.dto.TelemetryErrorRequestDto;
import org.backend.dto.TelemetryErrorResponseDto;
import org.backend.service.ClinicianAccess;
import org.backend.service.TelemetryService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Телеметрия ошибок тестового мобильного приложения (миграция 41).
 *
 * <h2>Приём: {@code POST /api/telemetry/errors}</h2>
 *
 * Без авторизации: отчёт шлёт упавшее приложение, часто до входа. Тело —
 * {@link TelemetryErrorRequestDto} (JSON, не больше 64 КБ), ответ —
 * {@code 202 Accepted {"id":"<uuid>"}}. Коды:
 * <ul>
 *   <li>202 — отчёт принят и сохранён;</li>
 *   <li>400 — битый JSON, неизвестный {@code kind}, тело больше 64 КБ
 *       (размер проверяет {@code TelemetryBodySizeFilter} до разбора);</li>
 *   <li>429 — превышен лимит 20 отчётов в минуту на адрес
 *       ({@code RateLimitFilter});</li>
 *   <li>500 — база недоступна: отчёт не сохранён, повторять после
 *       восстановления.</li>
 * </ul>
 * Шифрование, роли и владение здесь не проверяются по замыслу: данные
 * анонимные, PII вычищается до записи, а адрес клиента хранится только
 * хэшем (см. {@link TelemetryService}).
 *
 * <h2>Чтение: {@code GET /api/telemetry/errors}</h2>
 *
 * Только роль {@code superadmin} (как панель супер-администратора): отчёты
 * содержат внутренние имена экранов и стек вызовов, поэтому это служебные
 * данные, а не публичная статистика. Проверок две:
 * <ul>
 *   <li>{@code ApiAuthFilter} требует Bearer-токен (путь не публичный: публичен
 *       только POST, см. {@code ApiAuthFilter#TELEMETRY_ERRORS_PATH});</li>
 *   <li>контроллер требует роль {@code superadmin} через
 *       {@link ClinicianAccess#requireSuperAdmin} — defense in depth: проверка
 *       роли не должна зависеть от префикса пути.</li>
 * </ul>
 *
 * <p>Параметры: {@code limit} — 1…200 (по умолчанию 50, больше — урезается,
 * 0 и отрицательные — 50); {@code kind} — {@code crash} / {@code error} /
 * {@code anr} / {@code log} (неизвестный — 400). Ответ — массив
 * {@link TelemetryErrorDto}, новые сверху.
 */
@RestController
@RequestMapping("api/telemetry")
public class TelemetryController {

    private final TelemetryService service;
    private final ClinicianAccess clinicianAccess;

    public TelemetryController(TelemetryService service, ClinicianAccess clinicianAccess) {
        this.service = service;
        this.clinicianAccess = clinicianAccess;
    }

    /**
     * Приём отчёта об ошибке. Тело запроса не логируется, ответ — только
     * идентификатор строки.
     *
     * @param request тело отчёта (обязательно; пустое тело — 400)
     * @param http    запрос — из него берётся адрес клиента для {@code ip_hash}
     * @return {@code 202 Accepted} и {@code {"id":"<uuid>"}}
     */
    @PostMapping("errors")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TelemetryErrorResponseDto submit(
            @RequestBody TelemetryErrorRequestDto request,
            HttpServletRequest http
    ) {
        return new TelemetryErrorResponseDto(service.accept(request, http.getRemoteAddr()));
    }

    /**
     * Последние отчёты для ручного разбора (панель, роль {@code superadmin}).
     *
     * @param limit     сколько строк вернуть (1…200, по умолчанию 50)
     * @param kind      фильтр по виду записи или {@code null}
     * @param accountId проверенный токен: {@code ApiAuthFilter} кладёт его в атрибут
     * @return отчёты, новые сверху
     */
    @GetMapping("errors")
    public List<TelemetryErrorDto> recent(
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String kind,
            @RequestAttribute("accountId") UUID accountId
    ) {
        clinicianAccess.requireSuperAdmin(accountId);

        return service.recent(limit, kind);
    }
}
