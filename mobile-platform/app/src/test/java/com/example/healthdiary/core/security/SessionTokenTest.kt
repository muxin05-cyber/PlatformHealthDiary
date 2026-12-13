package com.example.healthdiary.core.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Проверки маркера локальной сессии.
 *
 * Закрепляют исправление подмены сессии: до него достаточно было
 * скопировать шифротекст другого секрета из prefs в `session_token`
 * и подставить чужой `account_id` — приложение открывало чужой
 * дневник без пароля.
 */
class SessionTokenTest {

    private val accountA = UUID.randomUUID().toString()
    private val accountB = UUID.randomUUID().toString()

    @Test
    fun `выпущенный маркер принадлежит своему аккаунту`() {
        val token = SessionToken.issue(accountA)

        assertTrue(SessionToken.belongsTo(accountA, token))
    }

    @Test
    fun `маркер другого аккаунта не подходит`() {
        val token = SessionToken.issue(accountA)

        assertFalse(SessionToken.belongsTo(accountB, token))
    }

    @Test
    fun `перестановка идентификатора в маркере не проходит`() {
        /*
         * Переписать `account_id` в prefs можно, а вот перешифровать
         * маркер другим аккаунтом — нет: ключ Keystore не покидает
         * устройство. Именно поэтому привязка работает: скопированный
         * маркер остаётся помеченным своим аккаунтом.
         */
        val token = SessionToken.issue(accountB)

        assertFalse(SessionToken.belongsTo(accountA, token))
    }

    @Test
    fun `пустые значения не дают сессии`() {
        assertFalse(SessionToken.belongsTo(accountA, null))
        assertFalse(SessionToken.belongsTo(accountA, ""))
        assertFalse(SessionToken.belongsTo("", SessionToken.issue(accountA)))
    }

    @Test
    fun `скопированный произвольный секрет не притворяется маркером`() {
        /*
         * Именно так выглядел обход: в `session_token` подставляли
         * шифротекст `server_token` (или любую другую строку), лишь бы
         * она расшифровывалась. Такой токен — не UUID и не `v1:…`.
         */
        val copiedServerToken = "b7c9e2f4a1d84c3e9f0a5b6c7d8e9f00a1b2c3d4"

        assertFalse(SessionToken.belongsTo(accountA, copiedServerToken))
    }

    @Test
    fun `старое правило пропускало подмену а новое нет`() {
        /*
         * Прежняя проверка в SessionManager.restore(): «значение
         * расшифровалось и не пустое». Ей хватало любого скопированного
         * шифротекста — то есть чужой профиль открывался без пароля.
         */
        val copiedFromPrefs = "v1:чужой-аккаунт:${UUID.randomUUID()}"

        val legacyRuleAccepted = copiedFromPrefs.isNotEmpty()

        assertTrue(legacyRuleAccepted)                                     // было
        assertFalse(SessionToken.belongsTo(accountA, copiedFromPrefs))     // стало
    }

    @Test
    fun `маркер старого формата принимается`() {
        // До появления привязки в prefs лежал просто UUID: обновление
        // приложения не должно выбрасывать пользователя на вход.
        val legacy = UUID.randomUUID().toString()

        assertTrue(SessionToken.belongsTo(accountA, legacy))
    }

    @Test
    fun `повреждённый маркер не принимается`() {
        assertFalse(SessionToken.belongsTo(accountA, "v1:"))
        assertFalse(SessionToken.belongsTo(accountA, "v1:$accountA"))
        assertFalse(SessionToken.belongsTo(accountA, "v1:$accountA:не-uuid"))
        assertFalse(SessionToken.belongsTo(accountA, "v2:$accountA:${UUID.randomUUID()}"))
    }

    @Test
    fun `каждый вход получает новый маркер`() {
        val first = SessionToken.issue(accountA)
        val second = SessionToken.issue(accountA)

        assertTrue(SessionToken.belongsTo(accountA, first))
        assertTrue(SessionToken.belongsTo(accountA, second))
        assertNotEquals(first, second)
    }
}
