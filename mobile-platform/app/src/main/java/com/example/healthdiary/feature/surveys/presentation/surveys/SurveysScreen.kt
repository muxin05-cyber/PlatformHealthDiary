package com.example.healthdiary.feature.surveys.presentation.surveys

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.ui.AppPrompt
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.AppDialog
import com.example.healthdiary.core.ui.components.ScreenHeader
import com.example.healthdiary.core.ui.components.SectionTab
import com.example.healthdiary.core.ui.components.SectionTabs
import com.example.healthdiary.core.ui.mySurveysPrompts
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.data.repository.PatientDoctorsRepository
import com.example.healthdiary.data.repository.SurveyAcceptanceRepository
import com.example.healthdiary.data.repository.SurveyAssignmentWatcher
import com.example.healthdiary.data.repository.SurveyReminderRepository
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.feature.doctors.domain.Doctor
import com.example.healthdiary.feature.doctors.domain.DoctorRequest
import com.example.healthdiary.feature.doctors.presentation.DoctorsList
import com.example.healthdiary.feature.doctors.presentation.DoctorsViewModel
import com.example.healthdiary.feature.doctors.presentation.components.DoctorConsentDialog
import com.example.healthdiary.feature.doctors.presentation.components.DoctorInfoDialog
import com.example.healthdiary.feature.doctors.presentation.components.DoctorRemoveDialog
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting
import com.example.healthdiary.feature.surveys.domain.SurveysTab
import com.example.healthdiary.feature.surveys.presentation.components.NewAssignmentDialog
import com.example.healthdiary.feature.surveys.presentation.components.SurveyDetailDialog
import com.example.healthdiary.feature.surveys.presentation.components.SurveyReminderDialog
import com.example.healthdiary.feature.surveys.presentation.mine.MySurveysList
import com.example.healthdiary.feature.surveys.presentation.mine.MySurveysViewModel

/**
 * Экран «Опросы» (v287) — вместо прежней вкладки «Мои опросы».
 *
 * Два раздела под одной шапкой:
 *  - **«Мои опросы»** — прежний список опросов пациента ([MySurveysList]);
 *  - **«Мои врачи»** — кто видит его данные, с какой даты, и удаление
 *    врача из пациентов ([DoctorsList]).
 *
 * Шапка и переключатель разделов общие и стоят над списком, а не внутри
 * него: раздел — это не карточка, а состояние экрана, и при прокрутке
 * длинного списка переключатель остаётся на месте. Шапка называет
 * **экран** («Опросы»), а переключатель — **раздел**: пациент всегда
 * видит, где он находится и какие ещё разделы есть.
 *
 * <h2>Всплывающие окна</h2>
 *
 * Все окна экрана идут через общую очередь ([com.example.healthdiary.core.ui.PromptQueue]):
 * пока очередь занята онбордингом, кодом-паролем или точными
 * напоминаниями, окна ждут. Здесь же решается их порядок
 * ([mySurveysPrompts]): сначала согласие на добавление врача (вопрос о
 * доступе к медицинским данным), затем «Вам назначен опрос», затем
 * вопрос о времени напоминания.
 *
 * Согласие — **два окна**: «Разрешить» не открывает доступ сразу, а
 * показывает предупреждение «Врач увидит: имя, возраст, город,
 * хронические заболевания, ваши опросы и ответы» и кнопку
 * «Подтвердить». Пока окно открыто, наблюдатель закрывает глаза на
 * новые запросы — они встают в очередь окна, а не поверх него.
 *
 * @param patientDoctorsRepository врачи пациента: запросы, список,
 *        подтверждение, отказ, удаление
 * @param isSelected вкладка на экране: оба раздела перечитывают данные
 *        без ожидания свайпа
 * @param onDoctorRequestsDetected найден новый запрос — системное
 *        уведомление (канал «Системные»)
 * @param onDoctorRequestHandled пациент ответил на запрос — уведомление
 *        снимается
 * @param doctorRequests счётчик «открой „Мои врачи“»: нажатие на
 *        уведомление о запросе
 * @param doctorRequestId запрос, к которому ведёт уведомление
 *        («Разрешить»): окно согласия показывается сразу
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SurveysScreen(
    accountId: String,
    surveyRepository: SurveyRepository,
    assignmentWatcher: SurveyAssignmentWatcher,
    /** Решения о напоминании по опросам (v251). */
    surveyReminderRepository: SurveyReminderRepository,
    /** Принятие/отклонение назначений (v259): фильтр списка. */
    surveyAcceptanceRepository: SurveyAcceptanceRepository,
    /** Врачи пациента: «Мои врачи» и согласие на добавление (v287). */
    patientDoctorsRepository: PatientDoctorsRepository,
    /** Открыть экран поиска (оверлей поверх вкладок). */
    onOpenSearch: () -> Unit,
    /** Открыть прохождение по его id (`GET api/surveys` → `id`). */
    onOpenSurvey: (String) -> Unit,
    /** Перейти на вкладку «Опросы» (кнопка «Открыть» в диалоге). */
    onOpenMySurveys: () -> Unit = {},
    /**
     * Вкладка сейчас на экране: при возврате на неё список
     * перечитывается без ожидания свайпа.
     */
    isSelected: Boolean = true,
    /**
     * Пересобрать будильники после решения о напоминании по опросу.
     * Приходит из `MainActivity`: экран не должен знать про
     * AlarmManager, а `ReminderSchedulerRefresher` — про экран.
     */
    onRemindersChanged: () -> Unit = {},
    /**
     * Времена напоминаний из настроек приложения («10:00»).
     *
     * Нужны окну «Врач рекомендует 09:00»: пациент должен видеть оба
     * времени сразу, чтобы осознанно выбрать «оставить мои
     * напоминания». Пустой список — своих напоминаний нет (или они
     * выключены).
     */
    reminderTimes: List<String> = emptyList(),
    /**
     * Опрос открыт — ежедневные напоминания о нём снимаются.
     * Приходит из `MainActivity` (`AssignmentReminderScheduler`).
     */
    onAssignmentHandled: (MySurveyItem) -> Unit = {},
    /**
     * Новое назначение найдено в реальном времени — показать системное
     * уведомление (v258). Приходит из `MainActivity`
     * (`NewAssignmentNotifier.notify`); экран не знает про Android.
     */
    onAssignmentsDetected: (List<MySurveyItem>) -> Unit = {},
    /** Запрос врача найден — уведомление в канале «Системные» (v287). */
    onDoctorRequestsDetected: (List<DoctorRequest>) -> Unit = {},
    /** На запрос ответили — уведомление о нём снимается. */
    onDoctorRequestHandled: (DoctorRequest) -> Unit = {},
    /**
     * Какое окно очереди разрешено показывать прямо сейчас
     * (`MainActivity` → `PromptQueue.next()`).
     *
     * Диалоги экрана — «Врач хочет добавить вас в пациенты», «Вам
     * назначен опрос» и вопрос о напоминании — показываются, только
     * когда очередь дошла до них: иначе они накладывались бы на
     * предложение код-пароля или поверх онбординга. `null` — очередь
     * занята другим окном.
     */
    activePrompt: AppPrompt? = null,
    /** Экран заявляет своё окно в очередь: `available = false` — снимает. */
    onPromptAvailable: (AppPrompt, Boolean) -> Unit = { _, _ -> },
    /** Окно закрыто ответом — очередь двигается дальше. */
    onPromptClosed: (AppPrompt) -> Unit = {},
    /**
     * Счётчик «открой „Опросы“»: пришёл из уведомления о новом
     * назначении (v259).
     */
    assignmentRequest: Long = 0L,
    /** Счётчик «открой „Мои врачи“»: уведомление о запросе врача (v287). */
    doctorRequests: Long = 0L,
    /** Запрос из уведомления «Разрешить»: окно согласия сразу. */
    doctorRequestId: String? = null,
    surveyViewModel: MySurveysViewModel = viewModel(
        /*
         * Ключ по аккаунту: после выхода и входа другим пользователем
         * на экране не должны остаться чужие опросы.
         */
        key = "my_surveys_$accountId",
        factory = viewModelFactory {
            MySurveysViewModel(
                accountId = accountId,
                surveyRepository = surveyRepository,
                assignmentWatcher = assignmentWatcher,
                surveyReminderRepository = surveyReminderRepository,
                acceptanceRepository = surveyAcceptanceRepository,
                onRemindersChanged = onRemindersChanged,
                onAssignmentHandled = onAssignmentHandled,
                onAssignmentsDetected = onAssignmentsDetected
            )
        }
    ),
    doctorsViewModel: DoctorsViewModel = viewModel(
        key = "doctors_$accountId",
        factory = viewModelFactory {
            DoctorsViewModel(
                patientDoctorsRepository = patientDoctorsRepository,
                onRequestsDetected = onDoctorRequestsDetected,
                onRequestHandled = onDoctorRequestHandled
            )
        }
    )
) {

    val surveysState by surveyViewModel.uiState.collectAsStateWithLifecycle()

    val doctorsState by doctorsViewModel.uiState.collectAsStateWithLifecycle()

    /* Раздел экрана. По умолчанию — опросы, как было до v287. */
    var tab by rememberSaveable { mutableStateOf(SurveysTab.DEFAULT) }

    /*
     * Окна экрана. Показываются только тогда, когда до них дошла общая
     * очередь (см. `PromptQueue` в `MainActivity`).
     */
    val assignmentDialog = surveysState.assignmentDialog

    val newAssignment = assignmentDialog.item

    val reminderPrompt = surveysState.reminderPrompt

    val consentRequest = doctorsState.requestDialog.request

    /*
     * Заявка в очередь. Ключи — сами окна: после ответа на одно
     * появляется следующее (и следующая заявка), а когда показывать
     * больше нечего, заявка снимается.
     *
     * Порядок задаёт `mySurveysPrompts`: согласие на добавление врача
     * важнее назначения, а вопрос о рекомендованном времени не
     * заявляется, пока пациент не ответил на назначение.
     *
     * Колбэк берётся через `rememberUpdatedState`: он приходит из
     * `MainActivity` и пересоздаётся на каждой перерисовке, а
     * перезапускать заявку из-за этого нельзя.
     */
    val offerPrompt = rememberUpdatedState(onPromptAvailable)

    val offeredPrompts = mySurveysPrompts(
        hasDoctorRequest = consentRequest != null,
        hasAssignment = newAssignment != null,
        hasReminder = reminderPrompt != null
    )

    DisposableEffect(
        consentRequest?.requestId,
        newAssignment?.id,
        reminderPrompt?.item?.id
    ) {

        offeredPrompts.forEach { prompt ->
            offerPrompt.value(prompt, true)
        }

        onDispose {
            offeredPrompts.forEach { prompt ->
                offerPrompt.value(prompt, false)
            }
        }
    }

    /* Прохождение подобрано — открываем его тем же путём, что Главная. */
    LaunchedEffect(surveyViewModel) {
        surveyViewModel.openSession.collect { surveyId ->
            onOpenSurvey(surveyId)
        }
    }

    /*
     * Возврат в приложение: списки могли измениться, пока пациент был
     * в другом приложении или в фоне. Тихо — уже показанные карточки
     * не стираются, если сети нет.
     */
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, surveyViewModel, doctorsViewModel) {

        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                surveyViewModel.refreshOnReturn()
                doctorsViewModel.refreshOnReturn()
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    /*
     * Наблюдение в реальном времени: пока экран виден, списки тихо
     * перечитываются раз в минуту — назначение и запрос врача
     * появляются сразу после действия врача, а не после перезапуска.
     * В фоне оба цикла стоят.
     *
     * Экран составляется уже после ON_START, и наблюдатель не получает
     * прошедшее событие: без проверки текущего состояния первый цикл
     * проверки запускался бы только после возврата из фона.
     */
    DisposableEffect(lifecycleOwner, surveyViewModel, doctorsViewModel) {

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    surveyViewModel.startWatching()
                    doctorsViewModel.startWatching()
                }

                Lifecycle.Event.ON_STOP -> {
                    surveyViewModel.stopWatching()
                    doctorsViewModel.stopWatching()
                }

                else -> Unit
            }
        }

        lifecycleOwner.lifecycle.addObserver(observer)

        if (lifecycleOwner.lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)
        ) {
            surveyViewModel.startWatching()
            doctorsViewModel.startWatching()
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            surveyViewModel.stopWatching()
            doctorsViewModel.stopWatching()
        }
    }

    /* Возврат на вкладку: обновляем без ожидания свайпа. */
    LaunchedEffect(isSelected) {
        if (isSelected) {
            surveyViewModel.refreshOnReturn()
            doctorsViewModel.refreshOnReturn()
        }
    }

    /*
     * Нажали уведомление «Вам назначен опрос» (v259): окно назначения
     * показывается снова, даже если в этой сессии пациент ответил
     * «Позже». Без этого непринятый опрос, скрытый из списка, стал бы
     * недостижимым до перезапуска приложения.
     */
    LaunchedEffect(assignmentRequest) {
        if (assignmentRequest > 0L) surveyViewModel.onAssignmentDialogRequested()
    }

    /*
     * Нажали уведомление о запросе врача (v287): открываем раздел
     * «Мои врачи» и показываем окно согласия — даже если пациент уже
     * закрывал его в этой сессии.
     */
    LaunchedEffect(doctorRequests) {

        if (doctorRequests <= 0L) return@LaunchedEffect

        tab = SurveysTab.Doctors

        doctorsViewModel.onConsentRequested(doctorRequestId)
    }

    /*
     * Ответ на запрос отправлен («Подтвердить» или «Не разрешать») —
     * показываем раздел «Мои врачи»: пациент сразу видит, что
     * изменилось (карточка врача появилась или запрос исчез), и
     * подтверждение над списком. Сообщение ставится только после
     * успешного ответа сервера, поэтому ошибка сети раздел не
     * переключает.
     */
    LaunchedEffect(doctorsState.message) {

        if (doctorsState.message != null) tab = SurveysTab.Doctors
    }

    AppBackground(modifier = Modifier.fillMaxSize()) {

        Column(modifier = Modifier.fillMaxSize()) {

            /*
             * Шапка и разделы. Общие для двух списков: экран называется
             * «Опросы», а раздел выбирается переключателем под ним.
             */
            Column(
                modifier = Modifier.padding(
                    start = Dimens.screenPadding,
                    end = Dimens.screenPadding,
                    top = Dimens.screenPadding
                )
            ) {

                ScreenHeader(title = SurveysTab.SCREEN_TITLE)

                Spacer(modifier = Modifier.height(12.dp))

                SectionTabs(
                    tabs = listOf(
                        SectionTab(title = SurveysTab.Mine.title),
                        SectionTab(
                            title = SurveysTab.Doctors.title,
                            /* Сколько запросов ждёт ответа — видно и без окна. */
                            badge = doctorsState.waitingCount
                        )
                    ),
                    selectedIndex = tab.ordinal,
                    onSelect = { index ->
                        tab = SurveysTab.entries.getOrElse(index) { SurveysTab.DEFAULT }
                    }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            PullToRefreshBox(
                isRefreshing = if (tab == SurveysTab.Mine) {
                    surveysState.isLoading
                } else {
                    doctorsState.isLoading
                },
                onRefresh = {
                    when (tab) {
                        SurveysTab.Mine -> {
                            surveyViewModel.refresh()
                            doctorsViewModel.refreshOnReturn()
                        }

                        SurveysTab.Doctors -> doctorsViewModel.refresh()
                    }
                },
                modifier = Modifier.fillMaxSize()
            ) {

                when (tab) {

                    SurveysTab.Mine -> {

                        MySurveysList(
                            state = surveysState,
                            onOpenSearch = onOpenSearch,
                            onSurveySelected = surveyViewModel::onSurveySelected,
                            onDeleteRequested = surveyViewModel::onDeleteRequested,
                            onOpenAssignmentDialog =
                                surveyViewModel::onAssignmentDialogRequested,
                            onRetry = surveyViewModel::retry,
                            onDismissMessage = surveyViewModel::onDismissMessage
                        )
                    }

                    SurveysTab.Doctors -> {

                        DoctorsList(
                            state = doctorsState,
                            onAnswerRequested = doctorsViewModel::onAnswerRequested,
                            onDoctorSelected = doctorsViewModel::onDoctorSelected,
                            onRemoveRequested = doctorsViewModel::onRemoveRequested,
                            onRetry = doctorsViewModel::retry,
                            onDismissMessage = doctorsViewModel::onDismissMessage
                        )
                    }
                }
            }
        }
    }

    // ── Окна раздела «Мои опросы» ───────────────────────────────────

    val selected = surveysState.selected

    if (selected != null) {

        SurveyDetailDialog(
            item = selected,
            accountId = accountId,
            surveyRepository = surveyRepository,
            onDismiss = surveyViewModel::onDismissDetails,
            /*
             * «Удалить» из деталей: сначала ставим цель удаления, затем
             * закрываем детали — подтверждение показывает сам экран, и
             * два диалога не накладываются друг на друга.
             */
            onDelete = {
                surveyViewModel.onDeleteRequested(selected)
                surveyViewModel.onDismissDetails()
            }
        )
    }

    /*
     * Подтверждение удаления. Текст прямо говорит, что произойдёт:
     * опрос исчезнет из «Моих», новые назначаться не будут, а ответы
     * останутся у врача — иначе пациент боится потерять историю.
     */
    val deleteTarget = surveysState.deleteTarget

    if (deleteTarget != null) {

        val deleteTitle = SurveyFormatting.titleLabel(deleteTarget.title)
            .ifBlank { "Опрос" }

        AppDialog(
            icon = Icons.Outlined.DeleteOutline,
            title = "Удалить опрос?",
            description = "«$deleteTitle» исчезнет из «Моих опросов»: новые " +
                    "прохождения больше не назначаются, а ответы и история " +
                    "останутся у врача.",
            error = surveysState.deleteError,
            confirmText = "Удалить",
            dismissText = "Отмена",
            destructive = true,
            isLoading = surveysState.isDeleting,
            onConfirm = surveyViewModel::onConfirmDelete,
            onDismissRequest = surveyViewModel::onDismissDelete
        )
    }

    /*
     * Диалог нового назначения — самый свежий первым (v258).
     *
     * Два шага, оба из `AssignmentDialogState`:
     *  • сводка — hero-плашка и кнопки «Позже» / «Подробнее»;
     *  • подробности — та же карточка опроса, что в «Моих опросах»
     *    (`SurveyDetailDialog`, v259), но сверху два действия:
     *    «Отклонить» слева и «Принять опрос» справа.
     *
     * Показывается только когда очередь дошла до него: до этого окно
     * ждёт в очереди (см. `DisposableEffect` выше).
     */
    if (newAssignment != null &&
        activePrompt == AppPrompt.NEW_ASSIGNMENT &&
        deleteTarget == null &&
        selected == null &&
        consentRequest == null
    ) {

        if (assignmentDialog.showsDetails) {

            SurveyDetailDialog(
                item = newAssignment,
                accountId = accountId,
                surveyRepository = surveyRepository,
                /*
                 * Крестик, тап мимо и системная «Назад» — возврат к
                 * диалогу назначения, **не** принятие: пациент мог
                 * просто посмотреть опрос.
                 */
                onDismiss = surveyViewModel::onNewAssignmentBackToSummary,
                /* Удалять опрос из окна назначения нечего: его нет в списке. */
                onDelete = null,
                /* «Отклонить»: скрыть назначение, в список не добавлять. */
                onDecline = {
                    surveyViewModel.onNewAssignmentDecline(newAssignment)
                    onPromptClosed(AppPrompt.NEW_ASSIGNMENT)
                },
                /* «Принять опрос»: добавить в «Мои опросы» и закрыть окна. */
                onAccept = {
                    onOpenMySurveys()
                    surveyViewModel.onNewAssignmentAccept(newAssignment)
                    onPromptClosed(AppPrompt.NEW_ASSIGNMENT)
                }
            )
        } else {

            NewAssignmentDialog(
                item = newAssignment,
                /* «Позже»: отложить решение — опрос скрыт, окно вернётся (v259). */
                onLater = {
                    surveyViewModel.onNewAssignmentLater(newAssignment)
                    onPromptClosed(AppPrompt.NEW_ASSIGNMENT)
                },
                /* «Подробнее»: второй шаг, сводка остаётся в очереди. */
                onDetails = {
                    onOpenMySurveys()
                    surveyViewModel.onNewAssignmentShowDetails()
                }
            )
        }
    }

    /*
     * Вопрос «присылать напоминание в рекомендованное время?» (v251).
     *
     * Порядок диалогов задаёт очередь, а не этот `if`: «Вам назначен
     * опрос» имеет приоритет выше, вопрос о напоминании — ниже, поэтому
     * сначала показывается назначение. Остальные диалоги — детали и
     * удаление — важнее: пока они открыты, вопрос ждёт, иначе на экране
     * оказалось бы три окна сразу.
     */
    if (reminderPrompt != null &&
        activePrompt == AppPrompt.SURVEY_REMINDER &&
        deleteTarget == null &&
        selected == null &&
        consentRequest == null
    ) {

        SurveyReminderDialog(
            surveyTitle = SurveyFormatting
                .titleLabel(reminderPrompt.item.title)
                .ifBlank { "Опрос" },
            time = reminderPrompt.time,
            currentTimes = reminderTimes,
            fromClinician = reminderPrompt.fromClinician,
            onAgree = {
                surveyViewModel.onReminderAgree(reminderPrompt)
                onPromptClosed(AppPrompt.SURVEY_REMINDER)
            },
            /*
             * «Оставить мои напоминания» (v253): решение запоминается,
             * но отдельное правило и будильник не создаются — расписание
             * из настроек остаётся ровно таким, каким было.
             */
            onKeepSettings = {
                surveyViewModel.onReminderKeepCurrent(reminderPrompt)
                onPromptClosed(AppPrompt.SURVEY_REMINDER)
            }
        )
    }

    // ── Окна раздела «Мои врачи» (v287) ─────────────────────────────

    /*
     * Согласие на добавление врача — два шага: вопрос («Разрешить» /
     * «Не разрешать») и предупреждение («Подтвердить»). Показывается
     * поверх всего, кроме собственных деталей и удаления: доступ к
     * медицинским данным пациент подтверждает осознанно и первым.
     */
    if (consentRequest != null &&
        activePrompt == AppPrompt.DOCTOR_REQUEST &&
        selected == null &&
        deleteTarget == null
    ) {

        DoctorConsentDialog(
            state = doctorsState.requestDialog,
            isAnswering = doctorsState.isAnswering,
            error = doctorsState.answerError,
            onAllow = doctorsViewModel::onAllowRequested,
            onConfirm = doctorsViewModel::onConfirmApprove,
            /*
             * Ответ на запрос ждёт сервер: окно закрывается само, когда
             * пришёл ответ (или ошибка), поэтому слот очереди
             * освобождается эффектом ниже, а не здесь.
             */
            onDecline = doctorsViewModel::onDeclineRequested,
            onBackFromWarning = doctorsViewModel::onWarningDismissed,
            onDismiss = doctorsViewModel::onConsentDismissed
        )
    }

    /*
     * Окно согласия закрылось (ответили, отклонили, закрыли) —
     * освобождаем слот очереди. Делается эффектом, а не в обработчике
     * кнопки: ответ на запрос идёт на сервер, и закрывать окно раньше
     * ответа — значит не показать пациенту ошибку «нет сети».
     */
    LaunchedEffect(consentRequest) {

        if (consentRequest != null) return@LaunchedEffect

        if (activePrompt == AppPrompt.DOCTOR_REQUEST) {
            onPromptClosed(AppPrompt.DOCTOR_REQUEST)
        }
    }

    /* «Запретить доступ»: подтверждение с последствиями (v287). */
    val removeTarget: Doctor? = doctorsState.removeTarget

    /*
     * Окно «О враче» (v289): нажатие на карточку подтверждённого врача.
     * Показывается поверх списка; «Запретить доступ» из него открывает то
     * же подтверждение с последствиями, что и кнопка на карточке.
     */
    val selectedDoctor: Doctor? = doctorsState.selected

    if (selectedDoctor != null && removeTarget == null) {

        DoctorInfoDialog(
            doctor = selectedDoctor,
            onRemove = doctorsViewModel::onRemoveRequested,
            onDismiss = doctorsViewModel::onDismissDoctorDetails
        )
    }

    if (removeTarget != null) {

        DoctorRemoveDialog(
            doctor = removeTarget,
            isRemoving = doctorsState.isRemoving,
            error = doctorsState.removeError,
            onConfirm = doctorsViewModel::onConfirmRemove,
            onDismiss = doctorsViewModel::onDismissRemove
        )
    }
}
