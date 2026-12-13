package com.example.healthdiary

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.example.healthdiary.BuildConfig
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.crash.CrashReportCenter
import com.example.healthdiary.core.crash.CrashReportDialog
import com.example.healthdiary.core.navigation.AppNavigation
import com.example.healthdiary.core.security.AppIntegrity
import com.example.healthdiary.core.security.AppLockPolicy
import com.example.healthdiary.core.security.BiometricUnlock
import com.example.healthdiary.core.security.DeviceIntegrity
import com.example.healthdiary.core.security.SecurityPromptPolicy
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.core.ui.AppPrompt
import com.example.healthdiary.core.ui.PromptQueueState
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.core.ui.components.AppLockPinDialog
import com.example.healthdiary.core.ui.components.LocalAppBackgroundProvided
import com.example.healthdiary.core.notifications.ExactAlarmPermission
import com.example.healthdiary.core.notifications.DoctorRequestNotifier
import com.example.healthdiary.core.notifications.NewAssignmentNotifier
import com.example.healthdiary.core.notifications.NotificationGate
import com.example.healthdiary.core.notifications.ReminderSchedulerRefresher
import com.example.healthdiary.core.notifications.SurveyReminderNotifier
import com.example.healthdiary.core.session.Session
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.core.ui.theme.NeuroAppTheme
import com.example.healthdiary.core.ui.theme.navigationBorder
import com.example.healthdiary.core.ui.theme.navigationSurface
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.core.util.rememberKeyboardState
import com.example.healthdiary.di.AppContainer
import com.example.healthdiary.feature.auth.presentation.AuthFlow
import com.example.healthdiary.feature.auth.presentation.lock.AppLockScreen
import com.example.healthdiary.feature.helper.presentation.helper.HelperChromeState
import com.example.healthdiary.feature.helper.presentation.helper.HelperScreen
import com.example.healthdiary.feature.home.presentation.home.HomeScreen
import com.example.healthdiary.feature.onboarding.presentation.OnboardingScreen
import com.example.healthdiary.feature.profile.presentation.profile.ProfileScreen
import com.example.healthdiary.feature.profile.presentation.profile.ProfileViewModel
import com.example.healthdiary.feature.settings.presentation.settings.SettingsScreen
import com.example.healthdiary.feature.settings.presentation.settings.SettingsViewModel
import com.example.healthdiary.feature.statistics.presentation.statistics.StatisticsScreen
import com.example.healthdiary.feature.survey.presentation.survey_session.SurveySessionScreen
import com.example.healthdiary.feature.surveys.domain.AssignmentWatch
import com.example.healthdiary.feature.surveys.presentation.search.SurveySearchScreen
import com.example.healthdiary.feature.surveys.presentation.surveys.SurveysScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    /**
     * Запросы «открыть вкладку «Мои опросы»»: нажатие на уведомление о
     * новом назначении должно открыть приложение сразу на списке
     * опросов. Счётчик, а не флаг: повторное нажатие после того, как
     * пациент уже ушёл с вкладки, снова переключает её.
     */
    private val mySurveysRequests = MutableStateFlow(0L)

    /**
     * Запросы «открыть раздел «Мои врачи»» (v287): нажатие на
     * уведомление о запросе врача. Счётчик, а не флаг, — по той же
     * причине, что и у назначений.
     */
    private val doctorsRequests = MutableStateFlow(0L)

    /**
     * Запрос, по которому нажали «Разрешить» в уведомлении (v287).
     *
     * Экран «Опросы» покажет окно согласия именно по нему, даже если
     * пациент закрывал вопрос в этой сессии.
     */
    private val doctorRequestId = MutableStateFlow<String?>(null)

    /**
     * Льготное окно блокировки для этого запуска.
     *
     * Обычно — [LOCK_TIMEOUT_MS]: вернуться в приложение из соседнего
     * окна можно без кода в течение минуты. На изменённой среде
     * (рут, эмулятор, отладочная сборка, перепакованный APK) окно
     * нулевое: код спрашивается при каждом возврате, потому что именно
     * в этом окне доступ к дневнику мог бы получить другой процесс.
     *
     * Значение вычисляется в [onCreate], до первого кадра: проверка
     * подписи — вызов PackageManager, ему не место в композиции.
     */
    private var lockTimeoutMs: Long = LOCK_TIMEOUT_MS

    override fun onCreate(
        savedInstanceState: Bundle?
    ) {
        super.onCreate(savedInstanceState)

        /*
         * FLAG_SECURE: скриншоты и превью в «Недавних» не должны
         * показывать медицинские данные.
         *
         * Приложение хранит диагнозы, препараты и ответы на опросы;
         * без флага любой, кто получил телефон в руки, видит содержимое
         * последнего экрана в переключателе задач — даже при включённой
         * защите кодом, которая срабатывает только при возврате.
         * Плата — обычный скриншот экрана приложения тоже запрещён;
         * для медицинского дневника это правильный размен (переслать
         * данные пациент по-прежнему может экспортом, а не снимком
         * экрана). Флаг действует на всё окно, включая экран ввода кода.
         */
        /*
         * v261: в ТЕСТОВОЙ сборке (`BuildConfig.TEST_BUILD`) флаг не ставится —
         * тестировщикам нужны скриншоты экранов для отчётов. В обычной сборке
         * защита работает как раньше: снимки и превью в «Недавних» запрещены.
         */
        if (!BuildConfig.TEST_BUILD) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        /*
         * Изменённая среда (рут, эмулятор, отладочная сборка,
         * перепакованный APK) — не повод отказываться работать, но
         * льготного окна в ней нет: код спрашивается при каждом
         * возврате в приложение. Сигнал пишется в logcat без
         * персональных данных (см. [AppIntegrity]).
         */
        val integritySignal = AppIntegrity.problemOrNull(this)

        lockTimeoutMs = if (integritySignal != null || DeviceIntegrity.isModified()) {
            0L
        } else {
            LOCK_TIMEOUT_MS
        }

        consumeOpenMySurveysRequest(intent)
        consumeOpenDoctorsRequest(intent)

        val container = (application as HealthDiaryApp).container

        setContent {

            val session by container.sessionManager.session
                .collectAsStateWithLifecycle()

            val settingsViewModel: SettingsViewModel = viewModel(
                factory = viewModelFactory {
                    SettingsViewModel(
                        settingsRepository = container.settingsRepository,
                        sessionManager = container.sessionManager,
                        authRepository = container.authRepository,
                        chatRepository = container.chatRepository,
                        helperHistoryRepository = container.helperHistoryRepository,
                        reminderScheduler = container.reminderScheduler,
                        accountDeletionService = container.accountDeletionService,
                        appLockPin = container.appLockPin,
                        surveyReminderRepository = container.surveyReminderRepository,
                        /*
                         * Диагностика «Уведомления и фон» (v260):
                         * разрешения, канал, ограничения батареи, журнал
                         * проверок и кнопка «Проверить сейчас».
                         */
                        notificationDiagnostics = container.notificationDiagnostics,
                        manualAssignmentCheck = container::checkAssignmentsNow
                    )
                }
            )

            val settingsState by settingsViewModel.uiState
                .collectAsStateWithLifecycle()

            /*
             * Нажатие на уведомление о новом назначении открывает
             * приложение сразу на «Моих опросах» — и при холодном
             * старте, и поверх уже открытого приложения.
             */
            val mySurveysRequestsState by mySurveysRequests
                .collectAsStateWithLifecycle()

            /*
             * Нажатие на уведомление о запросе врача (v287): раздел
             * «Мои врачи» и, для кнопки «Разрешить», окно согласия по
             * конкретному запросу.
             */
            val doctorsRequestsState by doctorsRequests
                .collectAsStateWithLifecycle()

            val doctorRequestIdState by doctorRequestId
                .collectAsStateWithLifecycle()

            /*
             * После входа/выхода приводим будильники напоминаний
             * в соответствие с настройками и наличием сессии.
             */
            LaunchedEffect(session?.accountId) {
                ReminderSchedulerRefresher.refresh(container)
            }

            /*
             * Разрешения на уведомления и на точные будильники
             * пользователь может выдать в системных настройках, пока
             * приложение в фоне. При возврате сравниваем условия
             * и пересоздаём расписание: без этого будильники,
             * поставленные до разрешения, остались бы неточными
             * (или их не было бы вовсе) до перезапуска приложения.
             */
            var alarmConditions by remember {
                mutableStateOf(ReminderSchedulerRefresher.conditions(container))
            }

            val alarmLifecycleOwner = LocalLifecycleOwner.current

            DisposableEffect(alarmLifecycleOwner, container) {

                val observer = LifecycleEventObserver { _, event ->

                    if (event == Lifecycle.Event.ON_RESUME) {

                        val current =
                            ReminderSchedulerRefresher.conditions(container)

                        if (current != alarmConditions) {
                            alarmConditions = current
                            ReminderSchedulerRefresher.refresh(container)
                        }
                    }
                }

                alarmLifecycleOwner.lifecycle.addObserver(observer)

                onDispose {
                    alarmLifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            NeuroAppTheme(
                darkTheme = settingsState.isDarkTheme,
                fontScale = settingsState.fontSizeScale
            ) {

                val activeSession = session

                /*
                 * Код на холодном старте не спрашиваем, если приложение
                 * недавно уходило в фон или было закрыто: блокировка
                 * срабатывает только по таймауту (LOCK_TIMEOUT_MS).
                 */
                var unlocked by rememberSaveable(activeSession?.accountId) {
                    mutableStateOf(!isLockTimeoutExceeded(container, lockTimeoutMs))
                }

                /*
                 * Если защиту только что включили в настройках,
                 * не запираем пользователя сразу: он и так внутри
                 * приложения. Блокировка начнёт действовать при
                 * следующем уходе в фон.
                 */
                var protectionWasEnabled by remember {
                    mutableStateOf(settingsState.appProtectionEnabled)
                }

                LaunchedEffect(settingsState.appProtectionEnabled) {

                    val enabledNow = settingsState.appProtectionEnabled

                    if (enabledNow && !protectionWasEnabled) {
                        unlocked = true
                    }

                    protectionWasEnabled = enabledNow
                }

                /*
                 * Защита без кода — не защита.
                 *
                 * Флаг `appLockEnabled` мог остаться в prefs от старой
                 * версии (тогда блокировка работала по паролю аккаунта)
                 * или от неудачной установки кода. Если кода нет, а флаг
                 * есть, приложение и не блокировалось, и не предлагало
                 * установить код — потому что считало защиту включённой.
                 * Здесь это состояние приводится в порядок: защита
                 * выключается, и предложение кода снова появляется.
                 */
                LaunchedEffect(session?.accountId, settingsState.appProtectionEnabled) {
                    if (
                        session != null &&
                        settingsState.appProtectionEnabled &&
                        !container.appLockPin.isConfigured()
                    ) {
                        settingsViewModel.disableAppLock()
                    }
                }

                /*
                 * Блокировка — по таймауту, а не мгновенно.
                 *
                 * При уходе в фон запоминаем время, но НЕ запираем
                 * сразу: быстрое переключение в другое приложение
                 * и обратно не должно требовать код. Код появится,
                 * только если в фоне приложение провело дольше
                 * LOCK_TIMEOUT_MS (или процесс был убит и с момента
                 * разблокировки прошло больше того же окна).
                 */
                val lifecycleOwner = LocalLifecycleOwner.current

                DisposableEffect(
                    lifecycleOwner,
                    settingsState.appProtectionEnabled
                ) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {

                            Lifecycle.Event.ON_STOP -> {
                                container.preferences.backgroundedAt =
                                    System.currentTimeMillis()
                            }

                            Lifecycle.Event.ON_START -> {
                                if (
                                    settingsState.appProtectionEnabled &&
                                    isLockTimeoutExceeded(container, lockTimeoutMs)
                                ) {
                                    unlocked = false
                                }
                            }

                            else -> Unit
                        }
                    }

                    lifecycleOwner.lifecycle.addObserver(observer)

                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                /*
                 * Экран приложения выбираем один раз и переключаем
                 * через Crossfade: вход, блокировка и основное
                 * приложение сменяют друг друга плавно, а не рывком.
                 *
                 * Сессия лежит прямо в состоянии экрана: во время
                 * анимации ухода старый экран рисуется с тем же
                 * пользователем, а не пустеет.
                 */
                val sessionNow = activeSession

                /*
                 * Онбординг — один раз на аккаунт.
                 *
                 * Пока отметки нет, вместо Главной показывается один
                 * шаг «О себе». Флаг лежит в prefs (см. `OnboardingFlags`)
                 * и переживает перезапуск, а при смене аккаунта читается
                 * заново — поэтому на другом профиле того же телефона
                 * он появится, если он его ещё не проходил.
                 *
                 * После переустановки приложения отметки нет, но данные
                 * профиля остались на сервере: экран онбординга сначала
                 * проверяет профиль (`OnboardingStartup`) и, если в нём
                 * уже есть имя и фамилия, закрывается сам, не спрашивая
                 * ничего заново.
                 *
                 * Инструкция «Как пользоваться» после регистрации не
                 * показывается: она открывается из настроек.
                 *
                 * Существующие аккаунты отмечены при запуске
                 * (`AppContainer.markLegacyAccounts`).
                 */
                var onboardingDone by remember(sessionNow?.accountId) {
                    mutableStateOf(
                        sessionNow == null ||
                                container.onboardingFlags.isCompleted(
                                    sessionNow.accountId
                                )
                    )
                }

                /*
                 * ── Очередь всплывающих окон ────────────────────────
                 *
                 * Раньше каждое окно решало само, показываться ли, и
                 * после онбординга они накладывались: «Установить
                 * код-пароль?» открывался поверх окна «Вам назначен
                 * опрос», а сверху успевало всплыть предложение точных
                 * напоминаний.
                 *
                 * Теперь у окон один слот и один порядок
                 * ([com.example.healthdiary.core.ui.PromptQueue]):
                 *
                 *   1. онбординг (отдельный экран),
                 *   2. предложение код-пароля (`ProtectionOffer`),
                 *   3. точные напоминания (`ExactAlarmOffer`),
                 *   4. «Вам назначен опрос» (`MySurveysScreen`),
                 *   5. вопрос о напоминании по опросу (там же).
                 *
                 * Пока окно открыто, следующее не появляется: оно ждёт
                 * в очереди до ответа на текущее. Окна вкладки «Мои
                 * опросы» заявляют себя сами через пропсы
                 * (`onPromptAvailable` / `onPromptClosed`).
                 *
                 * Очередь сбрасывается при смене аккаунта: у нового
                 * пользователя свои отметки «уже предлагали», а
                 * повторно показанные окна — это ровно тот баг, из-за
                 * которого очередь и понадобилась.
                 */
                val prompts = remember(sessionNow?.accountId) {
                    PromptQueueState()
                }

                /*
                 * Онбординг — первое окно очереди. Он занимает слот,
                 * пока идёт, поэтому остальные окна даже не заявляются:
                 * окна-предложения получают `session = null`, пока
                 * `onboardingDone` ложно.
                 */
                LaunchedEffect(sessionNow?.accountId, onboardingDone) {
                    if (onboardingDone) {
                        prompts.close(AppPrompt.ONBOARDING)
                    } else {
                        prompts.offer(AppPrompt.ONBOARDING)
                    }
                }

                val appScreen: AppScreen = when {

                    sessionNow == null -> AppScreen.Auth

                    /*
                     * Защита действует, если её включили и код задан:
                     * код обязателен, отпечаток — только дополнительный
                     * способ. По умолчанию защиты нет.
                     */
                    settingsState.appProtectionEnabled &&
                            !unlocked &&
                            container.appLockPin.isConfigured() ->
                        AppScreen.Lock(sessionNow)

                    /*
                     * Новый пользователь: сначала знакомство и
                     * инструкция, потом Главная — а не пустой экран и
                     * разбросанные подсказки.
                     */
                    !onboardingDone -> AppScreen.Onboarding(sessionNow)

                    else -> AppScreen.Main(sessionNow)
                }

                /*
                 * Журнал действий: какой большой экран открыт. Короткая
                 * техническая метка, без аккаунта и содержимого.
                 */
                LaunchedEffect(appScreen) {
                    Breadcrumbs.event(
                        name = when (appScreen) {
                            AppScreen.Auth -> "screen:auth"
                            is AppScreen.Lock -> "screen:lock"
                            is AppScreen.Onboarding -> "screen:onboarding"
                            is AppScreen.Main -> "screen:main"
                        }
                    )
                }

                Crossfade(
                    targetState = appScreen,
                    animationSpec = tween(durationMillis = 220),
                    label = "appScreen"
                ) { screen ->

                    when (screen) {

                        is AppScreen.Auth -> AuthFlow(container = container)

                        is AppScreen.Onboarding -> OnboardingScreen(
                            accountId = screen.session.accountId,
                            saver = container.onboardingSaver,
                            /* Нужен ли шаг: отметка или профиль с сервера. */
                            startup = container.onboardingStartup,
                            /*
                             * Имя для предзаполнения: у только что
                             * зарегистрированного пользователя профиль
                             * ещё пуст, а имя он уже вводил.
                             */
                            fallbackDisplayName = screen.session.displayName,
                            /* «О себе» записан — просим синхронизацию. */
                            onProfileSaved = {
                                container.syncCoordinator.syncNow()
                            },
                            onFinished = { onboardingDone = true }
                        )

                        is AppScreen.Lock -> AppLockScreen(
                            session = screen.session,
                            pinManager = container.appLockPin,
                            appLockGuard = container.appLockGuard,
                            biometricEnabled = settingsState.biometricUnlockEnabled,
                            onVerifyPassword = { password ->
                                container.authRepository.verifyPassword(
                                    accountId = screen.session.accountId,
                                    password = password
                                )
                            },
                            onResetProtection = {
                                settingsViewModel.disableAppLock()
                            },
                            onUnlocked = {
                                container.preferences.backgroundedAt =
                                    System.currentTimeMillis()
                                unlocked = true
                            },
                            onSignOut = { settingsViewModel.signOut() }
                        )

                        is AppScreen.Main -> MainApp(
                            container = container,
                            session = screen.session,
                            settingsViewModel = settingsViewModel,
                            mySurveysRequests = mySurveysRequestsState,
                            /* v287: уведомление о запросе врача. */
                            doctorsRequests = doctorsRequestsState,
                            doctorRequestId = doctorRequestIdState,
                            /*
                             * Очередь окон: вкладка «Мои опросы» узнаёт,
                             * какое из её окон разрешено, и сообщает
                             * очереди о своих заявках и ответах.
                             */
                            activePrompt = prompts.active,
                            onPromptAvailable = { prompt, available ->
                                prompts.offer(prompt, available)
                            },
                            onPromptClosed = { prompt ->
                                prompts.close(prompt, repeatable = true)
                            },
                            /*
                             * «Сессия истекла» → баннер на Главной →
                             * этот колбэк: выходим локально и открываем
                             * вход. Ответы в очереди остаются.
                             */
                            onReauthenticate = { settingsViewModel.signOut() }
                        )
                    }
                }

                /*
                 * После входа: предлагаем поставить защиту кодом.
                 *
                 * Защита не включается сама — только по выбору
                 * пользователя, и сразу с выбором способа: код или
                 * отпечаток. Отметка «уже предлагали» хранится на
                 * аккаунт (v175): раньше она была одна на устройство,
                 * и новый пользователь на том же телефоне окна не
                 * видел вовсе.
                 *
                 * Пока идёт онбординг, окна-предложения не показываются:
                 * поверх «О себе» диалог «Установить код-пароль?»
                 * читался бы как сбой.
                 */
                val offerSession = if (onboardingDone) activeSession else null

                /*
                 * Какое окно показывает очередь прямо сейчас. Само окно
                 * решение не принимает: `active` — это разрешение
                 * показаться, выданное очередью.
                 */
                val shownPrompt = prompts.active

                /*
                 * «Окна очереди»: какое из всплывающих окон показано.
                 * Если окна накладываются друг на друга или пропадают,
                 * по журналу видно, какое из них заняло слот.
                 */
                LaunchedEffect(shownPrompt) {
                    Breadcrumbs.event(
                        name = "prompt:show",
                        detail = shownPrompt?.name?.lowercase() ?: "none"
                    )
                }

                ProtectionOffer(
                    session = offerSession,
                    pinConfigured = container.appLockPin.isConfigured(),
                    active = shownPrompt == AppPrompt.SECURITY_CODE,
                    preferences = container.preferences,
                    settingsViewModel = settingsViewModel,
                    onAvailable = { available ->
                        prompts.offer(AppPrompt.SECURITY_CODE, available)
                    },
                    onClosed = {
                        prompts.close(AppPrompt.SECURITY_CODE)
                    }
                )

                /*
                 * Одноразовое предложение разрешить точные напоминания.
                 * Без него Android ставит неточный будильник и может
                 * задержать его на час и больше — именно из-за этого
                 * кажется, что «приложение не отправляет уведомления,
                 * когда закрыто».
                 */
                ExactAlarmOffer(
                    session = offerSession,
                    remindersEnabled = settingsState.remindersEnabled,
                    active = shownPrompt == AppPrompt.EXACT_ALARM,
                    preferences = container.preferences,
                    onAvailable = { available ->
                        prompts.offer(AppPrompt.EXACT_ALARM, available)
                    },
                    onClosed = {
                        prompts.close(AppPrompt.EXACT_ALARM)
                    }
                )
            }
        }
    }

    /**
     * Приложение уже открыто, а нажали уведомление о новом назначении:
     * система не пересоздаёт Activity, поэтому extra разбираем здесь.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenMySurveysRequest(intent)
        consumeOpenDoctorsRequest(intent)
    }

    /**
     * Extra уведомления о новом назначении: переключаем вкладку на
     * «Мои опросы» (см. [NewAssignmentNotifier]).
     */
    private fun consumeOpenMySurveysRequest(intent: Intent?) {

        val requested = intent
            ?.getBooleanExtra(NewAssignmentNotifier.EXTRA_OPEN_MY_SURVEYS, false)
            ?: false

        if (!requested) return

        intent?.removeExtra(NewAssignmentNotifier.EXTRA_OPEN_MY_SURVEYS)

        mySurveysRequests.value = mySurveysRequests.value + 1
    }

    /**
     * Extra уведомления о запросе врача: открываем раздел «Мои врачи»
     * и, если нажали «Разрешить», окно согласия по конкретному запросу
     * (см. [DoctorRequestNotifier]).
     *
     * Обе кнопки ведут в приложение, а не подтверждают доступ из
     * шторки: подтверждение — два шага с предупреждением о том, что
     * увидит врач.
     */
    private fun consumeOpenDoctorsRequest(intent: Intent?) {

        val requested = intent
            ?.getBooleanExtra(DoctorRequestNotifier.EXTRA_OPEN_DOCTORS, false)
            ?: false

        val requestId = intent
            ?.getStringExtra(DoctorRequestNotifier.EXTRA_DOCTOR_REQUEST)
            ?.takeIf { it.isNotBlank() }

        if (!requested && requestId == null) return

        intent?.removeExtra(DoctorRequestNotifier.EXTRA_OPEN_DOCTORS)
        intent?.removeExtra(DoctorRequestNotifier.EXTRA_DOCTOR_REQUEST)

        doctorRequestId.value = requestId
        doctorsRequests.value = doctorsRequests.value + 1
    }
}


@Composable
fun MainApp(
    container: AppContainer,
    session: Session,
    settingsViewModel: SettingsViewModel,
    /** Сессия истекла: выйти и показать экран входа. */
    onReauthenticate: () -> Unit = {},
    /**
     * Сколько раз просили открыть «Мои опросы» (нажатие на уведомление
     * о новом назначении). Счётчик, а не флаг: повторное нажатие
     * должно снова переключить вкладку.
     */
    mySurveysRequests: Long = 0L,
    /**
     * Сколько раз просили открыть «Мои врачи» (нажатие на уведомление
     * о запросе врача, v287).
     */
    doctorsRequests: Long = 0L,
    /** Запрос, по которому нажали «Разрешить» в уведомлении (v287). */
    doctorRequestId: String? = null,
    /**
     * Какое окно очереди разрешено показывать сейчас
     * ([com.example.healthdiary.core.ui.PromptQueue.next]).
     *
     * Диалоги вкладки «Мои опросы» смотрят на этот флаг: пока очередь
     * занята онбордингом, кодом-паролем или точными напоминаниями,
     * свои окна они не показывают — иначе окна накладывались бы
     * друг на друга.
     */
    activePrompt: AppPrompt? = null,
    /** Вкладка заявляет окно в очередь (`available = false` — снимает). */
    onPromptAvailable: (AppPrompt, Boolean) -> Unit = { _, _ -> },
    /** Окно вкладки закрыто ответом — очередь двигается дальше. */
    onPromptClosed: (AppPrompt) -> Unit = {}
) {

    /*
     * Опрос открывается ПОВЕРХ вкладок, а не отдельным маршрутом
     * навигации.
     *
     * Раньше NavHost при переходе уничтожал pager вместе с пятью
     * составленными вкладками, а при закрытии опроса составлял их
     * заново — это и давало рывок на открытии/закрытии. Теперь
     * pager продолжает жить, а сверху плавно появляется опрос.
     */
    var openSurveyId by rememberSaveable { mutableStateOf<String?>(null) }

    /*
     * Что рисовать в оверлее. Нужно отдельно от openSurveyId:
     * при закрытии опрос должен доиграть анимацию ухода, поэтому
     * содержимое держим ещё ~160 мс. Открытие задаёт оба значения
     * сразу — иначе первый кадр анимации был бы пустым.
     */
    var displayedSurveyId by remember { mutableStateOf<String?>(null) }

    /*
     * Поиск опросов живёт рядом с прохождением: это такой же оверлей
     * поверх вкладок. Одновременно открыт может быть только один
     * оверлей — поиск открывается со вкладки «Мои опросы», а она под
     * прохождением недоступна. Код доступа вводится диалогом прямо на
     * вкладке/в поиске (v178): отдельное состояние в MainActivity ему
     * больше не нужно.
     */
    var showSearch by rememberSaveable { mutableStateOf(false) }

    /*
     * Полноэкранный оверлей (прохождение или поиск) прячет вкладки и
     * нижнюю панель.
     */
    val fullOverlay = openSurveyId != null || showSearch

    LaunchedEffect(openSurveyId) {

        if (openSurveyId == null) {

            delay(EXIT_ANIMATION_MS.toLong())
            displayedSurveyId = null
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {

        MainPagerScreen(
            container = container,
            session = session,
            settingsViewModel = settingsViewModel,
            onReauthenticate = onReauthenticate,
            onSurveyClick = { surveyId ->
                Breadcrumbs.event("action:open_survey")
                Breadcrumbs.event("screen:survey")
                displayedSurveyId = surveyId
                openSurveyId = surveyId
            },
            onOpenSearch = {
                Breadcrumbs.event("action:open_search")
                Breadcrumbs.event("screen:search")
                showSearch = true
            },
            mySurveysRequests = mySurveysRequests,
            doctorsRequests = doctorsRequests,
            doctorRequestId = doctorRequestId,
            covered = fullOverlay,
            /*
             * Пока экран прохождения или поиск накрывает вкладки, свайп
             * по нему не должен листать невидимый pager: иначе
             * страница молча менялась бы под оверлеем.
             */
            pagerScrollEnabled = !fullOverlay,
            activePrompt = activePrompt,
            onPromptAvailable = onPromptAvailable,
            onPromptClosed = onPromptClosed
        )

        if (openSurveyId != null) {
            BackHandler { openSurveyId = null }
        }

        if (showSearch) {
            BackHandler { showSearch = false }
        }

        AnimatedVisibility(
            visible = openSurveyId != null,
            enter = fadeIn(
                animationSpec = tween(durationMillis = 180)
            ) + slideInVertically(
                animationSpec = tween(durationMillis = 220),
                initialOffsetY = { height -> height / 12 }
            ),
            exit = fadeOut(
                animationSpec = tween(durationMillis = EXIT_ANIMATION_MS)
            )
        ) {

            displayedSurveyId?.let { surveyId ->

                SurveySessionScreen(
                    sessionId = surveyId,
                    accountId = session.accountId,
                    surveyRepository = container.surveyRepository,
                    syncCoordinator = container.syncCoordinator,
                    loadQuestionImage = container.questionImageLoader::load,
                    onFinish = { openSurveyId = null }
                )
            }
        }

        /*
         * Поиск опросов: те же анимации, что у экрана прохождения —
         * оверлей не должен «щёлкать».
         */
        AnimatedVisibility(
            visible = showSearch,
            enter = fadeIn(
                animationSpec = tween(durationMillis = 180)
            ) + slideInVertically(
                animationSpec = tween(durationMillis = 220),
                initialOffsetY = { height -> height / 12 }
            ),
            exit = fadeOut(
                animationSpec = tween(durationMillis = EXIT_ANIMATION_MS)
            )
        ) {

            SurveySearchScreen(
                accountId = session.accountId,
                surveyRepository = container.surveyRepository,
                onClose = { showSearch = false }
            )
        }
    }

    /*
     * Android 13+ без разрешения на уведомления молча не покажет ни
     * напоминание, ни сообщение «Вам назначен опрос». Спрашиваем один
     * раз при первом запуске — до этого пациент ничего не терял, но и
     * не знал, что уведомления вообще возможны. Повторно разрешение
     * можно выдать в настройках приложения.
     */
    NotificationPermissionPrompt(preferences = container.preferences)

    /*
     * Отчёт о прошлом падении. Показывается один раз за запуск после
     * онбординга — на Главной, когда слот всплывающих окон свободен
     * (`activePrompt == null`): иначе окно отчёта наложилось бы на
     * «Установить код-пароль?» или «Вам назначен опрос».
     */
    CrashReportPromptHost(activePrompt = activePrompt)
}

/**
 * Окно «Приложение закрылось в прошлый раз» и его отправка.
 *
 * Текст отчёта читается один раз при появлении экрана, а не на каждую
 * перерисовку: он лежит в `filesDir/crash/last_crash.txt` и за сессию
 * не меняется.
 *
 * Кнопки:
 *  • «Отправить отчёт» — системное «Поделиться» с текстом отчёта,
 *    затем файл удаляется: отправленное падение больше не всплывает;
 *  • «Не сейчас» — файл остаётся, но в этом запуске окно больше не
 *    показывается (следующий запуск спросит снова).
 *
 * Если окно выбора приложений не открылось (на прошивке нет ни одного
 * мессенджера/почты), файл не удаляется: отчёт ещё пригодится, и
 * потерять его из-за неудачного вызова `startActivity` нельзя.
 *
 * @param activePrompt окно, которое сейчас занимает слот всплывающих
 *        окон (`null` — слот свободен)
 */
@Composable
private fun CrashReportPromptHost(activePrompt: AppPrompt?) {

    val context = LocalContext.current

    var report by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        report = CrashReportCenter.pendingReport()
    }

    /*
     * Слот занят другим окном — ждём. Текст отчёта уже прочитан и
     * лежит в состоянии: как только окно на Главной освободится, оно
     * появится без повторного чтения файла.
     */
    if (activePrompt != null) return

    val text = report ?: return

    CrashReportDialog(
        onSend = {
            Breadcrumbs.event("action:send_crash_report")

            if (CrashReportCenter.share(context, text)) {
                CrashReportCenter.markSent()
            } else {
                CrashReportCenter.postpone()
            }
            report = null
        },
        onDismiss = {
            CrashReportCenter.postpone()
            report = null
        }
    )
}

/**
 * Запрос разрешения на уведомления (Android 13+).
 *
 * Без этого разрешения система молча выбрасывает **все** уведомления
 * приложения: и напоминания, и «Вам назначен опрос». Именно поэтому
 * пациент видел диалог в приложении, но не получал уведомление, когда
 * приложение было закрыто — а выяснить причину было неоткуда, отказ
 * нигде не показывался.
 *
 * Запрос повторяется **не чаще раза в неделю**: один случайный «Не
 * разрешать» не должен отключать уведомления навсегда, но и системный
 * диалог на каждом запуске раздражает. Та же политика, что у
 * предложения точных будильников (`ExactAlarmOffer`). Если разрешение
 * уже выдано — не спрашиваем вовсе; отзыв лечится в настройках
 * приложения, где есть свой переключатель напоминаний.
 */
@Composable
private fun NotificationPermissionPrompt(preferences: PreferencesStore) {

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

    val context = LocalContext.current

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        preferences.notificationsPermissionRequested = true
        preferences.notificationsPermissionAskedAt = System.currentTimeMillis()
    }

    /*
     * Один запрос за запуск приложения: системный диалог отменяет
     * жизнь Activity, и повторный `launch` из того же состава выглядел
     * бы как зависание.
     */
    var askedThisLaunch by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {

        fun maybeAsk() {

            if (askedThisLaunch) return

            if (SurveyReminderNotifier.canPostNotifications(context)) return

            val now = System.currentTimeMillis()

            val lastAsked = preferences.notificationsPermissionAskedAt

            if (lastAsked > 0L && now - lastAsked < PERMISSION_PROMPT_REPEAT_MS) {
                return
            }

            askedThisLaunch = true

            preferences.notificationsPermissionAskedAt = now

            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) maybeAsk()
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        /* Первый кадр экрана — тоже повод спросить, не дожидаясь resume. */
        maybeAsk()

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
}

/**
 * Как часто повторять запрос разрешения на уведомления, если его так и
 * не выдали. Неделя — чтобы не превращаться в системный диалог на
 * каждом запуске, но и не терять вопрос навсегда.
 */
private const val PERMISSION_PROMPT_REPEAT_MS = 7L * 24L * 60L * 60L * 1000L

/** Сколько длится анимация закрытия опроса. */
private const val EXIT_ANIMATION_MS = 160

/**
 * Длительность скрытия/появления нижней панели вкладок (v289).
 *
 * 230 мс — в диапазоне 200–250 мс: панель успевает «уехать» и вернуться,
 * но не задерживает чтение переписки в Советчике. Раньше сдвиг был на
 * половину высоты (`slideInVertically { height / 2 }`) и стартовал с
 * середины панели — это читалось как рывок: видимая часть появлялась
 * сразу на половине, а вторая «догоняла».
 */
private const val NAV_BAR_ANIMATION_MS = 230

/** Вкладка «Мои опросы» в pager'е (см. [MainPagerScreen]). */
private const val MY_SURVEYS_PAGE = 3

/** Вкладка «Советчик» в pager'е (см. [MainPagerScreen]). */
private const val HELPER_PAGE = 2

/**
 * Пауза перед прогревом вкладок. Прогрев составляется на главном
 * потоке, и если запустить его сразу после разблокировки, ввод кода
 * или отпечатка ощущается как подвисание.
 */
private const val WARM_UP_DELAY_MS = 400

/**
 * Льготное окно: если с последней разблокировки (или ухода в фон)
 * прошло меньше этого времени, код приложения не спрашиваем.
 */
private const val LOCK_TIMEOUT_MS = 60_000L

/**
 * Как часто повторять предложение точных будильников, если его
 * закрыли, а разрешение так и не выдали. Неделя — чтобы не
 * превращаться в ежедневный баннер, но и не терять вопрос навсегда.
 */
private const val EXACT_ALARM_PROMPT_REPEAT_MS = 7L * 24L * 60L * 60L * 1000L


@Composable
private fun MainPagerScreen(
    container: AppContainer,
    session: Session,
    settingsViewModel: SettingsViewModel,
    /** Сессия истекла: выйти и показать экран входа. */
    onReauthenticate: () -> Unit = {},
    onSurveyClick: (String) -> Unit,
    /** Открыть поиск опросов (оверлей поверх вкладок). */
    onOpenSearch: () -> Unit = {},
    /** Пришли открыть «Мои опросы» (нажатие на уведомление). */
    mySurveysRequests: Long = 0L,
    /** Пришли открыть «Мои врачи» (уведомление о запросе врача, v287). */
    doctorsRequests: Long = 0L,
    /** Запрос, по которому нажали «Разрешить» в уведомлении (v287). */
    doctorRequestId: String? = null,
    /**
     * true, когда поверх вкладок открыт опрос. Вкладки остаются
     * в композиции (их состояние не теряется), но не рисуются —
     * иначе каждый кадр опроса тратился бы на скрытый экран.
     */
    covered: Boolean = false,
    /** Можно ли листать вкладки свайпом. */
    pagerScrollEnabled: Boolean = true,
    /** Какое окно очереди разрешено показывать (см. [MainApp]). */
    activePrompt: AppPrompt? = null,
    /** Вкладка «Мои опросы» заявляет своё окно в очередь. */
    onPromptAvailable: (AppPrompt, Boolean) -> Unit = { _, _ -> },
    /** Окно вкладки закрыто ответом. */
    onPromptClosed: (AppPrompt) -> Unit = {}
) {

    val screens =
        listOf(
            AppNavigation.Screen.Home,
            AppNavigation.Screen.Statistics,
            AppNavigation.Screen.Helper,
            /*
             * «Мои опросы» — между «Советчиком» и «Профилем»: сюда
             * переехали поиск и ввод кода, а Главная осталась про
             * «сегодня/просрочено».
             */
            AppNavigation.Screen.MySurveys,
            AppNavigation.Screen.Profile,
            AppNavigation.Screen.Settings
        )

    /*
     * Один ProfileViewModel используется
     * одновременно Главной и Профилем.
     */
    val profileViewModel: ProfileViewModel = viewModel(
        key = "profile_${session.accountId}",
        factory = viewModelFactory {
            ProfileViewModel(
                accountId = session.accountId,
                profileRepository = container.profileRepository,
                syncCoordinator = container.syncCoordinator,
                fallbackDisplayName = session.displayName
            )
        }
    )

    val pagerState =
        rememberPagerState(
            /*
             * Холодный старт по уведомлению о новом назначении или
             * запросе врача: сразу показываем «Опросы», а не Главную.
             */
            initialPage = if (mySurveysRequests > 0L || doctorsRequests > 0L) {
                MY_SURVEYS_PAGE
            } else {
                0
            },
            pageCount = {
                screens.size
            }
        )

    val scope = rememberCoroutineScope()

    /*
     * Журнал вкладок: короткая метка текущей вкладки. Свайп между
     * вкладками тоже переключает `currentPage`, поэтому ловится и он.
     */
    LaunchedEffect(pagerState.currentPage) {
        screens.getOrNull(pagerState.currentPage)?.let { screen ->
            Breadcrumbs.event("screen:${screen.route.replace('-', '_')}")
        }
    }

    /*
     * Уведомление нажали, когда приложение уже было открыто: pager
     * остался на прежней вкладке, поэтому переключаем её вручную.
     * Тот же путь использует кнопка «Открыть» в диалоге нового
     * назначения.
     *
     * v287: то же для уведомления о запросе врача — раздел «Мои
     * врачи» живёт на этой же вкладке «Опросы».
     */
    LaunchedEffect(mySurveysRequests, doctorsRequests) {

        if (mySurveysRequests <= 0L && doctorsRequests <= 0L) return@LaunchedEffect

        pagerState.animateScrollToPage(
            page = MY_SURVEYS_PAGE,
            animationSpec = tween(
                durationMillis = 380,
                easing = FastOutSlowInEasing
            )
        )
    }

    /*
     * Переход «сквозь» несколько вкладок маскируем затемнением:
     * плавно накрываем контент фоном, мгновенно переносим pager
     * и снова проявляем. В отличие от прозрачности самого pager'а
     * это не требует отдельного графического слоя на весь экран,
     * поэтому обычные свайпы идут без лишней перерисовки.
     */
    val pagerScrim = remember { Animatable(0f) }

    /*
     * Кегль подписей нижней панели.
     *
     * Шесть вкладок делят ширину экрана поровну, и `labelSmall`
     * (12 sp с v227) помещается не всегда: «Мои опросы» занимают
     * около 69 dp, а пункт на 360 dp-экране — 60 dp. Поэтому размер
     * выбирается по факту, а не на глаз: самая длинная подпись
     * меряется шрифтом темы (с учётом системного и приложенческого
     * масштаба), и если она не влезает в пункт, панель возвращается
     * к прежним 10 sp. Так подписи не обрезаются многоточием ни на
     * узких экранах, ни при увеличенном масштабе шрифта.
     */
    val navLabelStyle = navigationLabelStyle(
        labels = screens.map { it.label }
    )

    /*
     * Прогрев вкладок.
     *
     * Самая заметная причина подтормаживания свайпа — составление
     * новой вкладки прямо во время движения. Сразу после запуска
     * (когда первый кадр уже показан) включаем полноценный прогрев:
     * все шесть экранов составляются в фоне, и дальше свайп — это
     * только сдвиг уже готовых страниц.
     */
    var warmAllTabs by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {

        /*
         * Даём отрисоваться первому кадру и небольшой паузе — чтобы
         * прогрев вкладок не совпал с моментом разблокировки: именно
         * там пользователь чувствовал подвисание сразу после ввода
         * кода или отпечатка. Прогрев тяжёлый, но делать его лучше
         * чуть позже, когда экран уже отрисован.
         */
        withFrameNanos { }
        withFrameNanos { }
        delay(WARM_UP_DELAY_MS.toLong())
        warmAllTabs = true
    }

    val isKeyboardOpen by
    rememberKeyboardState()

    /*
     * Панель, которой управляет вкладка Советчика (v262): там она
     * скрывается при чтении старой переписки и при открытом полном
     * ответе. Состояние одно на оболочку и на вкладку — иначе вкладка
     * и `Scaffold` расходились бы в том, видна панель или нет.
     */
    val helperChrome = remember { HelperChromeState() }

    /*
     * Вернулись на любую вкладку (в том числе в Советчик) — панель
     * показываем. Иначе из Советчика со спрятанной панелью нельзя было
     * бы уйти никуда, кроме свайпа.
     */
    LaunchedEffect(pagerState.currentPage) {
        helperChrome.showNavigation()
    }

    /*
     * Индикатор непросмотренных назначений (v262).
     *
     * Число пишет фоновое уведомление о назначении; открытие «Моих
     * опросов» его сбрасывает — пациент как раз посмотрел, что пришло.
     * Читается при каждой смене вкладки: уведомление могло прийти, пока
     * приложение было свёрнуто.
     */
    var unreadAssignments by remember { mutableIntStateOf(0) }

    LaunchedEffect(pagerState.currentPage) {

        if (pagerState.currentPage == MY_SURVEYS_PAGE) {
            NotificationGate.clearUnreadAssignments(container.appContext)
            unreadAssignments = 0
        } else {
            unreadAssignments =
                NotificationGate.unreadAssignments(container.appContext)
        }
    }

    Scaffold(
        containerColor =
            MaterialTheme
                .colorScheme
                .background,

        bottomBar = {

            /*
             * Нижняя панель скрывается, когда открыта клавиатура, когда
             * поверх вкладок открыт опрос и когда вкладка Советчика
             * просит освободить место (см. [HelperChromeState]).
             *
             * v289: панель больше не исчезает одним кадром. Раньше
             * `if (!isKeyboardOpen && !covered)` убирал её из композиции
             * целиком — на открытии клавиатуры и на первом кадре после
             * прокрутки переписки она пропадала рывком. Теперь
             * `AnimatedVisibility` в дереве всегда, а видимость — одно
             * выражение, поэтому любая причина скрытия анимируется
             * одинаково: высота (expand/shrink от нижнего края) плюс
             * растворение, 230 мс.
             *
             * Анимация высоты, а не сдвига: `Scaffold` сам забирает
             * освободившееся место, и переписка получает его без второй
             * раскладки. Сдвиг на половину высоты (как было) показывал
             * половину панели сразу — это и было «резко».
             *
             * Вводу не мешает: поле ввода живёт в самой вкладке, а не в
             * панели, поэтому во время анимации курсор и строка ввода не
             * переезжают.
             */
            AnimatedVisibility(
                visible = !isKeyboardOpen &&
                        !covered &&
                        !(pagerState.currentPage == HELPER_PAGE &&
                                helperChrome.navigationHidden),
                enter = fadeIn(
                    animationSpec = tween(durationMillis = 180)
                ) + expandVertically(
                    animationSpec = tween(
                        durationMillis = NAV_BAR_ANIMATION_MS,
                        easing = FastOutSlowInEasing
                    ),
                    expandFrom = Alignment.Bottom
                ),
                exit = fadeOut(
                    animationSpec = tween(durationMillis = 160)
                ) + shrinkVertically(
                    animationSpec = tween(
                        durationMillis = NAV_BAR_ANIMATION_MS,
                        easing = FastOutSlowInEasing
                    ),
                    shrinkTowards = Alignment.Bottom
                )
            ) {

                Surface(
                    shape =
                        RoundedCornerShape(
                            topStart = 26.dp,
                            topEnd = 26.dp
                        ),

                    color = navigationSurface(),

                    tonalElevation = 0.dp
                ) {

                    Column {

                        /*
                         * Тонкая линия над панелью вместо тени: на
                         * макете панель отделена линией, а тень
                         * давала грязноватую полосу на кремовом фоне.
                         */
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(navigationBorder())
                        )

                        NavigationBar(
                            containerColor = navigationSurface()
                        ) {

                        screens.forEachIndexed {
                                index,
                                screen ->

                            NavigationBarItem(

                                selected =
                                    pagerState
                                        .currentPage ==
                                            index,

                                onClick = {

                                    scope.launch {

                                        val distance =
                                            kotlin.math.abs(index - pagerState.currentPage)

                                        if (distance > 1) {

                                            /*
                                             * Дальняя вкладка: короткое
                                             * затемнение-наплыв. Промежуточные
                                             * экраны не проезжают и не
                                             * собираются во время анимации.
                                             */
                                            pagerScrim.animateTo(
                                                targetValue = 1f,
                                                animationSpec = tween(
                                                    durationMillis = 120,
                                                    easing = FastOutSlowInEasing
                                                )
                                            )

                                            pagerState.scrollToPage(index)

                                            pagerScrim.animateTo(
                                                targetValue = 0f,
                                                animationSpec = tween(
                                                    durationMillis = 220,
                                                    easing = FastOutSlowInEasing
                                                )
                                            )
                                        } else {

                                            /*
                                             * Соседняя вкладка: обычный
                                             * плавный проезд с замедлением.
                                             */
                                            pagerState.animateScrollToPage(
                                                page = index,
                                                animationSpec = tween(
                                                    durationMillis = 380,
                                                    easing = FastOutSlowInEasing
                                                )
                                            )
                                        }
                                    }
                                },

                                icon = {

                                    /*
                                     * Счётчик непросмотренных назначений
                                     * на «Моих опросах» (v262) — тот же
                                     * «индикатор непрочитанного», что в
                                     * VK/MAX. Число пишет фоновое
                                     * уведомление ([NewAssignmentNotifier]),
                                     * а открытие вкладки его обнуляет.
                                     */
                                    if (index == MY_SURVEYS_PAGE &&
                                        unreadAssignments > 0
                                    ) {

                                        BadgedBox(
                                            badge = {
                                                Badge {
                                                    Text(
                                                        text = unreadAssignments
                                                            .toString(),
                                                        style = MaterialTheme
                                                            .typography
                                                            .labelSmall
                                                    )
                                                }
                                            }
                                        ) {
                                            androidx.compose
                                                .material3
                                                .Icon(
                                                    imageVector =
                                                        screen.icon,

                                                    contentDescription =
                                                        screen.label
                                                )
                                        }
                                    } else {

                                        androidx.compose
                                            .material3
                                            .Icon(
                                                imageVector =
                                                    screen.icon,

                                                contentDescription =
                                                    screen.label
                                            )
                                    }
                                },

                                label = {

                                    /*
                                     * Размер — из [navigationLabelStyle]:
                                     * это `labelSmall` (12 sp), а на
                                     * узких экранах прежние 10 sp —
                                     * иначе «Мои опросы» и «Статистика»
                                     * не помещаются в шестую часть
                                     * ширины и обрезаются многоточием.
                                     * Подпись в одну строку: перенос
                                     * делал бы панель прыгающей по
                                     * высоте.
                                     */
                                    Text(
                                        text =
                                            screen.label,

                                        style =
                                            navLabelStyle,

                                        maxLines = 1,

                                        overflow = TextOverflow.Ellipsis,

                                        textAlign = TextAlign.Center
                                    )
                                },

                                colors =
                                    NavigationBarItemDefaults
                                        .colors(

                                            selectedIconColor =
                                                MaterialTheme
                                                    .colorScheme
                                                    .primary,

                                            selectedTextColor =
                                                MaterialTheme
                                                    .colorScheme
                                                    .primary,

                                            unselectedIconColor =
                                                MaterialTheme
                                                    .colorScheme
                                                    .onSurfaceVariant,

                                            unselectedTextColor =
                                                MaterialTheme
                                                    .colorScheme
                                                    .onSurfaceVariant,

                                            indicatorColor =
                                                Color.Transparent
                                        )
                            )
                        }
                    }
                    }
                }
                }
        }
    ) { innerPadding ->

        /*
         * Фон рисуется ОДИН раз под всеми вкладками, а не в каждой
         * странице pager'а. Это убирает тройную перерисовку декора
         * (листья + градиенты) во время свайпа и layout-проход
         * BoxWithConstraints на каждой странице.
         */
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                /*
                 * Пока поверх открыт опрос, вкладки не рисуем (но держим
                 * составленными). Иначе каждый кадр опроса тратился бы
                 * на скрытый экран под ним.
                 */
                .drawWithContent {
                    if (!covered) {
                        drawContent()
                    }
                }
        ) {

            AppBackground(
                modifier = Modifier.matchParentSize(),
                leafAlpha = 0.85f
            ) {}

            CompositionLocalProvider(
                LocalAppBackgroundProvided provides true
            ) {

            HorizontalPager(
                state = pagerState,

                modifier = Modifier.fillMaxSize(),

                /*
                 * Если поверх открыт опрос, свайпы по вкладкам
                 * отключаем совсем: иначе страница менялась бы
                 * незаметно под экраном опроса.
                 */
                userScrollEnabled = pagerScrollEnabled,

                /*
                 * Мягкое «досыпание» после свайпа: страница плавно
                 * доводится до позиции, а не прищёлкивается.
                 */
                flingBehavior = PagerDefaults.flingBehavior(
                    state = pagerState,
                    pagerSnapDistance = PagerSnapDistance.atMost(1),
                    snapAnimationSpec = tween(
                        durationMillis = 320,
                        easing = FastOutSlowInEasing
                    )
                ),

                /*
                 * До прогрева составляем только текущую вкладку:
                 * после ввода кода/отпечатка экран появляется заметно
                 * быстрее. Прогрев остальных пяти идёт позже
                 * (см. warmAllTabs) — когда экран уже отрисован.
                 */
                beyondViewportPageCount = if (warmAllTabs) {
                    screens.lastIndex
                } else {
                    0
                }
            ) { page ->

                when (page) {

                0 -> {

                    HomeScreen(
                        accountId = session.accountId,
                        surveyRepository = container.surveyRepository,
                        outboxRepository = container.outboxRepository,
                        networkMonitor = container.networkMonitor,
                        syncCoordinator = container.syncCoordinator,
                        accountAlerts = container.accountAlerts,
                        sessionExpiry = container.sessionExpiry,
                        notificationsRepository = container.notificationsRepository,

                        /*
                         * v259: прохождения непринятых назначений на
                         * Главной не показываются — решение хранится в
                         * общем на процесс репозитории.
                         */
                        surveyAcceptanceRepository =
                            container.surveyAcceptanceRepository,

                        profileViewModel =
                            profileViewModel,

                        onSurveyClick =
                            onSurveyClick,

                        onReauthenticate =
                            onReauthenticate,

                        /*
                         * «Ваше самочувствие» ведёт на Статистику:
                         * карточка на макете со стрелкой, и нажатие
                         * должно открывать то, о чём она говорит.
                         */
                        onOpenWellness = {
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    page = 1,
                                    animationSpec = tween(
                                        durationMillis = 380,
                                        easing = FastOutSlowInEasing
                                    )
                                )
                            }
                        }
                    )
                }

                1 -> {

                    StatisticsScreen(
                        accountId = session.accountId,
                        surveyRepository = container.surveyRepository,
                        statisticsRepository = container.statisticsRepository,
                        networkMonitor = container.networkMonitor
                    )
                }

                2 -> {

                    HelperScreen(
                        accountId = session.accountId,
                        chatRepository = container.chatRepository,
                        historyRepository = container.helperHistoryRepository,
                        surveyRepository = container.surveyRepository,
                        profileRepository = container.profileRepository,
                        preferences = container.preferences,
                        /*
                         * Вкладка сама решает, когда панель вкладок
                         * мешает: читаем старую переписку или открыт
                         * полный ответ — скрыть, иначе показать.
                         */
                        chromeState = helperChrome
                    )
                }

                /*
                 * «Мои опросы»: список опросов пациента, поиск и код
                 * доступа. Поиск — оверлей, поэтому вкладка получает
                 * только колбэк на его открытие.
                 *
                 * `isSelected` — «вкладка на экране»: она обновляет
                 * список при возврате, не дожидаясь свайпа.
                 */
                3 -> {

                    /*
                     * Времена напоминаний из настроек: окно «Врач
                     * рекомендует 09:00» показывает их рядом с
                     * рекомендацией, чтобы «оставить мои напоминания»
                     * было осознанным выбором.
                     */
                    val reminderTimes =
                        container.settingsRepository.settings
                            .collectAsStateWithLifecycle()
                            .value.reminders.times

                    SurveysScreen(
                        accountId = session.accountId,
                        surveyRepository = container.surveyRepository,
                        assignmentWatcher = container.assignmentWatcher,
                        surveyReminderRepository = container.surveyReminderRepository,
                        /*
                         * v259: непринятые назначения в списке не
                         * показываются — «Позже» скрывает опрос до
                         * тех пор, пока пациент не нажмёт «Принять».
                         */
                        surveyAcceptanceRepository =
                            container.surveyAcceptanceRepository,
                        /* v287: запросы врачей и раздел «Мои врачи». */
                        patientDoctorsRepository =
                            container.patientDoctorsRepository,
                        onOpenSearch = onOpenSearch,
                        onOpenSurvey = onSurveyClick,
                        /* «Открыть» в диалоге нового назначения. */
                        onOpenMySurveys = {
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    page = MY_SURVEYS_PAGE,
                                    animationSpec = tween(
                                        durationMillis = 380,
                                        easing = FastOutSlowInEasing
                                    )
                                )
                            }
                        },
                        isSelected = pagerState.currentPage == MY_SURVEYS_PAGE,
                        /*
                         * Ответ на вопрос о напоминании по опросу:
                         * пересобираем будильники сразу, не дожидаясь
                         * перезапуска или загрузки настроек.
                         */
                        onRemindersChanged = {
                            ReminderSchedulerRefresher.refresh(container)
                        },
                        reminderTimes = reminderTimes,
                        /*
                         * Опрос открыт: ежедневные напоминания о нём
                         * больше не нужны, и уведомление о назначении
                         * из шторки тоже убираем — пациент уже здесь.
                         */
                        onAssignmentHandled = { item ->
                            container.assignmentReminderScheduler.disarm(
                                AssignmentWatch.key(item)
                            )
                            NewAssignmentNotifier.cancel(
                                context = container.appContext,
                                item = item
                            )
                        },
                        /*
                         * Назначение нашлось, пока приложение открыто
                         * (v258): сразу показываем системное уведомление.
                         * Без этого назначение оставалось только окном
                         * внутри приложения, а при сворачивании пациент
                         * не видел ничего.
                         */
                        onAssignmentsDetected = { items ->
                            container.announceAssignments(items)
                        },
                        /*
                         * Запрос врача найден, пока приложение открыто
                         * (v287): уведомление в канале «Системные», а
                         * после ответа оно снимается — иначе в шторке
                         * висело бы сообщение о решённом запросе.
                         */
                        onDoctorRequestsDetected = { requests ->
                            container.announceDoctorRequests(requests)
                        },
                        onDoctorRequestHandled = { request ->
                            container.cancelDoctorRequestNotice(request)
                        },
                        /*
                         * Очередь окон: диалоги этой вкладки показываются,
                         * только когда очередь дошла до них.
                         */
                        activePrompt = activePrompt,
                        onPromptAvailable = onPromptAvailable,
                        onPromptClosed = onPromptClosed,
                        /*
                         * Нажатие уведомления «Вам назначен опрос»
                         * (v259): непринятый опрос скрыт из списка, и
                         * окно назначения — единственный путь к нему,
                         * поэтому счётчик запросов доходит до экрана и
                         * снимает отметки этой сессии.
                         */
                        assignmentRequest = mySurveysRequests,
                        /* Уведомление о запросе врача (v287). */
                        doctorRequests = doctorsRequests,
                        doctorRequestId = doctorRequestId
                    )
                }

                4 -> {

                    ProfileScreen(
                        viewModel =
                            profileViewModel
                    )
                }

                5 -> {

                    SettingsScreen(
                        viewModel = settingsViewModel,
                        userEmail = session.email,
                        onSignOut = settingsViewModel::signOut
                    )
                }
                }
            }
            }

            /*
             * Затемнение для перехода между дальними вкладками.
             * Обычный слой поверх контента: дешёвая отрисовка
             * прямоугольника, а не перерисовка pager'а целиком.
             */
            if (pagerScrim.value > 0f) {

                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            MaterialTheme.colorScheme.background.copy(
                                alpha = pagerScrim.value
                            )
                        )
                )
            }
        }
    }
}

/**
 * Предложение поставить защиту приложения.
 *
 * После авторизации, если код-пароль **не установлен**, спрашиваем
 * по шагам:
 *   1) установить код-пароль (4 цифры);
 *   2) если код установлен и в телефоне есть датчик — предложить
 *      вход по отпечатку.
 *
 * Отказ от кода (кнопка «Позже» или закрытие окна) запоминается:
 * отпечаток в этом случае не предлагается вовсе, а решение можно
 * поменять в настройках («Защита приложения»). Повторно окно не
 * всплывает на каждом входе — отметка ставится **на аккаунт**
 * ([PreferencesStore.isSecurityPromptShown]) и снимается, когда код
 * отключают.
 *
 * Почему раньше окно не появлялось:
 *  - отметка «уже предлагали» была одна на устройство, поэтому
 *    второй и последующие пользователи её не видели никогда;
 *  - после успешной установки кода защита становилась включённой,
 *    и прежнее условие (`session != null && !enabled && !alreadyShown`)
 *    отменяло показ мастера — шаг с отпечатком не доходил до экрана;
 *  - неверно посчитанное «защита уже включена» (флаг в prefs без
 *    кода) скрывало предложение целиком.
 *
 * Теперь решение принимается ОДИН раз при входе в аккаунт и мастер
 * доигрывает шаги до конца, даже если защита включилась по ходу.
 *
 * @param pinConfigured установлен ли четырёхзначный код: только он
 *        делает защиту настоящей, отпечаток — дополнение к коду
 * @param active очередь окон разрешила показать это окно (см.
 *        [com.example.healthdiary.core.ui.PromptQueue]); пока `false`,
 *        мастер не рисуется, но и не забывается
 * @param onAvailable заявка в очередь: `true` — есть что показать
 * @param onClosed окно отработано — очередь двигается дальше
 */
@Composable
private fun ProtectionOffer(
    session: Session?,
    pinConfigured: Boolean,
    active: Boolean,
    preferences: PreferencesStore,
    settingsViewModel: SettingsViewModel,
    onAvailable: (Boolean) -> Unit,
    onClosed: () -> Unit
) {

    if (session == null) return

    val accountId = session.accountId

    /*
     * Шаг мастера фиксируется при входе в аккаунт: включать или
     * отключать показ посреди мастера нельзя, иначе установка кода
     * отменяла бы следующий шаг (отпечаток). Решение читается из
     * prefs один раз — отметка хранится на аккаунт.
     */
    var step by remember(accountId) {
        mutableStateOf(
            if (
                SecurityPromptPolicy.shouldOffer(
                    pinConfigured = pinConfigured,
                    promptShownForAccount =
                        preferences.isSecurityPromptShown(accountId)
                )
            ) {
                OfferStep.AskCode
            } else {
                OfferStep.Done
            }
        )
    }

    /*
     * Заявляем окно в очередь. Пока мастер идёт, заявка не снимается:
     * даже когда код уже установлен (условие «предложить код» стало
     * ложным), шаг с отпечатком должен доиграть.
     */
    LaunchedEffect(accountId, step) {
        onAvailable(step != OfferStep.Done)
    }

    if (step == OfferStep.Done || !active) return

    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val biometricAvailable = remember { BiometricUnlock.hasHardware(context) }

    /** Отметка «предложение показано» для текущего аккаунта. */
    fun markShown() {
        preferences.setSecurityPromptShown(accountId, true)
        step = OfferStep.Done
        onAvailable(false)
        onClosed()
    }

    when (step) {

        OfferStep.AskCode -> {

            AppDialog(
                icon = Icons.Outlined.Lock,
                title = "Установить код-пароль?",
                description = "Четыре цифры, чтобы дневник открывался " +
                        "только после ввода кода. Это необязательно, " +
                        "но медицинские данные лучше закрыть.",
                confirmText = "Установить",
                dismissText = "Позже",
                onConfirm = { step = OfferStep.Pin },
                onDismissRequest = { markShown() }
            )
        }

        OfferStep.Pin -> {

            AppLockPinDialog(
                error = null,
                isLoading = false,
                biometricAvailable = biometricAvailable,
                onDismiss = { markShown() },
                onConfirm = { pin ->
                    scope.launch {
                        val accepted = settingsViewModel.setAppLockPin(pin)

                        if (!accepted) return@launch

                        /*
                         * Код установлен. Отпечаток предлагаем только
                         * тем, у кого он вообще возможен: без датчика
                         * окно было бы бессмысленным.
                         */
                        if (biometricAvailable) {
                            step = OfferStep.AskBiometric
                        } else {
                            markShown()
                        }
                    }
                }
            )
        }

        OfferStep.AskBiometric -> {

            AppDialog(
                icon = Icons.Outlined.Fingerprint,
                title = "Добавить отпечаток пальца?",
                description = "Тогда приложение можно будет открывать " +
                        "прикосновением к сканеру, а код останется " +
                        "запасным способом входа.",
                confirmText = "Добавить",
                dismissText = "Не сейчас",
                onConfirm = {
                    settingsViewModel.onBiometricUnlockChanged(true)
                    markShown()
                },
                onDismissRequest = {
                    /*
                     * Код остаётся главным способом входа; запись
                     * снимается, чтобы при выключенной защите не
                     * осталось «разрешённого» отпечатка.
                     */
                    settingsViewModel.onBiometricUnlockChanged(false)
                    markShown()
                }
            )
        }

        OfferStep.Done -> Unit
    }
}

/** Шаги предложения: код → отпечаток → готово. */
private enum class OfferStep { AskCode, Pin, AskBiometric, Done }

/**
 * Одноразовое предложение разрешить точные напоминания.
 *
 * На Android 12+ без `SCHEDULE_EXACT_ALARM` будильник ставится
 * неточным, и в Doze система вправе отложить его на час и больше.
 * Со стороны пользователя это выглядит как «приложение закрыто —
 * уведомления не приходят». Настройки напоминаний показывают
 * подсказку, но туда ещё нужно зайти, поэтому один раз объясняем
 * прямо при запуске. Отметка «спрашивали» — в prefs: навязчиво
 * повторять не будем, решение меняется в настройках.
 *
 * Показываем только когда уведомления уже разрешены и напоминания
 * включены: иначе разговор про точность преждевременен. Пока открыт
 * мастер защиты приложения или другое окно очереди, вопрос ждёт —
 * два диалога подряд читались бы как сбой.
 *
 * @param active очередь окон разрешила показать это окно
 * @param onAvailable заявка в очередь: `true` — разрешения действительно
 *        нет и спросить есть о чём
 * @param onClosed окно закрыто ответом — очередь двигается дальше
 */
@Composable
private fun ExactAlarmOffer(
    session: Session?,
    remindersEnabled: Boolean,
    active: Boolean,
    preferences: PreferencesStore,
    onAvailable: (Boolean) -> Unit,
    onClosed: () -> Unit
) {

    if (session == null || !remindersEnabled) return

    val context = LocalContext.current

    var needed by remember(session.accountId) { mutableStateOf(false) }

    LaunchedEffect(session.accountId, remindersEnabled) {

        val now = System.currentTimeMillis()

        /*
         * Повторяем не чаще раза в неделю, пока разрешение не выдано.
         * «Позже» не должно закрывать вопрос навсегда: именно из-за
         * этого напоминания оставались неточными (10:01 вместо 10:00).
         * Проверка разрешения на уведомления убрана — выдать точные
         * будильники можно и до неё.
         */
        if (preferences.exactAlarmPromptShownAt > 0L &&
            now - preferences.exactAlarmPromptShownAt < EXACT_ALARM_PROMPT_REPEAT_MS
        ) {
            onAvailable(false)
            return@LaunchedEffect
        }

        val needsPermission = ExactAlarmPermission.isRequestRequired(
            sdkInt = Build.VERSION.SDK_INT,
            allowed = ExactAlarmPermission.isAllowed(context)
        )

        needed = needsPermission

        /* Окно ждёт в очереди своей очереди — но заявку делает сразу. */
        onAvailable(needsPermission)
    }

    if (!needed || !active) return

    fun close() {
        preferences.exactAlarmPromptShown = true
        preferences.exactAlarmPromptShownAt = System.currentTimeMillis()
        needed = false
        onAvailable(false)
        onClosed()
    }

    AppDialog(
        icon = Icons.Outlined.Alarm,
        title = "Напоминания вовремя",
        description = "Если приложение закрыто, Android может задержать " +
                "напоминание на час и больше. Разрешите точные " +
                "напоминания — тогда оно придёт в выбранное время.",
        confirmText = "Разрешить",
        dismissText = "Позже",
        onConfirm = {
            close()

            runCatching {
                context.startActivity(
                    ExactAlarmPermission.requestIntent(context)
                )
            }.onFailure {
                /*
                 * Не на каждой прошивке есть отдельный экран точных
                 * будильников. Тогда ведём в карточку приложения:
                 * переключатель там тоже есть.
                 */
                runCatching {
                    context.startActivity(
                        ExactAlarmPermission.appSettingsIntent(context)
                    )
                }
            }
        },
        onDismissRequest = { close() }
    )
}

/**
 * Кегль подписей нижней панели.
 *
 * Шесть вкладок делят ширину экрана поровну, поэтому `labelSmall`
 * (12 sp, см. `BaseTypography` в Theme.kt) помещается не везде:
 * «Мои опросы» при 12 sp занимают около 69 dp, а пункт на 360 dp-
 * экране — 60 dp. Обрезать подписи многоточием нельзя, поэтому
 * размер выбирается по факту:
 *
 * • самая длинная подпись меряется шрифтом темы — с учётом
 *   системного масштаба шрифта и настройки «размер шрифта» в
 *   приложении (`NeuroAppTheme` уже умножил на неё стиль);
 * • если она помещается в ширину пункта — берём `labelSmall`;
 * • если нет — возвращаемся к прежним 10 sp в той же пропорции
 *   масштаба (на узких экранах это единственный вариант, при
 *   котором подписи читаются целиком).
 *
 * @param labels подписи всех вкладок (нужна самая длинная)
 */
@Composable
private fun navigationLabelStyle(labels: List<String>): TextStyle {

    val base = MaterialTheme.typography.labelSmall

    val measurer = rememberTextMeasurer()

    val density = LocalDensity.current

    val itemWidth = LocalConfiguration.current.screenWidthDp
        .dp / labels.size

    return remember(base, measurer, density, itemWidth, labels) {

        val widestLabel = labels.maxOf { label ->
            measurer.measure(
                text = label,
                style = base,
                maxLines = 1,
                softWrap = false
            ).size.width
        }

        if (widestLabel <= with(density) { itemWidth.toPx() }) {
            base
        } else {
            /*
             * `base.fontSize` уже умножен на приложенческий масштаб
             * шрифта — сохраняем пропорцию и для уменьшенного кегля,
             * иначе при «крупном шрифте» в настройках подписи снова
             * вылезут за пункт.
             */
            val scale = base.fontSize.value / 12f

            base.copy(
                fontSize = (10f * scale).sp,
                lineHeight = (13f * scale).sp
            )
        }
    }
}

/** Какой экран верхнего уровня сейчас показан. */
private sealed interface AppScreen {

    data object Auth : AppScreen

    data class Lock(val session: Session) : AppScreen

    /** Новый пользователь: «О себе» и инструкция вместо Главной. */
    data class Onboarding(val session: Session) : AppScreen

    data class Main(val session: Session) : AppScreen
}

/**
 * Прошло ли больше льготного окна с момента ухода в фон/входа.
 *
 * Правило — в [com.example.healthdiary.core.security.AppLockPolicy]
 * (чистая функция с тестами); здесь только чтение отметки времени.
 *
 * @param timeoutMs окно; 0 — код спрашивается при каждом возврате
 *        (изменённая среда, см. [DeviceIntegrity] и [AppIntegrity])
 */
private fun isLockTimeoutExceeded(
    container: AppContainer,
    timeoutMs: Long = LOCK_TIMEOUT_MS
): Boolean = AppLockPolicy.timeoutExceeded(
    backgroundedAt = container.preferences.backgroundedAt,
    timeoutMs = timeoutMs
)
