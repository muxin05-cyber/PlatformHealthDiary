package org.backend.dto;

import java.util.List;

/**
 * Параметры веб-регистрации специалиста ({@code GET /api/auth/registration-options}).
 *
 * <p>{@code enabled} повторяет флаг стенда {@code app.auth.role-registration-enabled}:
 * страница входа показывает выбор роли только когда он включён, иначе
 * регистрация работает как раньше — пациент без поля {@code role}.
 *
 * <p>{@code roles} отдаются всегда, независимо от флага: по ним форма строит
 * варианты, а закрытость стенда означает лишь отказ 403 при регистрации
 * специалиста, а не отсутствие самих ролей в продукте.
 */
public record RegistrationOptionsDto(boolean enabled, List<RoleOption> roles) {

    /**
     * Роль для формы регистрации.
     *
     * @param code  значение поля {@code role} в {@code POST /api/auth/register}
     * @param label подпись в интерфейсе
     */
    public record RoleOption(String code, String label) {
    }
}
