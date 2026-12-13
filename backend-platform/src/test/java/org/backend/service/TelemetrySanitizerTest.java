package org.backend.service;

import org.backend.dto.TelemetryErrorRequestDto;
import org.backend.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Очистка отчёта об ошибке до записи в БД
 * ({@code POST /api/telemetry/errors}, миграция 41).
 *
 * <p>Проверяются ровно те обещания, от которых зависит приватность и размер
 * строки: email и токены из текста не сохраняются, длины полей и число
 * крошек ограничены, неизвестный {@code kind} — 400, а не строка, которую
 * потом не отфильтровать в панели.
 *
 * <p>Spring и БД не нужны: {@link TelemetrySanitizer} — чистая функция над
 * телом запроса.
 */
class TelemetrySanitizerTest {

    private static final OffsetDateTime OCCURRED_AT =
            OffsetDateTime.of(2026, 11, 22, 12, 0, 0, 0, ZoneOffset.UTC);

    private static TelemetryErrorRequestDto report(String kind, String message, String stack) {
        return new TelemetryErrorRequestDto(
                "install-hash-1",
                "1.27",
                28,
                "android",
                "13",
                "HUAWEI nova 11",
                kind,
                "java.lang.NullPointerException",
                message,
                stack,
                OCCURRED_AT,
                List.of()
        );
    }

    // ── Маскировка PII ──────────────────────────────────────────────

    /**
     * Email и токены из {@code message}/{@code stack} не сохраняются: отчёт
     * анонимный, а текст исключения регулярно содержит и то и другое.
     */
    @Test
    void masksEmailAndTokensInMessageAndStack() {
        TelemetrySanitizer.Sanitized sanitized = TelemetrySanitizer.normalize(report(
                "crash",
                "Login failed for user@example.test",
                "POST https://api.test/x Authorization: Bearer abcdef1234567890xyz "
                        + "token=secretvalue123 password=hunter2 "
                        + "jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.abcdefghij"
        ));

        assertFalse(sanitized.message().contains("user@example.test"), sanitized.message());
        assertTrue(sanitized.message().contains("[email]"), sanitized.message());

        String stack = sanitized.stack();
        assertFalse(stack.contains("abcdef1234567890xyz"), stack);
        assertFalse(stack.contains("secretvalue123"), stack);
        assertFalse(stack.contains("hunter2"), stack);
        assertFalse(stack.contains("eyJhbGciOiJIUzI1NiJ9"), stack);
        assertTrue(stack.contains("[token]"), stack);
    }

    /** Маскировка работает и в остальных полях: клиент может положить туда что угодно. */
    @Test
    void masksPiiInOtherTextFields() {
        TelemetryErrorRequestDto request = new TelemetryErrorRequestDto(
                "install@example.test",
                "1.27",
                28,
                "android",
                "13",
                "device of user@example.test",
                "error",
                "java.lang.IllegalStateException token=abc12345",
                null,
                null,
                OCCURRED_AT,
                List.of(new TelemetryErrorRequestDto.Breadcrumb(
                        OCCURRED_AT, "screen:login user@example.test", "tap token=abc12345"))
        );

        TelemetrySanitizer.Sanitized sanitized = TelemetrySanitizer.normalize(request);

        assertFalse(sanitized.clientHash().contains("@"), sanitized.clientHash());
        assertFalse(sanitized.device().contains("@"), sanitized.device());
        assertFalse(sanitized.errorType().contains("abc12345"), sanitized.errorType());
        assertFalse(sanitized.breadcrumbs().get(0).name().contains("@"),
                sanitized.breadcrumbs().get(0).name());
        assertFalse(sanitized.breadcrumbs().get(0).detail().contains("abc12345"),
                sanitized.breadcrumbs().get(0).detail());
    }

    // ── Пределы длин ────────────────────────────────────────────────

    /** {@code message} — 2 КБ, {@code stack} — 16 КБ: остальное отрезается. */
    @Test
    void truncatesMessageAndStack() {
        String message = "m".repeat(5000);
        String stack = "s".repeat(20_000);

        TelemetrySanitizer.Sanitized sanitized =
                TelemetrySanitizer.normalize(report("crash", message, stack));

        assertEquals(TelemetrySanitizer.MAX_MESSAGE_CHARS, sanitized.message().length());
        assertEquals(2048, sanitized.message().length());
        assertEquals(TelemetrySanitizer.MAX_STACK_CHARS, sanitized.stack().length());
        assertEquals(16_384, sanitized.stack().length());
    }

    /** Остальные строковые поля тоже ограничены (модель устройства, версия и т.п.). */
    @Test
    void truncatesOtherTextFields() {
        TelemetryErrorRequestDto request = new TelemetryErrorRequestDto(
                "c".repeat(500),
                "v".repeat(500),
                28,
                "p".repeat(500),
                "o".repeat(500),
                "d".repeat(500),
                "log",
                "e".repeat(500),
                "message",
                "stack",
                OCCURRED_AT,
                List.of()
        );

        TelemetrySanitizer.Sanitized sanitized = TelemetrySanitizer.normalize(request);

        assertEquals(TelemetrySanitizer.MAX_CLIENT_ID_CHARS, sanitized.clientHash().length());
        assertEquals(TelemetrySanitizer.MAX_APP_VERSION_CHARS, sanitized.appVersion().length());
        assertEquals(TelemetrySanitizer.MAX_PLATFORM_CHARS, sanitized.platform().length());
        assertEquals(TelemetrySanitizer.MAX_OS_VERSION_CHARS, sanitized.osVersion().length());
        assertEquals(TelemetrySanitizer.MAX_DEVICE_CHARS, sanitized.device().length());
        assertEquals(TelemetrySanitizer.MAX_ERROR_TYPE_CHARS, sanitized.errorType().length());
    }

    /** Крошек не больше 100, и каждая запись — не длиннее 200 символов. */
    @Test
    void limitsBreadcrumbs() {
        List<TelemetryErrorRequestDto.Breadcrumb> breadcrumbs = new ArrayList<>();

        for (int i = 0; i < 150; i++) {
            breadcrumbs.add(new TelemetryErrorRequestDto.Breadcrumb(
                    OCCURRED_AT,
                    "screen:item-" + i + "-" + "n".repeat(300),
                    "detail " + "d".repeat(300)
            ));
        }

        TelemetrySanitizer.Sanitized sanitized = TelemetrySanitizer.normalize(
                new TelemetryErrorRequestDto("client", "1.27", 28, "android", "13", "device",
                        "error", "type", "message", "stack", OCCURRED_AT, breadcrumbs));

        assertEquals(100, sanitized.breadcrumbs().size());
        assertEquals("screen:item-0-", sanitized.breadcrumbs().get(0).name().substring(0, 14));

        for (TelemetrySanitizer.Breadcrumb breadcrumb : sanitized.breadcrumbs()) {
            assertTrue(breadcrumb.name().length() <= TelemetrySanitizer.MAX_BREADCRUMB_CHARS,
                    breadcrumb.name());
            assertTrue(breadcrumb.detail().length() <= TelemetrySanitizer.MAX_BREADCRUMB_CHARS,
                    breadcrumb.detail());
            assertNotNull(breadcrumb.at());
        }
    }

    /** Запись без времени, имени и подробности не сохраняется: она ничего не значит. */
    @Test
    void dropsEmptyBreadcrumbs() {
        TelemetrySanitizer.Sanitized sanitized = TelemetrySanitizer.normalize(
                new TelemetryErrorRequestDto("client", null, null, null, null, null,
                        "log", null, null, null, null,
                        List.of(
                                new TelemetryErrorRequestDto.Breadcrumb(null, "  ", ""),
                                new TelemetryErrorRequestDto.Breadcrumb(OCCURRED_AT, "screen:home", null)
                        )));

        assertEquals(1, sanitized.breadcrumbs().size());
        assertEquals("screen:home", sanitized.breadcrumbs().get(0).name());
        assertEquals(OCCURRED_AT.toString(), sanitized.breadcrumbs().get(0).at());
        assertNull(sanitized.breadcrumbs().get(0).detail());
    }

    // ── Валидация ───────────────────────────────────────────────────

    /** Неизвестный {@code kind} — 400: в CHECK БД такое значение не пройдёт. */
    @Test
    void rejectsUnknownKind() {
        ApiException e = assertThrows(
                ApiException.class,
                () -> TelemetrySanitizer.normalize(report("fatal", "message", "stack"))
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.getMessage().contains("crash"), e.getMessage());
    }

    /** Пустой JSON ({@code {}}) — тоже 400: {@code kind} обязателен. */
    @Test
    void rejectsMissingKind() {
        TelemetryErrorRequestDto empty = new TelemetryErrorRequestDto(
                null, null, null, null, null, null, null, null, null, null, null, null);

        ApiException e = assertThrows(
                ApiException.class,
                () -> TelemetrySanitizer.normalize(empty)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals(TelemetrySanitizer.KIND_REQUIRED, e.getMessage());
    }

    /** Тело {@code null} (не должно случаться, но не должно и давать 500). */
    @Test
    void rejectsNullBody() {
        ApiException e = assertThrows(
                ApiException.class,
                () -> TelemetrySanitizer.normalize(null)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
    }

    /** {@code kind} приводится к нижнему регистру и снимает пробелы. */
    @Test
    void normalizesKind() {
        assertEquals("crash", TelemetrySanitizer.normalize(report(" CrAsH ", null, null)).kind());
        assertEquals("log", TelemetrySanitizer.kind("LOG"));
        assertEquals(TelemetrySanitizer.KINDS,
                List.of("crash", "error", "anr", "log"));
    }

    /** Пустые строки становятся {@code null}: в БД NULL, а не {@code ''}. */
    @Test
    void blankFieldsBecomeNull() {
        TelemetryErrorRequestDto request = new TelemetryErrorRequestDto(
                "   ", "", 28, "  ", "", " ", "log", null, "   ", "", null, null);

        TelemetrySanitizer.Sanitized sanitized = TelemetrySanitizer.normalize(request);

        assertNull(sanitized.clientHash());
        assertNull(sanitized.appVersion());
        assertNull(sanitized.platform());
        assertNull(sanitized.osVersion());
        assertNull(sanitized.device());
        assertNull(sanitized.message());
        assertNull(sanitized.stack());
        assertNull(sanitized.errorType());
    }

    /** Отрицательный {@code versionCode} — не версия сборки, а мусор: NULL. */
    @Test
    void negativeVersionCodeBecomesNull() {
        TelemetryErrorRequestDto request = new TelemetryErrorRequestDto(
                "client", "1.27", -5, "android", "13", "device",
                "error", "type", "message", null, null, null);

        assertNull(TelemetrySanitizer.normalize(request).versionCode());
    }

    // ── Вспомогательные правила ─────────────────────────────────────

    /** Обрезка не разрывает суррогатную пару (эмодзи в тексте ошибки). */
    @Test
    void truncateDoesNotSplitSurrogatePair() {
        String value = "aaa" + "😀" + "bbb";

        String truncated = TelemetrySanitizer.truncate(value, 4);

        assertEquals("aaa", truncated);
        assertEquals(3, truncated.length());
    }

    /** {@code null} и короткие строки не меняются. */
    @Test
    void truncateKeepsShortValues() {
        assertNull(TelemetrySanitizer.truncate(null, 10));
        assertEquals("abc", TelemetrySanitizer.truncate("abc", 10));
        assertEquals("abc", TelemetrySanitizer.truncate("abc", 3));
    }

    /** Маскировка не трогает обычный текст стека (ложных срабатываний нет). */
    @Test
    void maskKeepsOrdinaryStackText() {
        String stack = "java.lang.NullPointerException\n"
                + "\tat org.backend.sample.HomeScreen.render(HomeScreen.kt:42)";

        assertEquals(stack, TelemetrySanitizer.mask(stack));
    }
}
