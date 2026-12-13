package org.backend.exception;

import org.springframework.http.HttpStatus;

import java.util.Objects;

/**
 * Описание ошибки API: HTTP-статус, машинный код и текст для клиента
 * (волна 2d рефакторинга, {@code docs/backend-refactor-plan.md}, §2.2).
 *
 * <p>Запись неизменяемая: сервисы описывают отказ данными, а не самим
 * исключением. {@link ApiException} несёт её наружу, а
 * {@link GlobalExceptionHandler} превращает в {@code {"error":"…"}}.
 *
 * <p><b>Контракт клиента не меняется.</b> Наружу, как и раньше, уходит
 * только {@link #message()}; {@link #code()} — для машинной обработки
 * внутри сервера (тесты, логи, будущие доменные исключения) и сейчас
 * может быть {@code null}. Формат ответа {@code {"error": …}} —
 * часть контракта: в {@code details}/коды тело ответа не расширяется,
 * пока не появится v2 API.
 *
 * <p>{@code message} может быть {@code null}: тогда общий обработчик
 * подставляет человеческий текст для статуса — ровно как раньше, когда
 * исключение создавалось без причины.
 */
public record ApiError(HttpStatus status, String code, String message) {

    public ApiError {
        Objects.requireNonNull(status, "status");
    }
}
