package org.backend.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.backend.config.CorsOrigins;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Предел тела отчёта об ошибке (64 КБ, {@code POST /api/telemetry/errors},
 * миграция 41).
 *
 * <p>Проверяется то, чего не проверит интеграционный тест на {@code TestRestTemplate}:
 * запрос без {@code Content-Length} (chunked) тоже ограничен, тело остаётся
 * читаемым для контроллера после проверки, а чужие пути и методы фильтр не
 * трогает.
 */
class TelemetryBodySizeFilterTest {

    private static final String PATH = "/api/telemetry/errors";
    private static final String ORIGIN = "http://127.0.0.1:8765";

    private final TelemetryBodySizeFilter filter =
            new TelemetryBodySizeFilter(new CorsOrigins(ORIGIN));

    private static byte[] body(int size) {
        byte[] content = new byte[size];
        java.util.Arrays.fill(content, (byte) 'x');
        return content;
    }

    /** Обычный маленький отчёт проходит, и тело в цепочке остаётся читаемым. */
    @Test
    void smallBodyPassesThroughWithReadableBody() throws Exception {
        byte[] content = "{\"kind\":\"log\"}".getBytes(StandardCharsets.UTF_8);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATH);
        request.setContentType("application/json");
        request.setContent(content);
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<byte[]> forwarded = new AtomicReference<>();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilterInternal(request, response, (req, res) -> {
            called.set(true);
            forwarded.set(req.getInputStream().readAllBytes());
        });

        assertTrue(called.get());
        assertEquals(200, response.getStatus());
        assertArrayEquals(content, forwarded.get());
    }

    /** Тело больше 64 КБ — 400 (контракт: не 413) и до контроллера не доходит. */
    @Test
    void oversizedBodyIsRejectedWith400() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATH);
        request.setContentType("application/json");
        request.setContent(body(TelemetryBodySizeFilter.MAX_BODY_BYTES + 1));
        request.addHeader("Origin", ORIGIN);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> {
            throw new AssertionError("Отчёт больше 64 КБ не должен доходить до контроллера");
        });

        assertEquals(400, response.getStatus());
        assertTrue(response.getContentAsString().contains("64 КБ"), response.getContentAsString());
        assertEquals(ORIGIN, response.getHeader("Access-Control-Allow-Origin"));
    }

    /** Ровно 64 КБ — ещё проходит: предел «не больше», а не «меньше». */
    @Test
    void bodyAtLimitPasses() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATH);
        request.setContent(body(TelemetryBodySizeFilter.MAX_BODY_BYTES));
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilterInternal(request, response, (req, res) -> called.set(true));

        assertTrue(called.get());
    }

    /**
     * Chunked-запрос: {@code Content-Length} нет вовсе, но тело всё равно не
     * читается в память больше предела.
     */
    @Test
    void chunkedBodyWithoutContentLengthIsBounded() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATH);
        request.setContent(body(TelemetryBodySizeFilter.MAX_BODY_BYTES + 10));
        MockHttpServletResponse response = new MockHttpServletResponse();

        HttpServletRequest chunked = new ChunkedRequest(request);

        filter.doFilterInternal(chunked, response, (req, res) -> {
            throw new AssertionError("Chunked-отчёт больше 64 КБ не должен доходить до контроллера");
        });

        assertEquals(400, response.getStatus());
    }

    /** Объявленная длина больше предела: тело не читается вовсе. */
    @Test
    void declaredLengthAboveLimitIsRejectedBeforeReading() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATH) {
            @Override
            public long getContentLengthLong() {
                return TelemetryBodySizeFilter.MAX_BODY_BYTES + 1024L;
            }
        };
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> {
            throw new AssertionError("Слишком длинный отчёт не должен читаться");
        });

        assertEquals(400, response.getStatus());
    }

    /** Чтение (GET) и чужие пути фильтр не трогает. */
    @Test
    void otherMethodsAndPathsAreNotChecked() throws Exception {
        MockHttpServletRequest read = new MockHttpServletRequest("GET", PATH);
        read.setContent(body(TelemetryBodySizeFilter.MAX_BODY_BYTES + 1));
        MockHttpServletResponse readResponse = new MockHttpServletResponse();
        AtomicBoolean readCalled = new AtomicBoolean(false);

        filter.doFilterInternal(read, readResponse, (req, res) -> readCalled.set(true));

        assertTrue(readCalled.get(), "GET тела не проверяет");
        assertEquals(200, readResponse.getStatus());

        MockHttpServletRequest foreign = new MockHttpServletRequest("POST", "/api/surveys");
        foreign.setContent(body(TelemetryBodySizeFilter.MAX_BODY_BYTES + 1));
        MockHttpServletResponse foreignResponse = new MockHttpServletResponse();
        AtomicBoolean foreignCalled = new AtomicBoolean(false);

        filter.doFilterInternal(foreign, foreignResponse, (req, res) -> foreignCalled.set(true));

        assertTrue(foreignCalled.get(), "чужие пути не ограничиваются этим фильтром");
    }

    /**
     * Нормализованный путь (аудит P1-1): {@code //api//telemetry//errors} и
     * параметр сегмента не выводят приём из-под предела — иначе 64 КБ
     * обходились бы одной лишней косой чертой.
     */
    @Test
    void pathVariantsAreMatched() throws Exception {
        for (String path : new String[]{
                "//api//telemetry//errors",
                PATH + ";jsessionid=abc",
                "/api/telemetry/%65rrors"
        }) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
            request.setContent(body(TelemetryBodySizeFilter.MAX_BODY_BYTES + 1));
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilterInternal(request, response, (req, res) -> {
                throw new AssertionError("Вариант пути должен ограничиваться: " + path);
            });

            assertEquals(400, response.getStatus(), path);
        }
    }

    /** {@code readBounded}: превышение даёт {@code null}, остаток потока не читается. */
    @Test
    void readBoundedReturnsNullOnOverflow() throws Exception {
        assertNull(TelemetryBodySizeFilter.readBounded(
                new java.io.ByteArrayInputStream(body(TelemetryBodySizeFilter.MAX_BODY_BYTES + 1))));

        assertEquals(
                TelemetryBodySizeFilter.MAX_BODY_BYTES,
                TelemetryBodySizeFilter.readBounded(
                        new java.io.ByteArrayInputStream(body(TelemetryBodySizeFilter.MAX_BODY_BYTES))).length
        );
    }

    /** Битая отправка (IOException на чтении) — 400 и понятный текст. */
    @Test
    void unreadableBodyIsRejected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", PATH) {
            @Override
            public jakarta.servlet.ServletInputStream getInputStream() {
                return new jakarta.servlet.ServletInputStream() {
                    @Override
                    public int read() throws java.io.IOException {
                        throw new java.io.IOException("обрыв");
                    }

                    @Override
                    public boolean isFinished() {
                        return false;
                    }

                    @Override
                    public boolean isReady() {
                        return true;
                    }

                    @Override
                    public void setReadListener(jakarta.servlet.ReadListener listener) {
                        throw new UnsupportedOperationException();
                    }
                };
            }
        };
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> {
            throw new AssertionError("Оборванное тело не должно доходить до контроллера");
        });

        assertEquals(400, response.getStatus());
        assertTrue(response.getContentAsString().contains("не прочитано"),
                response.getContentAsString());
    }

    /** Проверка, что тест действительно проверяет предел: 64 КБ — это 65536 байт. */
    @Test
    void limitIsSixtyFourKilobytes() {
        assertEquals(65_536, TelemetryBodySizeFilter.MAX_BODY_BYTES);
        assertFalse(TelemetryBodySizeFilter.TOO_LARGE_BODY.isBlank());
    }

    /** Запрос без {@code Content-Length}: JMock-обёртка «chunked». */
    private static final class ChunkedRequest extends HttpServletRequestWrapper {

        private ChunkedRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public int getContentLength() {
            return -1;
        }

        @Override
        public long getContentLengthLong() {
            return -1;
        }
    }
}
