package com.example.healthdiary.core.security

import com.example.healthdiary.core.storage.PreferencesStore

/**
 * Четырёхзначный код-пароль для разблокировки приложения.
 *
 * Хранится как PBKDF2-хеш, причём сам хеш дополнительно шифруется
 * ключом Keystore (см. PreferencesStore). Пароль аккаунта для входа
 * в приложение больше не нужен — он остаётся для смены пароля
 * и удаления аккаунта.
 */
class AppLockPinManager(
    private val preferences: PreferencesStore
) {

    fun isConfigured(): Boolean =
        !preferences.appLockPinHash.isNullOrEmpty()

    /**
     * @return false, если код не из четырёх цифр
     */
    fun setPin(pin: String): Boolean {

        if (!PIN_PATTERN.matches(pin)) return false

        preferences.appLockPinHash = PasswordHasher.hash(pin.toCharArray())

        return true
    }

    fun verify(pin: String): Boolean {

        val stored = preferences.appLockPinHash ?: return false

        if (!PIN_PATTERN.matches(pin)) return false

        return PasswordHasher.verify(pin.toCharArray(), stored)
    }

    fun clear() {
        preferences.appLockPinHash = null
    }

    companion object {
        private val PIN_PATTERN = Regex("^\\d{4}$")
    }
}
