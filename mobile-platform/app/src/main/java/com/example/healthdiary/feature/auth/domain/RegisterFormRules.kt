package com.example.healthdiary.feature.auth.domain

import com.example.healthdiary.core.validation.AuthValidator

/**
 * Ошибки формы регистрации — готовые к показу под полями.
 *
 * Поле пустое, а не «нет ошибки»: `null` означает, что с этим полем
 * всё в порядке.
 */
data class RegisterFormErrors(
    val name: String? = null,
    val email: String? = null,
    val password: String? = null,
    val confirmation: String? = null,
    val consent: String? = null
) {

    /** Есть ли хоть одна ошибка: пока она есть, форма не отправляется. */
    val hasErrors: Boolean
        get() = name != null ||
                email != null ||
                password != null ||
                confirmation != null ||
                consent != null
}

/**
 * Решение по нажатию «Зарегистрироваться».
 *
 * Отдельный тип, а не пара «флаг + ошибки»: запрос к серверу живёт
 * только в ветке [Proceed], поэтому отправить форму с несовпадающими
 * паролями нельзя даже случайно — не существует состояния, в котором
 * ошибки есть, а данные для запроса тоже есть.
 */
sealed interface RegisterSubmit {

    /** Проверки пройдены: можно отправлять именно эти значения. */
    data class Proceed(
        val displayName: String,
        val email: String,
        val password: String
    ) : RegisterSubmit

    /** Отправлять нельзя; [errors] показываются под полями. */
    data class Rejected(val errors: RegisterFormErrors) : RegisterSubmit
}

/**
 * Правила формы регистрации: имя, почта, пароль, **подтверждение
 * пароля** и согласие на обработку данных.
 *
 * Чистые функции без Android и без `ViewModel` — проверяются
 * JVM-тестами (`RegisterFormRulesTest`). Логика вынесена сюда после
 * ошибки v1.21: подтверждение пароля сравнивалось только при
 * отправке, и при несовпадении кнопка оставалась доступной, а повтор
 * молча уходил на сервер.
 */
object RegisterFormRules {

    /** Текст ошибки согласия: показывается под галочкой. */
    const val CONSENT_MESSAGE =
        "Без согласия на обработку данных регистрация невозможна"

    /**
     * Полная проверка формы — вызывается при отправке.
     *
     * Пароль передаётся в [AuthValidator.passwordConfirmationError]
     * как есть, без `trim`: подтверждение отличается от пароля ровно
     * тогда, когда отличается посимвольно.
     */
    fun check(
        name: String,
        email: String,
        password: String,
        confirmation: String,
        consentAccepted: Boolean
    ): RegisterFormErrors =
        RegisterFormErrors(
            name = AuthValidator.nameError(name),
            email = AuthValidator.emailError(email),
            password = AuthValidator.passwordError(password),
            confirmation = AuthValidator.passwordConfirmationError(
                password = password,
                confirmation = confirmation
            ),
            consent = if (consentAccepted) null else CONSENT_MESSAGE
        )

    /**
     * Что делать по нажатию кнопки: отправить или показать ошибки.
     *
     * Значения из [RegisterSubmit.Proceed] уходят в репозиторий без
     * изменений — пароль не обрезается, не нормализуется и не
     * хешируется здесь.
     */
    fun submit(
        name: String,
        email: String,
        password: String,
        confirmation: String,
        consentAccepted: Boolean
    ): RegisterSubmit {

        val errors = check(
            name = name,
            email = email,
            password = password,
            confirmation = confirmation,
            consentAccepted = consentAccepted
        )

        return if (errors.hasErrors) {
            RegisterSubmit.Rejected(errors)
        } else {
            RegisterSubmit.Proceed(
                displayName = name,
                email = email,
                password = password
            )
        }
    }

    /**
     * Доступна ли кнопка «Зарегистрироваться».
     *
     * Недоступна, когда пароль и подтверждение **не совпадают**: под
     * полем в этот момент уже горит «Пароли не совпадают», так что
     * причина видна. Пустое подтверждение кнопку не блокирует —
     * иначе пациент видел бы неактивную кнопку без объяснения;
     * нажатие покажет «Повторите пароль».
     */
    fun canSubmit(password: String, confirmation: String): Boolean =
        confirmation.isEmpty() || AuthValidator.passwordsMatch(password, confirmation)
}
