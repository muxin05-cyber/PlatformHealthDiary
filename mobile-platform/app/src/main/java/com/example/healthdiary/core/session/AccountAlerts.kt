package com.example.healthdiary.core.session

import com.example.healthdiary.core.storage.PreferencesStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Предупреждения об аккаунте, которые нельзя терять.
 *
 * Каждая запись — следствие того, что серверная операция не
 * подтверждена. Молча их не показывать нельзя: пользователь должен
 * знать, что пароль на сервере остался прежним или что данные там
 * ещё не удалены. Набор имён хранится в настройках и переживает
 * перезапуск; снимается либо действием пользователя, либо успешным
 * повтором операции.
 */
enum class AccountAlert {

    /** Пароль на сервере не изменён: сервер отверг текущий пароль. */
    SERVER_PASSWORD_NOT_CHANGED,

    /** Удаление аккаунта на сервере не подтверждено (токен истёк). */
    SERVER_DELETION_UNCONFIRMED,

    /**
     * Профиль менялся с другого устройства и серверная версия
     * оказалась новее: локальные правки заменены серверными.
     * Показывается на Главной; снимается следующим успешным
     * сохранением профиля на сервере или действием пользователя.
     */
    PROFILE_UPDATED_ELSEWHERE,

    /**
     * Запись очереди (смена пароля или удаление аккаунта) не расшифровалась:
     * отправить её уже нельзя, сервер о действии не узнал. Пользователь
     * видит плашку «Отложенное действие не применилось» и может повторить
     * действие; снимается кнопкой «Понятно».
     */
    PENDING_ACTION_NOT_COMPLETED
}

class AccountAlerts(
    private val preferences: PreferencesStore
) {

    private val _alerts = MutableStateFlow(readStored())

    val alerts: StateFlow<Set<AccountAlert>> = _alerts.asStateFlow()

    fun current(): Set<AccountAlert> = _alerts.value

    fun raise(alert: AccountAlert) {
        if (alert in _alerts.value) return
        persist(_alerts.value + alert)
    }

    fun dismiss(alert: AccountAlert) {
        if (alert !in _alerts.value) return

        /*
         * «Потерянную» операцию пользователь прочитал: снимаем и сам
         * признак потери в настройках, иначе он пережил бы закрытие
         * плашки и остался бы висеть в очереди «неизвестно чего».
         */
        if (alert == AccountAlert.PENDING_ACTION_NOT_COMPLETED) {
            preferences.pendingActionLost = null
        }

        persist(_alerts.value - alert)
    }

    /**
     * Сброс всех предупреждений — при удалении аккаунта или когда
     * очередь разобрана и подтверждена сервером.
     */
    fun clearAll() {
        if (_alerts.value.isEmpty() && preferences.pendingActionLost == null) return

        // Аккаунт удаляется: тип потерянной операции больше не актуален.
        preferences.pendingActionLost = null
        persist(emptySet())
    }

    private fun persist(value: Set<AccountAlert>) {
        preferences.alertKeys = value.map { it.name }.toSet()
        _alerts.value = value
    }

    private fun readStored(): Set<AccountAlert> =
        preferences.alertKeys.mapNotNull { stored ->
            AccountAlert.entries.firstOrNull { it.name == stored }
        }.toSet()
}
