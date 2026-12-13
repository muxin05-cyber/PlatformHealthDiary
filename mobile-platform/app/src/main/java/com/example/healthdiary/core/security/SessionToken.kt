package com.example.healthdiary.core.security

import java.util.UUID

/**
 * Локальный маркер сессии: «этот аккаунт открыт на этом устройстве».
 *
 * Проблема, которую решает модуль. Раньше в prefs лежал просто
 * `UUID.randomUUID()` и [com.example.healthdiary.core.session.SessionManager]
 * при восстановлении проверял только то, что значение **расшифровалось**
 * и не пустое. Токен сессии и токен сервера шифруются одним ключом
 * Keystore, поэтому тот, кто может переписать файл prefs (рутованное
 * устройство, репозиторий с отладкой, восстановление из чужого бэкапа),
 * мог скопировать шифротекст `server_token` в `session_token`, подставить
 * в `account_id` чужой локальный идентификатор — и приложение открывало
 * чужой дневник без пароля.
 *
 * Теперь маркер выпускается с привязкой к аккаунту
 * (`v1:<accountId>:<uuid>`) и проверяется на восстановлении:
 *  • аккаунт в маркере обязан совпадать с аккаунтом из prefs;
 *  • хвост обязан быть UUID (именно UUID выпускалось всегда);
 *  • старый формат (просто UUID) принимается — иначе обновление
 *    приложения выбрасывало бы всех на экран входа, — но скопированный
 *    произвольный шифротекст UUID-ом не притворится.
 *
 * Модуль не использует android.* и покрыт JVM-тестами.
 */
object SessionToken {

    /** Префикс текущего формата. */
    private const val VERSION = "v1"

    /** Разделитель полей. Account id — UUID, поэтому двоеточия в нём нет. */
    private const val SEPARATOR = ":"

    /**
     * Выпускает маркер для аккаунта.
     *
     * @param accountId локальный идентификатор аккаунта (UUID)
     */
    fun issue(accountId: String): String {
        require(accountId.isNotBlank()) { "Пустой accountId" }

        return listOf(VERSION, accountId, UUID.randomUUID().toString())
            .joinToString(SEPARATOR)
    }

    /**
     * Принадлежит ли сохранённый маркер этому аккаунту.
     *
     * `false` — любое несоответствие: пусто, чужой аккаунт, повреждённый
     * или переставленный маркер. Восстановление сессии в этом случае
     * не выполняется.
     */
    fun belongsTo(accountId: String, stored: String?): Boolean {

        if (accountId.isBlank() || stored.isNullOrBlank()) return false

        val parts = stored.split(SEPARATOR)

        return when {
            parts.size == 3 && parts[0] == VERSION ->
                parts[1] == accountId && isUuid(parts[2])

            // Старый формат: маркер был просто UUID без привязки.
            parts.size == 1 -> isUuid(parts[0])

            else -> false
        }
    }

    /** UUID — единственное, что приложение выпускало в этом поле. */
    private fun isUuid(value: String): Boolean =
        runCatching { UUID.fromString(value) }.isSuccess
}
