package com.example.healthdiary.feature.surveys.presentation.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.feature.surveys.domain.SurveySearchItem
import com.example.healthdiary.feature.surveys.domain.toItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Состояние экрана «Найти опрос».
 *
 * [addedId] — опрос, который только что добавлен: карточка сразу
 * показывает «Уже в моих опросах», не дожидаясь перезагрузки списка.
 */
data class SurveySearchUiState(
    val query: String = "",
    val isLoading: Boolean = false,
    val isLoaded: Boolean = false,
    val items: List<SurveySearchItem> = emptyList(),
    /** Ошибка загрузки: показывается вместо списка. */
    val error: String? = null,
    /** id опроса, который сейчас добавляется. */
    val addingId: String? = null,
    /** Ошибка действия: не сбрасывает результаты поиска. */
    val actionError: String? = null,
    /** Сообщение об успехе. */
    val message: String? = null
)

/**
 * Поиск опросов пациентом (`GET api/surveys/search`).
 *
 * Сервер сам решает, что показывать: публичные — по названию, автору и
 * точному ID, закрытые — только при точном совпадении 6-значного ID и
 * только карточкой «нужен код». Клиент ничего не досчитывает: если
 * сервер закрытый опрос не вернул, значит перебором его найти нельзя,
 * и это правильно.
 *
 * Поиск с задержкой: запрос на каждую нажатую букву — лишняя сеть и
 * мигающий список. Пустой запрос — витрина всех публичных опросов,
 * так пациенту проще понять, что вообще доступно.
 */
class SurveySearchViewModel(
    private val accountId: String,
    private val surveyRepository: SurveyRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SurveySearchUiState())

    val uiState: StateFlow<SurveySearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var loadJob: Job? = null

    /** Открытие оверлея: свежий список, а не вчерашний. */
    fun refresh() {
        load()
    }

    fun onQueryChanged(query: String) {

        _uiState.update { it.copy(query = query) }

        searchJob?.cancel()

        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            load()
        }
    }

    /** Повторить загрузку после ошибки. */
    fun retry() {
        load()
    }

    fun dismissActionError() {
        _uiState.update { it.copy(actionError = null) }
    }

    fun dismissMessage() {
        _uiState.update { it.copy(message = null) }
    }

    /**
     * «Добавить опрос»: `POST api/surveys/{id}/take`.
     *
     * Сервер идемпотентен — повтор не создаёт дубль, поэтому уже
     * добавленный опрос можно нажать ещё раз без последствий.
     * Репозиторий после успеха обновляет кэш прохождений и рассылает
     * `changes`; вкладка «Мои опросы» перечитывает список сама.
     */
    fun add(item: SurveySearchItem) {

        if (_uiState.value.addingId != null) return

        viewModelScope.launch {

            _uiState.update {
                it.copy(addingId = item.id, actionError = null, message = null)
            }

            surveyRepository.takeSurvey(accountId, item.id)
                .onSuccess {

                    _uiState.update { state ->
                        state.copy(
                            addingId = null,
                            message = "«${item.title}» добавлен в «Мои опросы»",
                            items = state.items.map { searchItem ->
                                if (searchItem.id == item.id) {
                                    searchItem.copy(alreadyAdded = true)
                                } else {
                                    searchItem
                                }
                            }
                        )
                    }
                }
                .onFailure { error ->

                    _uiState.update {
                        it.copy(
                            addingId = null,
                            actionError = error.message ?: "Не удалось добавить опрос"
                        )
                    }
                }
        }
    }

    /**
     * Код принят: перечитываем результаты, чтобы карточка опроса стала
     * обычной (без замка) и с признаком «уже добавлен».
     */
    fun onCodeRedeemed() {

        _uiState.update { it.copy(message = "Опрос добавлен в «Мои опросы»") }

        load()
    }

    private fun load() {

        // Новый запрос отменяет предыдущий: иначе медленный старый
        // ответ мог бы перетереть свежий список.
        loadJob?.cancel()

        loadJob = viewModelScope.launch {

            val query = _uiState.value.query

            _uiState.update { it.copy(isLoading = true, error = null) }

            surveyRepository.searchSurveys(query)
                .onSuccess { remote ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoaded = true,
                            items = remote.map { dto -> dto.toItem() },
                            error = null
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoaded = false,
                            items = emptyList(),
                            error = error.message ?: "Не удалось выполнить поиск"
                        )
                    }
                }
        }
    }

    private companion object {
        /** Пауза перед сетевым поиском, мс. */
        const val SEARCH_DEBOUNCE_MS = 350L
    }
}
