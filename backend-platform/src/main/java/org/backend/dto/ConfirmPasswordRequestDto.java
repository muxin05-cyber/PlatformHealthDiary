package org.backend.dto;

import lombok.Data;

/**
 * Подтверждение чувствительного действия паролем аккаунта.
 *
 * Используется там, где одного Bearer-токена недостаточно:
 * {@code POST api/auth/logout-all} (отзыв сессий всех устройств)
 * и {@code DELETE api/auth/account/{accountId}} (удаление аккаунта).
 * Разблокированный чужой телефон с живым токеном не должен уметь
 * ни разлогинить владельца везде, ни стереть его данные.
 *
 * Тело необязательное на уровне контроллера намеренно: клиент без
 * тела (старые сборки) получает 400 «Введите пароль», а не 415/500
 * от Spring на отсутствующем теле.
 *
 * Пароль не логируется и не сохраняется — только сверяется с
 * {@code users.credentials.password_hash} через PasswordHasher.
 */
@Data
public class ConfirmPasswordRequestDto {
    private String password;
}
