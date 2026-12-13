package com.example.healthdiary.feature.onboarding.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.feature.onboarding.domain.OnboardingCompletion
import com.example.healthdiary.feature.onboarding.domain.OnboardingDraft
import com.example.healthdiary.feature.onboarding.domain.OnboardingSaver
import com.example.healthdiary.feature.onboarding.domain.OnboardingStart
import com.example.healthdiary.feature.onboarding.domain.OnboardingStartup
import com.example.healthdiary.feature.onboarding.domain.OnboardingSubmitResult
import com.example.healthdiary.feature.onboarding.domain.OnboardingValidation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Что видит онбординг: единственный шаг «О себе» и его ошибки.
 *
 * Шага-инструкции здесь больше нет: «Как пользоваться» открывается из
 * настроек (см. `OnboardingSteps`). Шаг — имя, фамилия, возраст, город
 * и (по желанию) хронические заболевания.
 */
data class OnboardingUiState(
    val firstName: String = "",
    val secondName: String = "",
    val age: String = "",
    val city: String = "",
    val diseases: List<String> = emptyList(),
    val firstNameError: String? = null,
    val secondNameError: String? = null,
    val ageError: String? = null,
    /**
     * Профиль ещё читается (и проверяется, не заполнен ли он на
     * сервере): показывается индикатор, а не форма. Так онбординг не
     * «мигает» до решения о показе.
     */
    val isLoading: Boolean = true,
    /** Идёт запись профиля — кнопки заблокированы. */
    val isSaving: Boolean = false,
    /** «Продолжить» или «Пропустить» нажаты (или шаг не нужен): экран закрывается. */
    val isFinished: Boolean = false
) {

    /** Номер шага с единицы — для подписи «Шаг 1 из 1». */
    val stepNumber: Int
        get() = 1

    /** Сколько шагов в онбординге: один («О себе»). */
    val stepCount: Int
        get() = OnboardingSteps.COUNT

    val draft: OnboardingDraft
        get() = OnboardingDraft(
            firstName = firstName,
            secondName = secondName,
            age = age,
            city = city,
            diseases = diseases
        )
}

/**
 * Онбординг нового пользователя: **один** шаг «О себе».
 *
 * Показывается один раз на аккаунт (флаг — в [OnboardingSaver] /
 * `OnboardingFlags`). Перед показом решается вопрос «а не знакомы ли мы
 * уже»: если профиль с сервера содержит имя и фамилию, шаг не
 * показывается вовсе — знакомство считается пройденным
 * ([OnboardingStart.Completed]).
 *
 * Шаг при открытии предзаполняется тем, что уже известно: профиль мог
 * прийти с сервера, а имя пользователь вводил при регистрации.
 *
 * Кнопка «Продолжить» сразу завершает онбординг: заполненное пишется в
 * профиль, ставится отметка «пройден», и открывается Главная. Отдельного
 * шага с инструкцией нет — слайды «Как пользоваться» открываются из
 * «Настройки → О приложении».
 *
 * «Пропустить» не пишет ничего (см. [OnboardingSaver]) и тоже ставит
 * отметку.
 */
class OnboardingViewModel(
    private val accountId: String,
    private val saver: OnboardingSaver,
    /** Решает, нужен ли шаг: отметка на устройстве или профиль с сервера. */
    private val startup: OnboardingStartup,
    /** Имя из аккаунта: у нового пользователя профиль ещё пуст. */
    private val fallbackDisplayName: String = "",
    /** Профиль сохранён — просим синхронизацию (появится сеть — уйдёт). */
    private val onProfileSaved: suspend () -> Unit = {}
) : ViewModel() {

    private val completion = OnboardingCompletion(saver)

    private val _uiState = MutableStateFlow(OnboardingUiState())

    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    init {

        Breadcrumbs.event("onboarding:open")

        viewModelScope.launch {

            /*
             * Может оказаться, что знакомство уже пройдено: профиль с
             * сервера заполнен (переустановка приложения). Тогда шаг
             * показывать не нужно — сразу закрываем экран.
             */
            val start = try {
                startup.resolve(accountId)
            } catch (cancelled: CancellationException) {
                /* Экран закрыли — отмену не глотаем. */
                throw cancelled
            } catch (_: Exception) {
                /* Не смогли решить — показываем шаг, как новому пациенту. */
                OnboardingStart.Required
            }

            if (start == OnboardingStart.Completed) {
                Breadcrumbs.event("onboarding:already_filled")
                _uiState.update {
                    it.copy(isLoading = false, isFinished = true)
                }
                return@launch
            }

            /*
             * Ошибка чтения профиля не должна запирать экран: поля
             * остаются пустыми, кроме имени из аккаунта, и пациент
             * заполняет их как есть.
             */
            val draft = runCatching {
                saver.aboutMeDraft(accountId)
            }.getOrNull() ?: OnboardingDraft()

            _uiState.update { state ->
                state.copy(
                    /*
                     * Уже введённое не затираем: пока профиль читался,
                     * пользователь мог начать печатать.
                     */
                    firstName = state.firstName.ifBlank {
                        draft.firstName.ifBlank { fallbackDisplayName }
                    },
                    secondName = state.secondName.ifBlank { draft.secondName },
                    age = state.age.ifBlank { draft.age },
                    city = state.city.ifBlank { draft.city },
                    diseases = if (state.diseases.isEmpty()) {
                        draft.diseases
                    } else {
                        state.diseases
                    },
                    isLoading = false
                )
            }
        }
    }

    // ── Поля шага «О себе» ──────────────────────────────────────────

    fun onFirstNameChanged(value: String) {
        _uiState.update { it.copy(firstName = value, firstNameError = null) }
    }

    fun onSecondNameChanged(value: String) {
        _uiState.update { it.copy(secondName = value, secondNameError = null) }
    }

    fun onAgeChanged(value: String) {
        _uiState.update { it.copy(age = value, ageError = null) }
    }

    fun onCityChanged(value: String) {
        _uiState.update { it.copy(city = value) }
    }

    fun onDiseaseAdded(disease: String) {

        val clean = disease.trim()

        if (clean.isEmpty()) return

        _uiState.update { state ->
            if (clean in state.diseases) {
                state
            } else {
                state.copy(diseases = state.diseases + clean)
            }
        }
    }

    fun onDiseaseRemoved(disease: String) {
        _uiState.update { state ->
            state.copy(diseases = state.diseases.filter { it != disease })
        }
    }

    // ── Завершение ──────────────────────────────────────────────────

    /**
     * «Продолжить»: проверяет «О себе», сохраняет профиль и закрывает
     * онбординг — всё одним действием.
     */
    fun onNext() {

        val state = _uiState.value

        if (state.isLoading || state.isSaving || state.isFinished) return

        val errors = OnboardingValidation.errors(state.draft)

        if (errors.hasErrors) {
            Breadcrumbs.event("onboarding:invalid")
            _uiState.update {
                it.copy(
                    firstNameError = errors.firstName,
                    secondNameError = errors.secondName,
                    ageError = errors.age
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                isSaving = true,
                firstNameError = null,
                secondNameError = null,
                ageError = null
            )
        }

        Breadcrumbs.event("onboarding:submit")

        viewModelScope.launch {

            when (val result = completion.submitAboutMe(accountId, state.draft)) {

                is OnboardingSubmitResult.Invalid -> {
                    /* Форму изменили, пока шла проверка: показываем ошибки. */
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            firstNameError = result.errors.firstName,
                            secondNameError = result.errors.secondName,
                            ageError = result.errors.age
                        )
                    }
                }

                is OnboardingSubmitResult.Completed -> {

                    if (result.profileSaved) {
                        runCatching { onProfileSaved() }
                    }

                    Breadcrumbs.event("onboarding:done")

                    _uiState.update {
                        it.copy(isSaving = false, isFinished = true)
                    }
                }
            }
        }
    }

    /** «Пропустить»: профиль не трогаем, только отмечаем пройденным. */
    fun onSkip() {

        if (_uiState.value.isFinished) return

        saver.skip(accountId)

        Breadcrumbs.event("onboarding:skip")

        _uiState.update { it.copy(isFinished = true) }
    }
}
