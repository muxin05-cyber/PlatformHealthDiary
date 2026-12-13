package org.backend.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * SHA-256 от Bearer-токена — то, что лежит в users.sessions.token_hash.
 *
 * Зачем: серверу токен нужен только для сравнения «предъявленный ==
 * сохранённый», поэтому в БД достаточно хеша (аудит F-05). Утёкшая
 * таблица сессий после этого не даёт войти: из hex нельзя восстановить
 * 32 случайных байта токена (перебор 2^256), а предъявить хеш вместо
 * токена нельзя — фильтр хеширует ровно то, что пришло в Authorization.
 *
 * Хеш не солится и не использует секретный ключ: токен и так случайный
 * (32 байта SecureRandom), словарных атак на него нет, а поиск идёт по
 * первичному ключу token_hash — в отличие от паролей (PasswordHasher,
 * PBKDF2) здесь нужен именно быстрый хеш.
 *
 * Утилита без Spring и без БД, чтобы её можно было покрыть unit-тестом.
 */
public final class TokenHasher {

    private TokenHasher() {
    }

    /** sha256(token) в нижнем hex: ровно 64 символа. */
    public static String sha256Hex(String token) {
        if (token == null) {
            return null;
        }

        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));

            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 обязателен для любой JVM; сюда попасть нельзя.
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }
}
