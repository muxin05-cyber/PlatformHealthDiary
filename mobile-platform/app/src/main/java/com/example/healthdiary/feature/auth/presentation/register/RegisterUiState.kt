package com.example.healthdiary.feature.auth.presentation.register

import com.example.healthdiary.feature.auth.domain.RegisterFormRules

data class RegisterUiState(
    val name: String = "",
    val email: String = "",
    val password: String = "",
    val passwordConfirmation: String = "",
    val consentAccepted: Boolean = false,

    val nameError: String? = null,
    val emailError: String? = null,
    val passwordError: String? = null,
    val passwordConfirmationError: String? = null,
    val consentError: String? = null,

    val formError: String? = null,
    val isLoading: Boolean = false,

    /**
     * Сообщение сервера после успешной регистрации («Готово. Войдите…»).
     * Пока оно не null, экран показывает диалог с переходом на вход.
     */
    val awaitLoginMessage: String? = null,

    val passwordStrength: Int = 0
) {

    /**
     * Доступна ли кнопка «Зарегистрироваться».
     *
     * При несовпадении паролей кнопка недоступна: отправлять форму,
     * под которой горит «Пароли не совпадают», бессмысленно. Пустое
     * подтверждение кнопку не блокирует — по нажатию появляется
     * ошибка «Повторите пароль» (см. [RegisterFormRules.canSubmit]).
     */
    val canSubmit: Boolean
        get() = !isLoading && RegisterFormRules.canSubmit(password, passwordConfirmation)
}
