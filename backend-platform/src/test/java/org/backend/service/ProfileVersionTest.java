package org.backend.service;

import org.backend.exception.InvalidProfileVersionException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Разбор и сравнение версии профиля для {@code If-Match} (F-23):
 * серверная оптимистическая блокировка {@code PUT /api/profile}.
 *
 * Тест без Spring и без БД — проверяется только чистая функция.
 */
class ProfileVersionTest {

    @Test
    void parsesPlainNumber() {
        assertEquals(1730000000123L, ProfileVersion.parse("1730000000123").toEpochMilli());
    }

    @Test
    void parsesQuotedEtag() {
        assertEquals(1730000000123L, ProfileVersion.parse("\"1730000000123\"").toEpochMilli());
    }

    @Test
    void trimsWhitespaceOutsideAndInsideQuotes() {
        assertEquals(42L, ProfileVersion.parse("  42  ").toEpochMilli());
        assertEquals(42L, ProfileVersion.parse(" \"42\" ").toEpochMilli());
        assertEquals(42L, ProfileVersion.parse("\" 42 \"").toEpochMilli());
    }

    @Test
    void zeroIsAValidVersion() {
        assertEquals(0L, ProfileVersion.parse("0").toEpochMilli());
        assertEquals(0L, ProfileVersion.parse("\"0\"").toEpochMilli());
    }

    @Test
    void rejectsGarbage() {
        String[] garbage = {
                "abc",
                "12x",
                "12.5",
                "12 34",
                "\"12",
                "12\"",
                "\"\"",
                "\"abc\"",
                "W/\"12\"",
                "*",
                "  ",
                "0x1f",
                "1e9"
        };

        for (String value : garbage) {
            assertThrows(
                    InvalidProfileVersionException.class,
                    () -> ProfileVersion.parse(value),
                    "должно быть отклонено: " + value
            );
        }
    }

    @Test
    void rejectsNullAndEmpty() {
        assertThrows(InvalidProfileVersionException.class, () -> ProfileVersion.parse(null));
        assertThrows(InvalidProfileVersionException.class, () -> ProfileVersion.parse(""));
    }

    @Test
    void rejectsNegativeVersion() {
        assertThrows(
                InvalidProfileVersionException.class,
                () -> ProfileVersion.parse("-1")
        );
        assertThrows(
                InvalidProfileVersionException.class,
                () -> ProfileVersion.parse("\"-1730000000123\"")
        );
    }

    @Test
    void rejectsOverflowInsteadOfWrapping() {
        // Больше Long.MAX_VALUE: parseLong бросает NumberFormatException,
        // поэтому версия не может «завернуться» в отрицательное число.
        assertThrows(
                InvalidProfileVersionException.class,
                () -> ProfileVersion.parse("99999999999999999999")
        );
    }

    @Test
    void etagIsQuotedAndRoundTrips() {
        ProfileVersion version = ProfileVersion.of(1730000000123L);

        assertEquals("\"1730000000123\"", version.toETag());
        assertEquals(version.toEpochMilli(), ProfileVersion.parse(version.toETag()).toEpochMilli());
        assertEquals("1730000000123", version.toString());
    }

    @Test
    void ofRejectsNegativeVersion() {
        assertThrows(InvalidProfileVersionException.class, () -> ProfileVersion.of(-5L));
    }

    @Test
    void serverIsStaleWhenNewerThanIfMatch() {
        assertTrue(ProfileVersion.isStale(200L, 100L));
        assertTrue(ProfileVersion.isStale(1L, 0L));
    }

    @Test
    void equalVersionsAreNotStale() {
        assertFalse(ProfileVersion.isStale(100L, 100L));
        assertFalse(ProfileVersion.isStale(0L, 0L));
    }

    @Test
    void clientAheadIsNotStale() {
        // Клиент прислал версию новее серверной (например, откат БД):
        // не конфликт, запись разрешаем — иначе профиль залипнет.
        assertFalse(ProfileVersion.isStale(100L, 200L));
    }

    @Test
    void messageFor412ContainsRequiredPhrase() {
        assertTrue(ProfileVersion.STALE_MESSAGE.contains("Профиль изменён на другом устройстве"));
        assertFalse(ProfileVersion.MISSING_MESSAGE.isBlank());
    }
}
