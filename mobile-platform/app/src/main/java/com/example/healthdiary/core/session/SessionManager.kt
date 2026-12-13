package com.example.healthdiary.core.session

import com.example.healthdiary.core.security.SessionToken
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.data.remote.api.AuthApi
import com.example.healthdiary.data.repository.Account
import com.example.healthdiary.data.repository.AuthRepository
import com.example.healthdiary.data.sync.AccountSessionProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class Session(
    val accountId: String,
    val email: String,
    val displayName: String
)

/**
 * Текущая сессия приложения.
 *
 * Источник правды для навигации: нет сессии — показываем
 * экран входа, есть сессия — основное приложение.
 *
 * Локальный токен (UUID, привязанный к аккаунту — см. [SessionToken])
 * живёт в зашифрованных prefs: он означает
 * «пользователь вошёл на этом устройстве». Серверная сессия — opaque
 * Bearer-токен из `users.sessions`: она отзывается на сервере при
 * выходе (POST api/auth/logout).
 *
 * Истёкшая серверная сессия (401) НЕ стирает локальную сессию молча:
 * поднимается флаг [SessionExpiryController], Главная показывает
 * баннер и предлагает войти заново.
 */
class SessionManager(
    private val preferences: PreferencesStore,
    private val authRepository: AuthRepository,
    private val scope: CoroutineScope,
    private val authApi: AuthApi,
    private val sessionExpiry: SessionExpiryController,
    private val isOnline: () -> Boolean = { true }
) : AccountSessionProvider {

    private val _session = MutableStateFlow<Session?>(null)

    val session: StateFlow<Session?> = _session.asStateFlow()

    override fun currentAccountId(): String? = _session.value?.accountId

    /**
     * Восстановление сессии на старте приложения.
     * Читает БД в фоне, чтобы не блокировать первый кадр.
     */
    fun restore() {
        scope.launch {
            val accountId = preferences.accountId
            val token = preferences.sessionToken

            if (accountId == null || token == null) {
                _session.value = null
                return@launch
            }

            /*
             * Маркер сессии обязан принадлежать этому аккаунту.
             *
             * Раньше проверялось только «значение расшифровалось»: тот,
             * кто может переписать prefs (рутованное устройство,
             * восстановление чужого бэкапа, отладочная сборка), копировал
             * шифротекст `server_token` в `session_token`, подставлял
             * `account_id` другого локального профиля — и приложение
             * открывало чужой дневник без пароля. Теперь маркер содержит
             * идентификатор аккаунта и выпускается только для него
             * (см. [SessionToken]).
             */
            if (!SessionToken.belongsTo(accountId, token)) {
                preferences.clearSession()
                _session.value = null
                return@launch
            }

            val account = withContext(Dispatchers.IO) {
                authRepository.readAccount(accountId)
            }

            if (account == null) {
                // Данные аккаунта пропали (например, очистили БД) —
                // подчищаем prefs, чтобы не залипнуть на битом состоянии.
                preferences.clearSession()
                _session.value = null
                return@launch
            }

            _session.value = account.toSession()
        }
    }

    fun start(account: Account) {
        preferences.accountId = account.id
        /*
         * Маркер сессии привязан к аккаунту (v252): при восстановлении
         * проверяется, что он выпущен именно для него. Скопированный
         * из prefs чужой шифротекст сессию больше не открывает.
         */
        preferences.sessionToken = SessionToken.issue(account.id)
        // Только что вошли — считаем приложение «на переднем плане»,
        // поэтому код приложения сразу не спрашиваем.
        preferences.backgroundedAt = System.currentTimeMillis()

        // Новый вход — сессия снова действует: баннер «истекла» снимаем.
        sessionExpiry.clearExpired()

        _session.value = account.toSession()
    }

    /**
     * Выход из профиля. Локальные данные (ответы в очереди,
     * профиль) остаются привязанными к accountId и доступны
     * после повторного входа.
     *
     * Серверная сессия отзывается best-effort: короткий таймаут,
     * ошибки игнорируются. Токен берём заранее — иначе после
     * `clearSession()` отзывать было бы нечего, — а сам запрос уходит
     * в фон, чтобы кнопка «Выйти» не ждала сеть. Если сети нет,
     * серверная сессия доживёт до истечения TTL: это осознанный
     * компромисс (см. README, «Надёжность»).
     *
     * @param revokeServerSession false — не отзывать серверную сессию.
     *        Так делает удаление аккаунта: оно само удаляет сессию
     *        вместе с аккаунтом, и отзыв токена «наперегонки» сделал бы
     *        запрос на удаление неавторизованным (401).
     */
    fun signOut(revokeServerSession: Boolean = true) {

        val serverToken = preferences.serverToken?.takeIf { it.isNotBlank() }

        preferences.clearSession()
        _session.value = null
        sessionExpiry.clearExpired()

        if (!revokeServerSession || serverToken == null || !isOnline()) return

        scope.launch {
            withTimeoutOrNull(LOGOUT_TIMEOUT_MS) {
                runCatching {
                    authApi.logout(authorization = "Bearer $serverToken")
                }
            }
            Unit
        }
    }

    private fun Account.toSession() = Session(
        accountId = id,
        email = email,
        displayName = displayName
    )

    private companion object {
        /**
         * Таймаут отзыва сессии: выход не должен подвисать на плохой
         * связи. Не успели — локально всё равно вышли.
         */
        const val LOGOUT_TIMEOUT_MS = 3_000L
    }
}
