package com.example.healthdiary.feature.auth.presentation.register

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.core.validation.AuthValidator
import com.example.healthdiary.data.repository.AuthRepository
import com.example.healthdiary.data.repository.RegisterResult
import com.example.healthdiary.feature.auth.domain.RegisterFormRules
import com.example.healthdiary.feature.auth.domain.RegisterSubmit
import com.example.healthdiary.feature.auth.domain.RegistrationPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Регистрация нового аккаунта.
 *
 * Регистрация требует живой связи с сервером: без неё [onSubmit]
 * оставляет поля заполненными и показывает
 * [RegistrationPolicy.OFFLINE_MESSAGE] — локальный аккаунт «на будущее»
 * больше не создаётся (см. [RegistrationPolicy]). Когда сеть появится,
 * повторное нажатие кнопки проходит обычным путём.
 *
 * Успешный ответ сервера сессию НЕ открывает: показывается сообщение
 * сервера ([RegisterUiState.awaitLoginMessage]), а пользователь
 * переводится на экран входа. Поля формы при этом сохраняются.
 */
class RegisterViewModel(
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(RegisterUiState())

    val uiState: StateFlow<RegisterUiState> = _uiState.asStateFlow()

    fun onNameChanged(value: String) {
        _uiState.update {
            it.copy(name = value, nameError = null, formError = null)
        }
    }

    fun onEmailChanged(value: String) {
        _uiState.update {
            it.copy(email = value, emailError = null, formError = null)
        }
    }

    fun onPasswordChanged(value: String) {
        _uiState.update {
            it.copy(
                /*
                 * Пароль хранится ровно тем, что набран: ни `trim`, ни
                 * нормализации. Иначе « Health2026» уходил бы на сервер
                 * как «Health2026», и войти тем же паролем на другом
                 * устройстве стало бы невозможно.
                 */
                password = value,
                passwordError = null,
                /*
                 * Подтверждение перепроверяется сразу: пароль мог
                 * измениться уже после того, как его повторили.
                 */
                passwordConfirmationError =
                    AuthValidator.livePasswordConfirmationError(
                        password = value,
                        confirmation = it.passwordConfirmation
                    ),
                formError = null,
                passwordStrength = AuthValidator.passwordStrength(value)
            )
        }
    }

    fun onPasswordConfirmationChanged(value: String) {
        _uiState.update {
            it.copy(
                passwordConfirmation = value,
                /*
                 * Сравнение на каждом изменении, а не только по кнопке:
                 * ошибка появляется и снимается сама, как только пароли
                 * снова совпали.
                 */
                passwordConfirmationError =
                    AuthValidator.livePasswordConfirmationError(
                        password = it.password,
                        confirmation = value
                    ),
                formError = null
            )
        }
    }

    fun onConsentChanged(accepted: Boolean) {
        _uiState.update {
            it.copy(consentAccepted = accepted, consentError = null)
        }
    }

    fun onSubmit() {

        val state = _uiState.value

        if (state.isLoading) return

        /*
         * Решение принимает чистое правило (`RegisterFormRules`), а не
         * экран: подтверждение пароля сравнивается **всегда**, в том
         * числе по нажатию кнопки. Данные для запроса существуют
         * только в ветке `Proceed`, поэтому отправить форму с
         * несовпадающими паролями нельзя.
         */
        when (
            val decision = RegisterFormRules.submit(
                name = state.name,
                email = state.email,
                password = state.password,
                confirmation = state.passwordConfirmation,
                consentAccepted = state.consentAccepted
            )
        ) {

            is RegisterSubmit.Rejected -> {

                val errors = decision.errors

                _uiState.update {
                    it.copy(
                        nameError = errors.name,
                        emailError = errors.email,
                        passwordError = errors.password,
                        passwordConfirmationError = errors.confirmation,
                        consentError = errors.consent
                    )
                }
            }

            is RegisterSubmit.Proceed -> {

                _uiState.update { it.copy(isLoading = true, formError = null) }

                viewModelScope.launch {

                    val result = withContext(Dispatchers.IO) {
                        authRepository.register(
                            email = decision.email,
                            /* Пароль уходит как набран — без обрезки. */
                            password = decision.password,
                            displayName = decision.displayName
                        )
                    }

                    when (result) {

                        /*
                         * Сервер принял регистрацию (новый или занятый адрес —
                         * различие не раскрывается) и просит войти. Автовхода
                         * нет: показываем сообщение и переводим на экран входа.
                         */
                        is RegisterResult.AwaitLogin -> _uiState.update {
                            it.copy(
                                isLoading = false,
                                awaitLoginMessage = result.message
                            )
                        }

                        RegisterResult.EmailAlreadyUsed -> _uiState.update {
                            it.copy(
                                isLoading = false,
                                emailError = "Аккаунт с такой почтой уже существует"
                            )
                        }

                        is RegisterResult.InvalidInput -> _uiState.update {
                            it.copy(isLoading = false, formError = result.message)
                        }

                        /*
                         * Офлайн-регистрации нет: аккаунт не создан, введённые
                         * данные остаются в полях, чтобы после появления сети
                         * достаточно было нажать «Зарегистрироваться» снова.
                         */
                        RegisterResult.RequiresNetwork -> _uiState.update {
                            it.copy(
                                isLoading = false,
                                formError = RegistrationPolicy.OFFLINE_MESSAGE
                            )
                        }
                    }
                }
            }
        }
    }

    /** Пользователь прочитал сообщение сервера и идёт на вход. */
    fun onAwaitLoginDismissed() {
        _uiState.update { it.copy(awaitLoginMessage = null) }
    }
}
