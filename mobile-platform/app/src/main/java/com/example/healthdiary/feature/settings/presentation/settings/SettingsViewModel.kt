package com.example.healthdiary.feature.settings.presentation.settings

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.BuildConfig
import com.example.healthdiary.core.diagnostics.ManualCheckResult
import com.example.healthdiary.core.diagnostics.NotificationDiagnostics
import com.example.healthdiary.core.notifications.NotificationCategory
import com.example.healthdiary.core.notifications.ReminderSchedulerRefresher
import com.example.healthdiary.core.notifications.SurveyReminderScheduler
import com.example.healthdiary.core.security.AppLockPinManager
import com.example.healthdiary.core.settings.ReminderMode
import com.example.healthdiary.core.session.SessionManager
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.data.repository.AccountDeletionOutcome
import com.example.healthdiary.data.repository.AccountDeletionService
import com.example.healthdiary.data.repository.AuthRepository
import com.example.healthdiary.data.repository.ChatRepository
import com.example.healthdiary.data.repository.HelperHistoryRepository
import com.example.healthdiary.data.repository.LogoutAllResult
import com.example.healthdiary.data.repository.PasswordChangeResult
import com.example.healthdiary.data.repository.SettingsRepository
import com.example.healthdiary.data.repository.SurveyReminderRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Итог «Выйти на всех устройствах» для диалога настроек.
 *
 * [Done] — серверная часть завершена (сессии отозваны или отзывать
 * было нечего), локальный выход выполняет экран после подтверждения.
 * [Error] — пользователь остаётся в аккаунте, текст показывается
 * в диалоге: молча выходить, когда другие устройства могли остаться
 * в аккаунте, нельзя.
 */
sealed interface SignOutAllOutcome {

    data class Done(val message: String) : SignOutAllOutcome

    data class Error(val message: String) : SignOutAllOutcome
}

/**
 * Итог удаления аккаунта для диалога настроек.
 *
 * [NoServerSession] — серверного токена нет (сессия истекла или
 * потеряна), поэтому локальные данные не стираются: иначе аккаунт
 * остался бы на сервере навсегда. Пользователь видит текст
 * [NO_SERVER_SESSION_MESSAGE] и может войти заново.
 */
sealed interface DeleteAccountOutcome {

    data object Deleted : DeleteAccountOutcome

    data object WrongPassword : DeleteAccountOutcome

    data object NoServerSession : DeleteAccountOutcome

    companion object {
        const val NO_SERVER_SESSION_MESSAGE =
            "Удаление аккаунта доступно только при активной серверной " +
                    "сессии. Войдите заново."
    }
}

/**
 * Настройки приложения.
 *
 * Оформление и напоминания живут в репозитории (SharedPreferences),
 * поэтому тема и расписание не сбрасываются при перезапуске.
 * Расписание напоминаний — набор времён и набор дней недели.
 *
 * Здесь же учитываются решения пациента по отдельным опросам (v251):
 * без них пересборка расписания снимала бы напоминания, которые
 * пациент включил сам, согласившись на рекомендованное время.
 */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val sessionManager: SessionManager,
    private val authRepository: AuthRepository,
    private val chatRepository: ChatRepository,
    private val helperHistoryRepository: HelperHistoryRepository,
    private val reminderScheduler: SurveyReminderScheduler,
    private val accountDeletionService: AccountDeletionService,
    private val appLockPin: AppLockPinManager,
    private val surveyReminderRepository: SurveyReminderRepository,
    /**
     * Показания «Уведомления и фон» (v260): разрешения, канал, оптимизация
     * батареи, журнал проверок и состояние расписания.
     *
     * Необязательна: так экран остаётся собираемым без контейнера
     * (превью, тесты), а при отсутствии блок диагностики просто не
     * показывается.
     */
    private val notificationDiagnostics: NotificationDiagnostics? = null,
    /**
     * Кнопка «Проверить сейчас»: немедленная проверка
     * `GET api/surveys/mine` с показом уведомления, если нашлось новое
     * назначение. Приходит из контейнера готовым вызовом — ViewModel не
     * знает ни про сеть, ни про уведомления.
     */
    private val manualAssignmentCheck: (suspend () -> ManualCheckResult)? = null
) : ViewModel() {

    /**
     * Единственный источник состояния — репозиторий настроек.
     */
    val uiState: StateFlow<SettingsUiState> = settingsRepository.settings
        .map { it.toUiState() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = settingsRepository.settings.value.toUiState()
        )

    // ─────────────────────────────────────────────
    // ОФОРМЛЕНИЕ
    // ─────────────────────────────────────────────

    fun onFontSizeChanged(scale: Float) {
        settingsRepository.setFontScale(scale)
    }

    fun onThemeToggled(isDark: Boolean) {
        settingsRepository.setDarkTheme(isDark)
    }

    // ─────────────────────────────────────────────
    // НАПОМИНАНИЯ
    // ─────────────────────────────────────────────

    fun onSurveyRemindersToggled(enabled: Boolean) {
        settingsRepository.setRemindersEnabled(enabled)
        rescheduleReminders()
    }

    /**
     * @return false, если время уже есть или достигнут лимит
     *         (диалог покажет сообщение).
     */
    fun onReminderTimeAdded(time: String): Boolean {

        val added = settingsRepository.addReminderTime(time)

        if (added) {
            settingsRepository.setRemindersEnabled(true)
            rescheduleReminders()
        }

        return added
    }

    fun onReminderTimeRemoved(time: String) {
        settingsRepository.removeReminderTime(time)
        rescheduleReminders()
    }

    fun onReminderDayToggled(day: Int) {
        settingsRepository.toggleReminderDay(day)
        rescheduleReminders()
    }

    fun onReminderDaysPreset(days: Set<Int>) {
        settingsRepository.setReminderDays(days)
        rescheduleReminders()
    }

    /**
     * Режим уведомлений меняется на лету: канал выбирается при
     * показе напоминания, пересчитывать время не нужно.
     */
    fun onReminderModeChanged(mode: ReminderMode) {
        settingsRepository.setReminderMode(mode)
    }

    /**
     * Разрешены ли точные будильники (Android 12+).
     *
     * Экран спрашивает это при показе и при каждом возврате
     * из системных настроек — разрешение можно отозвать и выдать
     * в любой момент.
     */
    fun areExactAlarmsAllowed(): Boolean =
        reminderScheduler.canScheduleExactAlarms()

    /**
     * Пересоздаёт расписание под текущие настройки.
     *
     * Нужен после возврата из системных настроек: разрешение
     * на уведомления или на точные будильники могло появиться, а
     * будильники, поставленные до него, остались неточными (или их
     * не было вовсе). Без этого вызова напоминание продолжило бы
     * опаздывать до перезапуска приложения.
     */
    fun refreshReminders() {
        rescheduleReminders()
    }

    /**
     * Настройки изменились — пересчитываем все будильники.
     *
     * Через [ReminderSchedulerRefresher], а не напрямую через
     * планировщик: та же проверка, что и в остальном приложении
     * (есть ли сессия, разрешены ли уведомления, включён ли канал).
     * Иначе настройка сохранялась бы, а будильники ставились бы даже
     * тогда, когда уведомление всё равно не покажется.
     */
    private fun rescheduleReminders() {
        ReminderSchedulerRefresher.refresh(
            scheduler = reminderScheduler,
            reminders = settingsRepository.settings.value.reminders,
            hasSession = sessionManager.session.value?.accountId != null,
            surveyReminders = surveyReminderRepository.decisions.value
        )
    }

    // ─────────────────────────────────────────────
    // БЕЗОПАСНОСТЬ
    // ─────────────────────────────────────────────

    suspend fun enableAppLock(password: String): Boolean {

        val accountId = sessionManager.session.value?.accountId
            ?: return false

        val valid = authRepository.verifyPassword(accountId, password)

        if (valid) {
            settingsRepository.setAppLockEnabled(true)
        }

        return valid
    }

    /**
     * Установка четырёхзначного кода и включение защиты.
     *
     * PBKDF2 считается в фоне: 120 000 итераций на главном потоке
     * дали бы заметное подвисание диалога.
     *
     * @return false, если код не из четырёх цифр
     */
    suspend fun setAppLockPin(pin: String): Boolean {

        val accepted = withContext(Dispatchers.Default) {
            appLockPin.setPin(pin)
        }

        if (accepted) {
            settingsRepository.setAppLockEnabled(true)
        }

        return accepted
    }

    /**
     * Выключение блокировки стирает и сам код, и согласие на отпечаток:
     * если пользователь включит защиту снова, он задаст новый код.
     *
     * Заодно сбрасывается отметка «предложение защиты показано» для
     * своего аккаунта: раз кода больше нет, при следующем входе
     * приложение снова предложит его установить.
     */
    fun disableAppLock() {
        appLockPin.clear()
        settingsRepository.setBiometricUnlockEnabled(false)
        settingsRepository.setAppLockEnabled(false)
        settingsRepository.resetSecurityPrompt(sessionManager.session.value?.accountId)
    }

    /** Разрешить или запретить вход по отпечатку (дополнительно к коду). */
    fun onBiometricUnlockChanged(enabled: Boolean) {
        settingsRepository.setBiometricUnlockEnabled(enabled)
    }

    // ─────────────────────────────────────────────
    // КАТЕГОРИИ УВЕДОМЛЕНИЙ (v262)
    // ─────────────────────────────────────────────

    /**
     * Включение/выключение категории уведомлений.
     *
     * Расписание напоминаний не пересобирается: категория проверяется в
     * момент показа уведомления ([com.example.healthdiary.core.notifications.NotificationGate]),
     * поэтому включение начинает работать сразу, а уже поставленные
     * будильники остаются валидными.
     */
    fun onNotificationCategoryToggled(
        category: NotificationCategory,
        enabled: Boolean
    ) {
        settingsRepository.setNotificationCategoryEnabled(category, enabled)
    }

    /**
     * «Только важные»: важное — новые назначения от врача.
     *
     * Включение снимает уже висящие напоминания «пора пройти опрос»:
     * иначе пациент включил бы тихий режим, а в шторке остались бы
     * уведомления, которые он только что запретил.
     */
    fun onNotificationsImportantOnly(enabled: Boolean) {
        settingsRepository.setNotificationsImportantOnly(enabled)
    }

    // ─────────────────────────────────────────────
    // ДИАГНОСТИКА
    // ─────────────────────────────────────────────

    /**
     * Переключатель авто-отправки отчётов об ошибках.
     *
     * Сама отправка разрешена только тестовой сборке
     * (`BuildConfig.TEST_BUILD`); переключатель лишь запрещает её
     * внутри тестовой сборки.
     */
    fun onAutoSendErrorsToggled(enabled: Boolean) {
        settingsRepository.setAutoSendErrors(enabled)
        Breadcrumbs.event(
            "action:auto_send_errors",
            if (enabled) "on" else "off"
        )
    }

    /** Текущее согласие на отпечаток — для диалога-предложения. */
    fun isBiometricUnlockEnabled(): Boolean =
        settingsRepository.settings.value.biometricUnlockEnabled

    // ─────────────────────────────────────────────
    // УВЕДОМЛЕНИЯ И ФОН (v260)
    // ─────────────────────────────────────────────

    /**
     * Снимок показаний диагностики.
     *
     * Читается при показе раздела и при каждом возврате на экран:
     * разрешения и настройки батареи меняются в системных настройках, а
     * приложение в этот момент стоит в фоне.
     *
     * `null` — диагностика не подключена (экран без контейнера).
     */
    fun diagnosticsSnapshot(
        now: Long = System.currentTimeMillis()
    ): NotificationDiagnostics.Snapshot? =
        notificationDiagnostics?.snapshot(now)

    /**
     * Состояние периодической проверки WorkManager (асинхронно: запрос
     * идёт в базу WorkManager).
     */
    fun readNextCheck(onResult: (NotificationDiagnostics.WorkCheckState?) -> Unit) {
        val diagnostics = notificationDiagnostics ?: return onResult(null)
        diagnostics.readWorkState(onResult)
    }

    /**
     * Стоит ли показывать кнопку «Разрешить уведомления»: только на
     * Android 13+ и только пока разрешения нет.
     */
    fun diagnosticsCanRequestPermission(
        snapshot: NotificationDiagnostics.Snapshot
    ): Boolean = notificationDiagnostics?.canRequestNotificationPermission(snapshot)
        ?: false

    /** Системный экран уведомлений приложения. */
    fun notificationSettingsIntent(): Intent? =
        notificationDiagnostics?.notificationSettingsIntent()

    /**
     * Экран разрешения работать в фоне.
     *
     * В тестовой сборке — системный диалог «Не ограничивать работу в
     * фоне», в обычной — карточка приложения (политика Google Play).
     */
    fun batteryOptimizationIntent(): Intent? =
        notificationDiagnostics?.batteryOptimizationIntent(BuildConfig.TEST_BUILD)

    /**
     * «Проверить сейчас»: немедленная проверка назначений.
     *
     * Ошибка сети, отсутствие сессии и отказ сервера возвращаются как
     * результат, а не исключение: экран показывает их текстом.
     */
    suspend fun checkAssignmentsNow(): ManualCheckResult =
        manualAssignmentCheck?.invoke()
            ?: ManualCheckResult.Failed("Диагностика недоступна")

    // ─────────────────────────────────────────────
    // ИСТОРИЯ СОВЕТЧИКА
    // ─────────────────────────────────────────────

    /**
     * «Удалить историю Советчика»: чистит и локальную БД, и кэш
     * серверной истории.
     *
     * Серверную историю удалить нельзя (у API нет такого метода),
     * поэтому репозиторий запоминает момент удаления: всё, что
     * сохранено раньше, перестаёт показываться и не выгружается
     * в чат при следующем открытии. Без этого удалённый диалог
     * вернулся бы с сервера — при обещании «удалено без возможности
     * восстановления».
     */
    fun clearAdvisorHistory() {

        val accountId = sessionManager.session.value?.accountId ?: return

        viewModelScope.launch {
            chatRepository.clear(accountId)
            helperHistoryRepository.clear(accountId)
        }
    }

    // ─────────────────────────────────────────────
    // АККАУНТ
    // ─────────────────────────────────────────────

    fun signOut() {
        // Будильники напоминаний не должны срабатывать без сессии:
        // глобальные слоты и напоминания по опросам — оба вида.
        reminderScheduler.cancelAllReminders()
        sessionManager.signOut()
    }

    /**
     * «Выйти на всех устройствах»: отзыв всех серверных сессий.
     *
     * Локальная сессия здесь **не** трогается: сначала должен
     * завершиться серверный вызов, иначе при ошибке сети пользователь
     * оказался бы вне приложения, а остальные устройства остались бы
     * в аккаунте. Локальный выход — отдельный шаг
     * ([finishSignOutEverywhere]) после подтверждения в диалоге.
     *
     * @param password пароль аккаунта из диалога: с v173 сервер требует
     *        подтверждение, и при неверном пароле не отзывает ничего —
     *        диалог остаётся открытым, текст ошибки приходит с сервера.
     */
    suspend fun revokeSessionsOnAllDevices(password: String): SignOutAllOutcome =
        when (val result = authRepository.logoutAll(password = password)) {

            LogoutAllResult.Success -> SignOutAllOutcome.Done(
                "Сессии всех устройств отозваны. Это устройство " +
                        "сейчас выйдет из профиля."
            )

            /*
             * Серверной сессии на устройстве нет: либо аккаунт создан
             * офлайн, либо локальный токен уже стёрт выходом. Отзывать
             * нечего — выходить локально безопасно.
             */
            LogoutAllResult.NoServerSession -> SignOutAllOutcome.Done(
                "Серверной сессии на этом устройстве нет — отзывать " +
                        "на других устройствах нечего. Это устройство " +
                        "сейчас выйдет из профиля."
            )

            /*
             * 401: токен уже недействителен, поэтому остальные сессии
             * им не отозвать. Пользователю нужен новый вход — его
             * локальная сессия всё равно не работает; честный текст
             * важнее, чем видимость успеха.
             */
            LogoutAllResult.SessionExpired -> SignOutAllOutcome.Done(
                "Серверная сессия этого устройства уже истекла — " +
                        "войдите заново и повторите «Выйти на всех " +
                        "устройствах». Сейчас приложение выйдет из профиля."
            )

            /*
             * Пароль не подошёл — остаёмся в аккаунте и в диалоге:
             * пользователь исправит ввод, ничего не потеряно.
             */
            is LogoutAllResult.PasswordRejected -> SignOutAllOutcome.Error(result.message)

            LogoutAllResult.Offline -> SignOutAllOutcome.Error(
                "Нет интернета. Отозвать сессии можно только с сетью: " +
                        "без неё остальные устройства остались бы " +
                        "в аккаунте. Обычный выход работает без сети."
            )

            is LogoutAllResult.Failed -> SignOutAllOutcome.Error(result.message)
        }

    /**
     * Локальный выход после успешного отзыва всех сессий.
     *
     * `revokeServerSession = false`: серверная сессия уже удалена
     * запросом logout-all, повторный logout получил бы 401.
     */
    fun finishSignOutEverywhere() {
        reminderScheduler.cancelAllReminders()
        sessionManager.signOut(revokeServerSession = false)
    }

    suspend fun changePassword(
        currentPassword: String,
        newPassword: String
    ): PasswordChangeResult {

        val accountId = sessionManager.session.value?.accountId
            ?: return PasswordChangeResult.WrongCurrentPassword

        return authRepository.changePassword(
            accountId = accountId,
            currentPassword = currentPassword,
            newPassword = newPassword
        )
    }

    /**
     * Удаление аккаунта.
     *
     * Пароль проверяется локально (PBKDF2-хеш аккаунта) и уходит на
     * сервер: с v173 сервер требует его в теле запроса и без пароля
     * отвечает `400`, при неверном — `401`, ничего не меняя. Локальная
     * проверка даёт мгновенный ответ без сети; если хеши разошлись
     * (пароль сменили на другом устройстве), сервер ответит `401`,
     * и на Главной появится плашка «удаление на сервере не подтверждено» —
     * локальные данные к этому моменту уже стёрты.
     *
     * @return [DeleteAccountOutcome.WrongPassword], если пароль не подошёл
     *         к локальному аккаунту (диалог остаётся открытым, ничего не
     *         удаляется), и [DeleteAccountOutcome.NoServerSession], если
     *         серверного токена нет: в этом случае локальные данные
     *         не стираются (MOB-02).
     */
    suspend fun deleteAccount(password: String): DeleteAccountOutcome {

        val accountId = sessionManager.session.value?.accountId
            ?: return DeleteAccountOutcome.NoServerSession

        if (!authRepository.verifyPassword(accountId, password)) {
            return DeleteAccountOutcome.WrongPassword
        }

        val outcome =
            accountDeletionService.deleteAccount(accountId, password)

        if (outcome == AccountDeletionOutcome.NoServerSession) {
            return DeleteAccountOutcome.NoServerSession
        }

        reminderScheduler.cancelAllReminders()

        return DeleteAccountOutcome.Deleted
    }
}

private fun com.example.healthdiary.data.repository.AppSettings.toUiState() =
    SettingsUiState(
        fontSizeScale = fontSizeScale,
        isDarkTheme = isDarkTheme,
        remindersEnabled = reminders.enabled,
        reminderTimes = reminders.times,
        reminderDays = reminders.days,
        reminderMode = reminders.mode,
        appProtectionEnabled = appLockEnabled,
        biometricUnlockEnabled = biometricUnlockEnabled,
        notifications = notifications,
        autoSendErrors = autoSendErrors
    )
