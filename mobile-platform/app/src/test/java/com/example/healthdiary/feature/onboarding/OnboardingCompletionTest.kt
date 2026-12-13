package com.example.healthdiary.feature.onboarding

import com.example.healthdiary.core.storage.OnboardingFlagStorage
import com.example.healthdiary.feature.onboarding.domain.OnboardingCompletion
import com.example.healthdiary.feature.onboarding.domain.OnboardingDraft
import com.example.healthdiary.feature.onboarding.domain.OnboardingFlags
import com.example.healthdiary.feature.onboarding.domain.OnboardingProfileStore
import com.example.healthdiary.feature.onboarding.domain.OnboardingSaver
import com.example.healthdiary.feature.onboarding.domain.OnboardingSubmitResult
import com.example.healthdiary.feature.profile.domain.model.UserProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Завершение онбординга одним действием.
 *
 * «Продолжить» на единственном шаге делает сразу две вещи: сохраняет
 * «О себе» и ставит отметку «онбординг пройден». Ошибка хранилища
 * профиля не запирает экран — отметка всё равно ставится (выход через
 * «Пропустить» доступен всегда), а ошибка видна в журнале действий.
 */
class OnboardingCompletionTest {

    private val accountId = "account-1"

    private val flags = OnboardingFlags(FakeFlagStorage())

    @Test
    fun `продолжить сохраняет профиль и ставит флаг сразу`() = runBlocking {

        val store = FakeProfileStore()

        val result = OnboardingCompletion(OnboardingSaver(store, flags))
            .submitAboutMe(
                accountId = accountId,
                draft = OnboardingDraft(
                    firstName = "Анна",
                    secondName = "Петрова",
                    age = "34",
                    city = "Казань",
                    diseases = listOf("Мигрень")
                )
            )

        assertTrue(result is OnboardingSubmitResult.Completed)
        assertTrue((result as OnboardingSubmitResult.Completed).profileSaved)
        assertTrue("флаг ставится после шага «О себе»", flags.isCompleted(accountId))

        val saved = store.saved!!

        assertEquals("Анна", saved.firstName)
        assertEquals("Петрова", saved.secondName)
        assertEquals("34", saved.age)
        assertEquals("Казань", saved.placeOfInhabit)
    }

    @Test
    fun `невалидная форма не закрывает онбординг`() = runBlocking {

        val store = FakeProfileStore()

        val result = OnboardingCompletion(OnboardingSaver(store, flags))
            .submitAboutMe(
                accountId = accountId,
                draft = OnboardingDraft(
                    firstName = "   ",
                    secondName = "   "
                )
            )

        assertTrue(result is OnboardingSubmitResult.Invalid)

        val errors = (result as OnboardingSubmitResult.Invalid).errors

        assertNotNull("пустое имя — ошибка", errors.firstName)
        assertNotNull("пустая фамилия — ошибка", errors.secondName)
        assertFalse("онбординг не должен считаться пройденным", flags.isCompleted(accountId))
        assertEquals("профиль не пишется", 0, store.saveCount)
        assertNull(store.saved)
    }

    @Test
    fun `сбой записи профиля не запирает онбординг`() = runBlocking {

        val store = FakeProfileStore(failOnSave = true)

        val result = OnboardingCompletion(OnboardingSaver(store, flags))
            .submitAboutMe(
                accountId = accountId,
                draft = OnboardingDraft(
                    firstName = "Анна",
                    secondName = "Петрова"
                )
            )

        assertTrue(result is OnboardingSubmitResult.Completed)
        assertFalse((result as OnboardingSubmitResult.Completed).profileSaved)
        assertTrue("экран должен закрыться даже при ошибке записи", flags.isCompleted(accountId))
    }

    /** Профиль в памяти. */
    private class FakeProfileStore(
        private val failOnSave: Boolean = false
    ) : OnboardingProfileStore {

        var saveCount = 0
            private set

        var saved: UserProfile? = null
            private set

        override suspend fun load(accountId: String): UserProfile = UserProfile()

        override suspend fun save(accountId: String, profile: UserProfile) {
            saveCount++
            if (failOnSave) throw IllegalStateException("нет места")
            saved = profile
        }
    }

    /** Флаги в памяти. */
    private class FakeFlagStorage : OnboardingFlagStorage {

        private val values = mutableMapOf<String, Boolean>()

        override fun readFlag(key: String): Boolean = values[key] ?: false

        override fun writeFlag(key: String, value: Boolean) {
            values[key] = value
        }
    }
}
