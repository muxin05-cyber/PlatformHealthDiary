package org.backend.exception;

import org.springframework.http.HttpStatus;

import java.util.Objects;

/**
 * Исключение с {@link ApiError}: статус и текст ответа в одном месте
 * (волна 2d рефакторинга, {@code docs/backend-refactor-plan.md}, §2.2).
 *
 * <p>Заменяет {@code ResponseStatusException} в коде приложения: фабрики
 * {@link ApiErrors} возвращают это исключение, а
 * {@link GlobalExceptionHandler} отдаёт тот же JSON
 * {@code {"error":"…"}} и тот же HTTP-код, что и раньше. Наследование
 * от {@link RuntimeException} сохранено, поэтому все прежние ветки
 * обработчиков (в том числе общий 500) остаются совместимыми: Spring
 * выбирает самый конкретный тип, и {@code ApiException} попадает в свой
 * обработчик, а не в общий.
 *
 * <p>Текст исключения ({@link #getMessage()}) совпадает с текстом ответа,
 * чтобы лог говорил то же, что увидит клиент; SQL и внутренние детали в
 * {@link ApiError#message()} не пишутся — это правило {@code ApiErrors}.
 */
public class ApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ApiError error;

    public ApiException(ApiError error) {
        super(error == null ? null : error.message());
        this.error = Objects.requireNonNull(error, "error");
    }

    /** Полное описание ошибки: статус, код, текст. */
    public ApiError error() {
        return error;
    }

    /** HTTP-статус ответа. */
    public HttpStatus status() {
        return error.status();
    }

    /** Текст для клиента; {@code null} — обработчик подставит общий для статуса. */
    public String message() {
        return error.message();
    }
}
