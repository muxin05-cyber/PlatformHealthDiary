package com.example.healthdiary.data.sync

import retrofit2.HttpException

/**
 * Как поступать с ответом, который сервер не принял.
 *
 * Раньше 401 и 404 считались «временными» одинаково с 5xx: протухшая
 * сессия означала бесконечные повторы и вечное «осталось в очереди N»
 * на Главной, а ответ, которого сервер не находит, жил в очереди
 * до переустановки приложения. Теперь классы ошибок разные, и у
 * каждого класса — своё поведение.
 *
 * Чистые функции без Android: покрыты JVM-тестами.
 */
enum class SyncFailureKind {

    /** Нет сети, таймаут, 5xx, 408, 429 — повторим по экспоненте. */
    TRANSIENT,

    /**
     * 404: сервер не знает опрос. При офлайн-регистрации нормально —
     * опрос мог ещё не дойти до сервера. Повторяем, но ограниченное
     * число раз (см. [SyncFailureClassifier.MAX_NOT_FOUND_ATTEMPTS]).
     */
    NOT_FOUND,

    /**
     * 401: серверная сессия истекла. Повторять бессмысленно — нужен
     * повторный вход. Ответы не помечаем FAILED: они не «битые»,
     * просто пока некуда отправить.
     */
    SESSION_EXPIRED,

    /** Остальные 4xx — сервер отклонил окончательно. */
    PERMANENT
}

object SyncFailureClassifier {

    /**
     * Верхняя граница повторов для 404.
     *
     * 8 попыток по экспоненте (1 мин → 5 → 15 → 1 ч → 6 ч…) — это
     * больше суток ожидания. Если сервер за это время так и не узнал
     * опрос, дело не в сети: ответ помечается FAILED с понятным
     * текстом, а пользователь может вернуть его в очередь кнопкой
     * «Повторить». Без границы «битый» ответ жил бы вечно.
     */
    const val MAX_NOT_FOUND_ATTEMPTS = 8

    fun classify(error: Throwable): SyncFailureKind {

        if (error !is HttpException) {
            /*
             * IOException (нет сети, таймаут, обрыв) и всё неизвестное
             * считаем временным: повтор с задержкой безопасен.
             */
            return SyncFailureKind.TRANSIENT
        }

        val code = error.code()

        return when {
            code == 401 -> SyncFailureKind.SESSION_EXPIRED
            code == 404 -> SyncFailureKind.NOT_FOUND
            code == 408 || code == 429 -> SyncFailureKind.TRANSIENT
            code in 500..599 -> SyncFailureKind.TRANSIENT
            else -> SyncFailureKind.PERMANENT
        }
    }

    /** Короткое описание ошибки для поля lastError. */
    fun describe(error: Throwable): String =
        if (error is HttpException) {
            "HTTP ${error.code()}"
        } else {
            error.message ?: error.javaClass.simpleName
        }

    /** Текст для ответа, который так и не нашёлся на сервере. */
    fun giveUpMessage(): String =
        "Сервер не нашёл опрос после $MAX_NOT_FOUND_ATTEMPTS попыток " +
                "(HTTP 404). Ответ остался на устройстве — отправьте его " +
                "позже кнопкой «Повторить»."
}
