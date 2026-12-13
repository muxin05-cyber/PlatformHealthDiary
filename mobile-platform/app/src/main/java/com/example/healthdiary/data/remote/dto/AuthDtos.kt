package com.example.healthdiary.data.remote.dto

/**
 * Регистрация на сервере.
 *
 * `id` генерирует клиент: приложение обязано работать офлайн,
 * поэтому аккаунт создаётся локально, а на сервер уходит уже
 * с готовым UUID. Так локальный и серверный идентификаторы
 * совпадают, и после переустановки не нужно перепривязывать данные.
 */
data class RegisterRequestDto(
    val id: String,
    val email: String,
    val password: String,
    val displayName: String
)

data class LoginRequestDto(
    val email: String,
    val password: String
)

/**
 * Ответ входа (`POST api/auth/login`) и возобновлённой сессии.
 *
 * `roles` — роли аккаунта из сервера (`patient`, `clinician`,
 * `survey_architect`, …). Поле необязательное: старый backend его не отдаёт,
 * и тогда Gson оставляет `null`. Роли — **не** пропуск и не запрет:
 * специалист входит в приложение тем же логином, что и на сайте, и проходит
 * опросы как пациент (см. `SignInPolicy` и `AccountRoles`).
 */
data class AuthResponseDto(
    val accountId: String = "",
    val email: String = "",
    val displayName: String = "",
    val token: String = "",
    val roles: List<String>? = null
)

/**
 * Ответ `POST api/auth/register`.
 *
 * Сервер (commit 27b8136) больше не выдаёт токен при обычной
 * регистрации и не раскрывает, занята ли почта:
 *  - новый адрес → `200` + `{"message":"…"}` (без accountId/token);
 *  - занятый адрес → `200` + то же `{"message":"…"}` (без ошибки);
 *  - повтор того же клиентского id с совпавшими почтой и паролем
 *    (resume после обрыва ответа) → `200` + полный
 *    `{accountId,email,displayName,token}`.
 *
 * Поля nullable намеренно: Gson при отсутствии поля оставляет null,
 * а не подставляет значение по умолчанию из конструктора.
 */
data class RegisterResponseDto(
    val message: String? = null,
    val accountId: String? = null,
    val email: String? = null,
    val displayName: String? = null,
    val token: String? = null
)

/** Форма ответа `POST api/auth/register` (см. [RegisterResponseDto]). */
sealed interface RegisterResponseForm {

    /** Полный ответ с токеном — сервер узнал client id (resume). */
    data class WithToken(val response: AuthResponseDto) : RegisterResponseForm

    /** Только `{"message":…}`: аккаунт создан или почта занята. */
    data class Message(val message: String) : RegisterResponseForm
}

/**
 * Разбор ответа регистрации в одну из двух форм.
 *
 * @param fallbackMessage текст, если сервер вернул `200` без `message`
 *        (или с пустым `message`).
 */
fun RegisterResponseDto.toForm(fallbackMessage: String): RegisterResponseForm =
    if (token.isNullOrBlank()) {
        RegisterResponseForm.Message(
            message?.takeIf { it.isNotBlank() } ?: fallbackMessage
        )
    } else {
        RegisterResponseForm.WithToken(
            AuthResponseDto(
                accountId = accountId.orEmpty(),
                email = email.orEmpty(),
                displayName = displayName.orEmpty(),
                token = token.orEmpty()
            )
        )
    }

/**
 * Смена пароля. Сервер должен проверить текущий пароль сам:
 * без этого смену можно было бы выполнить по украденному токену.
 */
data class ChangePasswordRequestDto(
    val accountId: String,
    val currentPassword: String,
    val newPassword: String
)

/**
 * Подтверждение действия паролем аккаунта: `{"password":"…"}`.
 *
 * Уходит в теле `POST api/auth/logout-all` и `DELETE
 * api/auth/account/{accountId}`. Сервер отвечает `400`, если пароля
 * нет, и `401` «Неверный пароль», если он не совпал, — в обоих
 * случаях ничего не меняется.
 */
data class ConfirmPasswordRequestDto(
    val password: String
)
