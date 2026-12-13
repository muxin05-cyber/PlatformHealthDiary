package com.example.healthdiary.feature.surveys.presentation.mine

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.SurveyAcceptanceRepository
import com.example.healthdiary.data.repository.SurveyAssignmentWatcher
import com.example.healthdiary.data.repository.SurveyReminderRepository
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.data.repository.toCandidate
import com.example.healthdiary.feature.surveys.domain.AssignmentAcceptance
import com.example.healthdiary.feature.surveys.domain.AssignmentDialogState
import com.example.healthdiary.feature.surveys.domain.AssignmentWatch
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting
import com.example.healthdiary.feature.surveys.domain.SurveyInstanceCandidate
import com.example.healthdiary.feature.surveys.domain.SurveyOccurrence
import com.example.healthdiary.feature.surveys.domain.SurveyReminderPrompt
import com.example.healthdiary.feature.surveys.domain.withResumedProgress
import com.example.healthdiary.feature.surveys.domain.pickSurveyInstance
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Вопрос «присылать напоминание в рекомендованное время?» (v251).
 *
 * Готов к показу в диалоге: опрос, время `"HH:mm"` и источник
 * рекомендации. Источник нужен для текста: у назначенного врачом
 * опроса он «Врач рекомендует…», у добавленного самим пациентом —
 * «В опросе указано время…».
 */
data class ReminderPrompt(
    val item: MySurveyItem,
    val time: String,
    /** Опрос назначил врач (`assignedBy.kind = clinician`). */
    val fromClinician: Boolean
)

/**
 * Состояние вкладки «Мои опросы».
 *
 * [active] и [completed] — уже разложенные группы: активные первыми,
 * внутри — по моменту последней активности (см. [SurveyFormatting]).
 * Обе группы содержат **только принятые** назначения (v259): пока
 * пациент не нажал «Принять опрос», его там нет.
 * [selected] — карточка, открытая в диалоге деталей.
 * [assignmentDialog] — окно «Вам назначен опрос»: очередь назначений и
 * шаг окна (сводка или «Подробнее»), см. [AssignmentDialogState].
 * [reminderPrompt] — опрос, по которому нужно спросить про
 * напоминание в рекомендованное время; показывается после диалога
 * нового назначения и только по принятым опросам.
 */
data class MySurveysUiState(
    val isLoading: Boolean = true,
    val isLoaded: Boolean = false,
    /** Ошибка загрузки списка: показывается вместо списка. */
    val error: String? = null,
    val active: List<MySurveyItem> = emptyList(),
    val completed: List<MySurveyItem> = emptyList(),
    /** Опрос, открытый в диалоге деталей. */
    val selected: MySurveyItem? = null,
    /** Идёт подготовка прохождения (кнопка «Начать/Продолжить»). */
    val isOpening: Boolean = false,
    /** Ошибка действия: не сбрасывает список. */
    val actionError: String? = null,
    /** Сообщение об успехе («Опрос добавлен…»). */
    val message: String? = null,
    /** Опрос, который пациент собирается удалить (диалог подтверждения). */
    val deleteTarget: MySurveyItem? = null,
    /** Идёт удаление: кнопки диалога заблокированы. */
    val isDeleting: Boolean = false,
    /** Ошибка удаления: показывается в диалоге подтверждения. */
    val deleteError: String? = null,
    /** Окно «Вам назначен опрос»: очередь и текущий шаг (v258). */
    val assignmentDialog: AssignmentDialogState = AssignmentDialogState(),
    /**
     * Опрос, по которому нужно спросить про напоминание в
     * рекомендованное время. Один вопрос за раз; следующий опрос
     * выбирается после ответа на текущий.
     */
    val reminderPrompt: ReminderPrompt? = null,
    /**
     * Сколько назначений ждут решения (v259): они не показаны в списке,
     * но и не потеряны — пациент нажал «Позже» и может вернуться к ним
     * кнопкой «Открыть назначение».
     */
    val pendingAssignments: Int = 0
) {

    val isEmpty: Boolean
        get() = active.isEmpty() && completed.isEmpty()
}

/**
 * «Мои опросы»: список опросов пациента и переход к прохождению.
 *
 * Источник — `GET api/surveys/mine` (список **опросов**, включая
 * завершённые). Кэша нет: статус и «последнее прохождение» меняются на
 * сервере, а пациент должен видеть правду о том, что уже пройдено.
 *
 * Открыть прохождение можно только по `id` прохождения из
 * `GET api/surveys`. С v179 сервер отдаёт `templateId` и в «Моих опросах»,
 * и в прохождениях, поэтому кнопка «Начать/Продолжить» находит прохождение
 * точным совпадением шаблона (`pickSurveyInstance`); для ответов старого
 * сервера остаётся прежний подбор по моменту начала, категории и числу
 * вопросов. Если подобрать не удалось, экран честно говорит «прохождение
 * не готово», а не открывает чужой опрос с той же категорией.
 *
 * Чтение списка идёт через [SurveyAssignmentWatcher]: он же отличает
 * новые назначения от уже виденных, поэтому любое обновление списка
 * (старт, возврат на вкладку, свайп вниз) может показать диалог о
 * новом назначении, когда приложение открыто.
 *
 * <h2>Реальное время (v258)</h2>
 *
 * Раньше проверка шла только при запуске, возврате в приложение и
 * свайпе: врач назначал опрос, приложение было открыто — и пациент
 * узнавал о назначении лишь после перезапуска. Теперь, пока экран
 * виден, запущен [startWatching]: раз в [WATCH_INTERVAL_MS] список
 * перечитывается тихо, и окно «Вам назначен опрос» появляется без
 * действий пациента.
 *
 * Найденные назначения сразу уходят и в системное уведомление
 * ([onAssignmentsDetected] → `NewAssignmentNotifier`): если приложение
 * свернули в ту же секунду, пациент всё равно увидит уведомление, а не
 * пустой экран при следующем запуске. Уведомление и окно используют
 * один ключ «шаблон + `assignedAt`», поэтому повторов в шторке нет.
 *
 * <h2>Принятие назначения (v259)</h2>
 *
 * Список показывает **только принятые** назначения
 * ([AssignmentAcceptance]): пока пациент не нажал «Принять опрос», опрос
 * скрыт — и здесь, и на Главной. «Позже» откладывает решение (опрос
 * скрыт, назначение остаётся в очереди окон, напоминания идут),
 * «Отклонить» скрывает его с записанным решением. Побочный и нужный
 * эффект: вопрос «Врач рекомендует проходить в 09:00. Присылать?»
 * считается по видимому списку, поэтому не может всплыть раньше
 * назначения — только после того, как опрос принят.
 */
class MySurveysViewModel(
    private val accountId: String,
    private val surveyRepository: SurveyRepository,
    private val assignmentWatcher: SurveyAssignmentWatcher,
    /** Решения пациента о напоминании по отдельным опросам (v251). */
    private val surveyReminderRepository: SurveyReminderRepository,
    /**
     * Принятие/отклонение назначений (v259): по нему фильтруется список.
     *
     * Хранилище общее с Главной, поэтому «Принять опрос» сразу делает
     * опрос видимым на обеих вкладках, а «Позже» — скрытым.
     */
    private val acceptanceRepository: SurveyAcceptanceRepository,
    /**
     * Пересобрать будильники после изменения решения. Экран не знает
     * про Android-планировщик, поэтому обновление приходит готовым
     * колбэком (`MainActivity` → `ReminderSchedulerRefresher.refresh`).
     */
    private val onRemindersChanged: () -> Unit = {},
    /**
     * Опрос открыт (из диалога нового назначения, из карточки или
     * деталей) — ежедневные напоминания о нём больше не нужны.
     *
     * Экран тоже не должен знать про WorkManager: снятие цепочки
     * приходит готовым колбэком из `MainActivity`
     * (`AssignmentReminderScheduler.disarm`). Ошибка сети или закрытие
     * приложения на этом шаге ничего не ломает — воркер напоминаний всё
     * равно остановится, увидев, что опрос пройден.
     */
    private val onAssignmentHandled: (MySurveyItem) -> Unit = {},
    /**
     * В реальном времени нашлись новые назначения — показать системное
     * уведомление (v258).
     *
     * Приходит из `MainActivity` (`NewAssignmentNotifier.notify`):
     * экран не знает про Android-уведомления, а `AppContainer` — про
     * экран. Раньше о новых назначениях уведомлял только фоновый
     * воркер, а открытый экран помечал назначение «виденным» молча —
     * уведомление не приходило никогда.
     */
    private val onAssignmentsDetected: (List<MySurveyItem>) -> Unit = {}
) : ViewModel() {

    private val _uiState = MutableStateFlow(MySurveysUiState())

    val uiState: StateFlow<MySurveysUiState> = _uiState.asStateFlow()

    /**
     * Прохождение выбрано: экран просит MainActivity открыть его поверх
     * вкладок (тот же путь, что у карточек Главной).
     */
    private val _openSession = MutableSharedFlow<String>(extraBufferCapacity = 1)

    val openSession: SharedFlow<String> = _openSession.asSharedFlow()

    private var loadJob: Job? = null

    /** Цикл наблюдения в реальном времени (см. [startWatching]). */
    private var watchJob: Job? = null

    /**
     * Назначения, о которых диалог уже показан. Ключи, а не сами карточки:
     * пока идёт фоновая загрузка по сигналу [SurveyRepository.changes],
     * ответ сервера может прийти с тем же «новым» назначением, и диалог
     * не должен всплыть второй раз.
     *
     * Сюда попадают и «Позже»/«Отклонить» (v259): назначение остаётся в
     * очереди prefs и вернётся при следующем запуске, но в этой сессии
     * окно не повторяется — иначе через минуту тихой проверки оно
     * всплыло бы снова.
     */
    private val acknowledgedKeys = mutableSetOf<String>()

    /**
     * Последний прочитанный список «Моих опросов» — весь, включая
     * непринятые назначения.
     *
     * Нужен, чтобы пересобрать видимые группы без сети: после «Принять
     * опрос» меняется только решение пациента, а не ответ сервера.
     */
    private var lastItems: List<MySurveyItem> = emptyList()

    /**
     * Прохождения из локального кэша (v289).
     *
     * Нужны, чтобы понять, что опрос **возобновлён**: сервер в
     * `GET api/surveys/mine` отдаёт одну запись на шаблон и может
     * продолжать говорить «завершён», хотя пациент только что начал
     * новое прохождение. Набор шаблонов считается чистой функцией
     * ([SurveyOccurrence.resumedTemplates]).
     */
    private var localInstances: List<SurveyInstanceCandidate> = emptyList()

    init {

        /*
         * Опрос добавлен из поиска, открыт кодом или пройден — список
         * перечитывается сам. Без подписки карточка «В работе»
         * оставалась бы до перезапуска приложения.
         */
        viewModelScope.launch {
            surveyRepository.changes.collect {
                load(silent = true)
            }
        }

        load()
    }

    /** Обновить список (кнопка «Обновить» и свайп вниз). */
    fun refresh() {
        load()
    }

    /**
     * Автообновление при возврате на вкладку и при возврате в
     * приложение: не стирает уже показанный список, если сети нет.
     */
    fun refreshOnReturn() {
        load(silent = true)
    }

    /** Повторить загрузку после ошибки. */
    fun retry() {
        load()
    }

    // ── Наблюдение в реальном времени (v258) ────────────────────────

    /**
     * Начать тихую проверку списка, пока экран виден.
     *
     * Окно «Вам назначен опрос» должно появляться, когда врач назначил
     * опрос, а приложение открыто, — без перезапуска и без свайпа.
     * Интервал [WATCH_INTERVAL_MS] выбран так, чтобы назначение
     * появлялось «в пределах минуты» и чтобы запросов к серверу не
     * стало заметно больше: `GET api/surveys/mine` — один лёгкий
     * запрос, а догрузка определений внутри проверки сама ограничена
     * паузой в 5 минут.
     *
     * Повторный вызов безопасен: второй цикл не запускается.
     */
    fun startWatching() {

        if (watchJob?.isActive == true) return

        watchJob = viewModelScope.launch {

            while (isActive) {

                delay(WATCH_INTERVAL_MS)

                load(silent = true)
            }
        }
    }

    /** Экран ушёл в фон — проверка останавливается (батарея и сеть). */
    fun stopWatching() {

        watchJob?.cancel()
        watchJob = null
    }

    fun onSurveySelected(item: MySurveyItem) {
        _uiState.update { it.copy(selected = item, actionError = null) }
    }

    fun onDismissDetails() {
        _uiState.update {
            it.copy(selected = null, actionError = null, isOpening = false)
        }
    }

    fun onDismissActionError() {
        _uiState.update { it.copy(actionError = null, deleteError = null) }
    }

    fun onDismissMessage() {
        _uiState.update { it.copy(message = null) }
    }

    /** Код доступа принят: перечитываем список и сообщаем об успехе. */
    fun onCodeRedeemed() {
        _uiState.update { it.copy(message = "Опрос добавлен в «Мои опросы»") }
        load(silent = true)
    }

    // ── Новые назначения ────────────────────────────────────────────

    /**
     * «Позже» в окне назначения (v258): окно закрывается, **решение
     * отложено** — опрос не попадает ни в «Мои опросы», ни на Главную
     * (v259), назначение остаётся в очереди окон, ежедневные напоминания
     * продолжаются, а диалог вернётся при следующей проверке.
     *
     * Вопрос «Врач рекомендует проходить в 09:00. Присылать?» больше не
     * задаётся, пока пациент сам не примет опрос или не откроет его:
     * раньше «Позже» закрывало окно, и поверх сразу всплывал вопрос о
     * времени — пациент ещё не видел опрос, а его уже спрашивали.
     */
    fun onNewAssignmentLater(item: MySurveyItem) =
        answerAssignment(item, AssignmentAcceptance.Choice.LATER)

    /**
     * «Отклонить» в карточке назначения (v258, v259) — то же, что
     * «Позже»: опрос скрыт, в список не добавляется, напоминания о нём
     * продолжаются. Отличается только записанным решением
     * ([AssignmentAcceptance.DECLINED]), чтобы отказ не выглядел как
     * «ещё не спрашивали».
     */
    fun onNewAssignmentDecline(item: MySurveyItem) =
        answerAssignment(item, AssignmentAcceptance.Choice.DECLINE)

    /**
     * «Принять опрос» (v259): назначение принято — опрос появляется в
     * «Моих опросах» и на Главной, окно назначения закрывается
     * окончательно (напоминания о назначении при этом продолжаются:
     * опрос принят, но ещё не пройден).
     *
     * Вопрос о рекомендованном времени становится уместным: снимаем
     * отметку «отложено».
     */
    fun onNewAssignmentAccept(item: MySurveyItem) =
        answerAssignment(item, AssignmentAcceptance.Choice.ACCEPT)

    /**
     * «Подробнее»: второй шаг окна — карточка опроса, как в «Моих
     * опросах» ([com.example.healthdiary.feature.surveys.presentation.components.SurveyDetailDialog]).
     */
    fun onNewAssignmentShowDetails() {

        if (_uiState.value.assignmentDialog.item == null) return

        _uiState.update {
            it.copy(assignmentDialog = it.assignmentDialog.showDetails())
        }
    }

    /** Системная «Назад» из подробностей — возврат к сводке, не принять. */
    fun onNewAssignmentBackToSummary() {

        if (!_uiState.value.assignmentDialog.details) return

        _uiState.update {
            it.copy(assignmentDialog = it.assignmentDialog.backToSummary())
        }
    }

    /**
     * Ответ на окно назначения — по одной таблице
     * ([AssignmentAcceptance.effectOf]) для всех трёх кнопок.
     *
     * «Позже» и «Отклонить» окно не закрывают окончательно: назначение
     * остаётся в очереди prefs, поэтому диалог вернётся при следующем
     * запуске, а ежедневные напоминания о нём идут своей цепочкой
     * (`AssignmentReminderPlan`, 5 дней) — её ставит наблюдатель
     * назначений, и эти кнопки её не трогают. В этой сессии окно больше
     * не всплывает: проверка идёт каждую минуту, и повтор вопроса через
     * минуту после ответа — не «Позже», а навязчивость.
     */
    private fun answerAssignment(
        item: MySurveyItem,
        choice: AssignmentAcceptance.Choice
    ) {

        val key = AssignmentWatch.key(item)
        val effect = AssignmentAcceptance.effectOf(choice)

        if (effect.decision != null) {
            acceptanceRepository.setDecision(accountId, key, effect.decision)
        }

        if (effect.closeDialog) {
            assignmentWatcher.acknowledge(accountId, item)
        }

        acknowledgedKeys.add(key)

        /*
         * Отметка «не спрашивать про время, пока опрос не открыт» (v258)
         * ставится на «Позже»/«Отклонить» и снимается принятием: до
         * принятия опроса врач ничего не рекомендовал — пациент его ещё
         * не видел в списке.
         */
        val template = SurveyReminderPrompt.templateKey(item)

        if (choice == AssignmentAcceptance.Choice.ACCEPT) {
            surveyReminderRepository.resumeAfterOpen(template)
        } else {
            surveyReminderRepository.postpone(template)
        }

        _uiState.update { state ->
            state.copy(
                assignmentDialog = state.assignmentDialog.remove(key),
                /*
                 * Опрос исчезает из списка — об этом надо сказать текстом,
                 * иначе «Отклонить» выглядит как потерянное назначение.
                 * На «Позже» сообщения нет: вкладка сразу показывает
                 * плашку «Ждёт вашего решения».
                 */
                message = when (choice) {
                    AssignmentAcceptance.Choice.ACCEPT ->
                        "Опрос добавлен в «Мои опросы»"

                    AssignmentAcceptance.Choice.DECLINE ->
                        "Назначение отклонено: опрос скрыт из списка, " +
                                "напомним о нём позже"

                    AssignmentAcceptance.Choice.LATER -> state.message
                }
            )
        }

        /* Решение изменилось — список и вопрос о времени пересобираются. */
        publish()
    }

    /**
     * Нажали уведомление «Вам назначен опрос» или «Открыть назначение»
     * на плашке (v259).
     *
     * Опрос, который пациент ещё не принял, скрыт из списка — значит,
     * окно назначения единственный путь к нему. Отметки «в этой сессии
     * окно не показывать» снимаются, и оно появляется снова.
     */
    fun onAssignmentDialogRequested() {

        acknowledgedKeys.clear()

        load(silent = true)
    }

    // ── Напоминание в рекомендованное время (v251) ──────────────────
    /**
     * «Напоминать в 09:00»: запоминаем время и сразу пересобираем
     * будильники, чтобы напоминание начало приходить без перезапуска.
     */
    fun onReminderAgree(prompt: ReminderPrompt) {

        val key = SurveyReminderPrompt.templateKey(prompt.item)

        if (!surveyReminderRepository.agree(key, prompt.time)) return

        onRemindersChanged()

        applyReminderPrompt()
    }

    /**
     * «Без напоминания»: запоминаем отказ. Вопрос по этому опросу
     * больше не задаётся, даже если врач потом поменяет время.
     *
     * В окне v253 этой кнопки нет — пациенту предлагается «оставить
     * свои напоминания» (см. [onReminderKeepCurrent]); функция
     * сохранена для решения, записанного прежней версией приложения.
     */
    fun onReminderDecline(prompt: ReminderPrompt) {

        surveyReminderRepository.decline(
            SurveyReminderPrompt.templateKey(prompt.item)
        )

        onRemindersChanged()

        applyReminderPrompt()
    }

    /**
     * «Оставить мои напоминания» (v253): сохраняем решение, но
     * **ничего не планируем**.
     *
     * Отдельного будильника на рекомендованное время не создаётся,
     * существующее расписание из настроек приложения не меняется и не
     * пересобирается — именно поэтому здесь нет вызова
     * `onRemindersChanged()`. Вопрос по этому опросу больше не
     * задаётся: значение `"keep"` попадает в карту решений.
     */
    fun onReminderKeepCurrent(prompt: ReminderPrompt) {

        surveyReminderRepository.keepCurrent(
            SurveyReminderPrompt.templateKey(prompt.item)
        )

        applyReminderPrompt()
    }

    /**
     * Пересчитывает вопрос по текущему списку и сохранённым решениям:
     * после ответа показывается следующий опрос, если он есть.
     */
    private fun applyReminderPrompt() =
        _uiState.update { state ->
            state.copy(
                reminderPrompt = promptFor(
                    items = state.active,
                    decisions = surveyReminderRepository.decisions.value
                )
            )
        }

    /**
     * Вопрос по первому активному опросу, у которого есть
     * рекомендованное время и нет решения, — или null.
     */
    private fun promptFor(
        items: List<MySurveyItem>,
        decisions: Map<String, String>
    ): ReminderPrompt? {

        val item = SurveyReminderPrompt.nextQuestion(items, decisions)
            ?: return null

        val time = SurveyReminderPrompt.recommendedTime(item)
            ?: return null

        return ReminderPrompt(
            item = item,
            time = time,
            /* «Врач рекомендует…» — только когда назначил врач. */
            fromClinician = item.assignedByKind == MySurveyItem.ASSIGNED_BY_CLINICIAN
        )
    }

    /**
     * Тихо переносит время напоминания, если врач поменял
     * рекомендованное время (v251).
     *
     * Повторно пациента не спрашиваем: решение уже принято. Но
     * оставлять будильник на старом времени нельзя — пациент
     * согласился напоминать в рекомендованное время, а оно другое.
     * Решение «без напоминания» не трогается.
     */
    private fun syncReminderDecisions(
        items: List<MySurveyItem>
    ): Map<String, String> {

        val current = surveyReminderRepository.decisions.value

        val updated = SurveyReminderPrompt.refreshTimes(items, current)

        if (updated != current) {

            surveyReminderRepository.replaceAll(updated)

            onRemindersChanged()
        }

        return updated
    }

    // ── Удаление опроса ─────────────────────────────────────────────

    /** «Удалить опрос» в меню карточки: спрашиваем подтверждение. */
    fun onDeleteRequested(item: MySurveyItem) {
        _uiState.update { it.copy(deleteTarget = item, deleteError = null) }
    }

    fun onDismissDelete() {
        _uiState.update { it.copy(deleteTarget = null, deleteError = null) }
    }

    /**
     * Подтверждённое удаление: сервер гасит назначение, местный кэш
     * чистится только после ответа. При ошибке диалог остаётся
     * открытым с текстом причины — пациент может повторить.
     */
    fun onConfirmDelete() {

        val state = _uiState.value
        val target = state.deleteTarget ?: return

        if (state.isDeleting) return

        val templateId = target.templateId?.takeIf { it.isNotBlank() } ?: target.id

        viewModelScope.launch {

            _uiState.update { it.copy(isDeleting = true, deleteError = null) }

            surveyRepository.removeMySurvey(accountId, templateId)
                .onSuccess {

                    /*
                     * Опрос удалён — его решение и будильник больше не
                     * нужны. Без этого напоминание по удалённому
                     * опросу продолжало бы приходить.
                     */
                    surveyReminderRepository.forget(templateId)

                    onRemindersChanged()

                    _uiState.update { current ->

                        val remainingActive =
                            current.active.filterNot { it.id == target.id }

                        current.copy(
                            isDeleting = false,
                            deleteTarget = null,
                            deleteError = null,
                            active = remainingActive,
                            completed = current.completed.filterNot { it.id == target.id },
                            selected = current.selected?.takeUnless { it.id == target.id },
                            assignmentDialog = current.assignmentDialog.remove(
                                AssignmentWatch.key(target)
                            ),
                            reminderPrompt = promptFor(
                                items = remainingActive,
                                decisions = surveyReminderRepository.decisions.value
                            ),
                            message = "Опрос удалён из «Моих опросов»"
                        )
                    }
                }
                .onFailure { error ->

                    _uiState.update {
                        it.copy(
                            isDeleting = false,
                            deleteError = error.message
                                ?: "Не удалось удалить опрос"
                        )
                    }
                }
        }
    }

    // ── Открытие прохождения ────────────────────────────────────────

    /**
     * «Начать / Продолжить / Посмотреть»: подбираем прохождение этого
     * опроса и открываем существующий экран прохождения.
     */
    fun onOpenSelected() {

        val item = _uiState.value.selected ?: return

        openSurvey(item)
    }

    private fun openSurvey(item: MySurveyItem) {

        if (_uiState.value.isOpening) return

        /*
         * Пациент открыл опрос — ежедневные напоминания о нём
         * прекращаются (v253). Делаем это сразу, не дожидаясь загрузки
         * прохождения: снятие цепочки не зависит от сети.
         */
        onAssignmentHandled(item)

        /*
         * v259: опрос открыт — значит, принят. Отдельного «Принять» для
         * опроса, до которого пациент уже дошёл (например, из
         * уведомления), не нужно: принятие — это и есть готовность
         * проходить, а не отдельный ритуал.
         */
        acceptanceRepository.accept(accountId, item)

        acknowledgedKeys.add(AssignmentWatch.key(item))

        /*
         * Отметка «отложено» (v258) снимается открытием опроса: вопрос
         * «присылать напоминание в рекомендованное время?» снова
         * уместен. Ответы пациента («напоминать в 09:00», «оставить как
         * в настройках», «не напоминать») остаются.
         */
        surveyReminderRepository.resumeAfterOpen(SurveyReminderPrompt.templateKey(item))

        /*
         * Опрос принят открытием — список за прохождением пересобирается
         * сразу: вернувшись из прохождения, пациент увидит его в «Моих
         * опросах», а не пустую строку «Пока нет добавленных опросов».
         */
        publish()

        viewModelScope.launch {

            _uiState.update { it.copy(isOpening = true, actionError = null) }

            /*
             * Сервер создаёт прохождения по расписанию, поэтому перед
             * поиском обновляем кэш. Ошибка сети не ошибка экрана:
             * возможно, нужное прохождение уже сохранено.
             */
            runCatching { surveyRepository.refreshFromServer(accountId) }

            val candidates = runCatching {
                surveyRepository.cachedSurveys(accountId).map { it.toCandidate() }
            }.getOrDefault(emptyList())

            val instance = pickSurveyInstance(
                candidates = candidates,
                category = item.category,
                questionsTotal = item.questions,
                lastStartedAt = item.lastStartedAt,
                /*
                 * v289: возобновлённый опрос открывается на **незакрытое**
                 * прохождение. Раньше признак брался из серверного
                 * `active`, и после возобновления «Продолжить» вела в
                 * завершённое прохождение — экран сразу показывал итог.
                 */
                preferCompleted = !item.isActive,
                templateId = item.templateId,
                /*
                 * v258: прохождения на будущие дни лежат в кэше заранее
                 * (3 дня вперёд). Без этой даты «Начать» вело в карточку
                 * на 25 ноября, когда сегодня 22-е, — и опрос выглядел
                 * назначенным дважды.
                 */
                todayIso = DateFormats.todayIso()
            )

            if (instance == null) {

                _uiState.update {
                    it.copy(
                        isOpening = false,
                        actionError = "Прохождение не готово. Обновите список и " +
                                "попробуйте ещё раз"
                    )
                }

                return@launch
            }

            _uiState.update { it.copy(isOpening = false, selected = null) }

            _openSession.tryEmit(instance.id)
        }
    }

    private fun load(silent: Boolean = false) {
        loadJob?.cancel()

        loadJob = viewModelScope.launch {

            _uiState.update {
                it.copy(
                    isLoading = if (silent) it.isLoading else true,
                    error = null
                )
            }

            assignmentWatcher.check(accountId)
                .onSuccess { check ->

                    /*
                     * v258: один опрос — одна карточка. Если сервер отдал
                     * шаблон дважды (повтор назначения, смена версии),
                     * пациент видел в списке «два одинаковых опроса».
                     */
                    val items = AssignmentWatch.distinctByTemplate(check.items)

                    lastItems = items

                    /*
                     * v289: какие опросы возобновлены **локально**.
                     * Сервер может продолжать считать опрос завершённым,
                     * хотя пациент уже открыл новое прохождение, — тогда
                     * карточка «Пройден» врёт. Ошибка чтения кэша не
                     * ошибка экрана: остаётся серверный статус.
                     */
                    localInstances = runCatching {
                        surveyRepository.cachedSurveys(accountId)
                            .map { survey -> survey.toCandidate() }
                    }.getOrDefault(emptyList())

                    /*
                     * v251: решения по опросам синхронизируются здесь
                     * же — если врач поменял время, будильник
                     * переставится сам, без вопроса пациенту.
                     */
                    syncReminderDecisions(items)

                    /*
                     * v258: новое назначение — сразу системное
                     * уведомление, даже если приложение открыто. Раньше
                     * экран помечал назначение «виденным» молча, и
                     * фоновый воркер уже не считал его новым: пациент не
                     * получал уведомление вообще.
                     */
                    if (check.fresh.isNotEmpty()) {
                        onAssignmentsDetected(check.fresh)
                    }

                    val dialogItems = check.forDialog
                        .filterNot { AssignmentWatch.key(it) in acknowledgedKeys }

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoaded = true,
                            error = null,
                            /*
                             * Очередь обновляется, но открытый шаг
                             * «Подробнее» не сбрасывается: тихая
                             * проверка раз в минуту не должна закрывать
                             * окно, которое пациент читает.
                             */
                            assignmentDialog = it.assignmentDialog.sync(dialogItems)
                        )
                    }

                    publish(items)
                }
                .onFailure { error ->

                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            isLoaded = false,
                            error = if (silent && !state.isEmpty) {
                                null
                            } else {
                                error.message ?: "Не удалось загрузить мои опросы"
                            },
                            /*
                             * Тихое обновление не должно стирать список:
                             * пациент читает его, а сеть моргнула.
                             */
                            active = if (silent) state.active else emptyList(),
                            completed = if (silent) state.completed else emptyList()
                        )
                    }
                }
        }
    }

    /**
     * Пересобирает видимые группы списка и вопрос о времени.
     *
     * Источник — последний прочитанный список [lastItems]: после
     * «Принять опрос» он не меняется, меняется только решение пациента,
     * и повторный запрос к серверу был бы лишним (а без сети — и
     * невозможным).
     *
     * Непринятые назначения отсекаются здесь, а не на экране: тот же
     * фильтр применяет Главная ([com.example.healthdiary.data.repository.SurveyAcceptanceRepository.visible]),
     * и две разные фильтрации разошлись бы.
     */
    private fun publish(items: List<MySurveyItem> = lastItems) {

        val decisions = acceptanceRepository.decisions(accountId)

        val withResume = applyResumedProgress(items)

        val visible = AssignmentAcceptance.visible(decisions, withResume)

        val sections = SurveyFormatting.splitMySurveys(visible)

        _uiState.update {
            it.copy(
                active = sections.active,
                completed = sections.completed,
                pendingAssignments = AssignmentAcceptance.pending(decisions, withResume).size,
                /*
                 * Вопрос о рекомендованном времени — только по видимым
                 * (то есть принятым) опросам: пока назначение не
                 * принято, пациент опрос ещё не видел, и спрашивать про
                 * время раньше назначения нельзя.
                 */
                reminderPrompt = promptFor(
                    items = sections.active,
                    decisions = surveyReminderRepository.decisions.value
                )
            )
        }
    }

    /**
     * Помечает опросы, у которых локально начато новое прохождение
     * (v289).
     *
     * Дефект: опрос пройден, затем возобновлён — сервер продолжает
     * отдавать `active = false`/`COMPLETED` (завершённое прохождение у
     * него есть), и карточка оставалась «Пройден», хотя пациент только
     * что продолжил опрос. Правило «последнее прохождение не завершено»
     * живёт в [SurveyOccurrence.resumedTemplates] и покрыто тестом;
     * здесь только сопоставление с карточками.
     *
     * Сопоставление — по `id` опроса: это `survey_templates.id`, тот же
     * ключ, что `templateId` прохождения (v179).
     */
    private fun applyResumedProgress(items: List<MySurveyItem>): List<MySurveyItem> {

        if (items.isEmpty() || localInstances.isEmpty()) return items

        val resumed = SurveyOccurrence.resumedTemplates(
            candidates = localInstances,
            todayIso = DateFormats.todayIso()
        )

        if (resumed.isEmpty()) return items

        /*
         * Правило «какие карточки помечать» — в домене
         * ([withResumedProgress]): только те, где сервер уже сказал
         * «завершён». Проверяется `SurveyFormattingTest`.
         */
        return items.withResumedProgress(resumed)
    }

    private companion object {

        /**
         * Пауза тихой проверки назначений, пока экран виден (v258).
         *
         * Минута — компромисс: назначение врача появляется «в пределах
         * минуты», а не после перезапуска, но фоновый опрос не
         * превращается в поток. Догрузка определений внутри проверки
         * ограничена своей паузой (5 минут), поэтому сервер получает
         * один лёгкий `GET api/surveys/mine` в минуту и не более.
         */
        const val WATCH_INTERVAL_MS = 60_000L
    }
}
