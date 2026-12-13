package org.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.dto.TelemetryErrorDto;
import org.backend.dto.TelemetryErrorRequestDto;
import org.backend.exception.ApiException;
import org.backend.repository.TelemetryErrorRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Сервис телеметрии ошибок (миграция 41): хэш IP с солью, очистка тела перед
 * записью и правила чтения для панели.
 *
 * <p>БД не нужна: репозиторий подменён моком — проверяется то, что сервис
 * <b>передаёт</b> в INSERT (очищенные значения, JSON крошек, хэш адреса) и
 * как он ограничивает параметры ленты. SQL проверяется интеграционным тестом.
 */
class TelemetryServiceTest {

    private static final String SALT = "test-salt";
    private static final OffsetDateTime AT =
            OffsetDateTime.of(2026, 11, 22, 12, 0, 0, 0, ZoneOffset.UTC);

    private final TelemetryErrorRepository repository = mock(TelemetryErrorRepository.class);
    private final TelemetryService service =
            new TelemetryService(repository, new ObjectMapper(), SALT);

    private static TelemetryErrorRequestDto report(
            String message,
            List<TelemetryErrorRequestDto.Breadcrumb> breadcrumbs
    ) {
        return new TelemetryErrorRequestDto(
                "install-hash-1", "1.27", 28, "android", "13", "HUAWEI nova 11",
                "crash", "java.lang.NullPointerException", message, "stack",
                AT, breadcrumbs
        );
    }

    // ── Хэш IP ──────────────────────────────────────────────────────

    /**
     * Хэш адреса: 64 hex-символа, стабилен для одного адреса и различается у
     * разных адресов и разных солей. Именно на этом держится «хэш IP, не IP»:
     * сырого адреса в БД нет, а поток от одного источника виден.
     */
    @Test
    void ipHashIsStableSaltedAndHex() {
        String first = TelemetryService.ipHash("203.0.113.7", SALT);

        assertTrue(first.matches("[0-9a-f]{64}"), first);
        assertEquals(first, TelemetryService.ipHash("203.0.113.7", SALT));
        assertNotEquals(first, TelemetryService.ipHash("203.0.113.7", "other-salt"));
        assertNotEquals(first, TelemetryService.ipHash("203.0.113.8", SALT));
        assertNotEquals("203.0.113.7", first);
    }

    /** Адреса нет — нет и хэша: {@code null}, а не хэш пустой строки. */
    @Test
    void ipHashOfMissingAddressIsNull() {
        assertNull(TelemetryService.ipHash(null, SALT));
        assertNull(TelemetryService.ipHash("", SALT));
        assertNull(TelemetryService.ipHash("   ", SALT));
    }

    /** Пустая соль в конфигурации заменяется константой проекта, а не ломает приём. */
    @Test
    void blankSaltFallsBackToDefault() {
        assertEquals(
                TelemetryService.ipHash("203.0.113.7", TelemetryService.DEFAULT_IP_HASH_SALT),
                TelemetryService.ipHash("203.0.113.7", "  ")
        );
    }

    /** Своя соль даёт другой хэш, чем соль по умолчанию (соль действительно участвует). */
    @Test
    void customSaltChangesHash() {
        assertNotEquals(
                TelemetryService.ipHash("203.0.113.7", TelemetryService.DEFAULT_IP_HASH_SALT),
                TelemetryService.ipHash("203.0.113.7", SALT)
        );
    }

    // ── Приём ───────────────────────────────────────────────────────

    /**
     * В INSERT уходят очищенные значения: email в тексте замаскирован,
     * крошки — в JSON с маскировкой, адрес — только хэшем.
     */
    @Test
    void acceptStoresSanitizedReportAndReturnsId() throws Exception {
        UUID id = UUID.randomUUID();
        when(repository.insert(any(), any(), any())).thenReturn(id);

        UUID accepted = service.accept(
                report("User user@example.test crashed", List.of(
                        new TelemetryErrorRequestDto.Breadcrumb(
                                AT, "screen:home", "tap token=abc12345"))),
                "203.0.113.7"
        );

        assertEquals(id, accepted);

        ArgumentCaptor<TelemetrySanitizer.Sanitized> sanitized =
                ArgumentCaptor.forClass(TelemetrySanitizer.Sanitized.class);
        ArgumentCaptor<String> breadcrumbsJson = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> ipHash = ArgumentCaptor.forClass(String.class);

        verify(repository).insert(sanitized.capture(), breadcrumbsJson.capture(), ipHash.capture());

        assertTrue(sanitized.getValue().message().contains("[email]"),
                sanitized.getValue().message());
        assertEquals("crash", sanitized.getValue().kind());
        assertEquals(TelemetryService.ipHash("203.0.113.7", SALT), ipHash.getValue());
        assertNotEquals("203.0.113.7", ipHash.getValue());

        String json = breadcrumbsJson.getValue();
        assertTrue(json.contains("\"name\":\"screen:home\""), json);
        assertTrue(json.contains("[token]"), json);
        assertTrue(json.contains(AT.toString()), json);
    }

    /** Крошек нет — в колонку идёт {@code null}, а не пустой массив. */
    @Test
    void acceptWithoutBreadcrumbsPassesNullJson() {
        when(repository.insert(any(), any(), any())).thenReturn(UUID.randomUUID());

        service.accept(report("message", List.of()), "203.0.113.7");

        verify(repository).insert(any(), isNull(), any());
    }

    /** Неизвестный {@code kind} — 400 до INSERT: мусорная строка не создаётся. */
    @Test
    void acceptRejectsUnknownKindBeforeInsert() {
        TelemetryErrorRequestDto request = new TelemetryErrorRequestDto(
                "client", "1.27", 28, "android", "13", "device",
                "fatal", "type", "message", "stack", AT, List.of());

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.accept(request, "203.0.113.7")
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        verifyNoInteractions(repository);
    }

    // ── Чтение ──────────────────────────────────────────────────────

    /** По умолчанию лента — 50 строк; 0 и отрицательные заменяются на 50. */
    @Test
    void recentDefaultsLimitToFifty() {
        when(repository.findRecent(anyInt(), any())).thenReturn(List.of());

        service.recent(0, null);
        verify(repository).findRecent(TelemetryService.DEFAULT_LIMIT, null);

        service.recent(-10, null);
        verify(repository, times(2)).findRecent(TelemetryService.DEFAULT_LIMIT, null);
    }

    /** Больше 200 — урезается: панель не читает всю таблицу одним запросом. */
    @Test
    void recentClampsLimitToMaximum() {
        when(repository.findRecent(anyInt(), any())).thenReturn(List.of());

        service.recent(10_000, null);

        verify(repository).findRecent(TelemetryService.MAX_LIMIT, null);
        assertEquals(200, TelemetryService.MAX_LIMIT);
    }

    /** Фильтр по виду нормализуется как {@code kind} в отчёте. */
    @Test
    void recentNormalizesKindFilter() {
        when(repository.findRecent(anyInt(), any())).thenReturn(List.of());

        service.recent(50, " CRASH ");

        verify(repository).findRecent(50, "crash");
    }

    /** Пустой фильтр — это отсутствие фильтра, а не 400. */
    @Test
    void recentTreatsBlankKindAsNoFilter() {
        when(repository.findRecent(anyInt(), any())).thenReturn(List.of());

        service.recent(50, "   ");

        verify(repository).findRecent(eq(50), isNull());
    }

    /** Неизвестный фильтр — 400 и ни одного запроса в БД. */
    @Test
    void recentRejectsUnknownKind() {
        ApiException e = assertThrows(ApiException.class, () -> service.recent(50, "fatal"));

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        verifyNoInteractions(repository);
    }

    /** Лента отдаётся как есть: сервис не переписывает строки репозитория. */
    @Test
    void recentReturnsRows() {
        TelemetryErrorDto row = new TelemetryErrorDto(
                UUID.randomUUID(), AT, "client", "1.27", 28, "android", "13", "device",
                "crash", "type", "message", "stack", AT, null, "hash");
        when(repository.findRecent(anyInt(), anyString())).thenReturn(List.of(row));

        assertEquals(List.of(row), service.recent(10, "crash"));
    }
}
