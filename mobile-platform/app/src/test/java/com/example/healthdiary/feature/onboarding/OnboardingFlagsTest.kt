package com.example.healthdiary.feature.onboarding

import com.example.healthdiary.core.storage.OnboardingFlagStorage
import com.example.healthdiary.feature.onboarding.domain.OnboardingFlags
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Отметка «онбординг пройден» — без Android.
 *
 * Хранилище подменено картой в памяти: «перезапуск приложения» — это
 * новый [OnboardingFlags] поверх той же карты. Проверяется главное
 * обещание: инструкция показывается один раз на аккаунт, отметка
 * переживает перезапуск, чужой аккаунт она не трогает, а
 * пользователи, пришедшие до обновления, отмечаются один раз и
 * навсегда.
 */
class OnboardingFlagsTest {

    private val storage = FakeFlagStorage()

    private fun flags() = OnboardingFlags(storage)

    @Test
    fun `новый аккаунт ещё не проходил онбординг`() {

        assertFalse(flags().isCompleted("account-1"))
    }

    @Test
    fun `отметка переживает перезапуск`() {

        flags().markCompleted("account-1")

        /* «Перезапуск»: новый объект поверх того же хранилища. */
        assertTrue(flags().isCompleted("account-1"))
    }

    @Test
    fun `отметка одного аккаунта не влияет на другой`() {

        flags().markCompleted("account-1")

        val afterRestart = flags()

        assertTrue(afterRestart.isCompleted("account-1"))
        assertFalse(afterRestart.isCompleted("account-2"))
    }

    @Test
    fun `старые аккаунты отмечаются один раз`() {

        val seeded = flags().seedExistingAccounts(
            listOf("account-1", "account-2")
        )

        assertTrue("разметка должна выполниться", seeded)

        val afterRestart = flags()

        assertTrue(afterRestart.isCompleted("account-1"))
        assertTrue(afterRestart.isCompleted("account-2"))
        assertTrue(afterRestart.isSeeded)
    }

    @Test
    fun `аккаунт, созданный после разметки, онбординг проходит`() {

        flags().seedExistingAccounts(listOf("account-1"))

        /* Новый пользователь появился позже — его в разметке не было. */
        assertFalse(flags().isCompleted("account-3"))
    }

    @Test
    fun `повторная разметка ничего не меняет`() {

        assertTrue(flags().seedExistingAccounts(listOf("account-1")))

        val second = flags().seedExistingAccounts(listOf("account-2"))

        assertFalse("разметка выполняется один раз", second)
        assertFalse(
            "новый аккаунт не должен отметиться вторым проходом",
            flags().isCompleted("account-2")
        )
    }

    @Test
    fun `пустой список старых аккаунтов тоже завершает разметку`() {

        assertTrue(flags().seedExistingAccounts(emptyList()))
        assertTrue(flags().isSeeded)
    }

    /** Хранилище в памяти: ключ → значение. */
    private class FakeFlagStorage : OnboardingFlagStorage {

        private val values = mutableMapOf<String, Boolean>()

        override fun readFlag(key: String): Boolean = values[key] ?: false

        override fun writeFlag(key: String, value: Boolean) {
            values[key] = value
        }
    }
}
