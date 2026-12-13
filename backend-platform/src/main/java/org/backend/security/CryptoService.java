package org.backend.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Прикладное шифрование чувствительных полей (AES-256-GCM).
 *
 * Формат хранения: {@code keyId:base64(iv):base64(ciphertext)}.
 * keyId — первые 8 байт SHA-256 ключа (16 hex-символов), по нему при
 * расшифровке выбирается ключ; iv — 12 байт (стандартный nonce GCM),
 * ciphertext — base64.
 *
 * Расшифровка строгая (аудит F-14): значение не в этом формате, с
 * неизвестным keyId или с шифротекстом, который не расшифровывается
 * ни одним доступным ключом, даёт {@code null}. Открытый текст больше
 * не возвращается «как есть»: passthrough пропускал мусор в ответы API,
 * а CryptoReencryptRunner из-за него шифровал значение дважды (открытый
 * текст + повторное шифрование). Старый формат без keyId не читается:
 * проверено, что в БД таких значений нет.
 *
 * Ротация: старые ключи передаются в APP_CRYPTO_PREVIOUS_KEYS,
 * данные перешифровываются текущим ключом (CryptoReencryptRunner),
 * после чего предыдущие ключи можно убрать.
 */
@Service
public class CryptoService {

    private static final Logger log = LoggerFactory.getLogger(CryptoService.class);

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;

    /** Стандартная длина nonce AES-GCM: ровно столько отдаёт encrypt(). */
    private static final int IV_BYTES = 12;

    /** keyId — первые 8 байт SHA-256 ключа в нижнем hex. */
    private static final Pattern KEY_ID_PATTERN = Pattern.compile("[0-9a-f]{16}");

    private static final byte[] EMAIL_HASH_CONTEXT =
            "healthdiary-email-hash-v1".getBytes(StandardCharsets.UTF_8);

    private final KeyProvider keyProvider;

    public CryptoService(KeyProvider keyProvider) {
        this.keyProvider = keyProvider;
    }

    public String currentKeyId() {
        return keyProvider.currentKeyId();
    }

    public String encrypt(String plain) {
        if (plain == null) {
            return null;
        }

        SecretKey key = keyProvider.currentKey();

        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);

            byte[] cipherText = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));

            return keyProvider.currentKeyId()
                    + ":" + Base64.getEncoder().encodeToString(cipher.getIV())
                    + ":" + Base64.getEncoder().encodeToString(cipherText);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Не удалось зашифровать значение", e);
        }
    }

    /**
     * Строгая расшифровка значения формата {@code keyId:iv:ct}.
     *
     * Возвращает {@code null}, если значение не является шифротекстом
     * этой схемы (открытый текст, старый формат без keyId, битый base64,
     * IV не 12 байт), если keyId неизвестен или если ни один доступный
     * ключ не расшифровал шифротекст. Исходное значение никогда не
     * возвращается как «результат расшифровки».
     */
    public String decrypt(String stored) {
        if (stored == null) {
            return null;
        }

        String[] parts = stored.split(":", -1);
        if (parts.length != 3) {
            log.warn("Не удалось расшифровать значение: не формат keyId:base64(iv):base64(ciphertext)");
            return null;
        }

        String keyId = parts[0];
        if (!KEY_ID_PATTERN.matcher(keyId).matches()) {
            log.warn("Не удалось расшифровать значение: keyId не является 16 hex-символами");
            return null;
        }

        byte[] iv;
        byte[] cipherText;
        try {
            iv = Base64.getDecoder().decode(parts[1]);
            cipherText = Base64.getDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            log.warn("Не удалось расшифровать значение: IV или шифротекст не декодируется из base64 (keyId={})", keyId);
            return null;
        }

        if (iv.length != IV_BYTES) {
            log.warn("Не удалось расшифровать значение: длина IV {} байт вместо {} (keyId={})", iv.length, IV_BYTES, keyId);
            return null;
        }

        SecretKey key = keyProvider.keys().get(keyId);
        if (key == null) {
            log.warn("Не удалось расшифровать значение: неизвестный keyId={} — нет ни среди текущего, ни среди предыдущих", keyId);
            return null;
        }

        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            log.warn("Не удалось расшифровать значение: шифротекст повреждён или зашифрован другим ключом (keyId={})", keyId);
            return null;
        }
    }

    public String encryptOrNull(String value) {
        return value == null ? null : encrypt(value);
    }

    public String decryptOrNull(String value) {
        return value == null ? null : decrypt(value);
    }

    /**
     * Ключевой хеш email (HMAC-SHA256) для поиска аккаунта при логине.
     * Использует отдельный стабильный ключ (emailHashKey), чтобы
     * ротация ключа шифрования не ломала логин.
     */
    public String emailHash(String normalizedEmail) {
        SecretKey key = keyProvider.emailHashKey();

        try {
            byte[] material = key.getEncoded();
            byte[] input = new byte[material.length + EMAIL_HASH_CONTEXT.length];
            System.arraycopy(material, 0, input, 0, material.length);
            System.arraycopy(EMAIL_HASH_CONTEXT, 0, input, material.length, EMAIL_HASH_CONTEXT.length);

            byte[] hmacKey = MessageDigest.getInstance("SHA-256").digest(input);

            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacKey, "HmacSHA256"));

            return HexFormat.of().formatHex(mac.doFinal(normalizedEmail.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Не удалось вычислить ключевой хеш email", e);
        }
    }
}
