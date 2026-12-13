package org.backend.controller;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Liveness-проба {@code GET /api/health} отвечает без авторизации.
 *
 * <p>Публичность пути (проход без заголовка Authorization) проверяет
 * {@code ApiAuthFilterTest}; здесь — что контроллер отдаёт 200 и тело
 * {@code {"status":"ok"}} на запрос без токена. UTF-8 в Content-Type ставит
 * {@code JsonUtf8Config} глобально, здесь тело проверяется по содержимому.
 */
class HealthControllerTest {

    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new HealthController())
            .build();

    @Test
    void healthReturnsOkWithoutAuthorization() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.status").value("ok"));
    }
}
