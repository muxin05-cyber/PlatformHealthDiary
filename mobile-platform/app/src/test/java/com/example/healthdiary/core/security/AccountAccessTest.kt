package com.example.healthdiary.core.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Правило «данные принадлежат открытому аккаунту».
 *
 * Закрепляет исправление доступа к чужому дневнику через прямой вызов
 * репозитория с чужим `accountId`.
 */
class AccountAccessTest {

    @Test
    fun `свой аккаунт разрешён`() {
        assertTrue(AccountAccess.isOwner("acct-1", "acct-1"))
    }

    @Test
    fun `чужой аккаунт запрещён`() {
        assertFalse(AccountAccess.isOwner("acct-2", "acct-1"))
    }

    @Test
    fun `без сессии данных нет`() {
        assertFalse(AccountAccess.isOwner("acct-1", null))
        assertFalse(AccountAccess.isOwner("acct-1", ""))
        assertFalse(AccountAccess.isOwner("acct-1", "  "))
    }

    @Test
    fun `пустой запрос запрещён`() {
        assertFalse(AccountAccess.isOwner(null, "acct-1"))
        assertFalse(AccountAccess.isOwner("", "acct-1"))
    }

    @Test
    fun `совпадение регистра имеет значение`() {
        // Идентификаторы — UUID в нижнем регистре; никакой нормализации,
        // иначе «похожий» аккаунт получил бы доступ.
        assertFalse(AccountAccess.isOwner("ACCT-1", "acct-1"))
    }
}
