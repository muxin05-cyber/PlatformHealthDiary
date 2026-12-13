package com.example.healthdiary.feature.auth.domain

/**
 * Решение «можно ли создавать аккаунт прямо сейчас».
 *
 * Регистрация вынесена из Compose и из репозитория в чистую функцию,
 * чтобы правило проверялось юнит-тестами без Android SDK: именно здесь
 * решается, появится ли на устройстве аккаунт, которого нет на сервере.
 *
 * Правила:
 *  - есть сеть и сервер отвечает — регистрируем (и только тогда создаём
 *    локальные строки в БД, включая хеш пароля);
 *  - нет сети или сервер недоступен — отказ
 *    [RegistrationDecision.RequiresNetwork]: локальный аккаунт «на
 *    будущее» не создаётся, потому что занятость логина проверяется
 *    только сервером (`409`).
 *
 * Вход (`AuthRepository.signIn`) этим правилом не ограничен: если
 * аккаунт уже лежит на устройстве, входить в него можно и без сети.
 */
object RegistrationPolicy {

    /**
     * Текст отказа для пользователя.
     *
     * Один и тот же для обоих случаев — «нет сети» и «сервер не ответил»:
     * действие и повтор у них одинаковые.
     */
    const val OFFLINE_MESSAGE: String =
        "Регистрация доступна только при подключении к интернету. " +
                "Проверьте сеть и попробуйте снова."

    /**
     * @param isOnline известна ли сеть на устройстве
     *        (`NetworkMonitor.isOnline`)
     * @param serverAvailable ответил ли сервер на запрос регистрации
     *        (до запроса — `true`: неизвестно, проверим самим запросом)
     */
    fun decide(
        isOnline: Boolean,
        serverAvailable: Boolean = true
    ): RegistrationDecision =
        if (isOnline && serverAvailable) {
            RegistrationDecision.Allowed
        } else {
            RegistrationDecision.RequiresNetwork
        }
}

/** Итог политики регистрации. */
sealed interface RegistrationDecision {

    /** Запрос на сервер можно отправлять. */
    data object Allowed : RegistrationDecision

    /** Без живой связи с сервером аккаунт не создаётся. */
    data object RequiresNetwork : RegistrationDecision
}
