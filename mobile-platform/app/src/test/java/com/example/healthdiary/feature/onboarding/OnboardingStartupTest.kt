package com.example.healthdiary.feature.onboarding

import com.example.healthdiary.core.storage.OnboardingFlagStorage
import com.example.healthdiary.feature.onboarding.domain.OnboardingFlags
import com.example.healthdiary.feature.onboarding.domain.OnboardingProfileStore
import com.example.healthdiary.feature.onboarding.domain.OnboardingStart
import com.example.healthdiary.feature.onboarding.domain.OnboardingStartup
import com.example.healthdiary.feature.profile.domain.model.UserProfile
import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Показывать ли шаг «О себе» — без Android и без сети.
 *
 * Профиль и отметки подменены хранилищами в памяти, «сервер» —
 * функцией: она может заполнить профиль, упасть с ошибкой сети или
 * зависнуть. Проверяется главное обещание этой доработки: если данные
 * уже есть (в профиле с сервера), после переустановки приложения
 * пациента **не** просят вводить их заново, а без сети решение всё
 * равно принимается и вход не блокируется.
 */
class OnboardingStartupTest {

    private val accountId = "account-1"

    private val flagStorage = FakeFlagStorage()

    private val flags = OnboardingFlags(flagStorage)

    private val store = FakeProfileStore()

    private var restoreCalls = 0

    /**
     * Гейт с подставленным «сервером».
     *
     * @param restore что делает восстановление профиля (по умолчанию —
     *        ничего: профиль на устройстве остаётся как есть)
     */
    private fun startup(
        online: Boolean = true,
        timeoutMs: Long = 1_000L,
        restore: suspend (String) -> Unit = {}
    ): OnboardingStartup = OnboardingStartup(
        profiles = store,
        flags = flags,
        restoreProfile = { id ->
            restoreCalls++
            restore(id)
        },
        isOnline = { online },
        restoreTimeoutMs = timeoutMs
    )

    @Test
    fun `пустой профиль показывает онбординг`() = runBlocking {

        val result = startup().resolve(accountId)

        assertEquals(OnboardingStart.Required, result)
        assertFalse("новому пациенту знакомство ещё предстоит", flags.isCompleted(accountId))
        assertEquals("профиль с сервера пробовали подтянуть", 1, restoreCalls)
    }

    @Test
    fun `заполненный профиль с сервера пропускает онбординг`() = runBlocking {

        val result = startup(
            restore = { id ->
                store.profile = UserProfile(
                    firstName = "Анна",
                    secondName = "Петрова",
                    age = "34"
                )
            }
        ).resolve(accountId)

        assertEquals(OnboardingStart.Completed, result)
        assertTrue("отметка ставится задним числом", flags.isCompleted(accountId))
    }

    @Test
    fun `отметка на устройстве отменяет вопрос`() = runBlocking {

        flags.markCompleted(accountId)

        val result = startup().resolve(accountId)

        assertEquals(OnboardingStart.Completed, result)

        /* Пройденное знакомство не перечитывает ни профиль, ни сервер. */
        assertEquals(0, store.loadCount)
        assertEquals(0, restoreCalls)
    }

    @Test
    fun `после переустановки профиль заполнен и вопрос не повторяется`() = runBlocking {

        /*
         * Переустановка: prefs (и отметка) пропали, но профиль уже
         * подтянут с сервера — вход запустил восстановление, и данные
         * лежат в локальной базе под тем же аккаунтом.
         */
        store.profile = UserProfile(firstName = "Анна", secondName = "Петрова")

        val result = startup().resolve(accountId)

        assertEquals(
            "заполненный профиль и есть пройденное знакомство",
            OnboardingStart.Completed,
            result
        )
        assertTrue("флаг поставлен, чтобы не спрашивать снова", flags.isCompleted(accountId))
        assertEquals("повторный запрос к серверу не нужен", 0, restoreCalls)
    }

    @Test
    fun `профиль без фамилии — онбординг нужен`() = runBlocking {

        /* Старое знакомство сохраняло только имя: фамилию дозаполняем. */
        store.profile = UserProfile(firstName = "Анна", secondName = "")

        val result = startup().resolve(accountId)

        assertEquals(OnboardingStart.Required, result)
        assertFalse(flags.isCompleted(accountId))
    }

    @Test
    fun `ошибка сети не блокирует вход`() = runBlocking {

        val result = startup(
            restore = { throw IOException("нет связи") }
        ).resolve(accountId)

        /* Ошибка не пробрасывается: решение принимается по профилю. */
        assertEquals(OnboardingStart.Required, result)
        assertFalse(flags.isCompleted(accountId))
    }

    @Test
    fun `без сети профиль с сервера не запрашивается`() = runBlocking {

        val result = startup(online = false).resolve(accountId)

        assertEquals(OnboardingStart.Required, result)
        assertEquals("нет сети — нет и запроса", 0, restoreCalls)
    }

    @Test
    fun `ожидание профиля ограничено по времени`() = runBlocking {

        val startedAt = System.currentTimeMillis()

        val result = startup(
            timeoutMs = 50L,
            restore = { delay(10_000L) }
        ).resolve(accountId)

        val elapsed = System.currentTimeMillis() - startedAt

        assertEquals(
            "не дождались — показываем знакомство, а не висим",
            OnboardingStart.Required,
            result
        )
        assertTrue("ожидание ограничено таймаутом, а не ответом", elapsed < 2_000L)
    }

    @Test
    fun `ошибка чтения профиля не запирает экран`() = runBlocking {

        store.failOnLoad = true

        val result = startup().resolve(accountId)

        assertEquals(OnboardingStart.Required, result)
    }

    /** Профиль в памяти: помнит, сколько раз его читали. */
    private class FakeProfileStore(
        var profile: UserProfile = UserProfile(),
        var failOnLoad: Boolean = false
    ) : OnboardingProfileStore {

        var loadCount = 0
            private set

        override suspend fun load(accountId: String): UserProfile {
            loadCount++
            if (failOnLoad) error("профиль недоступен")
            return profile
        }

        override suspend fun save(accountId: String, profile: UserProfile) {
            this.profile = profile
        }
    }

    /** Отметки в памяти. */
    private class FakeFlagStorage : OnboardingFlagStorage {

        private val values = mutableMapOf<String, Boolean>()

        override fun readFlag(key: String): Boolean = values[key] ?: false

        override fun writeFlag(key: String, value: Boolean) {
            values[key] = value
        }
    }
}
