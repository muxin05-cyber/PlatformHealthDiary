package com.example.healthdiary.feature.statistics.presentation.statistics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.repository.CachedSurvey
import com.example.healthdiary.data.repository.StatisticsRepository
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.data.sync.NetworkStatus
import com.example.healthdiary.feature.statistics.domain.StatisticsHistoryEntry
import com.example.healthdiary.feature.statistics.domain.StatisticsHistoryMerge
import com.example.healthdiary.feature.statistics.domain.StatisticsMonth
import com.example.healthdiary.feature.statistics.domain.SurveyProgressRecord
import com.example.healthdiary.feature.statistics.domain.buildMonthStatistics
import com.example.healthdiary.feature.statistics.domain.monthList
import com.example.healthdiary.feature.statistics.domain.monthsWithData
import com.example.healthdiary.feature.statistics.domain.nextMonthOrNull
import com.example.healthdiary.feature.statistics.domain.previousMonthOrNull
import com.example.healthdiary.feature.statistics.domain.toHistoryEntry
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Статистика пациента: считается на устройстве из локального кэша
 * прохождений (v192).
 *
 * Почему не сервер. Экрану нужны те же прохождения, что уже лежат в
 * локальной базе (их видно на Главной), поэтому запрос
 * `/api/statistics` здесь больше не нужен: без сети экран остаётся
 * полноценным, а не «снимком последнего ответа». Сеть используется
 * только чтобы пополнить кэш (`refreshFromServer`) — те же данные,
 * которые отправляет обычная синхронизация ответов.
 *
 * Порядок работы:
 *  1. сразу читаем кэш и показываем статистику (сеть не ждём);
 *  2. в фоне пробуем обновить кэш с сервера и при успехе
 *     пересчитываем;
 *  3. когда сеть возвращается, повторяем обновление;
 *  4. прохождение/обновление опроса (`SurveyRepository.changes`)
 *     пересчитывает экран сразу.
 *
 * Сама агрегация — чистые функции
 * [com.example.healthdiary.feature.statistics.domain.buildMonthStatistics]
 * и [com.example.healthdiary.feature.statistics.domain.buildOfflineStatistics];
 * их правила покрыты юнит-тестами (`OfflineStatisticsTest`), ViewModel
 * только переводит строки кэша в записи.
 *
 * <h2>Месяцы (v288)</h2>
 *
 * Сводка, карточки опросов и календарь считаются за **выбранный**
 * месяц ([StatisticsUiState.month]): раньше цифры были за всё время, а
 * месяц задавал только сетку. Список месяцев с прохождениями и границы
 * листания — чистые функции `StatisticsMonth`, `monthsWithData`,
 * `previousMonthOrNull`, `nextMonthOrNull`.
 *
 * <h2>История (v288)</h2>
 *
 * Раздел «История» собирается **объединением** трёх источников:
 *  - локальная таблица `surveys` — там каждое прохождение отдельной
 *    строкой, включая прошедшие месяцы и дни ([CachedSurvey.toHistoryEntry]);
 *  - сохранённая на устройстве копия истории;
 *  - ответ сервера `GET api/statistics/history`.
 *
 * Раньше серверный список **заменял** показанный и сохранённый, а сервер
 * отдаёт только архивные прохождения (удалённые или просроченные) и не
 * больше `HISTORY_LIMIT` строк. Поэтому старые прохождения исчезали из
 * раздела: «вижу только последнее». Правила объединения —
 * [StatisticsHistoryMerge], покрыты `StatisticsHistoryMergeTest`.
 *
 * `accountId` нужен ключу ViewModel и чтению кэша: статистика одного
 * пациента не должна оставаться на экране другого.
 */
class StatisticsViewModel(
    private val accountId: String,
    private val surveyRepository: SurveyRepository,
    private val statisticsRepository: StatisticsRepository,
    private val network: NetworkStatus,
    /** Часы: в тестах и в отладке дата подменяется без ожидания. */
    private val now: () -> Long = System::currentTimeMillis
) : ViewModel() {

    private val _uiState = MutableStateFlow(StatisticsUiState())

    val uiState: StateFlow<StatisticsUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null

    private var historyJob: Job? = null

    /** Прохождения всех месяцев из локального кэша. */
    private var records: List<SurveyProgressRecord> = emptyList()

    /** Выбранный месяц; `null` — ещё не определён (до чтения кэша). */
    private var selectedMonth: StatisticsMonth? = null

    /**
     * Самый ранний месяц с прохождениями — нижняя граница листания «‹».
     *
     * Хранится отдельно от [StatisticsUiState.months]: список для меню
     * ограничен по длине (выпадающее меню не ленивое), а стрелке нужна
     * настоящая граница данных.
     */
    private var earliestMonthWithData: StatisticsMonth? = null

    init {

        viewModelScope.launch {
            network.online.collect { online ->

                val wasOffline = !_uiState.value.isOnline

                _uiState.update { it.copy(isOnline = online) }

                /*
                 * Сеть вернулась — добираем опросы, которых на
                 * устройстве ещё нет. Без этого экран показывал бы
                 * «сохранённые данные» до перезапуска приложения.
                 */
                if (online && wasOffline) {
                    refreshInBackground()

                    /*
                     * Открытая история обновляется вместе со всем
                     * экраном: иначе до переключения раздела пациент
                     * видел бы старую копию, хотя сеть уже есть.
                     */
                    if (_uiState.value.section == StatisticsSection.HISTORY) {
                        refreshHistory()
                    }
                }
            }
        }

        /*
         * Курс пройден, опрос обновился с сервера — пересчитываем
         * карточки и календарь без повторного открытия вкладки.
         */
        viewModelScope.launch {
            surveyRepository.changes.collect {
                publishLocal()
            }
        }

        /*
         * История грузится не из init, а из [onScreenOpened]: вкладка
         * открывается событием композиции, а не созданием ViewModel,
         * который переживает уход с вкладки. Первый запрос при этом
         * всё равно уходит сразу — как и просит раздел.
         */
        load()
    }

    /**
     * Экран снова на виду.
     *
     * Вызывается при каждом открытии вкладки (страница `HorizontalPager`
     * покидает композицию при уходе с неё, ViewModel при этом живёт
     * дальше): история обновляется, а не показывает копию с прошлого
     * захода.
     */
    fun onScreenOpened() {
        refreshHistory()
    }

    /** Переключение раздела «Статистика | История». */
    fun selectSection(section: StatisticsSection) {

        if (_uiState.value.section == section) return

        _uiState.update { it.copy(section = section) }

        /*
         * При входе в историю список обновляется всегда: с прошлого
         * захода могли появиться новые прохождения, а сервер —
         * перестать отдавать удалённый опрос.
         */
        if (section == StatisticsSection.HISTORY) {
            refreshHistory()
        }
    }

    // ── Месяц сводки (v288) ─────────────────────────────────────────

    /**
     * Выбран другой месяц: пересчитываем сводку, карточки и календарь.
     *
     * Месяц без прохождений — не ошибка: экран говорит «За этот месяц
     * прохождений нет», а переключатель остаётся на месте.
     */
    fun selectMonth(month: StatisticsMonth) {

        if (selectedMonth == month) return

        selectedMonth = month

        publishMonth()
    }

    /** Стрелка «‹»: предыдущий месяц в пределах месяцев с данными. */
    fun selectPreviousMonth() {

        val current = selectedMonth ?: return

        val target = previousMonthOrNull(
            selected = current,
            earliest = earliestMonth()
        ) ?: return

        selectMonth(target)
    }

    /** Стрелка «›»: следующий месяц, но не дальше текущего. */
    fun selectNextMonth() {

        val current = selectedMonth ?: return

        val target = nextMonthOrNull(
            selected = current,
            today = StatisticsMonth.current(DateFormats.todayIso(now()))
        ) ?: return

        selectMonth(target)
    }

    /**
     * Нижняя граница листания: самый ранний месяц с прохождениями.
     *
     * Пустой кэш — границы нет: листать в пустое прошлое незачем.
     */
    private fun earliestMonth(): StatisticsMonth? = earliestMonthWithData

    /** Повторить чтение кэша и обновление с сервера. */
    fun retry() {
        load()

        if (_uiState.value.section == StatisticsSection.HISTORY) {
            refreshHistory()
        }
    }

    /** «Повторить» на карточке ошибки истории. */
    fun retryHistory() {
        refreshHistory()
    }

    private fun load() {

        viewModelScope.launch {

            _uiState.update { it.copy(isLoading = true, error = null) }

            // Локальные данные показываются сразу, до любой сети.
            publishLocal()

            _uiState.update { it.copy(isLoading = false) }

            refreshInBackground()
        }
    }

    /**
     * Обновление кэша с сервера. Ошибка сети — не ошибка экрана:
     * `refreshFromServer` возвращает false, локальные данные остаются
     * на месте.
     */
    private fun refreshInBackground() {

        if (refreshJob?.isActive == true) return

        refreshJob = viewModelScope.launch {

            val refreshed = runCatching {
                surveyRepository.refreshFromServer(accountId)
            }.getOrDefault(false)

            if (refreshed) {
                publishLocal()
            }
        }
    }

    /**
     * Обновление истории прохождений.
     *
     * Порядок как у сводки: сначала локальная копия — она видна сразу
     * и без сети, — затем ответ сервера. Серверный список не заменяет
     * локальный, а **объединяется** с ним ([StatisticsHistoryMerge]):
     * сервер отдаёт только архивные прохождения и не больше
     * `HISTORY_LIMIT` строк, поэтому замена теряла старые прохождения.
     *
     * Без сети запрос не уходит вовсе: экрану уже нечего добавить, а
     * «сохранённые данные» подписаны собственным баннером. Если истории
     * нет и взять её неоткуда, экран честно говорит про подключение, а
     * не «опросов пока нет».
     */
    private fun refreshHistory() {

        if (historyJob?.isActive == true) return

        /*
         * Спиннер включается до чтения кэша: иначе на переключении
         * раздела на один кадр мелькаёт пустое состояние.
         */
        if (_uiState.value.history.isEmpty()) {
            _uiState.update {
                it.copy(isHistoryLoading = true, historyError = null)
            }
        }

        historyJob = viewModelScope.launch {

            /*
             * Локальная история — из таблицы `surveys`: там каждое
             * прохождение отдельной строкой, и именно она возвращает
             * старые прохождения после обновления приложения.
             */
            val local = readLocalHistory()

            val cached = runCatching {
                statisticsRepository.cachedHistory(accountId)
            }.getOrDefault(emptyList())

            /*
             * Третий источник — то, что уже на экране: сохранение копии
             * могло не удаться, и повторное чтение не должно отнимать
             * уже показанные прохождения.
             *
             * Порядок источников — от самого слабого к самому сильному:
             * локальные строки, показанный список, сохранённая копия,
             * свежий ответ сервера (он применяется ниже).
             */
            val known = StatisticsHistoryMerge.mergeAll(
                local,
                _uiState.value.history,
                cached
            )

            if (known.isNotEmpty()) {
                _uiState.update {
                    it.copy(history = known, historyFromCache = cached.isNotEmpty())
                }
            }

            if (!network.isOnline()) {

                _uiState.update {
                    it.copy(
                        isHistoryLoading = false,
                        /*
                         * Копия на экране — ошибку не печатаем: данные
                         * есть, их источник объясняет баннер без сети.
                         */
                        historyError = if (it.history.isEmpty()) {
                            "Нет подключения к серверу — проверьте интернет"
                        } else {
                            it.historyError
                        }
                    )
                }

                return@launch
            }

            _uiState.update { it.copy(isHistoryLoading = true, historyError = null) }

            statisticsRepository.history(accountId).fold(

                onSuccess = { entries ->

                    /*
                     * Объединение, а не замена: локальные и уже
                     * сохранённые прохождения остаются, серверные
                     * уточняют подпись и признаки «удалён»/«истёк».
                     * Свежий ответ сервера — последний источник, поэтому
                     * его признаки побеждают.
                     */
                    val merged = StatisticsHistoryMerge.mergeAll(
                        local,
                        _uiState.value.history,
                        cached,
                        entries
                    )

                    statisticsRepository.saveHistory(accountId, merged)

                    _uiState.update {
                        it.copy(
                            history = merged,
                            isHistoryLoading = false,
                            historyError = null,
                            historyFromCache = false
                        )
                    }

                    /*
                     * Список месяцев собирается и по истории: за месяц,
                     * которого нет в локальном кэше (опрос удалён),
                     * переключатель тоже должен предлагать период.
                     */
                    publishMonth()
                },

                onFailure = { error ->

                    _uiState.update {
                        it.copy(
                            isHistoryLoading = false,
                            historyError = error.message
                                ?: "Не удалось загрузить историю",
                            /*
                             * Показана копия — значит и пометка «сохранённые
                             * данные», а не карточка ошибки на весь раздел.
                             */
                            historyFromCache = it.history.isNotEmpty()
                        )
                    }
                }
            )
        }
    }

    /**
     * Пересчёт из локального кэша. Ошибка чтения базы — единственный
     * случай, когда экрану нечего показать; текст ошибки готов к показу.
     */
    private suspend fun publishLocal() {

        val surveysResult = runCatching {
            surveyRepository.cachedSurveys(accountId)
        }

        val surveys = surveysResult.getOrElse { error ->

            _uiState.update {
                it.copy(
                    isLoading = false,
                    error = error.message
                        ?: "Не удалось прочитать сохранённые прохождения"
                )
            }

            return
        }

        records = surveys.map { survey -> survey.toProgressRecord() }

        publishMonth()

        /*
         * Локальные прохождения сразу попадают в историю: раздел не
         * должен зависеть от сети и от серверного списка.
         */
        mergeLocalHistory(surveys)
    }

    /**
     * Пересчёт сводки, карточек и календаря за выбранный месяц.
     *
     * Список месяцев собирается из двух источников — дат локальных
     * прохождений и дат истории: опрос мог быть удалён, и в локальном
     * кэше его уже нет, а прохождения за этот месяц остались.
     */
    private fun publishMonth() {

        val timestamp = now()
        val todayIso = DateFormats.todayIso(timestamp)
        val todayMonth = StatisticsMonth.current(todayIso)

        val month = selectedMonth
            ?: todayMonth
            ?: return

        selectedMonth = month

        val statistics = buildMonthStatistics(
            records = records,
            month = month,
            todayIso = todayIso
        )

        /*
         * Границы листания — «самый ранний месяц с данными … текущий».
         * Месяцы будущего отбрасываются: статистики за них не бывает.
         */
        val withData = monthsWithData(
            records.map { record -> record.dateIso } +
                    _uiState.value.history.map { entry -> entry.completedAtIso }
        ).filter { candidate -> todayMonth == null || candidate <= todayMonth }

        /*
         * Список выбора — **все** месяцы диапазона, а не только месяцы с
         * прохождениями (v289): пустой месяц между двумя непустыми
         * (перерыв, отпуск) иначе нельзя было открыть из списка. Пустой
         * месяц показывается честно — «За этот месяц прохождений нет» и
         * полная сетка календаря.
         */
        val earliest = withData.lastOrNull()

        earliestMonthWithData = earliest

        val months = monthList(
            earliest = earliest,
            latest = todayMonth
        )

        _uiState.update {
            it.copy(
                statistics = statistics,
                isLoading = false,
                error = null,
                month = month,
                months = months,
                /*
                 * Границы стрелок берутся из **настоящего** самого раннего
                 * месяца с данными, а не из обрезанного списка: список
                 * для меню ограничен по длине, листать же назад можно до
                 * первого прохождения.
                 */
                canGoPreviousMonth = previousMonthOrNull(month, earliest) != null,
                canGoNextMonth = nextMonthOrNull(month, todayMonth) != null
            )
        }
    }

    /** Завершённые прохождения локального кэша — записи истории. */
    private fun localHistory(surveys: List<CachedSurvey>): List<StatisticsHistoryEntry> =
        surveys.mapNotNull { survey -> survey.toHistoryEntry() }

    /**
     * Дополняет историю локальными прохождениями.
     *
     * Существующие записи важнее локальных (они «приходят» позже в
     * [StatisticsHistoryMerge.merge]): у сервера точнее подпись и
     * признаки «удалён»/«истёк», а локальная строка знает только факт
     * завершения. Одинаковое прохождение в обоих источниках (разница до
     * минуты) не задваивается.
     */
    private fun mergeLocalHistory(surveys: List<CachedSurvey>) {

        val local = localHistory(surveys)

        if (local.isEmpty()) return

        _uiState.update { state ->
            state.copy(
                history = StatisticsHistoryMerge.merge(
                    base = local,
                    incoming = state.history
                )
            )
        }
    }

    /** Читает локальную историю отдельно — для обновления раздела. */
    private suspend fun readLocalHistory(): List<StatisticsHistoryEntry> =
        runCatching {
            localHistory(surveyRepository.cachedSurveys(accountId))
        }.getOrDefault(emptyList())
}

/**
 * Строка локального кэша → запись статистики.
 *
 * `startedButNotFinished` — не только серверный `partial`: старые
 * сборки не присылали `statusCode`, но число отвеченных вопросов у
 * начатого опроса уже больше нуля. Заброшенный (`abandoned`) опрос
 * тоже «начат и не завершён» — пациент его открывал.
 */
private fun CachedSurvey.toProgressRecord(): SurveyProgressRecord =
    SurveyProgressRecord(
        surveyId = id,
        templateId = templateId,
        title = title,
        category = category,
        typeLabel = "${surveyType.displayName} опрос",
        dateIso = date,
        startedAt = startedAt,
        completed = isCompleted,
        startedButNotFinished = isPartial ||
                isAbandoned ||
                (!isCompleted && questionsAnswered > 0),
        questionsTotal = questionsTotal,
        questionsAnswered = questionsAnswered,
        /*
         * v237: предзагруженный, но ни разу не открытый слот — не
         * попытка прохождения. Заброшенный без ответов — тоже
         * расписание, а не попытка.
         */
        attempted = isCompleted || isPartial || questionsAnswered > 0
    )
