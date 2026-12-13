package org.backend.exception;

/**
 * Заголовок {@code If-Match} пришёл, но не разбирается как версия
 * профиля (epoch millis). GlobalExceptionHandler превращает это в
 * {@code 400 Bad Request} с общим форматом {@code {"error": "..."}}.
 *
 * Пустой/отсутствующий заголовок — это не эта ошибка, а {@code 428}
 * Precondition Required (см. {@code ProfileService.putProfile}).
 */
public class InvalidProfileVersionException extends RuntimeException {

    public InvalidProfileVersionException(String message) {
        super(message);
    }
}
