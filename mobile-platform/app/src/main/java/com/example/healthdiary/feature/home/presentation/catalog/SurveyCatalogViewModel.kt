package com.example.healthdiary.feature.home.presentation.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.data.remote.dto.CatalogItemDto
import com.example.healthdiary.data.repository.SurveyRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Состояние экрана «Найти опрос».
 *
 * Каталог — сетевой: кэша нет намеренно. Список опубликованных
 * опросов и признак «уже ваш» меняются на сервере, и показывать
 * вчерашний снимок как актуальный в медицинском приложении нельзя.
 */
data class SurveyCatalogUiState(
    val isLoading: Boolean = true,
    val isLoaded: Boolean = false,
    val query: String = "",
    val items: List<CatalogItemDto> = emptyList(),
    /** Ошибка загрузки списка (показывается вместо списка). */
    val error: String? = null,
    /** id опроса, по которому сейчас идёт «Взять». */
    val takingId: String? = null,
    /** Ошибка действия (показывается поверх списка, не сбрасывает его). */
    val actionError: String? = null
)

/**
 * Каталог опросов и действие «Взять себе».
 *
 * Поиск с задержкой: сервер фильтрует по названию и категории,
 * а запрос на каждую нажатую букву — лишняя сеть и мигающий список.
 */
class SurveyCatalogViewModel(
    private val accountId: String,
    private val surveyRepository: SurveyRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SurveyCatalogUiState())

    val uiState: StateFlow<SurveyCatalogUiState> = _uiState.asStateFlow()

    /**
     * Успешно взятый опрос: экран закрывает оверлей, а Главная
     * обновляется сама — репозиторий уже разослал `changes`.
     */
    private val _taken = MutableSharedFlow<String>(extraBufferCapacity = 1)

    val taken: SharedFlow<String> = _taken.asSharedFlow()

    private var searchJob: Job? = null
    private var loadJob: Job? = null

    /**
     * Вызывается при каждом открытии оверлея: каталог — сетевой,
     * поэтому при повторном открытии список перечитывается, а не
     * показывается вчерашний.
     */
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

    fun take(item: CatalogItemDto) {

        if (_uiState.value.takingId != null) return

        viewModelScope.launch {

            _uiState.update {
                it.copy(takingId = item.id, actionError = null)
            }

            surveyRepository.takeSurvey(accountId, item.id)
                .onSuccess {
                    _uiState.update { state ->
                        state.copy(
                            takingId = null,
                            items = state.items.map { catalogItem ->
                                if (catalogItem.id == item.id) {
                                    catalogItem.copy(taken = true)
                                } else {
                                    catalogItem
                                }
                            }
                        )
                    }

                    _taken.tryEmit(item.title)
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            takingId = null,
                            actionError = error.message
                                ?: "Не удалось взять опрос"
                        )
                    }
                }
        }
    }

    private fun load() {

        // Новый запрос отменяет предыдущий: иначе более медленный
        // старый ответ мог бы перетереть свежий список.
        loadJob?.cancel()

        loadJob = viewModelScope.launch {

            val query = _uiState.value.query

            _uiState.update { it.copy(isLoading = true, error = null) }

            surveyRepository.catalog(query)
                .onSuccess { items ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            isLoaded = true,
                            items = items,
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
                            error = error.message
                                ?: "Не удалось загрузить каталог"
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
