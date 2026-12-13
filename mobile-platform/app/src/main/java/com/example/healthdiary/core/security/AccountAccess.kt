package com.example.healthdiary.core.security

/**
 * Правило «чей это аккаунт» для данных, которые репозитории отдают
 * наружу.
 *
 * Раньше единственной защитой был `WHERE account_id = ?` в SQL: любой
 * вызов репозитория с чужим идентификатором возвращал чужие строки.
 * На экранах идентификатор всегда берётся из сессии, поэтому дыра была
 * не видна, но проверять владельца должно само хранилище: одно забытое
 * место в UI не должно открывать дневник другого профиля на этом же
 * устройстве.
 *
 * Правило намеренно строгое: доступ есть только при точном совпадении
 * непустого идентификатора с текущим. `null` (никто не вошёл) — отказ,
 * а не «разрешить всё»: после выхода из профиля данные не читаются.
 *
 * Модуль не использует android.* и покрыт JVM-тестами.
 */
object AccountAccess {

    /**
     * @param requestedAccountId аккаунт, данные которого просят
     * @param currentAccountId аккаунт, открытый на устройстве сейчас
     *        (для сессии — `PreferencesStore.accountId`)
     */
    fun isOwner(requestedAccountId: String?, currentAccountId: String?): Boolean {

        if (requestedAccountId.isNullOrBlank()) return false
        if (currentAccountId.isNullOrBlank()) return false

        return requestedAccountId == currentAccountId
    }
}
