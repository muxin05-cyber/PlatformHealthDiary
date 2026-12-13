package com.example.healthdiary.feature.onboarding

import com.example.healthdiary.core.storage.OnboardingFlagStorage
import com.example.healthdiary.feature.onboarding.domain.OnboardingDraft
import com.example.healthdiary.feature.onboarding.domain.OnboardingFlags
import com.example.healthdiary.feature.onboarding.domain.OnboardingProfileStore
import com.example.healthdiary.feature.onboarding.domain.OnboardingSaver
import com.example.healthdiary.feature.profile.domain.model.ProfileMedication
import com.example.healthdiary.feature.profile.domain.model.UserProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Что онбординг делает с профилем — без Android и без SQLite.
 *
 * Профиль подменён хранилищем в памяти, отметки — картой. Проверяется
 * обещанное поведение: «Далее» сохраняет «О себе» поверх профиля и не
 * теряет остальные поля, «Пропустить» не пишет **ничего**, повторное
 * сохранение того же не поднимает лишнюю запись, а «Начать» и
 * «Пропустить» одинаково закрывают онбординг.
 */
class OnboardingSaverTest {

    private val accountId = "account-1"

    private val flagStorage = FakeFlagStorage()

    private val flags = OnboardingFlags(flagStorage)

    @Test
    fun `пропустить не пишет профиль`() {

        val store = FakeProfileStore(
            profile = UserProfile(firstName = "Анна", age = "34")
        )

        val saver = OnboardingSaver(store, flags)

        saver.skip(accountId)

        assertEquals("профиль не должен читаться", 0, store.loadCount)
        assertEquals("профиль не должен писаться", 0, store.saveCount)
        assertNull(store.saved)
        assertTrue("онбординг считается пройденным", flags.isCompleted(accountId))
        assertEquals("Анна", store.profile.firstName)
    }

    @Test
    fun `начать отмечает онбординг пройденным и не пишет профиль`() {

        val store = FakeProfileStore()

        OnboardingSaver(store, flags).markFinished(accountId)

        assertTrue(flags.isCompleted(accountId))
        assertEquals(0, store.saveCount)
    }

    @Test
    fun `сохранение кладёт значения в свои поля`() = runBlocking {

        val store = FakeProfileStore()

        val saved = OnboardingSaver(store, flags).saveAboutMe(
            accountId = accountId,
            draft = OnboardingDraft(
                firstName = "Анна",
                secondName = "Петрова",
                age = "34",
                city = "Казань",
                diseases = listOf("Мигрень")
            )
        )

        assertTrue(saved)
        assertEquals(1, store.saveCount)

        val profile = store.saved!!

        assertEquals("Анна", profile.firstName)
        assertEquals("Петрова", profile.secondName)
        assertEquals("34", profile.age)
        assertEquals("Казань", profile.placeOfInhabit)
        assertEquals(listOf("Мигрень"), profile.chronicDiseases)
    }

    @Test
    fun `сохранение не теряет остальные поля профиля`() = runBlocking {

        val existing = UserProfile(
            secondName = "Старая фамилия",
            allergies = "Пенициллин",
            medications = listOf(
                ProfileMedication(
                    name = "Магне B6",
                    dosage = "1 таблетка",
                    frequency = "вечером"
                )
            ),
            healthNotes = "Сплю плохо в жару",
            photoPath = "/files/media/avatars/account-1.jpg"
        )

        val store = FakeProfileStore(profile = existing)

        OnboardingSaver(store, flags).saveAboutMe(
            accountId = accountId,
            draft = OnboardingDraft(
                firstName = "Анна",
                secondName = "Петрова",
                age = "34"
            )
        )

        val profile = store.saved!!

        assertEquals("Анна", profile.firstName)
        assertEquals("Петрова", profile.secondName)
        assertEquals("Пенициллин", profile.allergies)
        assertEquals(existing.medications, profile.medications)
        assertEquals("Сплю плохо в жару", profile.healthNotes)
        assertEquals(existing.photoPath, profile.photoPath)
    }

    @Test
    fun `пустое имя не сохраняется`() = runBlocking {

        val store = FakeProfileStore()

        val saved = OnboardingSaver(store, flags).saveAboutMe(
            accountId = accountId,
            draft = OnboardingDraft(
                firstName = "   ",
                secondName = "Петрова",
                age = "34"
            )
        )

        assertFalse(saved)
        assertEquals("невалидную форму не пишем", 0, store.saveCount)
        assertNull(store.saved)
    }

    @Test
    fun `пустая фамилия не сохраняется`() = runBlocking {

        val store = FakeProfileStore()

        val saved = OnboardingSaver(store, flags).saveAboutMe(
            accountId = accountId,
            draft = OnboardingDraft(
                firstName = "Анна",
                secondName = "   ",
                age = "34"
            )
        )

        assertFalse(saved)
        assertEquals("невалидную форму не пишем", 0, store.saveCount)
        assertNull(store.saved)
    }

    @Test
    fun `возраст вне диапазона не сохраняется`() = runBlocking {

        val store = FakeProfileStore()

        val saved = OnboardingSaver(store, flags).saveAboutMe(
            accountId = accountId,
            draft = OnboardingDraft(
                firstName = "Анна",
                secondName = "Петрова",
                age = "200"
            )
        )

        assertFalse(saved)
        assertEquals(0, store.saveCount)
    }

    @Test
    fun `без изменений профиль не переписывается`() = runBlocking {

        val store = FakeProfileStore(
            profile = UserProfile(
                firstName = "Анна",
                secondName = "Петрова",
                age = "34",
                placeOfInhabit = "Казань",
                chronicDiseases = listOf("Мигрень")
            )
        )

        val saved = OnboardingSaver(store, flags).saveAboutMe(
            accountId = accountId,
            draft = OnboardingDraft(
                firstName = "Анна",
                secondName = "Петрова",
                age = "34",
                city = "Казань",
                diseases = listOf("Мигрень")
            )
        )

        assertFalse("писать нечего — не поднимаем синхронизацию", saved)
        assertEquals(0, store.saveCount)
    }

    @Test
    fun `предзаполнение берёт данные профиля`() = runBlocking {

        val store = FakeProfileStore(
            profile = UserProfile(
                firstName = "Анна",
                secondName = "Петрова",
                age = "34",
                placeOfInhabit = "Казань",
                chronicDiseases = listOf("Мигрень")
            )
        )

        val draft = OnboardingSaver(store, flags).aboutMeDraft(accountId)

        assertEquals("Анна", draft.firstName)
        assertEquals("Петрова", draft.secondName)
        assertEquals("34", draft.age)
        assertEquals("Казань", draft.city)
        assertEquals(listOf("Мигрень"), draft.diseases)
    }

    @Test
    fun `пропуск одного аккаунта не закрывает онбординг другому`() {

        OnboardingSaver(FakeProfileStore(), flags).skip("account-1")

        assertTrue(flags.isCompleted("account-1"))
        assertFalse(flags.isCompleted("account-2"))
    }

    /** Профиль в памяти: помнит, сколько раз его читали и писали. */
    private class FakeProfileStore(
        var profile: UserProfile = UserProfile()
    ) : OnboardingProfileStore {

        var loadCount = 0
            private set

        var saveCount = 0
            private set

        var saved: UserProfile? = null
            private set

        override suspend fun load(accountId: String): UserProfile {
            loadCount++
            return profile
        }

        override suspend fun save(accountId: String, profile: UserProfile) {
            saveCount++
            saved = profile
            this.profile = profile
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
