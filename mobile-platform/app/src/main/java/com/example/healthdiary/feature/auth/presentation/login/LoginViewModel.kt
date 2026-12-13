package com.example.healthdiary.feature.auth.presentation.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.core.session.SessionManager
import com.example.healthdiary.core.validation.AuthValidator
import com.example.healthdiary.data.repository.AuthRepository
import com.example.healthdiary.data.repository.AuthResult
import com.example.healthdiary.feature.auth.domain.SignInPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Вход в существующий локальный аккаунт.
 */
class LoginViewModel(
    private val authRepository: AuthRepository,
    private val sessionManager: SessionManager,
    private val onSignedIn: (accountId: String) -> Unit
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())

    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    fun onEmailChanged(value: String) {
        _uiState.update {
            it.copy(email = value, emailError = null, formError = null)
        }
    }

    fun onPasswordChanged(value: String) {
        _uiState.update {
            it.copy(password = value, passwordError = null, formError = null)
        }
    }

    fun onSubmit() {

        val state = _uiState.value

        if (state.isLoading) return

        val emailError = AuthValidator.emailError(state.email)
        val passwordError = AuthValidator.signInPasswordError(state.password)

        if (emailError != null || passwordError != null) {
            _uiState.update {
                it.copy(
                    emailError = emailError,
                    passwordError = passwordError
                )
            }

            return
        }

        _uiState.update { it.copy(isLoading = true, formError = null) }

        viewModelScope.launch {

            val result = withContext(Dispatchers.IO) {
                authRepository.signIn(
                    email = state.email,
                    password = state.password
                )
            }

            when (result) {

                is AuthResult.Success -> {

                    sessionManager.start(result.account)

                    /*
                     * Очищаем поля: ViewModel живёт дольше экрана,
                     * и после выхода из профиля на экране входа
                     * не должно оставаться чужой почты.
                     */
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            email = "",
                            password = "",
                            formError = null
                        )
                    }

                    /*
                     * Если сервер подтвердил вход, профиль мог быть
                     * сохранён на сервере (например, после переустановки
                     * приложения). Подтягиваем его в фоне.
                     *
                     * Проверка ролей ничего не запрещает: пациентский
                     * интерфейс доступен и специалисту — он входит тем же
                     * логином, что и на сайте, и проходит опросы как
                     * пациент сам у себя (см. [SignInPolicy]). Условие
                     * оставлено, чтобы правило жило в одном месте и
                     * тестировалось отдельно.
                     */
                    if (result.fromServer && SignInPolicy.showsPatientInterface(result.roles)) {
                        onSignedIn(result.account.id)
                    }
                }

                is AuthResult.InvalidInput -> _uiState.update {
                    it.copy(isLoading = false, formError = result.message)
                }

                AuthResult.EmailAlreadyUsed -> _uiState.update {
                    it.copy(
                        isLoading = false,
                        formError = "Не удалось войти в аккаунт"
                    )
                }

                is AuthResult.Failure -> _uiState.update {
                    it.copy(isLoading = false, formError = result.message)
                }
            }
        }
    }
}
