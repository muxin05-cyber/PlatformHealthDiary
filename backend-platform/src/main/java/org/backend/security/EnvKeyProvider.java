package org.backend.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ключи из переменных окружения:
 *   APP_CRYPTO_KEY           — текущий ключ (base64, 32 байта);
 *   APP_CRYPTO_PREVIOUS_KEYS — предыдущие ключи через запятую (для ротации);
 *   APP_CRYPTO_EMAIL_HASH_KEY — стабильный ключ HMAC email (не меняется при ротации).
 *
 * Оба ключа обязательны в любом профиле: приложение не стартует без них.
 * Встроенного dev-ключа в коде нет (аудит F-02a): литералы, из которых PBKDF2
 * выводил ключ, лежали в репозитории, поэтому любой дамп БД расшифровывался
 * без секретов. Локальная разработка берёт ключи из {@code backend-platform/.env}
 * (файл вне git, подключается только профилем dev через
 * {@code spring.config.import} в {@code application-dev.properties}).
 *
 * Ключ HMAC email обязателен всегда: без него хеш считается от текущего
 * ключа шифрования, и ротация APP_CRYPTO_KEY меняет {@code users.accounts.email_hash}
 * — вход перестаёт работать у всех существующих аккаунтов. Ключ HMAC email
 * должен быть задан один раз и не меняться; {@link IllegalStateException} на старте
 * лучше, чем недоступные аккаунты.
 *
 * Если ключи всё же совпадают, приложение стартует: в dev это ожидаемая
 * конфигурация (демо-аккаунты посчитаны одним ключом), вне dev — ошибка
 * конфигурации, поэтому там пишется предупреждение.
 */
@Service
public class EnvKeyProvider implements KeyProvider {

    private static final Logger log = LoggerFactory.getLogger(EnvKeyProvider.class);

    private static final int KEY_BYTES = 32;

    private final SecretKey current;
    private final String currentId;
    private final Map<String, SecretKey> keys;
    private final SecretKey emailHashKey;

    public EnvKeyProvider(
            @Value("${app.crypto.key:}") String configuredKey,
            @Value("${app.crypto.previous-keys:}") String previousKeys,
            @Value("${app.crypto.email-hash-key:}") String configuredEmailHashKey,
            Environment environment
    ) {
        boolean devProfile = environment.acceptsProfiles(Profiles.of("dev"));

        // Ключи обязательны в любом профиле: dev-ключа в коде больше нет.
        this.current = resolveKey(configuredKey);
        this.currentId = keyId(current);

        this.emailHashKey = resolveEmailHashKey(configuredEmailHashKey);
        boolean sameEmailHashKey = isSameKey(current, emailHashKey);

        if (!devProfile && sameEmailHashKey) {
            log.warn(
                    "app.crypto.email-hash-key совпадает с app.crypto.key. Ротация APP_CRYPTO_KEY "
                            + "изменит email_hash у users.accounts, и вход перестанет работать у всех "
                            + "существующих аккаунтов. Задайте отдельный стабильный "
                            + "APP_CRYPTO_EMAIL_HASH_KEY (base64, 32 байта) и не меняйте его."
            );
        }

        Map<String, SecretKey> all = new LinkedHashMap<>();
        all.put(currentId, current);

        if (previousKeys != null) {
            for (String raw : previousKeys.split(",")) {
                if (raw.isBlank()) {
                    continue;
                }
                SecretKey previous = fromBase64(raw.trim());
                all.putIfAbsent(keyId(previous), previous);
            }
        }
        this.keys = Map.copyOf(all);

        log.info(
                "Crypto keys: current={}, total={}, emailHash={}",
                currentId,
                keys.size(),
                sameEmailHashKey ? "same-as-current" : "separate"
        );
    }

    @Override
    public SecretKey currentKey() {
        return current;
    }

    @Override
    public String currentKeyId() {
        return currentId;
    }

    @Override
    public Map<String, SecretKey> keys() {
        return keys;
    }

    @Override
    public SecretKey emailHashKey() {
        return emailHashKey;
    }

    static String keyId(SecretKey key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось вычислить id ключа", e);
        }
    }

    static boolean isSameKey(SecretKey first, SecretKey second) {
        return Arrays.equals(first.getEncoded(), second.getEncoded());
    }

    /**
     * Ключ HMAC email обязателен в любом профиле (аудит F-02b): fallback на
     * текущий ключ шифрования означал, что ротация APP_CRYPTO_KEY закрывает
     * вход всем аккаунтам. Fail-fast на старте лучше такого состояния.
     */
    private SecretKey resolveEmailHashKey(String configuredEmailHashKey) {
        if (configuredEmailHashKey != null && !configuredEmailHashKey.isBlank()) {
            return fromBase64(configuredEmailHashKey.trim());
        }

        throw new IllegalStateException(
                "app.crypto.email-hash-key не задан. Задайте отдельный стабильный "
                        + "APP_CRYPTO_EMAIL_HASH_KEY (base64, 32 байта): от него считается "
                        + "users.accounts.email_hash, и ротация APP_CRYPTO_KEY без него сломает вход "
                        + "всем существующим аккаунтам. Ключ задаётся переменной окружения или в "
                        + "backend-platform/.env (профиль dev, файл вне git) и не меняется."
        );
    }

    /**
     * Текущий ключ шифрования обязателен в любом профиле (аудит F-02a):
     * детерминированного dev-ключа в исходниках больше нет, иначе ключ знал бы
     * каждый, у кого есть репозиторий, а дамп БД расшифровывался бы без секретов.
     */
    private SecretKey resolveKey(String configuredKey) {
        if (configuredKey != null && !configuredKey.isBlank()) {
            return fromBase64(configuredKey.trim());
        }

        throw new IllegalStateException(
                "app.crypto.key не задан. Задайте APP_CRYPTO_KEY (base64, 32 байта) — переменной "
                        + "окружения или в backend-platform/.env (профиль dev, файл вне git). "
                        + "Встроенного dev-ключа в коде больше нет: без ключа приложение не стартует, "
                        + "потому что ключ, лежащий в репозитории, не защищает данные."
        );
    }

    private SecretKey fromBase64(String raw) {
        byte[] bytes = Base64.getDecoder().decode(raw);
        if (bytes.length != KEY_BYTES) {
            throw new IllegalStateException("Ключ должен быть 32 байта в base64");
        }
        return new SecretKeySpec(bytes, "AES");
    }
}
