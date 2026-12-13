package com.example.healthdiary.core.storage

/**
 * Хранилище флагов онбординга (булево значение по ключу).
 *
 * Отдельный интерфейс, а не прямые методы [PreferencesStore]: по нему
 * подставляется хранилище в памяти в unit-тестах (Android
 * SharedPreferences в обычном JVM-тесте недоступен). Имена ключей и
 * правила показа онбординга живут выше — в
 * `feature/onboarding/domain/OnboardingFlags.kt`; здесь только
 * чтение и запись.
 */
interface OnboardingFlagStorage {

    fun readFlag(key: String): Boolean

    fun writeFlag(key: String, value: Boolean)
}
