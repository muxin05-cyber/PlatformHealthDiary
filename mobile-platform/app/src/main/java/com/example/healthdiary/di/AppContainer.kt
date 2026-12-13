package com.example.healthdiary.di

import android.content.Context
import com.example.healthdiary.BuildConfig
import com.example.healthdiary.core.diagnostics.AssignmentCheckLog
import com.example.healthdiary.core.diagnostics.AssignmentCheckPlan
import com.example.healthdiary.core.diagnostics.AssignmentCheckSource
import com.example.healthdiary.core.diagnostics.AssignmentStartCheck
import com.example.healthdiary.core.diagnostics.ManualAssignmentCheck
import com.example.healthdiary.core.diagnostics.ManualCheckResult
import com.example.healthdiary.core.diagnostics.NotificationDiagnostics
import com.example.healthdiary.core.network.NetworkMonitor
import com.example.healthdiary.core.notifications.AssignmentCheckAlarm
import com.example.healthdiary.core.notifications.AssignmentReminderScheduler
import com.example.healthdiary.core.notifications.DailyCheckAlarm
import com.example.healthdiary.core.notifications.DailyMorningPlan
import com.example.healthdiary.core.notifications.DoctorRequestNotifier
import com.example.healthdiary.core.notifications.NewAssignmentNotifier
import com.example.healthdiary.core.notifications.ReminderDeliveryWorker
import com.example.healthdiary.core.notifications.ReminderSchedulerRefresher
import com.example.healthdiary.core.notifications.SurveyReminderScheduler
import com.example.healthdiary.core.security.AppLockGuard
import com.example.healthdiary.core.security.AppLockPinManager
import com.example.healthdiary.core.security.CryptoManager
import com.example.healthdiary.core.session.AccountAlerts
import com.example.healthdiary.core.session.SessionExpiryController
import com.example.healthdiary.core.session.SessionManager
import com.example.healthdiary.core.storage.AppDatabase
import com.example.healthdiary.core.sync.DailySurveyRefreshWorker
import com.example.healthdiary.core.sync.MySurveysWorker
import com.example.healthdiary.core.sync.SyncWorker
import com.example.healthdiary.core.storage.MediaStorage
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.core.storage.QuestionImageLoader
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.core.telemetry.ErrorReportWorker
import com.example.healthdiary.core.telemetry.ErrorReporter
import com.example.healthdiary.data.remote.RemoteAnswerUploader
import com.example.healthdiary.data.remote.RemoteSurveyCompleter
import com.example.healthdiary.data.remote.RetrofitClient
import com.example.healthdiary.data.repository.AccountDeletionService
import com.example.healthdiary.data.repository.AccountQueueProcessor
import com.example.healthdiary.data.repository.AuthRepository
import com.example.healthdiary.data.repository.ChatRepository
import com.example.healthdiary.data.repository.HelperHistoryRepository
import com.example.healthdiary.data.repository.NotificationsRepository
import com.example.healthdiary.data.repository.OutboxRepository
import com.example.healthdiary.data.repository.PatientDoctorsRepository
import com.example.healthdiary.data.repository.ProfileRepository
import com.example.healthdiary.data.repository.SettingsRepository
import com.example.healthdiary.data.repository.StatisticsRepository
import com.example.healthdiary.data.repository.SurveyAcceptanceRepository
import com.example.healthdiary.data.repository.SurveyAssignmentWatcher
import com.example.healthdiary.data.repository.SurveyCompletionRepository
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.data.repository.SurveyReminderRepository
import com.example.healthdiary.data.sync.SyncCoordinator
import com.example.healthdiary.feature.onboarding.data.ProfileRepositoryOnboardingStore
import com.example.healthdiary.feature.onboarding.domain.OnboardingFlags
import com.example.healthdiary.feature.onboarding.domain.OnboardingSaver
import com.example.healthdiary.feature.onboarding.domain.OnboardingStartup
import com.example.healthdiary.feature.doctors.domain.DoctorRequest
import com.example.healthdiary.feature.surveys.domain.AssignmentWatch
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Ручной контейнер зависимостей.
 *
 * Hilt/Dagger в проекте нет (и офлайн их не поставить), а
 * фабрики ViewModel нуждаются в репозиториях. Контейнер живёт
 * в Application и создаётся один раз на процесс.
 */
class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext

    /**
     * Область для фоновых задач уровня приложения:
     * восстановление сессии, синхронизация, напоминания.
     */
    val appScope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val database: AppDatabase = AppDatabase(appContext)

    val crypto: CryptoManager = CryptoManager()

    val preferences: PreferencesStore =
        PreferencesStore(
            appContext,
            crypto,
            defaultAutoSendErrors = BuildConfig.TEST_BUILD
        )

    val mediaStorage: MediaStorage = MediaStorage(appContext, crypto)

    /** Иллюстрации к вопросам опросов (кэш на устройстве). */
    val questionImageLoader: QuestionImageLoader = QuestionImageLoader(appContext)

    val networkMonitor: NetworkMonitor = NetworkMonitor(appContext)

    /*
     * Настройки создаются ДО AuthRepository: регистрация нового
     * аккаунта сбрасывает защиту устройства, и обновить нужно не
     * только prefs, но и закэшированное состояние настроек —
     * иначе UI до перезапуска видел бы старую защиту.
     */
    val settingsRepository: SettingsRepository =
        SettingsRepository(preferences)

    /** Предупреждения об аккаунте: пароль/удаление на сервере. */
    val accountAlerts: AccountAlerts = AccountAlerts(preferences)

    /** Флаг «серверная сессия истекла» — общий для синхронизации и UI. */
    val sessionExpiry: SessionExpiryController =
        SessionExpiryController(preferences)

    /**
     * Очереди смены пароля и удаления аккаунта. Обе переживают
     * перезапуск: записи лежат в prefs зашифрованными.
     */
    val accountQueue: AccountQueueProcessor =
        AccountQueueProcessor(
            preferences = preferences,
            crypto = crypto,
            authApi = RetrofitClient.authApi,
            alerts = accountAlerts,
            isOnline = networkMonitor::isOnline
        )

    val authRepository: AuthRepository =
        AuthRepository(
            database = database,
            crypto = crypto,
            preferences = preferences,
            authApi = RetrofitClient.authApi,
            accountQueue = accountQueue,
            serverScope = appScope,
            isOnline = networkMonitor::isOnline,
            onAccountCreated = { settingsRepository.resetLock() }
        )

    val profileRepository: ProfileRepository =
        ProfileRepository(
            database = database,
            crypto = crypto,
            mediaStorage = mediaStorage,
            preferences = preferences,
            profileApi = RetrofitClient.profileApi,
            // Конфликт профиля поднимает плашку на Главной.
            alerts = accountAlerts,
            /*
             * Владелец данных — аккаунт из prefs, а не аргумент экрана:
             * чужой идентификатор в вызове репозитория получает отказ
             * (см. AccountAccess).
             */
            currentAccountId = { preferences.accountId }
        )

    /**
     * Отметки «онбординг пройден» — по аккаунту (prefs).
     *
     * Пока флага нет, приложение показывает единственный шаг «О себе»
     * вместо Главной (см. `MainActivity`). Существующие аккаунты
     * отмечаются при первом запуске этой версии — ниже, в
     * [markLegacyAccounts].
     */
    val onboardingFlags: OnboardingFlags = OnboardingFlags(preferences)

    /**
     * Профиль глазами онбординга: чтение и запись через тот же
     * репозиторий, что и экран профиля. Один объект на оба
     * потребителя — [onboardingSaver] и [onboardingStartup].
     */
    private val onboardingStore: ProfileRepositoryOnboardingStore =
        ProfileRepositoryOnboardingStore(profileRepository)

    /**
     * Запись данных онбординга в профиль: «О себе» пишется тем же
     * репозиторием, что и профиль, поэтому поля шифруются, а владелец
     * аккаунта проверяется как везде.
     */
    val onboardingSaver: OnboardingSaver =
        OnboardingSaver(
            profiles = onboardingStore,
            flags = onboardingFlags
        )

    /**
     * Решение «нужен ли шаг «О себе»» с учётом профиля с сервера.
     *
     * После переустановки приложения отметка на устройстве пропадает,
     * а профиль на сервере остаётся: если в нём уже есть имя и
     * фамилия, знакомство считается пройденным. Профиль подтягивается
     * тем же восстановлением, что запускает вход
     * ([awaitProfileRestore]) — второго запроса экран не делает.
     */
    val onboardingStartup: OnboardingStartup =
        OnboardingStartup(
            profiles = onboardingStore,
            flags = onboardingFlags,
            restoreProfile = { accountId ->
                /*
                 * Локальный аккаунт без серверной сессии: на сервере за
                 * ним ничего нет, запрос только потратил бы время на
                 * отказ. Такие аккаунты знакомятся по локальному
                 * профилю, как и раньше.
                 */
                if (preferences.serverToken?.isNotBlank() == true) {
                    awaitProfileRestore(accountId)
                }
            },
            isOnline = { networkMonitor.isOnline() }
        )

    val outboxRepository: OutboxRepository =
        OutboxRepository(
            database = database,
            crypto = crypto,
            currentAccountId = { preferences.accountId }
        )

    /**
     * Очередь сообщений «прохождение завершено» (v270).
     *
     * Отдельно от [outboxRepository]: завершение — не ответ на вопрос,
     * но уезжает на сервер так же — по появлении сети, в том числе из
     * фоновой задачи.
     */
    val surveyCompletionRepository: SurveyCompletionRepository =
        SurveyCompletionRepository(
            database = database,
            currentAccountId = { preferences.accountId }
        )

    val chatRepository: ChatRepository =
        ChatRepository(
            database = database,
            crypto = crypto,
            currentAccountId = { preferences.accountId }
        )

    /**
     * История диалога с сервера + её локальный кэш.
     *
     * Отдельно от [chatRepository]: тот хранит сообщения этого
     * устройства, а здесь — то, что сервер запомнил за аккаунтом
     * (в том числе до переустановки и с других телефонов).
     */
    val helperHistoryRepository: HelperHistoryRepository =
        HelperHistoryRepository(
            api = RetrofitClient.helperApi,
            preferences = preferences
        )

    /**
     * Уведомления пациенту («врач остановил опрос»).
     *
     * Общий на процесс: Главная показывает сообщения по одному, а
     * состояние «показано/прочитано» хранится в prefs на аккаунт.
     * Ошибки сети здесь не всплывают в интерфейс — уведомление не
     * критично, и попытка повторится при следующем открытии.
     */
    val notificationsRepository: NotificationsRepository =
        NotificationsRepository(
            api = RetrofitClient.notificationsApi,
            state = preferences,
            hasServerToken = { preferences.serverToken?.isNotBlank() == true }
        )

    val surveyRepository: SurveyRepository =
        SurveyRepository(
            database = database,
            crypto = crypto,
            outboxRepository = outboxRepository,
            completionRepository = surveyCompletionRepository,
            api = RetrofitClient.api,
            questionImageLoader = questionImageLoader,
            currentAccountId = { preferences.accountId }
        )

    /**
     * Статистика: считается сервером по всем прохождениям пациента.
     * Последний успешный ответ кэшируется на аккаунт (зашифрованный
     * снимок в prefs) — экран помечает такие данные датой.
     */
    val statisticsRepository: StatisticsRepository =
        StatisticsRepository(
            api = RetrofitClient.api,
            preferences = preferences
        )

    /**
     * Ежедневные напоминания о необработанном назначении (v253).
     *
     * Цепочка одноразовых задач WorkManager: через сутки после
     * обнаружения назначения и далее 5 дней (см. `AssignmentReminderPlan`).
     * Живёт в контейнере, а не в экране: цепочку ставит и фоновый
     * воркер, и сам экран — через `SurveyAssignmentWatcher`.
     */
    val assignmentReminderScheduler: AssignmentReminderScheduler =
        AssignmentReminderScheduler(appContext)

    /**
     * Журнал фоновых проверок назначений (v260).
     *
     * Экран «Уведомления и фон» показывает по нему, когда проверка была
     * в последний раз, чем закончилась и кто её запускал: экран, воркер
     * или будильник. Восстановить это задним числом нельзя — запрос
     * уже прошёл, а WorkManager и AlarmManager хранят только будущее
     * расписание.
     */
    val assignmentCheckLog: AssignmentCheckLog =
        AssignmentCheckLog(preferences)

    /**
     * Будильник фоновой проверки (v260): каждые 15 минут, `RTC_WAKEUP`.
     *
     * Второй механизм рядом с периодической задачей WorkManager —
     * подробности в [AssignmentCheckAlarm].
     */
    val assignmentCheckAlarm: AssignmentCheckAlarm =
        AssignmentCheckAlarm(appContext)

    /**
     * Ежедневный будильник «утреннее окно» (08:00 локально).
     *
     * Третий механизм рядом с периодической задачей WorkManager и
     * 15-минутным будильником. Нужен для дней, когда оба «основных»
     * пропускают окно: WorkManager откладывается системой на
     * «неактивном» приложении, а частый будильник теряется в глубоком
     * Doze. Подробности — [DailyMorningPlan].
     */
    val dailyCheckAlarm: DailyCheckAlarm =
        DailyCheckAlarm(appContext)

    /** Показания для экрана «Уведомления и фон». */
    val notificationDiagnostics: NotificationDiagnostics =
        NotificationDiagnostics(
            context = appContext,
            preferences = preferences,
            checkLog = assignmentCheckLog
        )

    /**
     * Не идёт ли прямо сейчас немедленная проверка при старте.
     *
     * Предотвращает второй сетевой запрос, если `AppContainer` создают
     * повторно или стартовая проверка совпала с открытием экрана
     * «Мои опросы».
     */
    @Volatile
    private var startCheckRunning = false

    /**
     * Принятие и отклонение назначений опросов (v259).
     *
     * Пока пациент не принял назначение, опрос не показывается ни в
     * «Моих опросах», ни на Главной. Хранилище общее на процесс: окно
     * назначения, вкладка списка и Главная должны видеть одно и то же
     * решение, иначе опрос «то виден, то нет».
     */
    val surveyAcceptanceRepository: SurveyAcceptanceRepository =
        SurveyAcceptanceRepository(preferences)

    /**
     * Врачи пациента и согласие на добавление (v287).
     *
     * Общий на процесс: экран «Опросы» показывает запросы и «Мои
     * врачи», а уведомление о запросе — `announceDoctorRequests`.
     * Кэша нет: список доступа к медицинским данным нельзя показывать
     * устаревшим.
     */
    val patientDoctorsRepository: PatientDoctorsRepository =
        PatientDoctorsRepository(RetrofitClient.patientsApi)

    /**
     * Показать уведомления о запросах врачей (v287, канал «Системные»).
     *
     * Вызывается экраном «Опросы», когда запрос найден в реальном
     * времени: приложение может быть свёрнуто в ту же секунду, и окно
     * согласия пациент увидит только при следующем открытии — а
     * шторка скажет о запросе сразу.
     *
     * @return запросы, для которых уведомление действительно ушло
     *         системе (пустой список — нет разрешения или выключен
     *         канал)
     */
    fun announceDoctorRequests(requests: List<DoctorRequest>): List<DoctorRequest> =
        DoctorRequestNotifier.notify(appContext, requests)

    /**
     * Снять уведомление о запросе: пациент ответил или закрыл окно.
     *
     * Без этого «висящее» уведомление о решённом запросе читается как
     * «что-то не отправилось».
     */
    fun cancelDoctorRequestNotice(request: DoctorRequest) {
        DoctorRequestNotifier.cancel(appContext, request)
    }

    /**
     * Новые назначения опросов: проверка при открытии приложения и
     * из фонового воркера. Общий на процесс — состояние «виденного»
     * одно, иначе экран и воркер показали бы одно назначение дважды.
     */
    val assignmentWatcher: SurveyAssignmentWatcher =        SurveyAssignmentWatcher(
            preferences = preferences,
            surveyRepository = surveyRepository,
            reminderScheduler = assignmentReminderScheduler,
            acceptance = surveyAcceptanceRepository,
            checkLog = assignmentCheckLog
        )

    /**
     * Показать системные уведомления о новых назначениях (v258).
     *
     * Нужен экрану «Мои опросы»: назначение может появиться, пока
     * приложение открыто, и тогда о нём сообщает не только окно внутри
     * приложения, но и шторка — пациент мог свернуть приложение в ту же
     * секунду. Раньше о назначениях уведомлял только фоновый воркер, а
     * открытый экран помечал их «виденными» молча, и уведомление не
     * приходило никогда.
     *
     * Здесь же уведомление записывается в журнал диагностики: экран
     * «Уведомления и фон» показывает время последнего показа и ключ
     * назначения. Через этот метод проходят все пути показа — экран,
     * фоновый воркер и кнопка «Проверить сейчас», — поэтому запись
     * одна.
     *
     * @return назначения, для которых уведомление действительно ушло
     *         системе (пустой список — нет разрешения или канал выключен)
     */
    fun announceAssignments(items: List<MySurveyItem>): List<MySurveyItem> {

        val shown = NewAssignmentNotifier.notify(appContext, items)

        /*
         * Отмечаем только реально показанное: если уведомление не ушло
         * (нет разрешения или канал выключен), журнал не должен
         * утверждать обратное.
         */
        shown.maxByOrNull { item -> item.assignedAt.orEmpty() }?.let { item ->
            assignmentCheckLog.recordNotification(AssignmentWatch.key(item))
        }

        return shown
    }

    /**
     * Поставить будильник фоновой проверки назначений.
     *
     * Вызывается из четырёх мест: старт приложения, получатель
     * будильника, после успешной проверки в воркере и после
     * перезагрузки ([com.example.healthdiary.core.notifications.BootReceiver]).
     * Повторная постановка безопасна: `PendingIntent` с тем же
     * request-code и data заменяет прежний будильник.
     *
     * Без аккаунта и серверной сессии будильник снимается — запрос
     * вернул бы `401`, и будильник только будил бы телефон
     * ([AssignmentCheckPlan.plan]).
     *
     * @param triggerAt готовый момент (получатель будильника уже посчитал
     *        его в [AssignmentCheckPlan]); `null` — взять ближайший
     *        интервал от [now]
     * @return момент поставленного будильника либо `null`, если система
     *         отказала (тогда работает хотя бы WorkManager)
     */
    fun scheduleAssignmentAlarm(
        now: Long = System.currentTimeMillis(),
        triggerAt: Long? = null
    ): Long? {

        val plan = AssignmentCheckPlan.plan(
            now = now,
            hasAccount = preferences.accountId != null,
            hasServerToken = preferences.serverToken?.isNotBlank() == true
        )

        if (plan == AssignmentCheckPlan.AlarmAction.Cancel) {
            cancelAssignmentAlarm()
            return null
        }

        val at = triggerAt
            ?: (plan as? AssignmentCheckPlan.AlarmAction.ArmNext)?.triggerAt
            ?: AssignmentCheckPlan.nextAlarmAt(now)

        val scheduled = assignmentCheckAlarm.armAt(at)

        assignmentCheckLog.setScheduledAlarmAt(scheduled ?: 0L)

        /*
         * Ежедневное утреннее окно ставится заодно с 15-минутным:
         * вызывающих много (старт приложения, получатель будильника,
         * воркер после проверки, загрузка, разблокировка), и все они
         * должны получить оба расписания. Постановка идемпотентна —
         * второй будильник не создаётся, окно не сдвигается.
         */
        scheduleDailyCheckAlarm(now)

        return scheduled
    }

    /**
     * Поставить ежедневный утренний будильник (08:00 локально).
     *
     * Без аккаунта и серверной сессии будильник снимается — как и
     * 15-минутный ([AssignmentCheckPlan.plan]).
     *
     * @param now текущий момент
     * @return момент поставленного будильника либо `null`
     */
    fun scheduleDailyCheckAlarm(
        now: Long = System.currentTimeMillis()
    ): Long? {

        val at = DailyMorningPlan.plan(
            now = now,
            hasAccount = preferences.accountId != null,
            hasServerToken = preferences.serverToken?.isNotBlank() == true
        )

        if (at == null) {
            cancelDailyCheckAlarm()
            return null
        }

        val scheduled = dailyCheckAlarm.armAt(at)

        assignmentCheckLog.setScheduledMorningAt(scheduled ?: 0L)

        return scheduled
    }

    /** Снять ежедневный утренний будильник: выход из аккаунта. */
    fun cancelDailyCheckAlarm() {
        dailyCheckAlarm.cancel()
        assignmentCheckLog.setScheduledMorningAt(0L)
    }

    /**
     * Восстановить **только потерянные или просроченные** будильники
     * проверки.
     *
     * Нужно событиям, которые случаются часто: разблокировка телефона
     * (`ACTION_USER_PRESENT`) — десятки раз в день. Переставлять
     * исправный 15-минутный будильник на «сейчас + 15 минут» при каждой
     * разблокировке нельзя: отсчёт начинался бы с нуля и проверка не
     * наступила бы никогда ([DailyMorningPlan.isAlarmOverdue]).
     *
     * Если записанный момент в прошлом — будильник либо сработал, либо
     * потерян (прошивка сняла его, приложение обновилось): ставим заново.
     */
    fun repairAssignmentAlarms(
        now: Long = System.currentTimeMillis()
    ) {

        if (DailyMorningPlan.isAlarmOverdue(assignmentCheckLog.scheduledAlarmAt(), now)) {
            scheduleAssignmentAlarm(now)
            return
        }

        if (DailyMorningPlan.isAlarmOverdue(assignmentCheckLog.scheduledMorningAt(), now)) {
            scheduleDailyCheckAlarm(now)
        }
    }

    /**
     * Снять будильники проверки: выход из аккаунта, удаление аккаунта.
     *
     * Снимаются оба — и 15-минутный, и утренний: проверять без сессии
     * нечего, а будильник без проверки только будил бы устройство.
     */
    fun cancelAssignmentAlarm() {
        assignmentCheckAlarm.cancel()
        assignmentCheckLog.setScheduledAlarmAt(0L)
        cancelDailyCheckAlarm()
    }

    /**
     * Немедленная проверка назначений при старте приложения (v260).
     *
     * Раньше проверка шла только на вкладке «Мои опросы» и в фоновом
     * воркере: пациент, открывший приложение на Главной и свернувший
     * его, узнавал о назначении лишь со следующего срабатывания фона —
     * то есть мог не узнать вовсе. Теперь проверка запускается сразу
     * при создании контейнера.
     *
     * Ограничения — [AssignmentStartCheck]: не чаще раза в 5 минут и не
     * параллельно с уже идущей. Кнопка «Проверить сейчас» их не
     * соблюдает: это явное действие пациента.
     *
     * Без сети запрос не отправляется: вместо него ставится одноразовая
     * задача с ограничением «нужна сеть» — она выполнится, как только
     * подключение появится.
     */
    fun requestStartAssignmentCheck() {

        val now = System.currentTimeMillis()

        val shouldRun = AssignmentStartCheck.shouldRun(
            now = now,
            lastStartedAt = assignmentCheckLog.immediateCheckAt(),
            running = startCheckRunning
        )

        if (!shouldRun) return

        startCheckRunning = true
        assignmentCheckLog.markImmediateCheck(now)

        appScope.launch {
            try {
                when (val result = checkAssignmentsNow()) {
                    ManualCheckResult.Offline ->
                        MySurveysWorker.enqueueNow(appContext, AssignmentCheckSource.WORKER)

                    else -> Unit
                }
            } finally {
                startCheckRunning = false
            }
        }
    }

    /**
     * Проверка назначений «здесь и сейчас» — кнопка «Проверить сейчас»
     * в диагностике и старт приложения.
     *
     * Возвращает итог, а не бросает исключение: `401`, отсутствие сети и
     * ошибка сервера — нормальные исходы проверки, и экран показывает
     * их текстом (см. [ManualCheckResult]).
     *
     * Показ уведомления и отметка «виденного» — через [ManualAssignmentCheck]
     * и `AssignmentAlert`: при отказе в разрешении назначение не
     * помечается виденным и будет показано позже.
     */
    suspend fun checkAssignmentsNow(): ManualCheckResult {

        val accountId = preferences.accountId

        val result = ManualAssignmentCheck(
            hasSession = {
                accountId != null && preferences.serverToken?.isNotBlank() == true
            },
            isOnline = { networkMonitor.isOnline() },
            check = {
                if (accountId == null) {
                    Result.failure(IllegalStateException("Нет аккаунта"))
                } else {
                    /*
                     * `markSeen = false`: «виденным» назначение станет
                     * только после реального показа уведомления.
                     */
                    assignmentWatcher.check(
                        accountId = accountId,
                        markSeen = false,
                        source = AssignmentCheckSource.SCREEN
                    )
                }
            },
            notify = ::announceAssignments,
            markSeen = { items ->
                accountId?.let { id -> assignmentWatcher.markSeen(id, items) }
            }
        ).run()

        /*
         * Исходы, при которых запрос не выполнялся (нет сети, нет
         * сессии), тоже попадают в журнал: иначе диагностика показывала
         * бы «последняя проверка» старым временем и прятала причину.
         * Успех и ошибку запроса записывает сам watcher.
         */
        when (result) {
            ManualCheckResult.Offline ->
                assignmentCheckLog.recordFailure(
                    source = AssignmentCheckSource.SCREEN,
                    message = "Нет интернета"
                )

            ManualCheckResult.NoSession ->
                assignmentCheckLog.recordFailure(
                    source = AssignmentCheckSource.SCREEN,
                    message = "Нет серверной сессии"
                )

            else -> Unit
        }

        return result
    }

    /**
     * Решения пациента о напоминании по отдельным опросам (v251):
     * «напоминать в рекомендованное время» / «не напоминать».
     * Хранятся в тех же prefs, что и глобальные настройки напоминаний.
     */
    val surveyReminderRepository: SurveyReminderRepository =
        SurveyReminderRepository(preferences)

    val sessionManager: SessionManager =
        SessionManager(
            preferences = preferences,
            authRepository = authRepository,
            scope = appScope,
            authApi = RetrofitClient.authApi,
            sessionExpiry = sessionExpiry,
            isOnline = networkMonitor::isOnline
        )

    val reminderScheduler: SurveyReminderScheduler =
        SurveyReminderScheduler(appContext)

    val appLockGuard: AppLockGuard = AppLockGuard(preferences)

    /** Четырёхзначный код-пароль для входа в приложение. */
    val appLockPin: AppLockPinManager = AppLockPinManager(preferences)

    /**
     * Удаление аккаунта объявлено после сессии: сервис
     * разлогинивает пользователя, поэтому зависит от неё.
     */
    val accountDeletionService: AccountDeletionService =
        AccountDeletionService(
            database = database,
            mediaStorage = mediaStorage,
            preferences = preferences,
            sessionManager = sessionManager,
            accountQueue = accountQueue,
            alerts = accountAlerts,
            serverScope = appScope,
            isOnline = networkMonitor::isOnline
        )

    val syncCoordinator: SyncCoordinator =
        SyncCoordinator(
            scope = appScope,
            network = networkMonitor,
            session = sessionManager,
            outbox = outboxRepository,
            profile = profileRepository,
            uploader = RemoteAnswerUploader(RetrofitClient.api),
            completions = surveyCompletionRepository,
            completer = RemoteSurveyCompleter(RetrofitClient.api),
            sessionExpiry = sessionExpiry,
            onSynced = { timestamp -> preferences.lastSyncAt = timestamp }
        )

    init {
        /*
         * Журнал действий: одна короткая метка о старте контейнера.
         * Если дальше что-то упадёт, в отчёте будет видно, что процесс
         * дошёл хотя бы до создания зависимостей.
         */
        Breadcrumbs.event("app:container", "v${BuildConfig.VERSION_NAME}")

        // Токен сервера подставляется в каждый запрос, пока
        // пользователь авторизован; после выхода он стирается.
        RetrofitClient.setTokenProvider { preferences.serverToken }

        /*
         * Миграция со старых версий: раньше защита могла быть
         * включена без кода (режим «только отпечаток» или пароль
         * аккаунта вместо кода). Сейчас код обязателен, поэтому
         * без кода блокировку выключаем — иначе пользователь
         * остался бы за экраном без входа.
         */
        if (preferences.appLockEnabled && !appLockPin.isConfigured()) {
            preferences.appLockEnabled = false
        }

        sessionManager.restore()
        syncCoordinator.start()

        /*
         * Онбординг — только для новых пользователей. Аккаунты, которые
         * уже были на устройстве до этой версии, отмечаются пройденными
         * один раз: иначе после обновления приложение показало бы
         * инструкцию тем, кто им давно пользуется.
         */
        markLegacyAccounts()

        /*
         * Очереди смены пароля и удаления аккаунта разбираются сразу
         * после старта и каждый раз, когда появляется сеть: запись
         * могла остаться с прошлого запуска (сеть пропала, приложение
         * закрыли). UI этого не ждёт.
         */
        appScope.launch {
            accountQueue.processAll()
        }

        appScope.launch {
            networkMonitor.online.collect { online ->
                if (online) {
                    accountQueue.processAll()
                    /* Отчёты об ошибках, не ушедшие без сети. */
                    ErrorReporter.flushNow()
                }
            }
        }

        /*
         * Фоновая отправка очереди, переживающая закрытие приложения,
         * проверка новых назначений, ежедневное обновление списка в
         * 05:00 и страховка напоминаний.
         *
         * Все четыре постановки в очередь — в фоновой области, а не
         * прямо в `init`: первый вызов `WorkManager.getInstance`
         * поднимает собственную базу WorkManager, и на холодном старте
         * это десятки миллисекунд до первого кадра. Сами задачи
         * асинхронные, ждать их на старте нечему.
         */
        appScope.launch {
            SyncWorker.schedule(appContext)

            /*
             * Фоновая проверка новых назначений: пока приложение закрыто,
             * узнать о назначении врача больше неоткуда — push-уведомлений
             * у проекта нет.
             */
            MySurveysWorker.schedule(appContext)

            /*
             * Будильник проверки назначений: второй механизм, независимый
             * от WorkManager (v260). Ставится сразу после периодической
             * задачи — если прошивка замораживает WorkManager, проверки
             * продолжает запускать он.
             */
            scheduleAssignmentAlarm()

            /*
             * Немедленная проверка при открытии приложения: назначение,
             * сделанное, пока пациент не заходил в приложение, должно
             * показаться сразу, а не через 15 минут.
             */
            requestStartAssignmentCheck()

            /*
             * Ежедневное обновление списка опросов в 05:00: к утру на
             * Главной уже лежат назначения на сегодня, даже если пациент
             * не открывал приложение до напоминания.
             */
            DailySurveyRefreshWorker.schedule(appContext)

            /*
             * Страховка для напоминаний: если будильник потерялся или
             * система отложила его на часы, периодическая проверка
             * покажет уведомление сама (см. [ReminderDeliveryWorker]).
             */
            ReminderDeliveryWorker.schedule(appContext)

            /*
             * Очередь отчётов об ошибках: периодическая досылка, если
             * одноразовая задача из обработчика падения потерялась.
             * Отправка всё равно разрешена только в тестовой сборке и
             * только по включённому переключателю (ErrorReporter).
             */
            ErrorReportWorker.schedule(appContext)

            /* Отчёты, оставшиеся с прошлого запуска: пробуем сразу. */
            ErrorReporter.flushNow()
        }

        /*
         * Напоминания: любое изменение их настроек (время, дни, режим,
         * включено/выключено) пересобирает будильники — здесь, а не
         * только на экране настроек. Раньше расписание переставлял
         * только `SettingsViewModel`, и настройка, изменённая другим
         * путём (миграция умолчания, восстановление данных), до
         * планировщика не доезжала.
         *
         * Первое значение пропускаем: расписание уже применено чуть
         * выше — при старте приложения (`ReminderSchedulerRefresher`
         * в `HealthDiaryApp.onCreate`).
         */
        appScope.launch {
            settingsRepository.settings
                .map { it.reminders }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    ReminderSchedulerRefresher.refresh(this@AppContainer)
                }
        }

        /*
         * Список опросов изменился (обновление с сервера, новое
         * назначение, завершение прохождения) — тоже повод пересобрать
         * расписание: будильники не должны зависеть от того, открывал
         * ли пациент настройки.
         */
        appScope.launch {
            surveyRepository.changes.collect {
                ReminderSchedulerRefresher.refresh(this@AppContainer)
            }
        }

        /*
         * Вход и выход: будильник проверки назначений живёт только при
         * активной сессии. Без неё `GET api/surveys/mine` вернул бы
         * `401`, а будильник всё равно будил бы устройство каждые
         * 15 минут — на вышедшем из аккаунта телефоне это чистая трата
         * батареи.
         */
        appScope.launch {
            sessionManager.session
                .map { session -> session?.accountId }
                .distinctUntilChanged()
                .collect { accountId ->
                    if (accountId == null) {
                        cancelAssignmentAlarm()
                    } else {
                        scheduleAssignmentAlarm()
                    }
                }
        }
    }

    /**
     * Незавершённые восстановления профиля: аккаунт → задача.
     *
     * Вход запускает восстановление в фоне, а экран онбординга ждёт
     * ровно эту задачу — иначе получилось бы два GET профиля (с фото
     * в base64) на один вход.
     */
    private val profileRestoreMutex = Mutex()

    private val profileRestoreJobs = mutableMapOf<String, Deferred<Unit>>()

    /**
     * После успешного входа через сервер подтягиваем профиль из БД:
     * это и есть восстановление данных после переустановки.
     *
     * Запускается в области приложения, а не ViewModel: экран входа
     * закрывается сразу после логина, и его корутины были бы отменены.
     */
    fun restoreProfileAfterSignIn(accountId: String) {
        appScope.launch {
            awaitProfileRestore(accountId)
        }
    }

    /**
     * Дождаться восстановления профиля с сервера (или выполнить его).
     *
     * Если восстановление уже идёт — ждём его, а не начинаем второе.
     * Ошибки не пробрасываются: профиль в этом случае остаётся тем,
     * что есть на устройстве, а решение «показывать ли онбординг»
     * принимает [OnboardingStartup]. Экран входа из-за сети не
     * блокируется.
     */
    suspend fun awaitProfileRestore(accountId: String) {

        val job = profileRestoreMutex.withLock {

            profileRestoreJobs[accountId] ?: appScope.async(
                start = CoroutineStart.LAZY
            ) {
                try {
                    runCatching {
                        profileRepository.restoreFromServer(accountId)
                    }
                } finally {
                    profileRestoreMutex.withLock {
                        profileRestoreJobs.remove(accountId)
                    }
                }

                Unit
            }.also { profileRestoreJobs[accountId] = it }
        }

        job.start()
        job.await()
    }

    /**
     * Разметка «старых» аккаунтов для онбординга (один раз за установку).
     *
     * Все аккаунты, которые уже есть в локальной БД, считаются
     * прошедшими онбординг: они появились до него. Аккаунт,
     * созданный позже (регистрация и первый вход), в этот список не
     * попадёт, и новый пользователь увидит шаг «О себе».
     *
     * Чтение списка аккаунтов — один `SELECT` по маленькой таблице и
     * только при первом запуске: после разметки читается лишь флаг
     * (см. [OnboardingFlags.isSeeded]).
     */
    private fun markLegacyAccounts() {

        if (onboardingFlags.isSeeded) return

        val accountIds = database.readableDatabase.rawQuery(
            "SELECT id FROM ${AppDatabase.TABLE_ACCOUNTS}",
            null
        ).use { cursor ->

            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getString(0))
                }
            }
        }

        onboardingFlags.seedExistingAccounts(accountIds)
    }
}
