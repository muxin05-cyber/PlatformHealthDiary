package org.backend.service;

import org.backend.dto.AuthResponseDto;

/**
 * Результат регистрации.
 *
 * <p>{@link Session} — идемпотентное возобновление: тот же клиентский id
 * повторил регистрацию после обрыва, возвращается существующая сессия
 * с токеном. Это не перечисление почт — id принадлежит владельцу.
 *
 * <p>{@link Accepted} — нейтральный ответ без токена, одинаковый для новой
 * и уже занятой почты: клиент не может по коду или телу отличить, был ли
 * адрес зарегистрирован ранее.
 */
public sealed interface RegisterOutcome {

    record Session(AuthResponseDto response) implements RegisterOutcome {
    }

    record Accepted(String message) implements RegisterOutcome {
    }
}
