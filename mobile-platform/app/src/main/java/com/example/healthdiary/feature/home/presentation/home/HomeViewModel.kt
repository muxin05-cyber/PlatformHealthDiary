package com.example.healthdiary.feature.home.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.core.session.AccountAlert
import com.example.healthdiary.core.session.AccountAlerts
import com.example.healthdiary.core.util.AppClock
import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.NotificationsRepository
import com.example.healthdiary.data.repository.OutboxRepository
import com.example.healthdiary.data.repository.SurveyAcceptanceRepository
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.data.sync.NetworkStatus
import com.example.healthdiary.data.sync.SessionExpiryGateway
import com.example.healthdiary.data.sync.SyncCoordinator
import com.example.healthdiary.feature.home.domain.HomeSurveyBuckets
import com.example.healthdiary.feature.home.domain.SyncStatusMessages
import com.example.healthdiary.feature.surveys.domain.AssignmentAcceptance
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Главная: список опросов из локального кэша.
 *
 * Порядок работы:
 *  1. показать то, что уже сохранено на устройстве (без ожидания сети);
 *  2. в фоне попробовать обновить кэш с сервера;
 *  3. показать состояние очереди: сколько ответов ждёт, сколько
 *     сервер отклонил.
 *
 * Подписан на `SurveyRepository.changes`, поэтому после прохождения
 * опроса карточка сразу меняет статус, без перезапуска приложения.
 *
 * <h2>Непринятые назначения (v259)</h2>
 *
 * Опрос, назначенный врачом, не показывается на Главной, пока пациент не
 * принял назначение: решение хранится в
 * [SurveyAcceptanceRepository], и скрываются прохождения тех шаблонов,
 * чьё назначение ещё не принято. Список пересобирается по
 * [SurveyAcceptanceRepository.changes] — «Принять опрос» во вкладке
 * «Мои опросы» сразу делает карточку видимой здесь, а «Позже» — нет.
 */
class HomeViewModel(
    private val accountId: String,
    private val surveyRepository: SurveyRepository,
    private val outboxRepository: OutboxRepository,
    private val network: NetworkStatus,
    private val syncCoordinator: SyncCoordinator,
    /** Флаг «сессия истекла»: поднимается синхронизацией при 401. */
    private val sessionExpiry: SessionExpiryGateway,
    /** Предупреждения об аккаунте (пароль/удаление на сервере). */
    private val accountAlerts: AccountAlerts,
    /** Уведомления пациенту: «врач остановил опрос». */
    private val notifications: NotificationsRepository,
    /**
     * Принятие/отклонение назначений (v259): по нему скрываются
     * прохождения непринятых опросов.
     */
    private val acceptance: SurveyAcceptanceRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState(isLoading = true))

    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {

        viewModelScope.launch {
            network.online.collect { online ->
                _uiState.update { it.copy(isOnline = online) }
            }
        }

        viewModelScope.launch {
            outboxRepository.pendingCount.collect { count ->
                _uiState.update { it.copy(pendingAnswers = count) }
            }
        }

        /*
         * «Сессия истекла» и предупреждения об аккаунте: экран должен
         * сказать об этом сам, даже если пользователь не нажимал
         * «Отправить». Флаги переживают перезапуск (лежат в настройках).
         */
        viewModelScope.launch {
            sessionExpiry.expired.collect { expired ->
                _uiState.update { it.copy(sessionExpired = expired) }
            }
        }

        viewModelScope.launch {
            accountAlerts.alerts.collect { alerts ->
                _uiState.update {
                    it.copy(
                        serverPasswordUnconfirmed =
                            AccountAlert.SERVER_PASSWORD_NOT_CHANGED in alerts,
                        serverDeletionUnconfirmed =
                            AccountAlert.SERVER_DELETION_UNCONFIRMED in alerts,
                        profileUpdatedElsewhere =
                            AccountAlert.PROFILE_UPDATED_ELSEWHERE in alerts,
                        pendingActionLost =
                            AccountAlert.PENDING_ACTION_NOT_COMPLETED in alerts
                    )
                }
            }
        }

        viewModelScope.launch {
            outboxRepository.refreshPendingCount(accountId)
            refreshRejectedCount()
        }

        // Опрос пройден или обновился с сервера — перечитываем список.
        viewModelScope.launch {
            surveyRepository.changes.collect {
                // Повреждённая запись в базе не должна ронять Главную.
                runCatching { publishSurveys() }
            }
        }

        /*
         * Пациент принял или отклонил назначение — список пересобирается
         * сразу. Без подписки принятый опрос появился бы на Главной
         * только после перезапуска приложения.
         *
         * `drop(1)` — первое значение счётчика приходит сразу при
         * подписке; начальный список собирает [loadSurveys], и второй
         * проход по базе при старте был бы лишним.
         */
        viewModelScope.launch {
            acceptance.changes.drop(1).collect {
                runCatching { publishSurveys() }
            }
        }

        loadSurveys()

        /*
         * Уведомления запрашиваем после загрузки списка: Главная
         * сначала показывает опросы, а сообщение «врач остановил
         * опрос» появляется поверх, когда ответ сервера пришёл.
         * Ошибка сети здесь ничего не блокирует и не показывается.
         */
        checkNotifications()
    }

    fun loadSurveys() {

        viewModelScope.launch {

            /*
             * Демонстрационных опросов больше нет: если на устройстве
             * ничего не сохранено и сети нет, Главная честно показывает
             * пустое состояние «На сегодня опросов нет». Выдуманные
             * анкеты в медицинском приложении читались бы как
             * настоящие назначения врача (см. AppDatabase). Готовые
             * демо-опросы прошлых версий стираются при открытии
             * локальной базы.
             */
            runCatching { publishSurveys() }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            error = error.message
                                ?: "Не удалось прочитать сохранённые опросы"
                        )
                    }
                }

            _uiState.update { it.copy(isLoading = false) }

            // Обновление с сервера не должно задерживать показ кэша.
            val refreshed = runCatching {
                surveyRepository.refreshFromServer(accountId)
            }.getOrDefault(false)

            if (refreshed) {
                runCatching { publishSurveys() }
            }
        }
    }

    /**
     * Ручная отправка накопленных ответов.
     */
    fun onSyncNow() {

        if (_uiState.value.isSyncing) return

        viewModelScope.launch {

            _uiState.update {
                it.copy(isSyncing = true, statusMessage = null)
            }

            val result = syncCoordinator.syncNow()

            val message = SyncStatusMessages.afterSync(result)

            _uiState.update {
                it.copy(
                    isSyncing = false,
                    statusMessage = message,
                    pendingAnswers = result.remaining,
                    rejectedAnswers = result.rejectedTotal
                )
            }
        }
    }

    /**
     * Возврат отклонённых ответов в очередь — кнопка «Повторить»
     * на Главной.
     *
     * `requeueFailed` переводит строки из `FAILED` в `PENDING` и
     * обнуляет `retry_count`/`next_attempt_at`. Без обнуления счётчика
     * ответ после лимита 404 (`MAX_NOT_FOUND_ATTEMPTS`) снова получил
     * бы отказ на первом же заходе: «Повторить» ничего бы не меняла.
     * Сразу после сброса — попытка отправки, поэтому сообщение говорит
     * о её результате, а не только о постановке в очередь.
     */
    fun onRequeueRejected() {

        if (_uiState.value.isSyncing) return

        viewModelScope.launch {

            _uiState.update { it.copy(isSyncing = true, statusMessage = null) }

            val requeued = outboxRepository.requeueFailed(accountId)

            refreshRejectedCount()

            /*
             * Сразу после сброса — попытка отправки, поэтому сообщение
             * говорит о её результате, а не только о постановке
             * в очередь. Сами тексты — в [SyncStatusMessages].
             */
            val result = if (requeued == 0) null else syncCoordinator.syncNow()

            val message = SyncStatusMessages.afterRequeue(requeued, result)

            _uiState.update {
                it.copy(
                    isSyncing = false,
                    statusMessage = message,
                    rejectedAnswers = result?.rejectedTotal ?: 0
                )
            }
        }
    }

    /** «Пароль на сервере не изменён» — пользователь прочитал. */
    fun onDismissPasswordAlert() {
        accountAlerts.dismiss(AccountAlert.SERVER_PASSWORD_NOT_CHANGED)
    }

    /** «Удаление на сервере не подтверждено» — пользователь прочитал. */
    fun onDismissDeletionAlert() {
        accountAlerts.dismiss(AccountAlert.SERVER_DELETION_UNCONFIRMED)
    }

    /** «Профиль изменён на другом устройстве» — пользователь прочитал. */
    fun onDismissProfileConflictAlert() {
        accountAlerts.dismiss(AccountAlert.PROFILE_UPDATED_ELSEWHERE)
    }

    /** «Отложенное действие не применилось» — пользователь прочитал. */
    fun onDismissPendingActionAlert() {
        accountAlerts.dismiss(AccountAlert.PENDING_ACTION_NOT_COMPLETED)
    }

    // ── Уведомления: «врач остановил опрос» ─────────────────────────

    /**
     * «Понятно» в сообщении об остановленном опросе.
     *
     * Диалог закрывается сразу, не дожидаясь сервера: сообщение уже
     * прочитано, а сеть может быть недоступна. Отметка «прочитано»
     * уходит в фоне; если она не прошла, репозиторий запомнил её и
     * повторит при следующем запуске — очередь показа от этого не
     * ломается. Затем показывается следующее уведомление, если оно
     * есть.
     */
    fun onSurveyStopAcknowledged() {

        val notice = _uiState.value.surveyStopNotice ?: return

        _uiState.update { it.copy(surveyStopNotice = null) }

        viewModelScope.launch {

            // Ошибка сети не должна возвращать диалог или ронять экран.
            runCatching { notifications.acknowledge(accountId, notice) }

            showNextNotice()
        }
    }

    /**
     * Запрашивает непрочитанные уведомления и показывает первое из
     * очереди. Тихо: неудачный запрос — это не ошибка Главной.
     */
    private fun checkNotifications() {

        viewModelScope.launch {

            runCatching { notifications.refresh(accountId) }

            showNextNotice()
        }
    }

    /**
     * Показывает следующее уведомление из уже полученной очереди.
     *
     * Первое же показанное помечается «виденным» в настройках, ещё до
     * нажатия «Понятно»: одно и то же сообщение не должно всплывать
     * при каждом запуске, даже если пациент закрыл приложение.
     */
    private fun showNextNotice() {

        val next = runCatching { notifications.next(accountId) }.getOrNull()
            ?: return

        notifications.markShown(accountId, next)

        _uiState.update { it.copy(surveyStopNotice = next) }
    }

    private suspend fun refreshRejectedCount() {

        val rejected = outboxRepository.countByState(
            accountId,
            OutboxRepository.STATE_FAILED
        )

        _uiState.update { it.copy(rejectedAnswers = rejected) }
    }

    private suspend fun publishSurveys() {

        /*
         * Непринятые назначения (v259) скрываются и здесь: прохождения
         * берутся из общего кэша, а он наполняется сразу, как только
         * сервер отдал назначение. Скрытие по шаблону, а не по строке
         * кэша: в кэше лежат прохождения на несколько дней вперёд.
         *
         * v288: правило вынесено в [AssignmentAcceptance.hidesProgress] —
         * скрывается только **незавершённое** прохождение. Завершённое —
         * история пациента: если врач назначил опрос повторно, уже
         * пройденная карточка не должна исчезать с Главной.
         */
        val hiddenTemplates = acceptance.hiddenTemplates(accountId)

        val surveys = surveyRepository.cachedSurveys(accountId)
            .filterNot { survey ->
                AssignmentAcceptance.hidesProgress(
                    hiddenTemplates = hiddenTemplates,
                    templateId = survey.templateId,
                    completed = survey.isCompleted
                )
            }

        val now = AppClock.now()
        val todayIso = DateFormats.todayIso(now)

        /*
         * Раскладка по блокам — чистая функция в
         * [com.example.healthdiary.feature.home.domain.HomeSurveyBuckets]:
         * правила «Сегодня / Пропущенные / Пройденные» и серия дней
         * проверяются тестами отдельно от ViewModel.
         */
        val buckets = HomeSurveyBuckets.of(
            surveys = surveys,
            now = now,
            todayIso = todayIso
        )

        _uiState.update {
            it.copy(
                allSurveys = buckets.ordered,
                todaySurveys = buckets.today,
                missedSurveys = buckets.missed,
                completedSurveys = buckets.completed,
                streakDays = buckets.streakDays,
                /*
                 * Чтение кэша удалось — ошибка предыдущей попытки
                 * больше не актуальна. Список при этом не стирается:
                 * ошибка сервера или сети не должна обнулять опросы,
                 * которые уже лежат на устройстве.
                 */
                error = null
            )
        }
    }
}
