package org.backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.backend.config.CorsOrigins;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Предел размера тела отчётов об ошибках мобильного приложения
 * ({@code POST /api/telemetry/errors}, миграция 41).
 *
 * <h2>Зачем свой фильтр, если есть ConstructorBodySizeFilter</h2>
 *
 * Тот фильтр смотрит только {@code Content-Length} и отвечает {@code 413}, а
 * здесь контракт другой:
 * <ul>
 *   <li>предел — 64 КБ, а не мегабайты;</li>
 *   <li>на слишком большое тело ожидается {@code 400} (клиентская ошибка
 *       контракта), а не 413: приложение разбирает ответы по коду и
 *       переспросит «что не так»;</li>
 *   <li>запрос без {@code Content-Length} (chunked) тоже надо ограничить:
 *       отчёт умеет отправляться потоком, и «нет заголовка» не должно
 *       означать «нет предела».</li>
 * </ul>
 * Поэтому тело читается целиком, но <b>не больше</b> предела: 64 КБ читать
 * безопасно, а лишнее обнаруживается на 65-м килобайте. Прочитанное тело
 * отдаётся дальше обёрткой с повторяемым потоком — контроллер видит его без
 * изменений.
 *
 * <p><b>Порядок фильтров.</b> Стоит после {@link RateLimitFilter}
 * (HIGHEST_PRECEDENCE + 10 против + 20): сначала решается «пускать ли по
 * лимиту», потом «влезает ли тело». Наоборот означало бы, что флуд огромными
 * телами читается в память до проверки квоты.
 *
 * <p>Ответ — 400 и {@code {"error": …}} в формате остального API; уходит мимо
 * Spring MVC, поэтому CORS-заголовки для разрешённого origin ставятся здесь же.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class TelemetryBodySizeFilter extends OncePerRequestFilter {

    /** Предел тела отчёта: 64 КБ (контракт мобильного приложения). */
    public static final int MAX_BODY_BYTES = 64 * 1024;

    /** 400: тело больше предела. */
    public static final String TOO_LARGE_BODY =
            "Тело отчёта больше 64 КБ: отправьте только тип ошибки, сообщение и стек — без вложений";

    /** 400: тело не удалось прочитать (оборванная отправка). */
    public static final String UNREADABLE_BODY =
            "Тело отчёта не прочитано: отправка оборвалась, повторите";

    /**
     * Пути приёма телеметрии. Шаблон, а не {@code startsWith}: так же путь
     * матчится в Spring MVC, и {@code /api/telemetryx} под предел не попадает.
     */
    static final PathPattern TELEMETRY_PATHS =
            new PathPatternParser().parse("/api/telemetry/**");

    private final CorsOrigins corsOrigins;

    public TelemetryBodySizeFilter(CorsOrigins corsOrigins) {
        this.corsOrigins = corsOrigins;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        // Чтение (GET /api/telemetry/errors) и preflight тело не проверяют:
        // правило про POST, как и у лимита приёма.
        if (!isTelemetryPost(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        // Быстрый отказ по объявленной длине: тело даже не читается.
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            reject(request, response, TOO_LARGE_BODY);
            return;
        }

        byte[] body;

        try {
            body = readBounded(request.getInputStream());
        } catch (IOException e) {
            reject(request, response, UNREADABLE_BODY);
            return;
        }

        if (body == null) {
            reject(request, response, TOO_LARGE_BODY);
            return;
        }

        filterChain.doFilter(new ReplayRequest(request, body), response);
    }

    /**
     * Читает тело, но не больше {@link #MAX_BODY_BYTES}.
     *
     * @return тело целиком или {@code null}, если байт больше предела
     *         (остаток потока не читается: ответ всё равно 400)
     */
    static byte[] readBounded(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(1024);
        byte[] chunk = new byte[8192];
        int total = 0;
        int read;

        while ((read = stream.read(chunk)) != -1) {
            total += read;

            if (total > MAX_BODY_BYTES) {
                return null;
            }

            buffer.write(chunk, 0, read);
        }

        return buffer.toByteArray();
    }

    /** POST под {@code /api/telemetry/**} по нормализованному пути (аудит P1-1). */
    private static boolean isTelemetryPost(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return false;
        }

        PathContainer path = PathContainer.parsePath(RequestPaths.of(request));

        return TELEMETRY_PATHS.matches(path);
    }

    /** 400 мимо Spring MVC: JSON в общем формате плюс CORS для разрешённого origin. */
    private void reject(
            HttpServletRequest request,
            HttpServletResponse response,
            String message
    ) throws IOException {

        response.setStatus(400);
        response.setContentType("application/json;charset=UTF-8");

        String origin = request.getHeader("Origin");
        if (corsOrigins.allows(origin)) {
            response.setHeader("Access-Control-Allow-Origin", origin);
            response.addHeader("Vary", "Origin");
        }

        response.getWriter().write("{\"error\":\"" + message + "\"}");
    }

    /**
     * Обёртка с повторно читаемым телом: исходный поток уже прочитан фильтром,
     * а Spring MVC должен получить его целиком.
     *
     * <p>Длина и кодировка переопределены, чтобы разборщик JSON не считал тело
     * пустым: {@code Content-Length} исходного запроса теперь не совпадает с
     * тем, что отдаёт обёртка (например, у chunked его не было вовсе).
     */
    private static final class ReplayRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        private ReplayRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ByteArrayServletInputStream(body);
        }

        @Override
        public BufferedReader getReader() {
            Charset charset = getCharacterEncoding() == null
                    ? StandardCharsets.UTF_8
                    : Charset.forName(getCharacterEncoding());

            return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body), charset));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }
    }

    /** {@link ServletInputStream} поверх массива байт. */
    private static final class ByteArrayServletInputStream extends ServletInputStream {

        private final ByteArrayInputStream stream;

        private ByteArrayServletInputStream(byte[] body) {
            this.stream = new ByteArrayInputStream(body);
        }

        @Override
        public int read() {
            return stream.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            return stream.read(buffer, offset, length);
        }

        @Override
        public boolean isFinished() {
            return stream.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException("Асинхронное чтение тела не поддерживается");
        }
    }
}
