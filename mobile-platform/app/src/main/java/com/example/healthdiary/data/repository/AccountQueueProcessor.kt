package com.example.healthdiary.data.repository

import android.util.Log
import com.example.healthdiary.core.security.CryptoManager
import com.example.healthdiary.core.session.AccountAlert
import com.example.healthdiary.core.session.AccountAlerts
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.data.remote.api.AuthApi
import com.example.healthdiary.data.remote.dto.ChangePasswordRequestDto
import com.example.healthdiary.data.remote.dto.ConfirmPasswordRequestDto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Очереди серверных операций, которые нельзя терять.
 *
 * Раньше и смена пароля, и удаление аккаунта отправлялись «в фоне»
 * тремя попытками с паузой 2 секунды. Если за это время сети не
 * появилось, сервер о них уже не узнавал никогда: пароль на сервере
 * оставался прежним, а аккаунт — неудалённым. Теперь каждая операция
 * сначала попадает в настройки (в зашифрованном виде) и снимается
 * оттуда только после ответа сервера:
 *
 *  • успех — запись удаляется (удаление: и 404, если аккаунта уже нет);
 *  • сеть или 5xx — запись остаётся, повтор при старте приложения,
 *    при появлении сети и в периодической синхронизации;
 *  • 401 (сервер отверг текущий пароль / токен) — для пароля запись
 *    удаляется и пользователь получает предупреждение; для удаления
 *    запись помечается «требует внимания» и повторно не отправляется,
 *    потому что с протухшим токеном каждый раз будет тот же 401.
 *    С v173 удаление подтверждается паролем аккаунта, поэтому
 *    окончательным отказом считаются и `401` «Неверный пароль», и
 *    `400` «Введите пароль»: очередь не зацикливается, пароль из
 *    записи стирается, поднимается плашка «удаление на сервере
 *    не подтверждено».
 *  • запись не расшифровалась (сменился ключ Keystore, повреждена) —
 *    отправить её нельзя, но и стирать молча нельзя: сервер о смене
 *    пароля или удалении не узнал. Запись очищается, ставится флаг
 *    [PreferencesStore.pendingActionLost] и поднимается плашка
 *    [AccountAlert.PENDING_ACTION_NOT_COMPLETED] с просьбой повторить
 *    действие.
 *
 * UI ничего из этого не ждёт: локальные изменения уже применены.
 */
class AccountQueueProcessor(
    private val preferences: PreferencesStore,
    private val crypto: CryptoManager,
    private val authApi: AuthApi,
    private val alerts: AccountAlerts,
    private val isOnline: () -> Boolean = { true }
) {

    private val mutex = Mutex()

    // ── Смена пароля ────────────────────────────────────────────────

    /** Кладёт запись в очередь (шифрует пароли перед записью в prefs). */
    fun enqueuePasswordChange(
        accountId: String,
        currentPassword: String,
        newPassword: String
    ) {
        val encoded = ServerJobCodec.encodePasswordChange(
            PendingPasswordChange(
                accountId = accountId,
                currentPassword = currentPassword,
                newPassword = newPassword
            )
        )

        preferences.pendingPasswordChange = crypto.encrypt(encoded)

        // Новая попытка заменяет потерянную запись: плашка о потере
        // больше не показывает старое состояние.
        preferences.pendingActionLost = null
        alerts.dismiss(AccountAlert.PENDING_ACTION_NOT_COMPLETED)
    }

    fun hasPendingPasswordChange(): Boolean =
        !preferences.pendingPasswordChange.isNullOrEmpty()

    suspend fun processPasswordChange(): Boolean = mutex.withLock {
        runPasswordChange()
    }

    private suspend fun runPasswordChange(): Boolean {

        val stored = preferences.pendingPasswordChange ?: return false

        val job = crypto.decrypt(stored)
            ?.let(ServerJobCodec::decodePasswordChange)

        if (job == null) {
            /*
             * Запись не расшифровывается (сменился ключ Keystore,
             * повреждённые данные). Держать её бессмысленно: отправить
             * всё равно нечего. Но и молча стирать нельзя: локальный
             * пароль уже новый, а серверный — прежний, и пользователь
             * об этом не узнает. Фиксируем потерю и просим повторить
             * смену пароля.
             */
            preferences.pendingPasswordChange = null
            preferences.pendingActionLost = PreferencesStore.LOST_PASSWORD_CHANGE
            alerts.raise(AccountAlert.PENDING_ACTION_NOT_COMPLETED)

            // В лог — только факт: пароли и содержимое записи не печатаем.
            Log.w(
                TAG,
                "Очередь смены пароля потеряна: запись не расшифровалась, " +
                        "пользователю показана плашка и предложено повторить смену"
            )
            return false
        }

        if (!isOnline()) return false

        val outcome = ServerJobOutcome.classify(
            runCatching {
                authApi.changePassword(
                    ChangePasswordRequestDto(
                        accountId = job.accountId,
                        currentPassword = job.currentPassword,
                        newPassword = job.newPassword
                    )
                )
            }.exceptionOrNull()
        )

        return when (outcome) {

            ServerJobOutcome.OK -> {
                preferences.pendingPasswordChange = null
                alerts.dismiss(AccountAlert.SERVER_PASSWORD_NOT_CHANGED)
                alerts.dismiss(AccountAlert.PENDING_ACTION_NOT_COMPLETED)
                true
            }

            /*
             * 401 — сервер не принял текущий пароль (его сменили на
             * другом устройстве). Повторять нечего: пароли разошлись.
             * Запись удаляем (иначе очередь была бы вечной) и честно
             * предупреждаем пользователя.
             */
            ServerJobOutcome.REJECTED,
            ServerJobOutcome.ALREADY_GONE -> {
                preferences.pendingPasswordChange = null
                alerts.raise(AccountAlert.SERVER_PASSWORD_NOT_CHANGED)
                true
            }

            ServerJobOutcome.RETRY -> false
        }
    }

    // ── Удаление аккаунта ───────────────────────────────────────────

    /**
     * Кладёт запрос на удаление в очередь. Токен и пароль берутся ДО
     * выхода из сессии: локальные данные стираются сразу, а серверный
     * запрос уходит позже, когда сессии в prefs уже нет.
     *
     * С v173 сервер требует подтверждения паролем (`{"password":"…"}`,
     * без него `400`), поэтому пароль входит в запись очереди. В
     * открытом виде он не хранится: вся запись шифруется AES-GCM
     * ключом Keystore, а после успеха (или окончательного отказа)
     * удаляется целиком — вместе с паролем и токеном.
     */
    fun enqueueAccountDeletion(accountId: String, token: String, password: String) {
        val encoded = ServerJobCodec.encodeAccountDeletion(
            PendingAccountDeletion(
                accountId = accountId,
                token = token,
                password = password
            )
        )

        /*
         * Новая запись создаётся «с чистого листа»: needsAttention по
         * умолчанию false (см. PendingAccountDeletion), поэтому повтор
         * удаления после потери ключа снова пытается достучаться до
         * сервера, а не наследует прежний отказ 401.
         */
        preferences.pendingAccountDeletion = crypto.encrypt(encoded)

        preferences.pendingActionLost = null
        alerts.dismiss(AccountAlert.PENDING_ACTION_NOT_COMPLETED)
    }

    fun hasPendingAccountDeletion(): Boolean =
        !preferences.pendingAccountDeletion.isNullOrEmpty()

    suspend fun processAccountDeletion(): Boolean = mutex.withLock {
        runAccountDeletion()
    }

    private suspend fun runAccountDeletion(): Boolean {

        val stored = preferences.pendingAccountDeletion ?: return false

        val job = crypto.decrypt(stored)
            ?.let(ServerJobCodec::decodeAccountDeletion)

        if (job == null) {
            /*
             * Запись не расшифровывается: токен и пароль потеряны вместе
             * с ней, отправить нечего. Молча стирать нельзя — аккаунт на
             * сервере остался, а пользователь думает, что удалил его.
             * Фиксируем потерю и просим повторить удаление.
             */
            preferences.pendingAccountDeletion = null
            preferences.pendingActionLost = PreferencesStore.LOST_ACCOUNT_DELETION
            alerts.raise(AccountAlert.PENDING_ACTION_NOT_COMPLETED)

            Log.w(
                TAG,
                "Очередь удаления аккаунта потеряна: запись не расшифровалась, " +
                        "пользователю показана плашка и предложено повторить удаление"
            )
            return false
        }

        /*
         * «Требует внимания»: токен или пароль уже были отвергнуты.
         * С ними каждый заход даст тот же 401/400, поэтому не долбим
         * сервер, но и запись не теряем — пользователю сказано
         * обратиться в поддержку.
         */
        if (job.needsAttention) return false

        /*
         * Запись без пароля — из версии до v173 (тогда сервер его не
         * требовал). Отправить её нельзя: нынешний сервер ответит 400,
         * и это навсегда. Поэтому сразу честно помечаем «требует
         * внимания», очищаем запись от токена и показываем плашку:
         * пользователь удалит аккаунт заново, уже с паролем.
         */
        if (job.password.isEmpty()) {
            preferences.pendingAccountDeletion = crypto.encrypt(
                ServerJobCodec.encodeAccountDeletion(
                    job.copy(token = "", needsAttention = true)
                )
            )
            alerts.raise(AccountAlert.SERVER_DELETION_UNCONFIRMED)

            Log.w(
                TAG,
                "Очередь удаления без пароля (запись старого формата): " +
                        "сервер такое удаление не подтвердит, нужен повтор из настроек"
            )
            return true
        }

        if (!isOnline()) return false

        val outcome = ServerJobOutcome.classify(
            runCatching {
                authApi.deleteAccount(
                    accountId = job.accountId,
                    authorization = "Bearer ${job.token}",
                    request = ConfirmPasswordRequestDto(password = job.password)
                )
            }.exceptionOrNull()
        )

        return when (outcome) {

            ServerJobOutcome.OK,
            ServerJobOutcome.ALREADY_GONE -> {
                // Аккаунта на сервере больше нет (или он уже был удалён):
                // токен и пароль жили только внутри записи и стираются
                // вместе с ней.
                preferences.pendingAccountDeletion = null
                alerts.dismiss(AccountAlert.SERVER_DELETION_UNCONFIRMED)
                alerts.dismiss(AccountAlert.PENDING_ACTION_NOT_COMPLETED)
                true
            }

            /*
             * 401/400 — сервер отверг запрос навсегда: истёк токен или
             * не подошёл пароль (его сменили на другом устройстве).
             * Запись остаётся ради напоминания, но пароль из неё
             * стирается — хранить отвергнутый секрет незачем, а повтор
             * с ним всё равно дал бы тот же отказ.
             */
            ServerJobOutcome.REJECTED -> {
                preferences.pendingAccountDeletion = crypto.encrypt(
                    ServerJobCodec.encodeAccountDeletion(
                        job.copy(token = "", password = "", needsAttention = true)
                    )
                )
                alerts.raise(AccountAlert.SERVER_DELETION_UNCONFIRMED)
                true
            }

            ServerJobOutcome.RETRY -> false
        }
    }

    // ── Общее ───────────────────────────────────────────────────────

    /**
     * Одна попытка разобрать обе очереди: при старте приложения,
     * при появлении сети и в периодической синхронизации.
     *
     * @return true, если состояние очередей изменилось.
     */
    suspend fun processAll(): Boolean = mutex.withLock {

        if (!isOnline()) return@withLock false

        var changed = false

        if (hasPendingPasswordChange()) {
            changed = runPasswordChange() || changed
        }

        if (hasPendingAccountDeletion()) {
            changed = runAccountDeletion() || changed
        }

        changed
    }

    private companion object {
        /** Тег логов очереди: содержимое записей (пароли, токены) не печатаем. */
        const val TAG = "AccountQueue"
    }
}
