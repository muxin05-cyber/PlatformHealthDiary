package org.backend.security;

import jakarta.servlet.http.HttpServletResponse;
import org.backend.config.CorsOrigins;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Предел тела запросов конструктора (аудит P1-2): 8 МБ JSON больше не
 * доходит до сервиса — отказ 413 выдаётся до чтения тела, аутентификации
 * и лимитера, то есть не занимает ни память, ни квоту.
 *
 * Тест без Spring: фильтру нужны только запрос, ответ и цепочка.
 */
class ConstructorBodySizeFilterTest {

    private static final String ORIGIN = "http://127.0.0.1:8765";
    private static final String CONSTRUCTOR = "/api/constructor/surveys";
    private static final String OTHER = "/api/surveys";

    private final ConstructorBodySizeFilter filter = new ConstructorBodySizeFilter(
            new CorsOrigins(ORIGIN),
            ConstructorBodySizeFilter.DEFAULT_MAX_BODY_MB
    );

    /** Тело 3 МБ на сохранение конструктора — 413, цепочка не вызывается. */
    @Test
    void oversizedConstructorBodyIs413() throws Exception {
        MockHttpServletRequest request = post(CONSTRUCTOR, 3 * 1024 * 1024);
        request.addHeader("Origin", ORIGIN);

        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reachedController = new AtomicBoolean(false);

        filter.doFilterInternal(request, response, (req, res) -> {
            reachedController.set(true);
            ((HttpServletResponse) res).setStatus(201);
        });

        assertEquals(413, response.getStatus());
        assertFalse(reachedController.get());
        assertTrue(response.getContentAsString().contains("2 МБ"));
        // Ответ уходит мимо Spring MVC, CORS ставит сам фильтр.
        assertEquals(ORIGIN, response.getHeader("Access-Control-Allow-Origin"));
    }

    /** Тело в пределах предела пропускается без изменений. */
    @Test
    void normalConstructorBodyPasses() throws Exception {
        MockHttpServletRequest request = post(CONSTRUCTOR, 64 * 1024);

        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean reachedController = new AtomicBoolean(false);

        filter.doFilterInternal(request, response, (req, res) -> {
            reachedController.set(true);
            ((HttpServletResponse) res).setStatus(201);
        });

        assertTrue(reachedController.get());
        assertEquals(201, response.getStatus());
    }

    /** Остальные пути конструктора тоже ограничены: публикация, копия, назначение. */
    @Test
    void otherConstructorPathsAreLimitedToo() throws Exception {
        MockHttpServletRequest request = post(CONSTRUCTOR + "/publish", 3 * 1024 * 1024);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> ((HttpServletResponse) res).setStatus(200));

        assertEquals(413, response.getStatus());
    }

    /** Чужие пути фильтр не трогает: у них свои пределы и форматы тела. */
    @Test
    void otherPathsAreNotLimited() throws Exception {
        MockHttpServletRequest request = post(OTHER, 3 * 1024 * 1024);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilterInternal(request, response, (req, res) -> ((HttpServletResponse) res).setStatus(200));

        assertEquals(200, response.getStatus());
    }

    /** Предел по умолчанию — 2 МБ, как описано в application.properties. */
    @Test
    void defaultLimitIsTwoMegabytes() {
        assertEquals(2, ConstructorBodySizeFilter.DEFAULT_MAX_BODY_MB);
        assertEquals(2L * 1024 * 1024, filter.maxBodyBytes());
    }

    private static MockHttpServletRequest post(String path, int bytes) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setContentType("application/json");
        request.setContent(new byte[bytes]);
        return request;
    }
}
