package org.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CryptoServiceTest {

    private static String keyBase64(int from) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < 32; i++) {
            bytes[i] = (byte) (from + i);
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static CryptoService crypto(String current, String previous, String emailHashKey) {
        return new CryptoService(
                new EnvKeyProvider(current, previous, emailHashKey, new MockEnvironment())
        );
    }

    @Test
    void rotatesKeysAndKeepsEmailHashStable() {
        String keyA = keyBase64(1);
        String keyB = keyBase64(33);
        MockEnvironment environment = new MockEnvironment();

        EnvKeyProvider providerA = new EnvKeyProvider(keyA, "", keyA, environment);
        CryptoService cryptoA = new CryptoService(providerA);
        String kidA = providerA.currentKeyId();

        String encrypted = cryptoA.encrypt("секрет");
        assertTrue(encrypted.startsWith(kidA + ":"), encrypted);
        assertEquals("секрет", cryptoA.decrypt(encrypted));

        // Ротация: текущий B, предыдущий A (только для чтения старых данных).
        EnvKeyProvider providerB = new EnvKeyProvider(keyB, keyA, keyA, environment);
        CryptoService cryptoB = new CryptoService(providerB);
        assertNotEquals(kidA, providerB.currentKeyId());
        assertEquals("секрет", cryptoB.decrypt(encrypted));

        String reencrypted = cryptoB.encrypt("секрет");
        assertTrue(reencrypted.startsWith(providerB.currentKeyId() + ":"), reencrypted);

        // После перешифровки старый ключ не нужен.
        EnvKeyProvider providerBOnly = new EnvKeyProvider(keyB, "", keyA, environment);
        CryptoService cryptoBOnly = new CryptoService(providerBOnly);
        assertEquals("секрет", cryptoBOnly.decrypt(reencrypted));

        // email_hash переживает ротацию ключа шифрования.
        String hashA = cryptoA.emailHash("a@b.ru");
        assertEquals(hashA, cryptoB.emailHash("a@b.ru"));
        assertEquals(hashA, cryptoBOnly.emailHash("a@b.ru"));
    }

    /**
     * Вне dev ключ HMAC email задаётся отдельно и не совпадает с ключом шифрования:
     * ротация последнего не меняет email_hash, поэтому вход по email продолжает работать.
     */
    @Test
    void separateEmailHashKeyKeepsEmailHashAcrossRotation() {
        String keyA = keyBase64(1);
        String keyB = keyBase64(33);
        String emailKey = keyBase64(65);
        MockEnvironment environment = new MockEnvironment();

        EnvKeyProvider providerA = new EnvKeyProvider(keyA, "", emailKey, environment);
        CryptoService cryptoA = new CryptoService(providerA);
        String hashA = cryptoA.emailHash("demo@healthdiary.ru");

        // Ротация: текущий ключ B, A остаётся для чтения; email-ключ не меняется.
        EnvKeyProvider providerB = new EnvKeyProvider(keyB, keyA, emailKey, environment);
        CryptoService cryptoB = new CryptoService(providerB);

        assertNotEquals(providerA.currentKeyId(), providerB.currentKeyId());
        assertEquals(hashA, cryptoB.emailHash("demo@healthdiary.ru"));

        // Хеш посчитан именно от отдельного ключа, а не от ключа шифрования.
        CryptoService cryptoWithoutSeparateKey = new CryptoService(
                new EnvKeyProvider(keyA, "", keyBase64(65 + 32), environment)
        );
        assertNotEquals(hashA, cryptoWithoutSeparateKey.emailHash("demo@healthdiary.ru"));
    }

    // ── Строгая расшифровка (аудит F-14) ───────────────────────────

    /**
     * Раньше открытый текст возвращался «как есть», и вызывающий код
     * принимал мусор за расшифрованное значение. Теперь это null.
     */
    @Test
    void plainTextAndWrongShapeAreNotPassedThrough() {
        CryptoService crypto = crypto(keyBase64(1), "", keyBase64(1));

        assertNull(crypto.decrypt("Иван"));
        assertNull(crypto.decrypt(""));
        // Старый формат без keyId (два поля) больше не читается.
        assertNull(crypto.decrypt("AAAAAAAAAAAAAAAA:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"));
        assertNull(crypto.decrypt("a:b:c:d"));
    }

    @Test
    void brokenBase64KeyIdOrIvGiveNull() {
        CryptoService crypto = crypto(keyBase64(1), "", keyBase64(1));
        String kid = crypto.currentKeyId();
        String iv = Base64.getEncoder().encodeToString(new byte[12]);
        String ct = Base64.getEncoder().encodeToString(new byte[32]);

        // Не base64 в IV / шифротексте.
        assertNull(crypto.decrypt(kid + ":%%%:" + ct));
        assertNull(crypto.decrypt(kid + ":" + iv + ":%%%"));

        // IV не 12 байт: GCM-параметры такому значению не подходят.
        String longIv = Base64.getEncoder().encodeToString(new byte[16]);
        assertNull(crypto.decrypt(kid + ":" + longIv + ":" + ct));

        // keyId — не 16 hex-символов.
        assertNull(crypto.decrypt("not-a-key-id:" + iv + ":" + ct));
    }

    @Test
    void unknownKeyIdGivesNullEvenWhenOtherKeysExist() {
        String keyA = keyBase64(1);
        String keyB = keyBase64(33);
        CryptoService crypto = crypto(keyB, keyA, keyA);

        String encrypted = crypto.encrypt("секрет");
        String[] parts = encrypted.split(":");

        // Тот же шифротекст с keyId, которого нет ни в текущем, ни в предыдущих.
        assertNull(crypto.decrypt("00000000000000ff:" + parts[1] + ":" + parts[2]));
    }

    /**
     * keyId чужого ключа совпадает с текущим, но шифротекст зашифрован
     * другим ключом: расшифровка не удаётся и возвращается null, а не
     * «шифротекст как есть».
     */
    @Test
    void foreignCiphertextUnderKnownKeyIdGivesNull() {
        String keyA = keyBase64(1);
        String keyB = keyBase64(33);
        CryptoService cryptoA = crypto(keyA, "", keyA);
        CryptoService cryptoB = crypto(keyB, "", keyB);

        String[] parts = cryptoA.encrypt("секрет").split(":");
        String forged = cryptoB.currentKeyId() + ":" + parts[1] + ":" + parts[2];

        assertNull(cryptoB.decrypt(forged));
    }

    /** Старый ключ из previous-keys читается, но новые данные им не шифруются. */
    @Test
    void previousKeyDecryptsOldDataOnly() {
        String keyA = keyBase64(1);
        String keyB = keyBase64(33);
        CryptoService cryptoA = crypto(keyA, "", keyA);
        String oldValue = cryptoA.encrypt("старое значение");

        CryptoService cryptoB = crypto(keyB, keyA, keyA);
        assertEquals("старое значение", cryptoB.decrypt(oldValue));

        String freshValue = cryptoB.encrypt("новое значение");
        assertTrue(freshValue.startsWith(cryptoB.currentKeyId() + ":"), freshValue);
        assertEquals("новое значение", cryptoB.decrypt(freshValue));

        // Без previous-ключа старые данные недоступны — явный null, а не мусор.
        CryptoService withoutPrevious = crypto(keyB, "", keyA);
        assertNull(withoutPrevious.decrypt(oldValue));
    }

    @Test
    void decryptOrNullIsNullSafe() {
        CryptoService crypto = crypto(keyBase64(1), "", keyBase64(1));

        assertNull(crypto.decrypt(null));
        assertNull(crypto.decryptOrNull(null));
        assertNull(crypto.decryptOrNull("мусор"));
        assertEquals("значение", crypto.decryptOrNull(crypto.encrypt("значение")));
    }

    /**
     * Повторная перешифровка не портит значение: после decrypt+encrypt
     * (в том числе дважды) расшифровывается исходный текст.
     */
    @Test
    void repeatedReencryptionDoesNotCorruptValue() {
        String keyA = keyBase64(1);
        String keyB = keyBase64(33);
        String plain = "Иван Иванов";

        CryptoService cryptoA = crypto(keyA, "", keyA);
        CryptoService cryptoB = crypto(keyB, keyA, keyA);

        String first = cryptoB.encrypt(cryptoB.decrypt(cryptoA.encrypt(plain)));
        String second = cryptoB.encrypt(cryptoB.decrypt(first));

        // Свежий IV на каждое шифрование: строки разные, текст один.
        assertNotEquals(first, second);
        assertEquals(plain, cryptoB.decrypt(first));
        assertEquals(plain, cryptoB.decrypt(second));
    }
}
