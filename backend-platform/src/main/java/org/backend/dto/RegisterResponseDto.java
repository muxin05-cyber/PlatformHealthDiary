package org.backend.dto;

/**
 * Нейтральный ответ регистрации.
 *
 * Одинаков для новой и уже занятой почты: ни код, ни тело не выдают,
 * был ли адрес зарегистрирован ранее. Токена здесь нет — после
 * регистрации клиент входит отдельным {@code POST /api/auth/login}.
 */
public record RegisterResponseDto(String message) {
}
