package org.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Blind index имени/фамилии (§2.6 плана): нормализация и повторное
 * использование HMAC-механизма {@code email_hash}.
 *
 * <p>Ключ не новый: тест строит настоящий {@link CryptoService} на отдельном
 * ключе HMAC и проверяет, что хэш имени — тот же HMAC-SHA256, что у почты,
 * а не что-то своё. Нормализация проверяется отдельно: результат одинаков для
 * «Анна», «  анна » и «АННА», иначе запись и поиск разошлись бы.
 */
class NameHasherTest {

    private static byte[] key(int from) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < 32; i++) {
            bytes[i] = (byte) (from + i);
        }
        return bytes;
    }

    private static CryptoService crypto() {
        return new CryptoService(new EnvKeyProvider(
                Base64.getEncoder().encodeToString(key(1)),
                "",
                Base64.getEncoder().encodeToString(key(33)),
                new MockEnvironment()
        ));
    }

    private final CryptoService crypto = crypto();
    private final NameHasher hasher = new NameHasher(crypto);

    // ── Нормализация ────────────────────────────────────────────────

    @Test
    void normalizeTrimsCollapsesAndLowers() {
        assertEquals("анна мария", NameHasher.normalize("  Анна   Мария "));
        assertEquals("анна", NameHasher.normalize("АННА"));
        assertEquals("иван петров", NameHasher.normalize("Иван\t\nПетров"));
        assertEquals("", NameHasher.normalize(null));
        assertEquals("", NameHasher.normalize("   "));
    }

    /**
     * Регистр и лишние пробелы не влияют на хэш: запись («Анна») и поиск
     * (« анна ») дают одно значение, иначе пациент, сохранённый одним
     * регистром, не находился бы другим.
     */
    @Test
    void sameValueInDifferentCaseAndSpacingHasSameHash() {
        String stored = hasher.hashOrNull("Анна");
        assertEquals(stored, hasher.hashOrNull("  анна "));
        assertEquals(stored, hasher.hashOrNull("АННА"));
        assertEquals(stored, hasher.hashOrNull("Анна   "));
    }

    /** Разные значения — разные хэши; «Анна» и «Анна Мария» не склеиваются. */
    @Test
    void differentValuesHaveDifferentHashes() {
        assertNotEquals(hasher.hashOrNull("Анна"), hasher.hashOrNull("Анна Мария"));
        assertNotEquals(hasher.hashOrNull("Анна"), hasher.hashOrNull("Петрова"));
    }

    // ── Хэш ─────────────────────────────────────────────────────────

    /** Пустое значение — NULL, а не хэш пустой строки. */
    @Test
    void blankValuesHaveNoHash() {
        assertNull(hasher.hashOrNull(null));
        assertNull(hasher.hashOrNull(""));
        assertNull(hasher.hashOrNull("   "));
    }

    /**
     * Тот же HMAC-SHA256 и тот же ключ, что у {@code email_hash}: значение
     * совпадает с {@link CryptoService#emailHash} от нормализованной строки,
     * то есть отдельного ключа/механизма для имён нет.
     */
    @Test
    void hashIsTheSameHmacAsEmailHash() {
        assertEquals(crypto.emailHash("анна"), hasher.hashOrNull("Анна"));
        assertEquals(64, hasher.hashOrNull("Анна").length(), "HMAC-SHA256 в hex");
    }

    /** Хэш детерминирован и переживает «ротацию» не трогая ключ HMAC. */
    @Test
    void hashIsStableForSameKeyAndDiffersForAnother() {
        String first = hasher.hashOrNull("Анна");

        assertEquals(first, new NameHasher(crypto()).hashOrNull("Анна"));

        CryptoService otherKey = new CryptoService(new EnvKeyProvider(
                Base64.getEncoder().encodeToString(key(65)),
                "",
                Base64.getEncoder().encodeToString(key(97)),
                new MockEnvironment()
        ));

        assertNotEquals(first, new NameHasher(otherKey).hashOrNull("Анна"),
                "другой ключ HMAC — другой blind index, поэтому ключ не меняется");
    }
}
