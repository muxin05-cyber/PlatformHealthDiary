package com.example.healthdiary.core.validation

/**
 * Правила проверки полей регистрации и входа.
 *
 * Сообщения возвращаются готовыми к показу, чтобы экран
 * не собирал текст ошибки из кусков. Валидатор не зависит
 * от Android и покрывается JVM-тестами.
 */
object AuthValidator {

    const val MIN_PASSWORD_LENGTH = 8
    const val MIN_NAME_LENGTH = 2

    private val EMAIL_PATTERN = Regex(
        "^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$"
    )

    fun normalizeEmail(email: String): String =
        email.trim().lowercase()

    fun emailError(email: String): String? {
        val normalized = email.trim()

        return when {
            normalized.isEmpty() ->
                "Введите электронную почту"

            !EMAIL_PATTERN.matches(normalized) ->
                "Почта указана неверно, пример: name@mail.ru"

            else -> null
        }
    }

    fun nameError(name: String): String? {
        val normalized = name.trim()

        return when {
            normalized.isEmpty() ->
                "Укажите имя"

            normalized.length < MIN_NAME_LENGTH ->
                "Слишком короткое имя"

            else -> null
        }
    }

    /**
     * Проверка пароля при регистрации.
     */
    fun passwordError(password: String): String? = when {
        password.isEmpty() ->
            "Придумайте пароль"

        password.length < MIN_PASSWORD_LENGTH ->
            "Пароль должен быть не короче $MIN_PASSWORD_LENGTH символов"

        password.none(Char::isDigit) ->
            "Добавьте в пароль хотя бы одну цифру"

        password.none(Char::isLetter) ->
            "Добавьте в пароль хотя бы одну букву"

        else -> null
    }

    /**
     * Проверка при входе: длина не проверяется, чтобы не
     * подсказывать требования к чужому паролю.
     */
    fun signInPasswordError(password: String): String? =
        if (password.isEmpty()) "Введите пароль" else null

    fun passwordConfirmationError(
        password: String,
        confirmation: String
    ): String? = when {
        confirmation.isEmpty() ->
            "Повторите пароль"

        password != confirmation ->
            "Пароли не совпадают"

        else -> null
    }

    /**
     * Подтверждение пароля сравнивается с паролем **на каждом
     * изменении**, а не только по нажатию «Зарегистрироваться»
     * (v1.21: раньше несовпадение обнаруживалось лишь при отправке,
     * и кнопка оставалась доступной).
     *
     * Пока поле пустое, ошибки нет: иначе она появлялась бы у каждого,
     * кто ещё не начал печатать. Пустое подтверждение ловит
     * [passwordConfirmationError] при отправке.
     */
    fun livePasswordConfirmationError(
        password: String,
        confirmation: String
    ): String? =
        if (confirmation.isEmpty()) {
            null
        } else {
            passwordConfirmationError(password, confirmation)
        }

    /**
     * Совпадают ли пароль и подтверждение.
     *
     * Сравнение точное, байт в байт: пароль не обрезается и не
     * нормализуется ни здесь, ни при отправке — иначе « Health2026»
     * и «Health2026 » считались бы одним паролем, а на сервер уходил
     * бы не тот, что набран.
     */
    fun passwordsMatch(password: String, confirmation: String): Boolean =
        password.isNotEmpty() && password == confirmation

    /**
     * Условная оценка надёжности от 0 до 3 — для индикатора
     * на экране регистрации.
     */
    fun passwordStrength(password: String): Int {
        if (password.isEmpty()) return 0

        var score = 0

        if (password.length >= MIN_PASSWORD_LENGTH) score++
        if (password.any(Char::isDigit) && password.any(Char::isLetter)) score++
        if (password.length >= 12 || password.any { !it.isLetterOrDigit() }) score++

        return score
    }
}
