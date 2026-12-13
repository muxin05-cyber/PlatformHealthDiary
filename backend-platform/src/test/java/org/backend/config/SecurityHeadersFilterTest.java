package org.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Security-заголовки (аудит SEC-18): nosniff, запрет фрейма и no-referrer
 * на всех ответах API; CORS-заголовками фильтр не занимается, CSP нет.
 */
class SecurityHeadersFilterTest {

    @Test
    void addsBaselineSecurityHeaders() throws Exception {
        SecurityHeadersFilter filter = new SecurityHeadersFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/surveys");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean called = new AtomicBoolean(false);

        filter.doFilterInternal(request, response, (req, res) -> called.set(true));

        assertTrue(called.get(), "Фильтр не должен обрывать цепочку");
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", response.getHeader("X-Frame-Options"));
        assertEquals("no-referrer", response.getHeader("Referrer-Policy"));
        // JSON API: CSP не нужен и не выставляется.
        assertNull(response.getHeader("Content-Security-Policy"));
    }

    @Test
    void doesNotOverwriteAlreadySetHeaders() throws Exception {
        SecurityHeadersFilter filter = new SecurityHeadersFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/surveys");
        MockHttpServletResponse response = new MockHttpServletResponse();

        // Значение выше по цепочке (например, ответа на картинку) главнее.
        response.setHeader("X-Frame-Options", "SAMEORIGIN");
        response.setHeader("X-Content-Type-Options", "nosniff");

        filter.doFilterInternal(request, response, (req, res) -> {
        });

        assertEquals("SAMEORIGIN", response.getHeader("X-Frame-Options"));
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertEquals("no-referrer", response.getHeader("Referrer-Policy"));
    }
}
