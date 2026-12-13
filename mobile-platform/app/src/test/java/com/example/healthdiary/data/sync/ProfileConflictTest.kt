package com.example.healthdiary.data.sync

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Правило разрешения конфликта профиля между устройством и сервером.
 *
 * Чистая функция без Android и SQLite: именно здесь решается,
 * затрёт ли синхронизация правки, сделанные на другом телефоне.
 */
class ProfileConflictTest {

    private fun resolve(
        localUpdatedAt: Long,
        serverUpdatedAt: Long,
        lastKnownServerUpdatedAt: Long
    ) = ProfileConflict.resolve(
        localUpdatedAt = localUpdatedAt,
        serverUpdatedAt = serverUpdatedAt,
        lastKnownServerUpdatedAt = lastKnownServerUpdatedAt
    )

    @Test
    fun `профиля на сервере ещё нет — отправляем локальный`() {
        // Первый вход или только что зарегистрированный аккаунт:
        // сервер вернул 404/нулевое время, конфликта нет.
        assertEquals(
            ProfileConflictDecision.PUSH_LOCAL,
            resolve(
                localUpdatedAt = 1_000L,
                serverUpdatedAt = 0L,
                lastKnownServerUpdatedAt = 0L
            )
        )
    }

    @Test
    fun `сервер не менялся с прошлой синхронизации — отправляем локальный`() {
        assertEquals(
            ProfileConflictDecision.PUSH_LOCAL,
            resolve(
                localUpdatedAt = 5_000L,
                serverUpdatedAt = 7_000L,
                lastKnownServerUpdatedAt = 7_000L
            )
        )
    }

    @Test
    fun `сервер новее — применяем серверную версию`() {
        // Профиль правили на другом устройстве, локальная правка
        // старее: серверная версия побеждает.
        assertEquals(
            ProfileConflictDecision.PULL_SERVER,
            resolve(
                localUpdatedAt = 6_000L,
                serverUpdatedAt = 7_000L,
                lastKnownServerUpdatedAt = 5_000L
            )
        )
    }

    @Test
    fun `локальная правка новее серверной — отправляем локальный`() {
        assertEquals(
            ProfileConflictDecision.PUSH_LOCAL,
            resolve(
                localUpdatedAt = 9_000L,
                serverUpdatedAt = 7_000L,
                lastKnownServerUpdatedAt = 5_000L
            )
        )
    }

    @Test
    fun `равные времена — побеждает сервер`() {
        // При равенстве сервер выигрывает, чтобы два устройства
        // с одинаковыми часами не перезаписывали друг друга вечно.
        assertEquals(
            ProfileConflictDecision.PULL_SERVER,
            resolve(
                localUpdatedAt = 7_000L,
                serverUpdatedAt = 7_000L,
                lastKnownServerUpdatedAt = 5_000L
            )
        )
    }

    @Test
    fun `нулевое известное серверное время не скрывает серверную правку`() {
        // lastKnown = 0 (ещё не синхронизировались), сервер новее нуля:
        // это не «сервер не менялся», а полноценный конфликт.
        assertEquals(
            ProfileConflictDecision.PULL_SERVER,
            resolve(
                localUpdatedAt = 6_000L,
                serverUpdatedAt = 7_000L,
                lastKnownServerUpdatedAt = 0L
            )
        )

        // Но если локальная правка сделана позже серверной — уходит она.
        assertEquals(
            ProfileConflictDecision.PUSH_LOCAL,
            resolve(
                localUpdatedAt = 8_000L,
                serverUpdatedAt = 7_000L,
                lastKnownServerUpdatedAt = 0L
            )
        )
    }
}
