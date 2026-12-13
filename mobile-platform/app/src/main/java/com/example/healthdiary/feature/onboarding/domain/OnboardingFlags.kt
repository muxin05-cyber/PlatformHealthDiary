package com.example.healthdiary.feature.onboarding.domain

import com.example.healthdiary.core.storage.OnboardingFlagStorage

/**
 * Отметки «онбординг пройден» — по одной **на аккаунт**.
 *
 * Флаг ставится и по кнопке «Продолжить» (единственный шаг «О себе»),
 * и по «Пропустить»: решение пациента не возвращаться к знакомству
 * одинаково в обоих случаях. Выход из аккаунта отметку не стирает
 * (`clearSession` её не трогает), поэтому при повторном входе онбординг
 * не показывается снова.
 *
 * **Кого онбординг не касается.** Пользователи, которые поставили
 * приложение до его появления, инструкцию не проходят: при первом
 * запуске новой версии их аккаунты отмечаются пройденными
 * ([seedExistingAccounts]). Экран показывается только тем, кто
 * появился на устройстве позже.
 */
class OnboardingFlags(
    private val storage: OnboardingFlagStorage
) {

    /** Прошёл ли онбординг этот аккаунт. */
    fun isCompleted(accountId: String): Boolean =
        storage.readFlag(completedKey(accountId))

    fun markCompleted(accountId: String) {
        storage.writeFlag(completedKey(accountId), true)
    }

    /**
     * Была ли уже выполнена разметка «старых» аккаунтов.
     *
     * Нужна вызывающему, чтобы не читать список аккаунтов из БД на
     * каждом запуске: после первой разметки читается только этот флаг.
     */
    val isSeeded: Boolean
        get() = storage.readFlag(SEEDED_KEY)

    /**
     * Отмечает пройденными аккаунты, которые существовали на
     * устройстве до появления онбординга.
     *
     * Выполняется один раз за жизнь установки: повторный вызов ничего
     * не меняет и возвращает `false`. Аккаунты, созданные после
     * разметки, остаются неотмеченными — им онбординг и положен.
     *
     * @return `true`, если разметка выполнена именно сейчас
     */
    fun seedExistingAccounts(accountIds: Collection<String>): Boolean {

        if (isSeeded) return false

        accountIds.forEach { accountId -> markCompleted(accountId) }

        storage.writeFlag(SEEDED_KEY, true)

        return true
    }

    companion object {

        /** Префикс ключа отметки: суффикс — identifier аккаунта. */
        const val COMPLETED_PREFIX = "onboarding_completed_"

        /**
         * Ключ «старые аккаунты уже размечены». Версия в имени — на
         * случай, если понадобится повторить разметку по другому
         * правилу, не сбивая уже поставленные отметки.
         */
        private const val SEEDED_KEY = "onboarding_existing_accounts_seeded_v1"

        fun completedKey(accountId: String): String =
            "$COMPLETED_PREFIX$accountId"
    }
}
