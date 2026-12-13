package com.example.healthdiary.feature.doctors.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.data.repository.PatientDoctorsRepository
import com.example.healthdiary.feature.doctors.domain.Doctor
import com.example.healthdiary.feature.doctors.domain.DoctorConsentDialogState
import com.example.healthdiary.feature.doctors.domain.DoctorRequest
import com.example.healthdiary.feature.doctors.domain.DoctorRequests
import com.example.healthdiary.feature.doctors.domain.DoctorsSplit
import com.example.healthdiary.feature.doctors.domain.DoctorFormatting
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Состояние раздела «Мои врачи» вкладки «Опросы».
 *
 * @property doctors подтверждённые связи: врач видит данные пациента
 * @property pendingDoctors запросы, которые ждут ответа (карточка
 *         показывает «Ждёт вашего ответа» и кнопку «Ответить»)
 * @property requests последние прочитанные запросы с сервера: по ним
 *         карточка ожидающего врача находит `requestId`, чтобы открыть
 *         окно согласия повторно
 * @property requestDialog окно «Врач <Имя> хочет добавить вас в
 *         пациенты» и его второй шаг (см. [DoctorConsentDialogState])
 * @property removeTarget врач, которого пациент собирается убрать:
 *         показывается подтверждение с последствиями
 */
data class DoctorsUiState(
    val isLoading: Boolean = true,
    val isLoaded: Boolean = false,
    /** Ошибка загрузки списка: показывается вместо карточек. */
    val error: String? = null,
    val doctors: List<Doctor> = emptyList(),
    val pendingDoctors: List<Doctor> = emptyList(),
    val requests: List<DoctorRequest> = emptyList(),
    val requestDialog: DoctorConsentDialogState = DoctorConsentDialogState(),
    /** Идёт ответ на запрос: кнопки окна заблокированы. */
    val isAnswering: Boolean = false,
    /** Ошибка ответа на запрос: показывается в окне согласия. */
    val answerError: String? = null,
    val removeTarget: Doctor? = null,
    val isRemoving: Boolean = false,
    val removeError: String? = null,
    /**
     * Врач, чья карточка открыта в окне «О враче» (v289).
     *
     * `null` — окно закрыто. Отдельное поле, а не «выбранный элемент
     * списка»: карточка нажата, и пациент ожидает подробности, а не
     * новую страницу — история навигации и выход из приложения
     * остаются прежними.
     */
    val selected: Doctor? = null,
    /** Сообщение об успехе («Врач добавлен в «Мои врачи»»). */
    val message: String? = null
) {

    /** Врачей и запросов нет: показывается пустое состояние. */
    val isEmpty: Boolean get() = doctors.isEmpty() && pendingDoctors.isEmpty()

    /** Сколько врачей ждёт ответа — для подписи вкладки. */
    val waitingCount: Int get() = pendingDoctors.size

    /** Запрос, который сейчас в окне согласия (null — окна нет). */
    val consentRequest: DoctorRequest? get() = requestDialog.request

    /**
     * Запрос по ждущему врачу: нужен кнопке «Ответить» на карточке.
     *
     * Ищем по `doctorAccountId`: сервер отдаёт в «Моих врачах» того же
     * врача, что и в списке запросов, а `requestId` есть только там.
     */
    fun requestFor(doctor: Doctor): DoctorRequest? =
        requests.firstOrNull { it.doctorAccountId == doctor.accountId }
}

/**
 * «Мои врачи» и окно согласия на добавление (v287).
 *
 * <h2>Почему проверка раз в минуту та же</h2>
 *
 * Отдельного потока запросов у сервера нет, поэтому запрос обнаруживается
 * чтением `GET api/patients/doctor-requests` — ровно так же, как новые
 * назначения читаются из `GET api/surveys/mine` (см.
 * `MySurveysViewModel.startWatching`). Экран «Опросы» запускает оба цикла
 * одновременно, пока виден: запрос врача появляется «в пределах минуты»,
 * а не после перезапуска. В фоне новых запросов никто не ждёт: пока
 * приложение закрыто, о запросе сообщает только уведомление, которое
 * показывается при следующем запуске (push-уведомлений у проекта нет).
 *
 * <h2>Почему окно показывается не всегда</h2>
 *
 * В этой сессии запрос показывается один раз ([answered]). Закрыл окно
 * системной «Назад» — вопрос отложен до следующего запуска, а не
 * всплывает снова через минуту: иначе окно было бы навязчивым. После
 * ответа («Разрешить» → «Подтвердить», «Не разрешать») ключ тоже
 * запоминается: тихая проверка могла успеть принести старый список, и
 * отвеченный запрос не должен появиться второй раз. Отклонённые запросы
 * сервер вообще не возвращает — поэтому «не показывать отклонённое» —
 * ещё и свойство контракта.
 *
 * <h2>Почему уведомление — через колбэк</h2>
 *
 * Экран и ViewModel не знают про Android: показать уведомление о запросе
 * просит `MainActivity` (`onRequestsDetected` → `AppContainer`), а
 * снять его после ответа — `onRequestHandled`. Так же устроены
 * уведомления о новых назначениях.
 */
class DoctorsViewModel(
    private val patientDoctorsRepository: PatientDoctorsRepository,
    /**
     * Найдены запросы, о которых пациенту ещё не сообщили, —
     * показать системное уведомление (канал «Системные»).
     */
    private val onRequestsDetected: (List<DoctorRequest>) -> Unit = {},
    /**
     * Пациент ответил на запрос (или закрыл окно) — уведомление о нём
     * больше не нужно.
     */
    private val onRequestHandled: (DoctorRequest) -> Unit = {}
) : ViewModel() {

    private val _uiState = MutableStateFlow(DoctorsUiState())

    val uiState: StateFlow<DoctorsUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    /** Цикл наблюдения за запросами, пока раздел виден. */
    private var watchJob: Job? = null

    /**
     * Запросы, о которых пациент уже ответил (или закрыл окно) в этой
     * сессии.
     *
     * Сбрасывается только явно: уведомление «Разрешить» или кнопка
     * «Ответить» на карточке ожидающего врача.
     */
    private val answered = mutableSetOf<String>()

    /** Запросы, о которых уведомление уже показано: без повторов. */
    private val notified = mutableSetOf<String>()

    init {
        load()
    }

    /** Обновить список и запросы (кнопка «Обновить», возврат на вкладку). */
    fun refresh() {
        load()
    }

    /** Тихое обновление: не стирает список, если сети нет. */
    fun refreshOnReturn() {
        load(silent = true)
    }

    /** Повторить загрузку после ошибки. */
    fun retry() {
        load()
    }

    // ── Наблюдение в реальном времени ───────────────────────────────

    /**
     * Начать тихую проверку запросов, пока раздел виден.
     *
     * Повторный вызов безопасен: второй цикл не запускается. Окно
     * согласия появляется без действий пациента, а заявка в очередь
     * окон (см. `PromptQueue`) приходит от экрана.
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

    /** Раздел ушёл с экрана — проверка останавливается (батарея и сеть). */
    fun stopWatching() {

        watchJob?.cancel()
        watchJob = null
    }

    // ── Окно согласия ───────────────────────────────────────────────

    /** «Разрешить»: второй шаг — предупреждение о том, что увидит врач. */
    fun onAllowRequested() {
        _uiState.update {
            it.copy(requestDialog = it.requestDialog.showWarning(), answerError = null)
        }
    }

    /** Возврат из предупреждения к вопросу (тап мимо окна, «Назад»). */
    fun onWarningDismissed() {
        _uiState.update {
            it.copy(requestDialog = it.requestDialog.backToAsk(), answerError = null)
        }
    }

    /**
     * «Подтвердить» во втором окне: отправляем `approve` на сервер.
     *
     * Только после ответа сервера врач появляется в «Моих врачах», а окно
     * закрывается: если сеть отказала, пациент видит ошибку в том же
     * окне и может повторить — «разрешено локально» было бы хуже.
     */
    fun onConfirmApprove() {

        val request = _uiState.value.consentRequest ?: return

        if (_uiState.value.isAnswering) return

        viewModelScope.launch {

            _uiState.update { it.copy(isAnswering = true, answerError = null) }

            patientDoctorsRepository.approve(request.requestId)
                .onSuccess {

                    markAnswered(request)

                    _uiState.update { state ->
                        state.copy(
                            isAnswering = false,
                            answerError = null,
                            requestDialog = state.requestDialog.closeCurrent(),
                            message = "Врач ${DoctorFormatting.nameLabel(request.doctorName)} " +
                                    "добавлен в «Мои врачи»"
                        )
                    }

                    onRequestHandled(request)

                    /* Список врачей изменился — перечитываем без ожидания. */
                    load(silent = true)
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isAnswering = false,
                            answerError = error.message
                                ?: "Не удалось подтвердить запрос"
                        )
                    }
                }
        }
    }

    /**
     * «Не разрешать»: отправляем `decline`.
     *
     * Врач доступа не получает (это обеспечивает сервер), запрос больше
     * не показывается ни в этой сессии, ни после неё — сервер его уже не
     * вернёт.
     */
    fun onDeclineRequested() {

        val request = _uiState.value.consentRequest ?: return

        if (_uiState.value.isAnswering) return

        viewModelScope.launch {

            _uiState.update { it.copy(isAnswering = true, answerError = null) }

            patientDoctorsRepository.decline(request.requestId)
                .onSuccess {

                    markAnswered(request)

                    _uiState.update { state ->
                        state.copy(
                            isAnswering = false,
                            answerError = null,
                            requestDialog = state.requestDialog.closeCurrent(),
                            /*
                             * Не «навсегда»: врач может отправить запрос
                             * позже, и тогда пациент увидит новое окно.
                             */
                            message = "Вы не разрешили врачу доступ. " +
                                    "Врач может отправить запрос позже"
                        )
                    }

                    onRequestHandled(request)

                    load(silent = true)
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isAnswering = false,
                            answerError = error.message
                                ?: "Не удалось отклонить запрос"
                        )
                    }
                }
        }
    }

    /**
     * Окно закрыто без ответа (системная «Назад», тап мимо окна).
     *
     * Запрос не отклоняется на сервере и ничего не открывает, но в этой
     * сессии окно больше не всплывает — вопрос вернётся при следующем
     * запуске приложения. Уведомление остаётся: через него пациент
     * вернётся к вопросу явным действием.
     */
    fun onConsentDismissed() {

        val request = _uiState.value.consentRequest ?: return

        answered += DoctorRequests.key(request)

        _uiState.update { state ->
            state.copy(
                answerError = null,
                requestDialog = state.requestDialog.closeCurrent()
            )
        }
    }

    /**
     * Пациент просит показать запрос снова: нажал «Разрешить» в
     * уведомлении или «Ответить» на карточке ожидающего врача.
     *
     * @param requestId конкретный запрос; `null` — снять отметки этой
     *        сессии со всех запросов
     */
    fun onConsentRequested(requestId: String? = null) {

        if (requestId == null) {
            answered.clear()
        } else {
            answered -= requestId
        }

        load(silent = true)
    }

    /** «Ответить» на карточке ожидающего врача: окно по этому запросу. */
    fun onAnswerRequested(doctor: Doctor) {

        val request = _uiState.value.requestFor(doctor)

        if (request == null) {
            /*
             * Список «Мои врачи» и список запросов читались в разное
             * время: запрос мог исчезнуть (ответили на другом
             * устройстве). Перечитываем — карточка обновится.
             */
            load(silent = true)
            return
        }

        answered -= DoctorRequests.key(request)

        _uiState.update { state ->
            state.copy(
                answerError = null,
                requestDialog = DoctorConsentDialogState().open(listOf(request))
            )
        }
    }

    // ── Запрет доступа врачу (v288) ─────────────────────────────────

    /**
     * Нажатие на карточку врача: открыть «О враче» (v289).
     *
     * Раньше карточка была только подписью с кнопкой «Запретить доступ»:
     * пациент не мог посмотреть, с какого дня врач наблюдает и какие
     * данные видит, — только закрыть доступ вслепую.
     */
    fun onDoctorSelected(doctor: Doctor) {
        _uiState.update { it.copy(selected = doctor) }
    }

    /** Окно «О враче» закрыто (крестик, тап мимо, системная «Назад»). */
    fun onDismissDoctorDetails() {
        _uiState.update { it.copy(selected = null) }
    }

    /**
     * «Запретить доступ»: сначала подтверждение — у действия есть
     * последствия (доступ закрывается, история остаётся).
     */
    fun onRemoveRequested(doctor: Doctor) {
        _uiState.update {
            it.copy(
                removeTarget = doctor,
                removeError = null,
                /*
                 * Окно «О враче» закрывается: подтверждение показывается
                 * отдельным диалогом, и два окна не должны накладываться.
                 */
                selected = it.selected?.takeUnless { selected ->
                    selected.accountId == doctor.accountId
                }
            )
        }
    }

    fun onDismissRemove() {
        _uiState.update { it.copy(removeTarget = null, removeError = null) }
    }

    /**
     * Подтверждённый запрет доступа: сервер закрывает доступ, карточка
     * исчезает только после успешного ответа — иначе при обрыве связи
     * врач «вернулся» бы следующим обновлением.
     */
    fun onConfirmRemove() {

        val target = _uiState.value.removeTarget ?: return

        if (_uiState.value.isRemoving) return

        viewModelScope.launch {

            _uiState.update { it.copy(isRemoving = true, removeError = null) }

            patientDoctorsRepository.removeDoctor(target.accountId)
                .onSuccess {

                    _uiState.update { state ->
                        state.copy(
                            isRemoving = false,
                            removeTarget = null,
                            removeError = null,
                            doctors = state.doctors.filterNot {
                                it.accountId == target.accountId
                            },
                            pendingDoctors = state.pendingDoctors.filterNot {
                                it.accountId == target.accountId
                            },
                            /* Доступ закрыт — окно «О враче» больше не нужно. */
                            selected = state.selected?.takeUnless { doctor ->
                                doctor.accountId == target.accountId
                            },
                            message = "Врач ${DoctorFormatting.nameLabel(target.name)} " +
                                    "больше не видит ваши данные"
                        )
                    }

                    /* Список подтвердим сервером — вдруг он ответил иначе. */
                    load(silent = true)
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isRemoving = false,
                            removeError = error.message
                                ?: "Не удалось запретить доступ"
                        )
                    }
                }
        }
    }

    // ── Загрузка ────────────────────────────────────────────────────

    private fun markAnswered(request: DoctorRequest) {
        answered += DoctorRequests.key(request)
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

            val requestsResult = patientDoctorsRepository.requests()
            val doctorsResult = patientDoctorsRepository.doctors()

            val failure = requestsResult.exceptionOrNull()
                ?: doctorsResult.exceptionOrNull()

            if (failure != null) {

                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        isLoaded = false,
                        error = if (silent && !state.isEmpty) {
                            null
                        } else {
                            failure.message ?: "Не удалось загрузить врачей"
                        },
                        /*
                         * Тихая проверка не должна стирать список:
                         * пациент читает карточки, а сеть моргнула.
                         */
                        doctors = if (silent) state.doctors else emptyList(),
                        pendingDoctors = if (silent) state.pendingDoctors else emptyList()
                    )
                }

                return@launch
            }

            val requests = requestsResult.getOrNull().orEmpty()
            val split = doctorsResult.getOrNull() ?: DoctorsSplit()

            publish(split = split, requests = requests)
        }
    }

    /**
     * Раскладывает список по группам и решает, какое окно показать.
     *
     * Уведомление показывается только о тех запросах, о которых его ещё
     * не было ([notified]): тихая проверка идёт раз в минуту, и без
     * отметки шторка получала бы одно и то же уведомление снова и снова.
     */
    private fun publish(
        split: DoctorsSplit,
        requests: List<DoctorRequest>
    ) {

        val showable = DoctorRequests.showable(answered, requests)

        val fresh = showable.filterNot { it.requestId in notified }

        _uiState.update { state ->
            state.copy(
                isLoading = false,
                isLoaded = true,
                error = null,
                doctors = split.confirmed,
                pendingDoctors = split.pending,
                requests = requests,
                requestDialog = state.requestDialog.sync(showable)
            )
        }

        if (fresh.isNotEmpty()) {

            notified += fresh.map { it.requestId }

            onRequestsDetected(fresh)
        }
    }

    fun onDismissMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private companion object {

        /**
         * Пауза тихой проверки запросов, пока раздел виден.
         *
         * Та же минута, что у наблюдения за назначениями
         * (`MySurveysViewModel.WATCH_INTERVAL_MS`): два лёгких `GET` в
         * минуту на видимом экране — это дешевле, чем «узнал после
         * перезапуска».
         */
        const val WATCH_INTERVAL_MS = 60_000L
    }
}
