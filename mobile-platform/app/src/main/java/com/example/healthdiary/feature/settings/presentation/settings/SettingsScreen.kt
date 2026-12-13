package com.example.healthdiary.feature.settings.presentation.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DevicesOther
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.SupportAgent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.healthdiary.BuildConfig
import com.example.healthdiary.core.crash.CrashReportCenter
import com.example.healthdiary.core.diagnostics.ManualCheckResult
import com.example.healthdiary.core.diagnostics.NotificationDiagnostics
import com.example.healthdiary.core.diagnostics.NotificationDiagnosticsFormat
import com.example.healthdiary.core.notifications.ExactAlarmPermission
import com.example.healthdiary.core.notifications.NotificationCategory
import com.example.healthdiary.core.notifications.NotificationChannels
import com.example.healthdiary.core.notifications.ReminderSchedule
import com.example.healthdiary.core.notifications.SurveyReminderNotifier
import com.example.healthdiary.core.security.BiometricUnlock
import com.example.healthdiary.core.settings.ReminderMode
import com.example.healthdiary.core.settings.ReminderSettings
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.core.telemetry.ErrorReportPayload
import com.example.healthdiary.core.telemetry.ErrorReporter
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.ScreenHeader
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.core.ui.components.AppLockPinDialog
import com.example.healthdiary.core.ui.components.TestBuildBadge
import com.example.healthdiary.core.ui.theme.AppFontFamily
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.data.repository.PasswordChangeResult
import com.example.healthdiary.feature.onboarding.presentation.HowToUseContent
import com.example.healthdiary.feature.onboarding.presentation.HowToUseScreen
import kotlinx.coroutines.launch
import java.util.Calendar


@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    userEmail: String,
    onSignOut: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var showTimeDialog by remember {
        mutableStateOf(false)
    }

    var timeDialogError by remember {
        mutableStateOf<String?>(null)
    }

    var showPasswordDialog by remember {
        mutableStateOf(false)
    }

    /* Предложение отпечатка сразу после установки кода. */
    var showBiometricOffer by remember {
        mutableStateOf(false)
    }

    var showDeleteHistoryDialog by remember {
        mutableStateOf(false)
    }

    var showPrivacyDialog by remember {
        mutableStateOf(false)
    }

    /* «Как пользоваться» — полноэкранная инструкция поверх настроек. */
    var showHowToUse by remember {
        mutableStateOf(false)
    }

    /*
     * Скрытая диагностика уведомлений (v262): открывается семью тапами
     * по номеру версии в «О приложении».
     */
    var showDiagnostics by remember {
        mutableStateOf(false)
    }

    /* Сколько раз уже нажали по версии. */
    var versionTaps by remember { mutableIntStateOf(0) }

    /* Подтверждение «Очистить лог». */
    var showClearLogDialog by remember {
        mutableStateOf(false)
    }

    var showSignOutDialog by remember {
        mutableStateOf(false)
    }

    /* «Выйти на всех устройствах»: подтверждение, ожидание, результат. */
    var showSignOutAllDialog by remember {
        mutableStateOf(false)
    }

    var signOutAllError by remember {
        mutableStateOf<String?>(null)
    }

    var signOutAllDoneMessage by remember {
        mutableStateOf<String?>(null)
    }

    var isSigningOutAll by remember {
        mutableStateOf(false)
    }

    /* Пароль аккаунта: подтверждение «выйти везде» и удаления аккаунта. */
    var signOutAllPassword by remember {
        mutableStateOf("")
    }

    var showChangePasswordDialog by remember {
        mutableStateOf(false)
    }

    var changePasswordError by remember {
        mutableStateOf<String?>(null)
    }

    var isPasswordChangeLoading by remember {
        mutableStateOf(false)
    }

    var showDeleteAccountDialog by remember {
        mutableStateOf(false)
    }

    var deleteAccountError by remember {
        mutableStateOf<String?>(null)
    }

    var isDeletingAccount by remember {
        mutableStateOf(false)
    }

    var passwordError by remember {
        mutableStateOf<String?>(null)
    }

    var isPasswordChecking by remember {
        mutableStateOf(false)
    }

    val uiScope = rememberCoroutineScope()

    val context = LocalContext.current

    /*
     * ── Диагностика «Уведомления и фон» (v260) ──────────────────────
     *
     * Показания читаются при показе раздела и при каждом возврате на
     * экран: разрешения и ограничения батареи меняются в системных
     * настройках, то есть ровно тогда, когда приложение стоит в фоне.
     */
    var diagnostics by remember {
        mutableStateOf<NotificationDiagnostics.Snapshot?>(null)
    }

    /* Состояние периодической проверки WorkManager (асинхронно). */
    var diagnosticsWork by remember {
        mutableStateOf<NotificationDiagnostics.WorkCheckState?>(null)
    }

    /* Итог кнопки «Проверить сейчас». */
    var manualCheckResult by remember {
        mutableStateOf<ManualCheckResult?>(null)
    }

    var manualCheckRunning by remember {
        mutableStateOf(false)
    }

    fun refreshDiagnostics() {
        diagnostics = viewModel.diagnosticsSnapshot()
        viewModel.readNextCheck { state -> diagnosticsWork = state }
    }

    /*
     * Первое чтение показаний — сразу при появлении экрана, не дожидаясь
     * возврата в приложение: иначе раздел «Уведомления и фон» был бы
     * пустым до первого resume.
     */
    LaunchedEffect(Unit) {
        refreshDiagnostics()
    }

    /* Возврат из системных настроек: перечитать показания. */
    val diagnosticsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        refreshDiagnostics()
    }

    val diagnosticsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        refreshDiagnostics()
    }

    /*
     * Разрешение на уведомления: на Android 13+ системный диалог, до
     * него такого диалога нет — сразу ведём в настройки приложения.
     */
    fun requestNotificationPermission() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            diagnosticsPermissionLauncher.launch(
                Manifest.permission.POST_NOTIFICATIONS
            )
        } else {
            runCatching {
                viewModel.notificationSettingsIntent()?.let { intent ->
                    diagnosticsLauncher.launch(intent)
                }
            }
        }
    }

    /* Системный экран «Уведомления» этой карточки приложения. */
    fun openNotificationSettings() {
        runCatching {
            viewModel.notificationSettingsIntent()?.let { intent ->
                diagnosticsLauncher.launch(intent)
            }
        }
    }

    /*
     * Разрешение работать в фоне. В тестовой сборке — системный диалог,
     * в обычной — карточка приложения; если производитель не показал и
     * её, открываем карточку приложения напрямую.
     */
    fun requestBatteryExemption() {

        val started = runCatching {
            viewModel.batteryOptimizationIntent()?.let { intent ->
                diagnosticsLauncher.launch(intent)
            }
            true
        }.getOrDefault(false)

        if (!started) {
            runCatching {
                diagnosticsLauncher.launch(
                    ExactAlarmPermission.appSettingsIntent(context)
                )
            }
        }
    }

    /* «Проверить сейчас»: настоящий запрос к серверу и уведомление. */
    fun runManualCheck() {

        if (manualCheckRunning) return

        manualCheckRunning = true
        manualCheckResult = null

        uiScope.launch {
            try {
                manualCheckResult = viewModel.checkAssignmentsNow()
            } finally {
                manualCheckRunning = false
                refreshDiagnostics()
            }
        }
    }

    var notificationsAllowed by remember {
        mutableStateOf(SurveyReminderNotifier.canPostNotifications(context))
    }

    /*
     * Канал напоминаний можно выключить в системных настройках: тогда
     * будильник срабатывает, а уведомление молча пропадает — одна из
     * причин «напоминание не пришло». Проверяем при каждом возврате
     * на экран вместе с общим разрешением на уведомления.
     */
    var reminderChannelEnabled by remember {
        mutableStateOf(
            NotificationChannels.isReminderChannelEnabled(
                context,
                uiState.reminderMode
            )
        )
    }

    LaunchedEffect(uiState.reminderMode) {
        reminderChannelEnabled = NotificationChannels.isReminderChannelEnabled(
            context,
            uiState.reminderMode
        )
    }

    val biometricAvailable = remember {
        BiometricUnlock.hasHardware(context)
    }

    /*
     * Android 13+ требует разрешение на уведомления. Спрашиваем
     * его в момент включения напоминаний, а не при запуске:
     * так понятно, зачем это нужно.
     */
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsAllowed = granted

        if (granted) {
            viewModel.onSurveyRemindersToggled(true)
        }
    }

    fun onRemindersSwitchChanged(enabled: Boolean) {

        if (
            enabled &&
            !notificationsAllowed &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            notificationPermissionLauncher.launch(
                Manifest.permission.POST_NOTIFICATIONS
            )
        } else {
            viewModel.onSurveyRemindersToggled(enabled)
        }
    }

    /*
     * Разрешение на точные будильники (Android 12+).
     *
     * Пока его нет, система ставит напоминание лишь приблизительно
     * и может задержать его на час и больше — это и была причина
     * «напоминания приходят не всегда». Состояние проверяется при
     * каждом возврате на экран: разрешение можно выдать и отозвать
     * в системных настройках в любой момент.
     */
    var exactAlarmsAllowed by remember {
        mutableStateOf(viewModel.areExactAlarmsAllowed())
    }

    /* Открывали ли системный экран разрешения — понадобится при возврате. */
    var isExactAlarmRequestOpened by remember {
        mutableStateOf(false)
    }

    val exactAlarmSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        exactAlarmsAllowed = viewModel.areExactAlarmsAllowed()
        notificationsAllowed =
            SurveyReminderNotifier.canPostNotifications(context)

        // Разрешение могло появиться — старые будильники не годятся.
        viewModel.refreshReminders()
    }

    /*
     * Возврат из системных настроек (в том числе по кнопке «назад»,
     * когда ActivityResult не приходит). Сравниваем условия: если
     * появилось разрешение на уведомления или на точные будильники,
     * расписание надо пересоздать, иначе до перезапуска остались бы
     * будильники, поставленные без разрешения.
     */
    LifecycleResumeEffect(Unit) {

        val exactAllowedNow = viewModel.areExactAlarmsAllowed()

        val notificationsAllowedNow =
            SurveyReminderNotifier.canPostNotifications(context)

        val channelEnabledNow = NotificationChannels.isReminderChannelEnabled(
            context,
            uiState.reminderMode
        )

        val conditionsChanged =
                exactAllowedNow != exactAlarmsAllowed ||
                        notificationsAllowedNow != notificationsAllowed ||
                        channelEnabledNow != reminderChannelEnabled ||
                        isExactAlarmRequestOpened

        exactAlarmsAllowed = exactAllowedNow
        notificationsAllowed = notificationsAllowedNow
        reminderChannelEnabled = channelEnabledNow
        isExactAlarmRequestOpened = false

        if (conditionsChanged) {
            viewModel.refreshReminders()
        }

        /*
         * Разрешения и ограничения батареи могли измениться, пока
         * приложение было в фоне: перечитываем показания «Уведомления и
         * фон» при каждом возврате.
         */
        refreshDiagnostics()

        onPauseOrDispose { }
    }

    /*
     * Системный экран «Будильники и напоминания». На части прошивок
     * его нет — тогда открываем карточку приложения, где тот же
     * переключатель тоже есть.
     */
    fun requestExactAlarms() {

        isExactAlarmRequestOpened = true

        val started = runCatching {
            exactAlarmSettingsLauncher.launch(
                ExactAlarmPermission.requestIntent(context)
            )
        }.isSuccess

        if (!started) {
            runCatching {
                exactAlarmSettingsLauncher.launch(
                    ExactAlarmPermission.appSettingsIntent(context)
                )
            }
        }
    }

    /*
     * Разрешение на уведомления/канал выдаётся только в системных
     * настройках приложения: системный диалог Android показывает
     * ограниченное число раз, поэтому из настроек ведём в карточку
     * приложения — там же переключатель канала напоминаний.
     */
    fun openAppNotificationSettings() {

        isExactAlarmRequestOpened = true

        runCatching {
            exactAlarmSettingsLauncher.launch(
                ExactAlarmPermission.appSettingsIntent(context)
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {

    SurfaceBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = 20.dp,
                vertical = 24.dp
            )
        ) {

            item {

            ScreenHeader(
                title = "Настройки",
                subtitle = "Настройте приложение под себя"
            )

            Spacer(modifier = Modifier.height(24.dp))
            }

            // ---------------------------------------------------------
            // ОФОРМЛЕНИЕ
            // ---------------------------------------------------------

            item {

            SettingsSectionCard(
                title = "Оформление",
                icon = Icons.Outlined.Palette
            ) {

                Text(
                    text = "Размер шрифта",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Изменяет размер текста во всём приложении",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))

                Slider(
                    value = uiState.fontSizeScale,
                    onValueChange = viewModel::onFontSizeChanged,
                    valueRange = 0.8f..1.5f,
                    steps = 6,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Маленький",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text(
                        text = "${(uiState.fontSizeScale * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Text(
                        text = "Большой",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                SettingsDivider()

                SettingsSwitchRow(
                    title = "Тёмная тема",
                    subtitle = "Изменить оформление приложения",
                    icon = Icons.Outlined.DarkMode,
                    checked = uiState.isDarkTheme,
                    onCheckedChange = viewModel::onThemeToggled
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            }

            // ---------------------------------------------------------
            // НАПОМИНАНИЯ
            // ---------------------------------------------------------

            item {

            SettingsSectionCard(
                title = "Напоминания",
                icon = Icons.Outlined.NotificationsNone
            ) {

                SettingsSwitchRow(
                    title = "Напоминания об опросах",
                    subtitle = if (
                        uiState.remindersEnabled &&
                        !notificationsAllowed
                    ) {
                        "Разрешите уведомления в настройках телефона"
                    } else {
                        "Получать уведомления о новых опросах"
                    },
                    icon = Icons.Outlined.NotificationsNone,
                    checked = uiState.remindersEnabled,
                    onCheckedChange = ::onRemindersSwitchChanged
                )

                if (uiState.remindersEnabled) {

                    /*
                     * Напоминание не появится, если телефон запрещает
                     * уведомления приложения или канал напоминаний
                     * выключен. Показываем это прямо в блоке настроек:
                     * иначе переключатель «включён», а уведомлений нет —
                     * ровно то, из-за чего решали, что напоминания
                     * «не работают».
                     */
                    if (!notificationsAllowed) {

                        SettingsDivider()

                        ReminderBlockerNoticeCard(
                            title = "Уведомления запрещены",
                            text = "Телефон не показывает уведомления приложения, " +
                                    "поэтому напоминание не появится. Разрешите " +
                                    "уведомления в настройках телефона.",
                            actionText = "Открыть настройки",
                            onAction = ::openAppNotificationSettings
                        )
                    } else if (!reminderChannelEnabled) {

                        SettingsDivider()

                        ReminderBlockerNoticeCard(
                            title = "Канал напоминаний выключен",
                            text = "В настройках телефона выключен канал " +
                                    "«Напоминания об опросах» — уведомление " +
                                    "не покажется, даже если оно придёт.",
                            actionText = "Открыть настройки",
                            onAction = ::openAppNotificationSettings
                        )
                    }

                    if (
                        ExactAlarmPermission.isRequestRequired(
                            sdkInt = Build.VERSION.SDK_INT,
                            allowed = exactAlarmsAllowed
                        )
                    ) {
                        SettingsDivider()

                        ExactAlarmNoticeCard(
                            onAllowClick = ::requestExactAlarms
                        )
                    }

                    SettingsDivider()

                    ReminderDaysPicker(
                        selectedDays = uiState.reminderDays,
                        onDayToggled = viewModel::onReminderDayToggled,
                        onPresetSelected = viewModel::onReminderDaysPreset
                    )

                    SettingsDivider()

                    ReminderTimesPicker(
                        times = uiState.reminderTimes,
                        canAddMore = uiState.reminderTimes.size < ReminderSettings.MAX_TIMES,
                        onAddClick = {
                            timeDialogError = null
                            showTimeDialog = true
                        },
                        onRemoveClick = viewModel::onReminderTimeRemoved
                    )

                    SettingsDivider()

                    ReminderModePicker(
                        mode = uiState.reminderMode,
                        onModeSelected = viewModel::onReminderModeChanged
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            }

            // ---------------------------------------------------------
            // БЕЗОПАСНОСТЬ
            // ---------------------------------------------------------

            item {

                SettingsSectionCard(
                    title = "Защита приложения",
                    icon = Icons.Outlined.Lock
                ) {

                SettingsSwitchRow(
                    title = "Код для входа в приложение",
                    subtitle = if (uiState.appProtectionEnabled) {
                        if (uiState.biometricUnlockEnabled) {
                            "Код и отпечаток пальца"
                        } else {
                            "Только код приложения"
                        }
                    } else {
                        "Спрашивать код при запуске — по желанию"
                    },
                    icon = Icons.Outlined.Lock,
                    checked = uiState.appProtectionEnabled,
                    onCheckedChange = { enabled ->

                        if (enabled) {
                            passwordError = null
                            showPasswordDialog = true
                        } else {
                            viewModel.disableAppLock()
                        }
                    }
                )

                if (uiState.appProtectionEnabled) {

                    SettingsDivider()

                    SettingsClickableRow(
                        title = "Сменить код приложения",
                        subtitle = "Четыре цифры для входа в приложение",
                        icon = Icons.Outlined.Key,
                        onClick = {
                            passwordError = null
                            showPasswordDialog = true
                        }
                    )

                    if (biometricAvailable) {

                        SettingsDivider()

                        SettingsSwitchRow(
                            title = "Вход по отпечатку",
                            subtitle = if (uiState.biometricUnlockEnabled) {
                                "Дополнительно к коду — быстрый вход"
                            } else {
                                "Только код приложения"
                            },
                            icon = Icons.Outlined.Fingerprint,
                            checked = uiState.biometricUnlockEnabled,
                            onCheckedChange = viewModel::onBiometricUnlockChanged
                        )
                    }
                }

                SettingsDivider()

                SettingsClickableRow(
                    title = "Удалить историю Советчика",
                    subtitle = "Удалить все сообщения и историю диалогов",
                    icon = Icons.Outlined.DeleteOutline,
                    onClick = {
                        showDeleteHistoryDialog = true
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            }

            // ---------------------------------------------------------
            // АККАУНТ
            // ---------------------------------------------------------

            item {

            SettingsSectionCard(
                title = "Аккаунт",
                icon = Icons.Outlined.AlternateEmail
            ) {

                SettingsInfoRow(
                    title = "Электронная почта",
                    value = userEmail,
                    icon = Icons.Outlined.AlternateEmail
                )

                SettingsDivider()

                SettingsClickableRow(
                    title = "Сменить пароль аккаунта",
                    subtitle = "Пароль аккаунта — для входа на других устройствах",
                    icon = Icons.Outlined.Key,
                    onClick = {
                        changePasswordError = null
                        showChangePasswordDialog = true
                    }
                )

                SettingsDivider()

                SettingsClickableRow(
                    title = "Выйти из профиля",
                    subtitle = "Ответы и профиль останутся на устройстве",
                    icon = Icons.AutoMirrored.Outlined.Logout,
                    onClick = { showSignOutDialog = true },
                    tint = MaterialTheme.colorScheme.error
                )

                SettingsDivider()

                /*
                 * Выход на всех устройствах — для потерянного телефона
                 * или чужого входа: обычный выход отзывает только
                 * сессию этого устройства, а остальные живут до TTL.
                 */
                SettingsClickableRow(
                    title = "Выйти на всех устройствах",
                    subtitle = "Завершить сеансы на других телефонах и планшетах. Нужен пароль аккаунта",
                    icon = Icons.Outlined.DevicesOther,
                    onClick = {
                        signOutAllError = null
                        signOutAllDoneMessage = null
                        showSignOutAllDialog = true
                    },
                    tint = MaterialTheme.colorScheme.error
                )

                SettingsDivider()

                /*
                 * Удаление данных — требование 152-ФЗ: пользователь
                 * должен иметь возможность стереть свои данные
                 * и на устройстве, и на сервере.
                 */
                SettingsClickableRow(
                    title = "Удалить аккаунт",
                    subtitle = "Профиль, ответы, фото и созданные вами опросы будут удалены. Понадобится пароль аккаунта",
                    icon = Icons.Outlined.DeleteForever,
                    onClick = {
                        deleteAccountError = null
                        showDeleteAccountDialog = true
                    },
                    tint = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            }

            // ---------------------------------------------------------
            // О ПРИЛОЖЕНИИ
            // ---------------------------------------------------------

            item {

            SettingsSectionCard(
                title = "О приложении",
                icon = Icons.Outlined.Info
            ) {

                /*
                 * Версия приложения — единственная строка, которая
                 * прячет служебное (v262). Семь тапов по ней открывают
                 * диагностику уведомлений: разрешения, канал,
                 * оптимизация батареи, журнал проверок и «Проверить
                 * сейчас». Обычному пациенту эти строки не нужны и
                 * только пугали («почему тут опять про ошибки»), а
                 * тестировщику и врачу нужен вход без отдельного экрана
                 * в меню.
                 *
                 * Приём известен по Android: «о телефоне» → «номер
                 * сборки». Счётчик сбрасывается после открытия и
                 * подсказывает, сколько осталось, только на третьем
                 * тапе — чтобы случайное двойное нажатие не открывало
                 * диагностику.
                 */
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            onClick = {
                                versionTaps++

                                if (versionTaps >= VERSION_TAPS_FOR_DIAGNOSTICS) {
                                    versionTaps = 0
                                    showDiagnostics = true
                                    Breadcrumbs.event("action:open_diagnostics")
                                }
                            }
                        )
                ) {

                    SettingsInfoRow(
                        /*
                         * v254: номер версии берётся из сборки
                         * (`BuildConfig.VERSION_NAME`). Раньше здесь была
                         * строка «1.0.0», и на телефоне версия приложения
                         * не совпадала ни с APK, ни с тем, что видит врач.
                         */
                        title = "Версия приложения",
                        value = BuildConfig.VERSION_NAME,
                        icon = Icons.Outlined.Info
                    )
                }

                if (versionTaps in 3 until VERSION_TAPS_FOR_DIAGNOSTICS) {

                    Spacer(modifier = Modifier.height(6.dp))

                    val remaining = VERSION_TAPS_FOR_DIAGNOSTICS - versionTaps

                    Text(
                        text = if (remaining == 1) {
                            "Ещё одно нажатие — диагностика уведомлений"
                        } else {
                            "Ещё $remaining — диагностика уведомлений"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                SettingsDivider()

                /*
                 * «Как пользоваться» — та самая инструкция, которая
                 * раньше показывалась вторым шагом онбординга. Теперь
                 * после регистрации её нет, а здесь три слайда доступны
                 * в любой момент: опросы, офлайн-режим, напоминания.
                 */
                SettingsClickableRow(
                    title = HowToUseContent.SETTINGS_TITLE,
                    subtitle = HowToUseContent.SETTINGS_SUBTITLE,
                    icon = Icons.AutoMirrored.Outlined.HelpOutline,
                    onClick = {
                        Breadcrumbs.event("action:open_help")
                        showHowToUse = true
                    }
                )

                /*
                 * v262: блок тестовой сборки (отметка, авто-отправка
                 * отчётов, «Отправить лог», «Очистить лог») убран из
                 * обычного экрана. Он был виден всем и делал настройки
                 * похожими на панель разработчика. Всё это доступно в
                 * диагностике (семь тапов по версии).
                 */

                SettingsDivider()

                /*
                 * Поддержка (v262).
                 *
                 * Раньше здесь стояли четыре служебных пункта: «Отчёт об
                 * ошибке», «Отправить лог», «Очистить лог» и
                 * «Отправлять отчёты автоматически». Для пациента это
                 * выглядело как панель разработчика: половина раздела
                 * «О приложении» была про ошибки и логи.
                 *
                 * Осталась одна понятная строка: «Поддержка». Она
                 * отправляет разработчику версию, модель телефона и
                 * последнее падение — этого достаточно, чтобы разобрать
                 * проблему. Журнал и авто-отправка переехали в
                 * диагностику (семь тапов по версии).
                 */
                SettingsClickableRow(
                    title = "Поддержка",
                    subtitle = "Написать разработчику: версия, телефон и описание проблемы",
                    icon = Icons.Outlined.SupportAgent,
                    onClick = {
                        Breadcrumbs.event("action:manual_report")

                        val report = CrashReportCenter.manualReport()

                        CrashReportCenter.share(
                            context = context,
                            text = report
                        )

                        ErrorReporter.reportManual(
                            kind = ErrorReportPayload.KIND_ERROR,
                            errorType = "ManualReport",
                            message = "Ручной отчёт об ошибке",
                            stackText = report
                        )
                    }
                )

                SettingsDivider()

                SettingsClickableRow(
                    title = "Политика конфиденциальности",
                    subtitle = "Информация о защите и обработке данных",
                    icon = Icons.Outlined.PrivacyTip,
                    onClick = {
                        showPrivacyDialog = true
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            }

            // ---------------------------------------------------------
            // УВЕДОМЛЕНИЯ (v262)
            // ---------------------------------------------------------

            item {

                SettingsSectionCard(
                    title = "Уведомления",
                    icon = Icons.Outlined.NotificationsActive
                ) {

                    /*
                     * Категории — по образцу VK и MAX.
                     *
                     * В VK «Настройки → Уведомления» разбиты по типам
                     * событий, и у каждого пункта выбор «все / только
                     * важные / никакие». У нас категорий три, и у каждой
                     * свой переключатель плюс общий режим «только
                     * важные», который оставляет назначения врача.
                     *
                     * Каждая категория соответствует системному каналу
                     * (`NotificationChannels`), поэтому пациент может
                     * выключить её и в настройках телефона — результат
                     * тот же.
                     */
                    Text(
                        text = "Категории",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = "Как в VK и MAX: у каждой категории свой " +
                                "переключатель. «Только важные» оставляет " +
                                "назначения врача.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    NotificationCategory.entries.forEach { category ->

                        SettingsSwitchRow(
                            title = category.title,
                            subtitle = category.description,
                            icon = when (category) {
                                NotificationCategory.Surveys ->
                                    Icons.Outlined.Description

                                NotificationCategory.Reminders ->
                                    Icons.Outlined.NotificationsNone

                                NotificationCategory.System ->
                                    Icons.Outlined.CloudUpload
                            },
                            checked = uiState.notifications.enabled(category),
                            onCheckedChange = { enabled ->
                                viewModel.onNotificationCategoryToggled(
                                    category = category,
                                    enabled = enabled
                                )
                            }
                        )

                        SettingsDivider()
                    }

                    /*
                     * «Только важные». Выключенные им категории не
                     * приходят вовсе, а не «приходят тихо»: тихие
                     * уведомления всё равно занимают шторку.
                     */
                    SettingsSwitchRow(
                        title = "Только важные",
                        subtitle = if (uiState.notifications.importantOnly) {
                            "Приходят только назначения врача — без ежедневных напоминаний"
                        } else {
                            "Оставить только назначения врача, остальное — выключить"
                        },
                        icon = Icons.Outlined.StarOutline,
                        checked = uiState.notifications.importantOnly,
                        onCheckedChange = viewModel::onNotificationsImportantOnly
                    )

                    SettingsDivider()

                    /*
                     * Разрешение на уведомления. До Android 13 его не
                     * существует, и честный ответ — «разрешено»: иначе
                     * пациент искал бы в настройках телефона
                     * несуществующий переключатель.
                     */
                    val snapshot = diagnostics

                    SettingsDiagnosticsRow(
                        title = "Разрешение на уведомления",
                        value = if (snapshot == null) {
                            "неизвестно"
                        } else {
                            NotificationDiagnosticsFormat.permissionLabel(
                                sdkInt = snapshot.sdkInt,
                                granted = snapshot.notificationsGranted
                            )
                        },
                        icon = Icons.Outlined.NotificationsNone
                    )

                    /*
                     * Кнопки — отдельными строками: на ширине 390 px
                     * два длинных подписания в одну строку не
                     * помещаются и обрезались бы.
                     */
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {

                        if (snapshot != null &&
                            viewModel.diagnosticsCanRequestPermission(snapshot)
                        ) {
                            TextButton(
                                onClick = ::requestNotificationPermission,
                                contentPadding = PaddingValues(
                                    horizontal = 8.dp,
                                    vertical = 0.dp
                                ),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Text(
                                    text = "Разрешить уведомления",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }

                        TextButton(
                            onClick = ::openNotificationSettings,
                            contentPadding = PaddingValues(
                                horizontal = 8.dp,
                                vertical = 0.dp
                            ),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text(
                                text = "Настройки телефона",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    /*
                     * «Не беспокоить» — настройка телефона, а не
                     * приложения. Строка объясняет, куда смотреть, если
                     * уведомлений «нет»: в этом режиме система держит их
                     * в шторке молча.
                     */
                    Text(
                        text = "Режим «Не беспокоить» в телефоне приложение " +
                                "уважает: уведомления придут, но тихо. Звук " +
                                "и вибрация настраиваются системой.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
            }

        }
    }

        /*
         * Инструкция поверх настроек: те же слайды, что раньше были
         * вторым шагом онбординга после регистрации.
         */
        if (showHowToUse) {
            HowToUseScreen(onClose = { showHowToUse = false })
        }

        /*
         * Служебная диагностика уведомлений (v262). Открывается только
         * семью тапами по версии — в обычном экране её нет.
         */
        if (showDiagnostics) {

            val snapshot = diagnostics

            NotificationDiagnosticsScreen(
                snapshot = snapshot,
                workState = diagnosticsWork,
                manualCheckResult = manualCheckResult,
                manualCheckRunning = manualCheckRunning,
                autoSendErrors = uiState.autoSendErrors,
                onAutoSendErrorsChange = viewModel::onAutoSendErrorsToggled,
                onCheckNow = ::runManualCheck,
                onRequestBatteryExemption = ::requestBatteryExemption,
                onRequestPermission = ::requestNotificationPermission,
                onOpenNotificationSettings = ::openNotificationSettings,
                canRequestPermission = snapshot != null &&
                        viewModel.diagnosticsCanRequestPermission(snapshot),
                onSendLog = {
                    Breadcrumbs.event("action:send_log")

                    /*
                     * Журнал действий + последнее падение: вместе они
                     * объясняют «что делал» и «чем закончилось».
                     */
                    val log = buildString {
                        append(CrashReportCenter.logReport())
                        CrashReportCenter.lastCrashReport()?.let { crash ->
                            append("\n\n")
                            append(crash)
                        }
                    }

                    CrashReportCenter.share(
                        context = context,
                        text = log
                    )

                    ErrorReporter.reportManual(
                        kind = ErrorReportPayload.KIND_LOG,
                        errorType = "BreadcrumbsLog",
                        message = "Лог действий из настроек",
                        stackText = log
                    )
                },
                onClearLog = { showClearLogDialog = true },
                onClose = { showDiagnostics = false }
            )
        }
    }

    // -------------------------------------------------------------
    // ДИАЛОГ ВЫБОРА ВРЕМЕНИ (ЦИФРОВОЙ, КАК В БУДИЛЬНИКЕ)
    // -------------------------------------------------------------

    if (showTimeDialog) {
        ReminderTimePickerDialog(
            error = timeDialogError,
            onDismiss = {
                showTimeDialog = false
                timeDialogError = null
            },
            onConfirm = { time ->

                val added = viewModel.onReminderTimeAdded(time)

                if (added) {
                    showTimeDialog = false
                    timeDialogError = null
                } else {
                    timeDialogError = "Это время уже добавлено"
                }
            }
        )
    }

    // -------------------------------------------------------------
    // КОД ПРИЛОЖЕНИЯ
    // -------------------------------------------------------------

    if (showPasswordDialog) {
        AppLockPinDialog(
            error = passwordError,
            isLoading = isPasswordChecking,
            biometricAvailable = biometricAvailable,
            onDismiss = {
                showPasswordDialog = false
                passwordError = null
            },
            onConfirm = { pin ->

                isPasswordChecking = true

                uiScope.launch {

                    val accepted = viewModel.setAppLockPin(pin)

                    isPasswordChecking = false

                    if (accepted) {
                        passwordError = null
                        showPasswordDialog = false

                        /*
                         * Код установлен. Если в телефоне есть сканер
                         * и отпечаток ещё не разрешён — сразу
                         * предлагаем его, как и после регистрации.
                         * Это дополнительный способ, код остаётся.
                         */
                        if (
                            biometricAvailable &&
                            !viewModel.isBiometricUnlockEnabled()
                        ) {
                            showBiometricOffer = true
                        }
                    } else {
                        passwordError = "Код должен состоять из четырёх цифр"
                    }
                }
            }
        )
    }

    // -------------------------------------------------------------
    // ПРЕДЛОЖЕНИЕ ОТПЕЧАТКА ПОСЛЕ УСТАНОВКИ КОДА
    // -------------------------------------------------------------

    if (showBiometricOffer) {

        AppDialog(
            icon = Icons.Outlined.Fingerprint,
            title = "Добавить отпечаток пальца?",
            description = "Приложение можно будет открывать прикосновением " +
                    "к сканеру. Код приложения останется запасным " +
                    "способом входа.",
            confirmText = "Добавить",
            dismissText = "Не сейчас",
            onConfirm = {
                viewModel.onBiometricUnlockChanged(true)
                showBiometricOffer = false
            },
            onDismissRequest = {
                showBiometricOffer = false
            }
        )
    }

    // -------------------------------------------------------------
    // УДАЛЕНИЕ ИСТОРИИ
    // -------------------------------------------------------------

    if (showDeleteHistoryDialog) {
        AppDialog(
            icon = Icons.Outlined.DeleteOutline,
            title = "Удалить историю?",
            description = "Все сообщения и история диалогов " +
                    "с Советчиком будут удалены без возможности восстановления.",
            confirmText = "Удалить",
            destructive = true,
            onConfirm = {
                viewModel.clearAdvisorHistory()
                showDeleteHistoryDialog = false
            },
            onDismissRequest = {
                showDeleteHistoryDialog = false
            }
        )
    }

    // -------------------------------------------------------------
    // ОЧИСТКА ЖУРНАЛА ДЕЙСТВИЙ
    // -------------------------------------------------------------

    if (showClearLogDialog) {
        AppDialog(
            icon = Icons.Outlined.DeleteOutline,
            title = "Очистить лог?",
            description = "Журнал действий на этом устройстве будет " +
                    "удалён. Последнее падение останется в отчёте об ошибке.",
            confirmText = "Очистить",
            destructive = true,
            onConfirm = {
                Breadcrumbs.clear()
                Breadcrumbs.event("action:clear_log")
                showClearLogDialog = false
            },
            onDismissRequest = {
                showClearLogDialog = false
            }
        )
    }

    // -------------------------------------------------------------
    // ПОЛИТИКА КОНФИДЕНЦИАЛЬНОСТИ
    // -------------------------------------------------------------

    if (showPrivacyDialog) {
        PrivacyPolicyDialog(
            onDismiss = {
                showPrivacyDialog = false
            }
        )
    }

    // -------------------------------------------------------------
    // ВЫХОД ИЗ ПРОФИЛЯ
    // -------------------------------------------------------------

    if (showSignOutDialog) {
        AppDialog(
            icon = Icons.AutoMirrored.Outlined.Logout,
            title = "Выйти из профиля?",
            description = "Профиль и ответы на опросы останутся " +
                    "на этом устройстве. Чтобы вернуться, понадобятся " +
                    "почта и пароль.",
            confirmText = "Выйти",
            onConfirm = {
                showSignOutDialog = false
                onSignOut()
            },
            onDismissRequest = {
                showSignOutDialog = false
            }
        )
    }

    // -------------------------------------------------------------
    // ВЫХОД НА ВСЕХ УСТРОЙСТВАХ
    // -------------------------------------------------------------

    if (showSignOutAllDialog) {

        val doneMessage = signOutAllDoneMessage

        AppDialog(
            icon = Icons.Outlined.DevicesOther,
            title = if (doneMessage == null) {
                "Выйти на всех устройствах?"
            } else {
                "Готово"
            },
            description = doneMessage
                ?: "Все сеансы аккаунта будут завершены: на этом " +
                "устройстве, на других телефонах и планшетах. " +
                "Поможет, если телефон потерян или в аккаунт вошли " +
                "посторонние. Чтобы подтвердить, что действие " +
                "выполняет владелец, введите пароль аккаунта.",
            error = signOutAllError,
            confirmText = if (doneMessage == null) "Выйти везде" else "Хорошо",
            destructive = doneMessage == null,
            isLoading = isSigningOutAll,
            confirmEnabled = doneMessage != null || signOutAllPassword.isNotEmpty(),
            onConfirm = {

                if (doneMessage != null) {
                    // Серверная часть уже выполнена — выходим локально.
                    showSignOutAllDialog = false
                    signOutAllDoneMessage = null
                    signOutAllPassword = ""
                    viewModel.finishSignOutEverywhere()
                    return@AppDialog
                }

                isSigningOutAll = true
                signOutAllError = null

                uiScope.launch {

                    when (val outcome = viewModel.revokeSessionsOnAllDevices(signOutAllPassword)) {

                        is SignOutAllOutcome.Done -> {
                            signOutAllDoneMessage = outcome.message
                            signOutAllPassword = ""
                        }

                        /*
                         * Ошибка — остаёмся в аккаунте: молча выходить,
                         * когда сессии других устройств не отозваны,
                         * значит соврать пользователю о результате.
                         * Неверный пароль тоже сюда: диалог не
                         * закрывается, текст сервера виден, ввод можно
                         * исправить.
                         */
                        is SignOutAllOutcome.Error -> {
                            signOutAllError = outcome.message
                        }
                    }

                    isSigningOutAll = false
                }
            },
            onDismissRequest = {
                if (!isSigningOutAll) {
                    showSignOutAllDialog = false
                    signOutAllError = null
                    signOutAllDoneMessage = null
                    signOutAllPassword = ""
                }
            }
        ) {

            if (doneMessage == null) {
                OutlinedTextField(
                    value = signOutAllPassword,
                    onValueChange = { signOutAllPassword = it },
                    label = { Text("Пароль аккаунта") },
                    singleLine = true,
                    enabled = !isSigningOutAll,
                    isError = signOutAllError != null,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // -------------------------------------------------------------
    // СМЕНА ПАРОЛЯ
    // -------------------------------------------------------------

    if (showChangePasswordDialog) {
        ChangePasswordDialog(
            error = changePasswordError,
            isLoading = isPasswordChangeLoading,
            onDismiss = {
                showChangePasswordDialog = false
                changePasswordError = null
            },
            onSubmit = { currentPassword, newPassword ->

                isPasswordChangeLoading = true

                uiScope.launch {

                    val result = viewModel.changePassword(
                        currentPassword = currentPassword,
                        newPassword = newPassword
                    )

                    isPasswordChangeLoading = false

                    when (result) {
                        is PasswordChangeResult.Success -> {
                            changePasswordError = null
                            showChangePasswordDialog = false
                        }

                        is PasswordChangeResult.WrongCurrentPassword -> {
                            changePasswordError = "Текущий пароль указан неверно"
                        }

                        is PasswordChangeResult.InvalidNewPassword -> {
                            changePasswordError = result.message
                        }
                    }
                }
            }
        )
    }

    // -------------------------------------------------------------
    // УДАЛЕНИЕ АККАУНТА
    // -------------------------------------------------------------

    if (showDeleteAccountDialog) {
        DeleteAccountDialog(
            error = deleteAccountError,
            isLoading = isDeletingAccount,
            onDismiss = {
                showDeleteAccountDialog = false
                deleteAccountError = null
            },
            onConfirm = { password ->

                isDeletingAccount = true

                uiScope.launch {

                    val outcome = viewModel.deleteAccount(password)

                    isDeletingAccount = false

                    when (outcome) {
                        DeleteAccountOutcome.Deleted -> {
                            showDeleteAccountDialog = false
                        }

                        DeleteAccountOutcome.WrongPassword -> {
                            deleteAccountError = "Пароль указан неверно"
                        }

                        DeleteAccountOutcome.NoServerSession -> {
                            deleteAccountError =
                                DeleteAccountOutcome.NO_SERVER_SESSION_MESSAGE
                        }
                    }
                }
            }
        )
    }
}


// =====================================================================
// ФОН
// =====================================================================

@Composable
private fun SurfaceBackground(
    content: @Composable () -> Unit
) {
    /*
     * Общий фон приложения: мягкие тени растений и световые пятна
     * из AppBackground, чтобы настройки не выбивались из остальных
     * экранов.
     */
    AppBackground(
        leafAlpha = SOFT_LEAF_ALPHA
    ) {
        content()
    }
}

private const val SOFT_LEAF_ALPHA = 0.65f

/**
 * Сколько тапов по номеру версии открывают скрытую диагностику (v262).
 *
 * Семь — как «номер сборки» в настройках Android: случайно столько раз
 * по строке не нажать, а тот, кому нужно, знает, куда нажимать. Это и
 * есть «скрытое место» вместо раздела «Уведомления и фон», который
 * раньше висел в обычных настройках.
 */
private const val VERSION_TAPS_FOR_DIAGNOSTICS = 7


// =====================================================================
// КАРТОЧКА РАЗДЕЛА
// =====================================================================

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) {

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )

                Spacer(modifier = Modifier.width(12.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            content()
        }
    }
}


// =====================================================================
// SWITCH
// =====================================================================

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                onCheckedChange(!checked)
            }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {

            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}


// =====================================================================
// КЛИКАБЕЛЬНАЯ СТРОКА
// =====================================================================

@Composable
private fun SettingsClickableRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    tint: Color = Color.Unspecified
) {
    val isAccent = tint != Color.Unspecified

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isAccent) {
                tint
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(22.dp)
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {

            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (isAccent) {
                    tint
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


// =====================================================================
// ИНФОРМАЦИОННАЯ СТРОКА
// =====================================================================

@Composable
private fun SettingsInfoRow(
    title: String,
    value: String,
    icon: ImageVector
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )

        Spacer(modifier = Modifier.width(12.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )

        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}


// =====================================================================
// СТРОКА ДИАГНОСТИКИ (УВЕДОМЛЕНИЯ И ФОН)
// =====================================================================

/**
 * Строка диагностики: название механизма и его состояние.
 *
 * В отличие от [SettingsInfoRow] значение стоит **под** названием, а не
 * справа: состояния длинные («запрещено — телефон выбрасывает
 * уведомления», «будильник: через 15 мин»), и в узкой колонке справа они
 * обрезались бы до нечитаемого.
 */
@Composable
private fun SettingsDiagnosticsRow(
    title: String,
    value: String,
    icon: ImageVector
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {

        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(22.dp)
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {

            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


// =====================================================================
// ОТМЕТКА ТЕСТОВОЙ СБОРКИ
// =====================================================================

/**
 * Строка «Сборка» с чипом «Тестовая сборка · vX» (v254).
 *
 * Показывается только в сборке с `BuildConfig.TEST_BUILD`: в обычном
 * релизе раздела для этой строки нет. Текст чипа совпадает с чипом на
 * экране приветствия, поэтому по скриншоту из «О приложении» видно,
 * какой именно APK установлен.
 */
@Composable
private fun SettingsTestBuildRow() {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Icon(
            imageVector = Icons.Outlined.Science,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {

            Text(
                text = "Проверочная версия",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                /*
                 * Пояснение без персональных данных: что это за сборка
                 * и что в ней может не работать.
                 */
                text = "APK для тестирования, а не версия из магазина",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        TestBuildBadge()
    }
}


// =====================================================================
// РАЗДЕЛИТЕЛЬ
// =====================================================================

@Composable
private fun SettingsDivider() {
    Spacer(
        modifier = Modifier.height(10.dp)
    )
}


// =====================================================================
// ДНИ НАПОМИНАНИЙ
// =====================================================================

@Composable
private fun ReminderDaysPicker(
    selectedDays: Set<Int>,
    onDayToggled: (Int) -> Unit,
    onPresetSelected: (Set<Int>) -> Unit
) {

    Column(modifier = Modifier.fillMaxWidth()) {

        Text(
            text = "Дни напоминаний",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "Выберите, в какие дни напоминать",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {

            ReminderSettings.DAY_LABELS.forEach { (day, label) ->

                val isSelected = day in selectedDays

                /*
                 * Выбранный день — primary/onPrimary: раньше здесь были
                 * SageGreen и Color.White (контраст ≈3.2:1 в обеих
                 * темах), а жёсткий белый текст вообще не зависел от
                 * темы.
                 */
                val background = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }

                val textColor = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .background(
                            color = background,
                            shape = CircleShape
                        )
                        .clickable { onDayToggled(day) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = textColor
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {

            TextButton(
                onClick = { onPresetSelected(ReminderSettings.WEEKDAYS) }
            ) {
                Text(
                    text = "Будни",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            TextButton(
                onClick = { onPresetSelected(ReminderSettings.WEEKEND) }
            ) {
                Text(
                    text = "Выходные",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            TextButton(
                onClick = { onPresetSelected(ReminderSettings.ALL_DAYS) }
            ) {
                Text(
                    text = "Все дни",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}


// =====================================================================
// ВРЕМЕНА НАПОМИНАНИЙ
// =====================================================================

@Composable
private fun ReminderTimesPicker(
    times: List<String>,
    canAddMore: Boolean,
    onAddClick: () -> Unit,
    onRemoveClick: (String) -> Unit
) {

    Column(modifier = Modifier.fillMaxWidth()) {

        Text(
            text = "Время напоминаний",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "Можно добавить до ${ReminderSettings.MAX_TIMES} времён в день",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            times.forEach { time ->

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {

                    Row(
                        modifier = Modifier.padding(
                            start = 12.dp,
                            end = 4.dp,
                            top = 6.dp,
                            bottom = 6.dp
                        ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {

                        Text(
                            text = time,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )

                        Spacer(modifier = Modifier.width(2.dp))

                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Удалить время $time",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .size(26.dp)
                                .clickable { onRemoveClick(time) }
                                .padding(4.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedButton(
            onClick = onAddClick,
            enabled = canAddMore,
            shape = RoundedCornerShape(14.dp)
        ) {

            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            Text(text = "Добавить время")
        }
    }
}


// =====================================================================
// РЕЖИМ УВЕДОМЛЕНИЙ
// =====================================================================

@Composable
private fun ReminderModePicker(
    mode: ReminderMode,
    onModeSelected: (ReminderMode) -> Unit
) {

    Column(modifier = Modifier.fillMaxWidth()) {

        Text(
            text = "Уведомления",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "Звук или тихое появление в шторке",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            ReminderMode.entries.forEach { option ->

                val selected = mode == option

                FilterChip(
                    selected = selected,
                    onClick = { onModeSelected(option) },
                    label = {
                        Text(
                            text = option.title,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    leadingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else {
                        null
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = mode.description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}


// =====================================================================
// РАЗРЕШЕНИЕ НА ТОЧНЫЕ БУДИЛЬНИКИ (ANDROID 12+)
// =====================================================================

/**
 * Подсказка «разрешите точные напоминания».
 *
 * Показывается в блоке «Напоминания», если напоминания включены,
 * а система не разрешает точные будильники: без разрешения
 * напоминание может опоздать на час и больше. Кнопка открывает
 * системный экран, после возврата с него экран пересоздаёт
 * расписание.
 */
@Composable
private fun ExactAlarmNoticeCard(
    onAllowClick: () -> Unit
) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {

        Column(modifier = Modifier.padding(14.dp)) {

            Row(verticalAlignment = Alignment.CenterVertically) {

                Icon(
                    imageVector = Icons.Outlined.Alarm,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = "Разрешить точные напоминания",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "Без этого разрешения Android может задержать " +
                        "напоминание на час и больше.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )

            TextButton(
                onClick = onAllowClick,
                contentPadding = PaddingValues(
                    horizontal = 2.dp,
                    vertical = 0.dp
                ),
                modifier = Modifier
                    .align(Alignment.End)
                    .height(36.dp)
            ) {
                Text(
                    text = "Разрешить",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}


// =====================================================================
// ПРИЧИНА, ПО КОТОРОЙ НАПОМИНАНИЕ НЕ ПРИДЁТ
// =====================================================================

/**
 * Плашка «почему напоминание не придёт»: запрещены уведомления
 * приложения или выключен канал напоминаний.
 *
 * Без неё напоминания выглядели включёнными, а уведомлений не было —
 * и причину приходилось искать в настройках телефона наугад.
 */
@Composable
private fun ReminderBlockerNoticeCard(
    title: String,
    text: String,
    actionText: String,
    onAction: () -> Unit
) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer
    ) {

        Column(modifier = Modifier.padding(14.dp)) {

            Row(verticalAlignment = Alignment.CenterVertically) {

                Icon(
                    imageVector = Icons.Outlined.NotificationsNone,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(20.dp)
                )

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )

            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(
                    horizontal = 2.dp,
                    vertical = 0.dp
                ),
                modifier = Modifier
                    .align(Alignment.End)
                    .height(36.dp)
            ) {
                Text(
                    text = actionText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}


// =====================================================================
// ДИАЛОГ ВЫБОРА ВРЕМЕНИ (ЦИФРОВОЙ, КАК В БУДИЛЬНИКЕ)
// =====================================================================

/*
 * Компактный диалог (v182).
 *
 * Раньше он занимал почти весь экран: `displayMedium` — это 45 sp,
 * строки колёс — 46 dp, ширина — сколько даст окно диалога. На
 * телефоне такой «циферблат» закрывал пол-экрана, на планшете
 * растягивался ещё сильнее. Те же элементы, но в размерах, при
 * которых диалог читается как карточка: время 24 sp, строка
 * колёсика 36 dp (три строки — 108 dp), ширина не больше 320 dp.
 */
@Composable
private fun ReminderTimePickerDialog(
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {

    val now = Calendar.getInstance()

    var hour by remember {
        mutableIntStateOf(now.get(Calendar.HOUR_OF_DAY))
    }

    var minute by remember {
        mutableIntStateOf(now.get(Calendar.MINUTE))
    }

    Dialog(onDismissRequest = onDismiss) {

        Surface(
            /* На планшете карточка не раздувается на весь экран. */
            modifier = Modifier.widthIn(max = TIME_DIALOG_MAX_WIDTH),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {

            Column(
                modifier = Modifier.padding(
                    horizontal = 16.dp,
                    vertical = 14.dp
                ),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {

                Text(
                    text = "Напоминание в",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(2.dp))

                /*
                 * Крупные цифры вместо аналогового циферблата:
                 * время читается сразу, а колёсики ниже позволяют
                 * поправить часы и минуты без попадания по секторам.
                 * 24 sp вместо displayMedium (45 sp).
                 */
                Text(
                    text = ReminderSchedule.formatTime(hour, minute),
                    style = TimeDisplayStyle,
                    /* primary: в тёмной теме SageGreenDark почти сливался. */
                    color = MaterialTheme.colorScheme.primary
                )

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {

                    TimeWheel(
                        label = "часы",
                        count = 24,
                        selected = hour,
                        onSelected = { hour = it },
                        modifier = Modifier.weight(1f)
                    )

                    Text(
                        text = ":",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )

                    TimeWheel(
                        label = "минуты",
                        count = 60,
                        selected = minute,
                        onSelected = { minute = it },
                        modifier = Modifier.weight(1f)
                    )
                }

                if (error != null) {

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {

                    TextButton(onClick = onDismiss) {
                        Text(text = "Отмена")
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    TextButton(
                        onClick = {
                            onConfirm(
                                ReminderSchedule.formatTime(hour, minute)
                            )
                        }
                    ) {
                        Text(
                            text = "Добавить",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Одно колёсико времени: центральная цифра — выбранное значение.
 *
 * Показываем три значения (предыдущее, выбранное, следующее) —
 * как в системном будильнике. Прокрутка «прилипает» к строкам,
 * поэтому значение не останавливается между цифрами.
 */
@Composable
private fun TimeWheel(
    label: String,
    count: Int,
    selected: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {

    val state = rememberLazyListState(
        initialFirstVisibleItemIndex = selected.coerceIn(0, count - 1)
    )

    val scope = rememberCoroutineScope()

    /*
     * Список начинается и заканчивается пустыми строками, поэтому
     * выбранное значение — это та строка, что стоит первой видимой:
     * она и оказывается в центре из трёх.
     */
    LaunchedEffect(state) {

        snapshotFlow { state.firstVisibleItemIndex }
            .collect { index ->
                onSelected(index.coerceIn(0, count - 1))
            }
    }

    Box(
        modifier = modifier.height(WHEEL_ITEM_HEIGHT * 3),
        contentAlignment = Alignment.Center
    ) {

        // Подсветка центральной строки.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(WHEEL_ITEM_HEIGHT)
                .background(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp)
                )
        )

        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state)
        ) {

            item { Spacer(modifier = Modifier.height(WHEEL_ITEM_HEIGHT)) }

            items(count) { index ->

                val isSelected = index == selected

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(WHEEL_ITEM_HEIGHT)
                        .clickable {
                            scope.launch {
                                state.animateScrollToItem(index)
                            }
                            onSelected(index)
                        },
                    contentAlignment = Alignment.Center
                ) {

                    Text(
                        text = "%02d".format(index),
                        style = if (isSelected) {
                            WheelSelectedStyle
                        } else {
                            MaterialTheme.typography.bodyMedium
                        },
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(WHEEL_ITEM_HEIGHT)) }
        }
    }
}

/*
 * Размеры диалога времени (v182).
 *
 * Было: строка колёсика 46 dp (три строки — 138 dp), время 45 sp
 * (displayMedium), ширина — что даст окно диалога. Стало: 36 dp
 * (108 dp), 24 sp, не шире 320 dp. Высота диалога уменьшилась
 * примерно на 80 dp, ширина на планшете ограничена.
 */
private val WHEEL_ITEM_HEIGHT = 36.dp

private val TIME_DIALOG_MAX_WIDTH = 264.dp

/** Выбранное время в диалоге: 24 sp, шрифт приложения. */
private val TimeDisplayStyle = TextStyle(
    fontFamily = AppFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 24.sp,
    lineHeight = 30.sp
)

/** Строка колёсика в центре: 20 sp — прежние headlineSmall (24 sp) меньше. */
private val WheelSelectedStyle = TextStyle(
    fontFamily = AppFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 20.sp,
    lineHeight = 24.sp
)


// =====================================================================
// ПОЛИТИКА КОНФИДЕНЦИАЛЬНОСТИ
// =====================================================================

@Composable
private fun PrivacyPolicyDialog(
    onDismiss: () -> Unit
) {
    AppDialog(
        icon = Icons.Outlined.PrivacyTip,
        title = "Политика конфиденциальности",
        description = "Данные используются только для работы приложения.",
        confirmText = "Понятно",
        onConfirm = onDismiss,
        onDismissRequest = onDismiss,
        dismissText = "Закрыть"
    ) {

        PolicyLine(
            "Профиль",
            "Имя, возраст, город, заболевания, аллергии и препараты " +
                    "нужны для персональной информации и рекомендаций."
        )

        PolicyLine(
            "Ответы на опросы",
            "Хранятся на устройстве в зашифрованном виде и отправляются " +
                    "в защищённое хранилище, чтобы восстановиться после " +
                    "переустановки."
        )

        PolicyLine(
            "Советчик",
            "История переписки хранится локально; её можно удалить " +
                    "в настройках в любой момент."
        )

        PolicyLine(
            "Рекомендация",
            "Не вводите данные, которые не хотите хранить в приложении: " +
                    "медицинские сведения остаются вашими."
        )
    }
}

@Composable
private fun PolicyLine(title: String, text: String) {

    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {

        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )

        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}


// =====================================================================
// СМЕНА ПАРОЛЯ
// =====================================================================

@Composable
private fun ChangePasswordDialog(
    error: String?,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (currentPassword: String, newPassword: String) -> Unit
) {

    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var repeatPassword by remember { mutableStateOf("") }

    val confirmationError =
        if (repeatPassword.isNotEmpty() && repeatPassword != newPassword) {
            "Пароли не совпадают"
        } else {
            null
        }

    AppDialog(
        icon = Icons.Outlined.Key,
        title = "Пароль аккаунта",
        description = "Это пароль аккаунта — он нужен для входа на другом " +
                "устройстве и для удаления данных. Код для входа " +
                "в приложение меняется в разделе «Защита приложения».",
        error = error ?: confirmationError,
        confirmText = "Сохранить",
        confirmEnabled = currentPassword.isNotEmpty() &&
                newPassword.length >= 8 &&
                newPassword == repeatPassword,
        isLoading = isLoading,
        onConfirm = { onSubmit(currentPassword, newPassword) },
        onDismissRequest = onDismiss
    ) {

        OutlinedTextField(
            value = currentPassword,
            onValueChange = { currentPassword = it },
            label = { Text("Текущий пароль аккаунта") },
            singleLine = true,
            enabled = !isLoading,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = newPassword,
            onValueChange = { newPassword = it },
            label = { Text("Новый пароль") },
            singleLine = true,
            enabled = !isLoading,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = repeatPassword,
            onValueChange = { repeatPassword = it },
            label = { Text("Повторите новый пароль") },
            singleLine = true,
            enabled = !isLoading,
            isError = confirmationError != null,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}


// =====================================================================
// УДАЛЕНИЕ АККАУНТА
// =====================================================================

@Composable
private fun DeleteAccountDialog(
    error: String?,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (password: String) -> Unit
) {

    var password by remember { mutableStateOf("") }

    AppDialog(
        icon = Icons.Outlined.DeleteForever,
        title = "Удалить аккаунт?",
        description = "Будут удалены профиль, медицинские данные, " +
                "ответы на опросы, фото и история Советчика. " +
                "Созданные вами опросы тоже удалятся — с версиями, " +
                "вопросами и картинками. Исключение — опросы, которые " +
                "проходили другие пациенты: их ответы останутся " +
                "в медицинской истории, а сам опрос уйдёт в архив " +
                "без ваших данных. Действие необратимо.",
        error = error,
        confirmText = "Удалить",
        destructive = true,
        confirmEnabled = password.isNotEmpty(),
        isLoading = isLoading,
        onConfirm = { onConfirm(password) },
        onDismissRequest = onDismiss
    ) {

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Пароль аккаунта") },
            singleLine = true,
            enabled = !isLoading,
            isError = error != null,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// =================================================================
// ДИАГНОСТИКА УВЕДОМЛЕНИЙ — СКРЫТЫЙ ЭКРАН (v262)
// =================================================================

/**
 * Диагностика уведомлений: почему не приходит, что включено, что ждёт.
 *
 * Зачем скрытый экран. Раньше всё это лежало в настройках разделом
 * «Уведомления и фон»: разрешение, канал, оптимизация батареи, журнал
 * проверок, «Проверить сейчас» и четыре строки про ошибки. Пациенту эти
 * данные не нужны — они пугали («почему тут про сбои»), а тем, кто
 * действительно разбирается с пропавшими уведомлениями (врач,
 * тестировщик, автор), нужен быстрый доступ с телефона: `logcat` без
 * компьютера не посмотреть.
 *
 * Вход — семь тапов по номеру версии в «О приложении»; приём взят из
 * Android («о телефоне → номер сборки»). Экран открывается поверх
 * настроек, закрывается крестиком или системной «Назад».
 */
@Composable
private fun NotificationDiagnosticsScreen(
    snapshot: NotificationDiagnostics.Snapshot?,
    workState: NotificationDiagnostics.WorkCheckState?,
    manualCheckResult: ManualCheckResult?,
    manualCheckRunning: Boolean,
    autoSendErrors: Boolean,
    onAutoSendErrorsChange: (Boolean) -> Unit,
    onCheckNow: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onSendLog: () -> Unit,
    onClearLog: () -> Unit,
    canRequestPermission: Boolean,
    onClose: () -> Unit
) {

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {

        Column(modifier = Modifier.fillMaxSize()) {

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {

                Column(modifier = Modifier.weight(1f)) {

                    Text(
                        text = "Диагностика уведомлений",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = "Служебный экран. Нужен, только если " +
                                "уведомления не приходят.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(onClick = onClose) {

                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Закрыть",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    horizontal = 20.dp,
                    vertical = 8.dp
                )
            ) {

                item {

                    SettingsSectionCard(
                        title = "Механизмы доставки",
                        icon = Icons.Outlined.NotificationsActive
                    ) {

                        if (snapshot == null) {

                            Text(
                                text = "Диагностика недоступна",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                        } else {

                            SettingsDiagnosticsRow(
                                title = "Разрешение на уведомления",
                                value = NotificationDiagnosticsFormat.permissionLabel(
                                    sdkInt = snapshot.sdkInt,
                                    granted = snapshot.notificationsGranted
                                ),
                                icon = Icons.Outlined.NotificationsNone
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {

                                if (canRequestPermission) {
                                    TextButton(
                                        onClick = onRequestPermission,
                                        contentPadding = PaddingValues(
                                            horizontal = 8.dp,
                                            vertical = 0.dp
                                        ),
                                        modifier = Modifier.height(36.dp)
                                    ) {
                                        Text(
                                            text = "Разрешить уведомления",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                }

                                TextButton(
                                    onClick = onOpenNotificationSettings,
                                    contentPadding = PaddingValues(
                                        horizontal = 8.dp,
                                        vertical = 0.dp
                                    ),
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Text(
                                        text = "Настройки уведомлений",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }

                            SettingsDivider()

                            /*
                             * Канал `survey_assignments_v3` и его важность.
                             * Выключенный канал — самая частая причина
                             * «уведомление не пришло»: разрешение есть, а
                             * система молча выбрасывает сообщение.
                             */
                            SettingsDiagnosticsRow(
                                title = "Канал survey_assignments_v3",
                                value = NotificationDiagnosticsFormat.channelLabel(
                                    enabled = snapshot.channelEnabled,
                                    importance = snapshot.channelImportance
                                ),
                                icon = Icons.Outlined.NotificationsActive
                            )

                            SettingsDivider()

                            SettingsDiagnosticsRow(
                                title = "Оптимизация батареи",
                                value = NotificationDiagnosticsFormat.batteryLabel(
                                    ignoringOptimizations =
                                    snapshot.ignoringBatteryOptimizations
                                ),
                                icon = Icons.Outlined.BatteryAlert
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = onRequestBatteryExemption,
                                    contentPadding = PaddingValues(
                                        horizontal = 8.dp,
                                        vertical = 0.dp
                                    ),
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Text(
                                        text = "Отключить оптимизацию",
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }

                            /*
                             * Предупреждение о включённой оптимизации
                             * батареи (v261). Самая частая причина
                             * «в некоторые дни уведомление не приходит».
                             */
                            NotificationDiagnosticsFormat
                                .batteryWarning(snapshot.ignoringBatteryOptimizations)
                                ?.let { warning ->

                                    Spacer(modifier = Modifier.height(6.dp))

                                    Text(
                                        text = warning,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }

                            Spacer(modifier = Modifier.height(6.dp))

                            Text(
                                text = if (snapshot.huawei) {
                                    NotificationDiagnosticsFormat.HUAWEI_HINT
                                } else {
                                    NotificationDiagnosticsFormat.BATTERY_HINT
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }

                item {

                    SettingsSectionCard(
                        title = "Проверки",
                        icon = Icons.Outlined.AccessTime
                    ) {

                        if (snapshot == null) {

                            Text(
                                text = "Нет данных",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                        } else {

                            SettingsDiagnosticsRow(
                                title = "Последняя проверка назначений",
                                value = NotificationDiagnosticsFormat.lastCheckLabel(
                                    record = snapshot.lastCheck,
                                    now = snapshot.now
                                ),
                                icon = Icons.Outlined.AccessTime
                            )

                            SettingsDivider()

                            SettingsDiagnosticsRow(
                                title = "Следующий запуск проверки",
                                value = NotificationDiagnosticsFormat.nextRunLabel(
                                    workState = workState?.state,
                                    workNextAt = workState?.nextScheduleAt ?: 0L,
                                    alarmAt = snapshot.alarmAt,
                                    morningAt = snapshot.morningAt,
                                    now = snapshot.now
                                ),
                                icon = Icons.Outlined.Alarm
                            )

                            SettingsDivider()

                            SettingsDiagnosticsRow(
                                title = "Последнее уведомление о назначении",
                                value = NotificationDiagnosticsFormat
                                    .lastNotificationLabel(
                                        record = snapshot.lastNotification,
                                        now = snapshot.now
                                    ),
                                icon = Icons.Outlined.NotificationsNone
                            )

                            SettingsDivider()

                            SettingsDiagnosticsRow(
                                title = "Новых назначений в ожидании",
                                value = NotificationDiagnosticsFormat.pendingLabel(
                                    snapshot.pendingAssignments
                                ),
                                icon = Icons.Outlined.Info
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            /*
                             * «Проверить сейчас»: настоящий запрос к
                             * серверу и, если нашлось новое, системное
                             * уведомление. Единственный способ проверить
                             * доставку, не дожидаясь фона.
                             */
                            OutlinedButton(
                                onClick = onCheckNow,
                                enabled = !manualCheckRunning,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text(
                                    text = if (manualCheckRunning) {
                                        "Проверяем…"
                                    } else {
                                        "Проверить сейчас"
                                    },
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }

                            manualCheckResult?.let { result ->

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                    text = NotificationDiagnosticsFormat
                                        .manualResultLabel(result),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (result is ManualCheckResult.Failed) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }

                item {

                    SettingsSectionCard(
                        title = "Отчёты и журнал",
                        icon = Icons.Outlined.BugReport
                    ) {

                        if (BuildConfig.TEST_BUILD) {

                            SettingsTestBuildRow()

                            SettingsDivider()

                            SettingsSwitchRow(
                                title = "Отправлять отчёты об ошибках автоматически",
                                subtitle = if (autoSendErrors) {
                                    "Падения и журнал действий уходят разработчику. " +
                                            "Без имён, почты и ответов"
                                } else {
                                    "Выключено — отчёты остаются на устройстве"
                                },
                                icon = Icons.Outlined.BugReport,
                                checked = autoSendErrors,
                                onCheckedChange = onAutoSendErrorsChange
                            )

                            SettingsDivider()
                        }

                        SettingsClickableRow(
                            title = "Отправить лог",
                            subtitle = "Журнал действий и последнее падение — в «Поделиться»",
                            icon = Icons.Outlined.BugReport,
                            onClick = onSendLog
                        )

                        SettingsDivider()

                        SettingsClickableRow(
                            title = "Очистить лог",
                            subtitle = "Удалить журнал действий с устройства",
                            icon = Icons.Outlined.DeleteOutline,
                            onClick = onClearLog
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}
