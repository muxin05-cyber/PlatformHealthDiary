package org.backend.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Конфигурация ключей без Spring-контекста: dev- и non-dev-профили.
 *
 * Детерминированного dev-ключа в коде нет (аудит F-02a): пустые ключи — ошибка
 * в любом профиле, а dev берёт их из backend-platform/.env. Поэтому проверяется
 * не fallback, а обязательность ключей и отсутствие предупреждений в dev.
 */
class EnvKeyProviderTest {

    private static String keyBase64(int from) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < 32; i++) {
            bytes[i] = (byte) (from + i);
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static MockEnvironment devEnvironment() {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("dev");
        return environment;
    }

    @Test
    void withoutCryptoKeyFailsInAnyProfile() {
        String emailKey = keyBase64(65);

        for (MockEnvironment environment : new MockEnvironment[] {devEnvironment(), new MockEnvironment()}) {
            IllegalStateException error = assertThrows(
                    IllegalStateException.class,
                    () -> new EnvKeyProvider("", "", emailKey, environment),
                    "Пустой APP_CRYPTO_KEY должен падать и в dev: dev-ключа в коде нет"
            );

            String message = error.getMessage();
            assertTrue(message.contains("APP_CRYPTO_KEY"), message);
            assertTrue(message.contains("app.crypto.key"), message);
            assertTrue(message.contains(".env"), message);
        }
    }

    @Test
    void withoutEmailHashKeyFailsInAnyProfile() {
        String key = keyBase64(1);

        // Ключ HMAC email обязателен и в dev: раньше здесь был fallback на
        // текущий ключ, из-за которого ротация закрывала вход всем аккаунтам.
        for (MockEnvironment environment : new MockEnvironment[] {devEnvironment(), new MockEnvironment()}) {
            IllegalStateException error = assertThrows(
                    IllegalStateException.class,
                    () -> new EnvKeyProvider(key, "", "", environment)
            );

            String message = error.getMessage();
            assertTrue(message.contains("APP_CRYPTO_EMAIL_HASH_KEY"), message);
            assertTrue(message.contains("email-hash-key"), message);
            assertTrue(message.contains("email_hash"), message);
            assertTrue(message.contains(".env"), message);
        }
    }

    @Test
    void devUsesConfiguredKeysWithoutFallback() {
        String key = keyBase64(1);
        String emailKey = keyBase64(65);

        EnvKeyProvider provider = new EnvKeyProvider(key, "", emailKey, devEnvironment());
        CryptoService crypto = new CryptoService(provider);

        // Оба ключа из окружения: ключ HMAC email — не текущий ключ шифрования.
        assertFalse(EnvKeyProvider.isSameKey(provider.currentKey(), provider.emailHashKey()));

        String hash = crypto.emailHash("demo@healthdiary.ru");
        assertEquals(64, hash.length(), hash);

        // Ключи детерминированные, поэтому хеш воспроизводится на новом провайдере.
        EnvKeyProvider second = new EnvKeyProvider(key, "", emailKey, devEnvironment());
        assertEquals(hash, new CryptoService(second).emailHash("demo@healthdiary.ru"));

        // Хеш посчитан именно от email-ключа, а не от ключа шифрования.
        EnvKeyProvider withCryptoAsEmail = new EnvKeyProvider(key, "", key, devEnvironment());
        assertNotEquals(hash, new CryptoService(withCryptoAsEmail).emailHash("demo@healthdiary.ru"));
    }

    @Test
    void devWithEqualKeysStartsWithoutWarning() {
        String key = keyBase64(1);
        Logger logger = (Logger) LoggerFactory.getLogger(EnvKeyProvider.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            EnvKeyProvider provider = new EnvKeyProvider(key, "", key, devEnvironment());
            assertTrue(EnvKeyProvider.isSameKey(provider.currentKey(), provider.emailHashKey()));
        } finally {
            logger.detachAppender(appender);
        }

        // В dev совпадение ключей — ожидаемая конфигурация (.env демо-стенда),
        // поэтому предупреждения о ротации нет: она касается прода.
        assertFalse(
                appender.list.stream().anyMatch(event ->
                        event.getLevel() == Level.WARN
                                && event.getFormattedMessage().contains("совпадает с app.crypto.key")),
                "В dev не ожидалось предупреждение о совпадении ключей"
        );
        assertTrue(
                appender.list.stream().anyMatch(event ->
                        event.getLevel() == Level.INFO
                                && event.getFormattedMessage().contains("emailHash=same-as-current")),
                "В логе должен быть признак same-as-current"
        );
    }

    @Test
    void nonDevWarnsButStartsWhenEmailHashKeyEqualsCryptoKey() {
        MockEnvironment environment = new MockEnvironment();
        String key = keyBase64(1);

        // Одинаковые ключи вне dev — ошибка конфигурации, но не повод не стартовать.
        EnvKeyProvider provider = new EnvKeyProvider(key, "", key, environment);

        assertTrue(EnvKeyProvider.isSameKey(provider.currentKey(), provider.emailHashKey()));

        Logger logger = (Logger) LoggerFactory.getLogger(EnvKeyProvider.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new EnvKeyProvider(key, "", key, environment);
        } finally {
            logger.detachAppender(appender);
        }

        assertTrue(
                appender.list.stream().anyMatch(event ->
                        event.getLevel() == Level.WARN
                                && event.getFormattedMessage().contains("совпадает с app.crypto.key")),
                "Ожидалось предупреждение о совпадении ключей"
        );
    }
}
