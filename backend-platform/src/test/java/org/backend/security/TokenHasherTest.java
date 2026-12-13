package org.backend.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Хеш Bearer-токена: то, что лежит в users.sessions.token_hash (аудит F-05).
 *
 * Тест без Spring и без БД — проверяется только чистая функция.
 */
class TokenHasherTest {

    @Test
    void sameTokenGivesSameHash() {
        assertEquals(
                TokenHasher.sha256Hex("0nrqhLzwk2x8LojBoaQyxn_m1pqbnBMoKYj4GoZGO-Q"),
                TokenHasher.sha256Hex("0nrqhLzwk2x8LojBoaQyxn_m1pqbnBMoKYj4GoZGO-Q")
        );
    }

    @Test
    void hashIsSixtyFourLowercaseHexCharacters() {
        String hash = TokenHasher.sha256Hex("token-1");

        assertEquals(64, hash.length(), hash);
        assertTrue(hash.matches("[0-9a-f]{64}"), hash);
    }

    @Test
    void differentTokensGiveDifferentHashes() {
        // Формат выдачи TokenService: 32 случайных байта в base64url без padding.
        byte[] bytes = new byte[32];
        String first;
        String second;

        bytes[0] = 1;
        first = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        bytes[0] = 2;
        second = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        assertNotEquals(TokenHasher.sha256Hex(first), TokenHasher.sha256Hex(second));
    }

    @Test
    void hashesOfManyTokensAreUnique() {
        Set<String> hashes = new HashSet<>();

        for (int i = 0; i < 500; i++) {
            byte[] bytes = new byte[32];
            // Номер токена в двух байтах: 500 < 65536, повторов быть не может.
            bytes[0] = (byte) (i & 0xFF);
            bytes[1] = (byte) ((i >>> 8) & 0xFF);

            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

            assertTrue(hashes.add(TokenHasher.sha256Hex(token)), "коллизия на " + i);
        }

        assertEquals(500, hashes.size());
    }

    @Test
    void matchesIndependentSha256() throws Exception {
        String token = "KSfT9ZS8e5DOk3uLBSesruT8GWBzaKtiVCy1vbEdkMw";

        String expected = HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))
        );

        assertEquals(expected, TokenHasher.sha256Hex(token));
    }

    /** Известные векторы SHA-256: хеш не «свой», а стандартный. */
    @Test
    void knownVectors() {
        assertEquals(
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                TokenHasher.sha256Hex("")
        );
        assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                TokenHasher.sha256Hex("abc")
        );
    }

    /**
     * Хеш не совпадает с токеном: в БД не остаётся ничего, что можно
     * предъявить как Bearer (это и было находкой F-05).
     */
    @Test
    void hashIsNotTheTokenItself() {
        String token = "abcdefghijklmnopqrstuvwxyz0123456789-_ABCDE";
        String hash = TokenHasher.sha256Hex(token);

        assertNotEquals(token, hash);
        // Токен — base64url, хеш — hex: даже алфавиты не совпадают.
        assertFalse(hash.contains("-"));
        assertFalse(hash.contains("_"));
    }

    @Test
    void nullStaysNull() {
        assertNull(TokenHasher.sha256Hex(null));
    }
}
