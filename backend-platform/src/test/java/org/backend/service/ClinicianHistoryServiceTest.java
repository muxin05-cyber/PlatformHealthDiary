package org.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

/**
 * Чистые правила ленты кабинета (миграция 31): ограничение выборки и разбор
 * сохранённого имени.
 *
 * <p>Тест без Spring и без БД. Проверяется то, что нельзя увидеть в
 * компиляторе: {@code limit} из query-параметра не может вытащить из базы
 * больше {@link ClinicianHistoryService#MAX_LIMIT} событий, а имя, записанное
 * в {@code details.displayName}, читается и после удаления пациента (и не
 * превращается в исключение на битом JSON).
 */
class ClinicianHistoryServiceTest {

    private final ClinicianHistoryService service = new ClinicianHistoryService(
            mock(JdbcTemplate.class),
            mock(CryptoService.class),
            new ObjectMapper()
    );

    @Test
    void limitFallsBackToDefaultAndIsCapped() {
        assertEquals(ClinicianHistoryService.DEFAULT_LIMIT, ClinicianHistoryService.clampLimit(null));
        assertEquals(ClinicianHistoryService.DEFAULT_LIMIT, ClinicianHistoryService.clampLimit(0));
        assertEquals(ClinicianHistoryService.DEFAULT_LIMIT, ClinicianHistoryService.clampLimit(-5));
        assertEquals(10, ClinicianHistoryService.clampLimit(10));
        assertEquals(
                ClinicianHistoryService.MAX_LIMIT,
                ClinicianHistoryService.clampLimit(ClinicianHistoryService.MAX_LIMIT * 10)
        );
    }

    @Test
    void storedNameIsReadFromDetails() {
        assertEquals("Иван Петров", service.storedNameOf("{\"displayName\":\"Иван Петров\"}"));
        assertEquals(
                "Иван \"Ваня\" Петров",
                service.storedNameOf("{\"displayName\":\"Иван \\\"Ваня\\\" Петров\",\"noteId\":\"x\"}")
        );
        assertEquals("Иван", service.storedNameOf("{\"noteId\":\"x\",\"displayName\":\"Иван\"}"));
    }

    @Test
    void storedNameToleratesMissingOrBrokenDetails() {
        assertNull(service.storedNameOf(null));
        assertNull(service.storedNameOf(""));
        assertNull(service.storedNameOf("{}"));
        assertNull(service.storedNameOf("{\"displayName\":\"  \"}"));
        assertNull(service.storedNameOf("не json"));
    }
}
