package com.example.healthdiary.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey

/**
 * Шифрование персональных данных до записи в локальную БД.
 *
 * Алгоритм: AES-256-GCM. Ключ создаётся в Android Keystore
 * и не покидает устройство (на поддерживающем железе — в TEE).
 * В базу попадает только строка "base64(iv):base64(шифротекст)".
 *
 * Ключи разделены по аккаунтам: у каждого пользователя свой
 * ключ в Keystore. Это не косметика — раньше разделение было
 * только на уровне SQL (`WHERE account_id = ...`), и одна
 * забытая колонка открывала данные другого аккаунта. Теперь
 * чужие строки физически не расшифровываются.
 *
 * Дополнительно поддерживаются AAD ([RecordAad]): идентификаторы
 * строки (`account_id`, `survey_id`, `question_id`) участвуют в
 * вычислении тега GCM, поэтому шифротекст нельзя переставить в
 * другую строку того же аккаунта. Записи, созданные до появления
 * AAD, читаются второй попыткой без него.
 *
 * Сама криптография вынесена в [Aead] — модуль без android.*, чтобы
 * поведение при подмене данных закреплялось JVM-тестами (Android
 * Keystore в обычных тестах недоступен).
 *
 * Данные, созданные старой версией (общий ключ), читаются
 * запасным путём и при следующей записи перешифровываются.
 */
class CryptoManager {

    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    // ── Глобальный ключ: таблица аккаунтов ──────────────────────────

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        return Aead.seal(obtainDataKey(GLOBAL_KEY_ALIAS), plain)
    }

    fun decrypt(stored: String?): String? {
        if (stored.isNullOrEmpty()) return null
        return Aead.open(obtainDataKey(GLOBAL_KEY_ALIAS), stored)
    }

    fun encryptNullable(plain: String?): String? =
        if (plain.isNullOrEmpty()) null else encrypt(plain)

    fun decryptNullable(stored: String?): String? =
        decrypt(stored)?.takeIf { it.isNotEmpty() }

    // ── Ключ на аккаунт ─────────────────────────────────────────────

    /**
     * @param aad дополнительные аутентифицируемые данные строки
     *        (см. [RecordAad]); `null` — без привязки к строке
     */
    fun encryptFor(
        accountId: String,
        plain: String,
        aad: String? = null
    ): String {
        if (plain.isEmpty()) return ""
        return Aead.seal(obtainDataKey(accountKeyAlias(accountId)), plain, aad)
    }

    /**
     * Пробует ключ аккаунта, затем общий ключ (данные, записанные
     * до появления разделения). Возвращает null, если не подошёл
     * ни один — значит, строка повреждена или чужая.
     *
     * Если задан [aad], сначала пробуется он, затем запись без него:
     * строки, сохранённые до появления AAD, должны читаться.
     */
    fun decryptFor(
        accountId: String,
        stored: String?,
        aad: String? = null
    ): String? {
        if (stored.isNullOrEmpty()) return null

        val accountKey = obtainDataKey(accountKeyAlias(accountId))

        if (aad != null) {
            Aead.open(accountKey, stored, aad)?.let { return it }
        }

        Aead.open(accountKey, stored)?.let { return it }

        return Aead.open(obtainDataKey(GLOBAL_KEY_ALIAS), stored)
    }

    fun encryptNullableFor(
        accountId: String,
        plain: String?,
        aad: String? = null
    ): String? =
        if (plain.isNullOrEmpty()) null else encryptFor(accountId, plain, aad)

    fun decryptNullableFor(
        accountId: String,
        stored: String?,
        aad: String? = null
    ): String? =
        decryptFor(accountId, stored, aad)?.takeIf { it.isNotEmpty() }

    // ── Бинарные данные (фото профиля) ──────────────────────────────

    fun encryptBytesFor(accountId: String, data: ByteArray): ByteArray {
        val encoded = Base64.encodeToString(data, Base64.NO_WRAP)
        return encryptFor(accountId, encoded).toByteArray(Charsets.UTF_8)
    }

    fun decryptBytesFor(accountId: String, data: ByteArray): ByteArray? {
        val stored = String(data, Charsets.UTF_8)

        val decoded = decryptFor(accountId, stored) ?: return null

        return runCatching {
            Base64.decode(decoded, Base64.NO_WRAP)
        }.getOrNull()
    }

    /** Для фото и прочих данных без явного аккаунта (совместимость). */
    fun encryptBytes(data: ByteArray): ByteArray {
        val encoded = Base64.encodeToString(data, Base64.NO_WRAP)
        return encrypt(encoded).toByteArray(Charsets.UTF_8)
    }

    fun decryptBytes(data: ByteArray): ByteArray? {
        val stored = String(data, Charsets.UTF_8)
        val decoded = decrypt(stored) ?: return null
        return runCatching {
            Base64.decode(decoded, Base64.NO_WRAP)
        }.getOrNull()
    }

    // ── Ключевой хеш email ──────────────────────────────────────────

    /**
     * Ключевой хеш для поиска аккаунта по email.
     *
     * Обычный SHA-256 от email не годится: адрес имеет низкую
     * энтропию и восстанавливается словарём, если база попала
     * в чужие руки. HMAC с ключом из Keystore такого не позволяет.
     */
    fun keyedEmailHash(email: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(obtainLookupKey())
        return mac.doFinal(email.toByteArray(Charsets.UTF_8)).toHex()
    }

    // ── Внутреннее ──────────────────────────────────────────────────

    private fun accountKeyAlias(accountId: String): String =
        "health_diary_data_$accountId"

    private fun obtainDataKey(alias: String): SecretKey {
        val existing = keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry

        if (existing != null) {
            return existing.secretKey
        }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )

        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .build()
        )

        return generator.generateKey()
    }

    private fun obtainLookupKey(): SecretKey {
        val existing = keyStore.getEntry(LOOKUP_KEY_ALIAS, null) as? KeyStore.SecretKeyEntry

        if (existing != null) {
            return existing.secretKey
        }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
            ANDROID_KEYSTORE
        )

        generator.init(
            KeyGenParameterSpec.Builder(
                LOOKUP_KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN
            ).build()
        )

        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val GLOBAL_KEY_ALIAS = "health_diary_data_key_v1"
        const val LOOKUP_KEY_ALIAS = "health_diary_lookup_key_v1"
        const val KEY_SIZE_BITS = 256
    }
}
