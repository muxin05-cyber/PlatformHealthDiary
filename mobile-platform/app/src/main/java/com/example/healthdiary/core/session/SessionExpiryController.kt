package com.example.healthdiary.core.session

import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.data.sync.SessionExpiryGateway
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * «Сессия истекла»: состояние, общее для синхронизации и экранов.
 *
 * Флаг хранится в настройках, поэтому переживает перезапуск
 * приложения: пользователь, который не заметил проблему, увидит
 * баннер и после закрытия/открытия. Снимается при входе и выходе.
 *
 * Сессию никто не стирает молча: 401 только поднимает флаг.
 */
class SessionExpiryController(
    private val preferences: PreferencesStore
) : SessionExpiryGateway {

    private val _expired = MutableStateFlow(preferences.serverSessionExpired)

    override val expired: StateFlow<Boolean> = _expired.asStateFlow()

    override fun isExpired(): Boolean = _expired.value

    override fun markExpired() {
        if (_expired.value) return

        preferences.serverSessionExpired = true
        _expired.value = true
    }

    override fun clearExpired() {
        if (!_expired.value && !preferences.serverSessionExpired) return

        preferences.serverSessionExpired = false
        _expired.value = false
    }
}
