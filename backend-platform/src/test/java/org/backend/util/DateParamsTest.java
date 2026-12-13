package org.backend.util;

import org.backend.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Разбор дат из параметров: тексты ошибок и поведение на пустом значении —
 * часть контракта клиента, поэтому закреплены дословно.
 *
 * Две «школы» сохранены осознанно: у {@code /api/surveys} пустая дата —
 * норма (подставляется «сегодня»), у {@code /api/statistics/days} параметр
 * обязателен.
 */
class DateParamsTest {

    @Test
    void optionalNullAndBlankGiveNull() {
        assertNull(DateParams.parseOptional(null, "from"));
        assertNull(DateParams.parseOptional("", "from"));
        assertNull(DateParams.parseOptional("   ", "from"));
    }

    @Test
    void optionalDateIsParsed() {
        assertEquals(LocalDate.of(2026, 10, 24), DateParams.parseOptional("2026-10-24", "from"));
        assertEquals(LocalDate.of(2026, 10, 24), DateParams.parseOptional(" 2026-10-24 ", "to"));
    }

    @Test
    void optionalBrokenDateIs400WithSurveyText() {
        ApiException e = assertThrows(
                ApiException.class,
                () -> DateParams.parseOptional("24.10.2026", "from")
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Некорректная дата from: ожидается YYYY-MM-DD", e.message());
    }

    @Test
    void requiredDateIsParsed() {
        assertEquals(LocalDate.of(2026, 1, 31), DateParams.parseRequired("2026-01-31", "from"));
    }

    @Test
    void requiredBrokenDateIs400WithStatisticsText() {
        ApiException e = assertThrows(
                ApiException.class,
                () -> DateParams.parseRequired("2026-13-01", "to")
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Дата должна быть в формате YYYY-MM-DD: to", e.message());
    }

    /** Обязательный параметр: пустая строка — такой же 400, как и мусор. */
    @Test
    void requiredBlankDateIs400() {
        ApiException e = assertThrows(
                ApiException.class,
                () -> DateParams.parseRequired("", "from")
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Дата должна быть в формате YYYY-MM-DD: from", e.message());
    }

    /** {@code null} невозможен у обязательного параметра, но NPE ловится: 400, а не 500. */
    @Test
    void requiredNullDateIs400() {
        ApiException e = assertThrows(
                ApiException.class,
                () -> DateParams.parseRequired(null, "to")
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Дата должна быть в формате YYYY-MM-DD: to", e.message());
    }
}
