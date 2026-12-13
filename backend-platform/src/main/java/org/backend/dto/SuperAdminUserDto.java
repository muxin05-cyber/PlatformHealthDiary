package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Пользователь в панели супер-администратора
 * ({@code GET /api/superadmin/users}).
 *
 * <p>Почта и имя возвращаются <b>полностью</b> (расшифрованными): это
 * административная выдача, по ней ищут и на неё смотрят перед необратимым
 * удалением. Маскирование здесь сделало бы поиск и проверку цели
 * невозможными, а роль {@code superadmin} и так даёт полный доступ к БД
 * через те же эндпоинты.
 *
 * @param accountId     users.accounts.id — идентификатор, который принимает
 *                      {@code DELETE /api/superadmin/users/{userId}}
 * @param userId        users.users.id (пациентская строка аккаунта);
 *                      {@code null} — строки нет (ссылка не создана)
 * @param roles         роли из {@code users.account_roles}, по алфавиту
 * @param email         расшифрованная почта аккаунта
 * @param displayName   расшифрованные имя и фамилия
 * @param registeredAt  когда создан аккаунт ({@code users.accounts.created_at})
 * @param surveys       сколько шаблонов опросов создал аккаунт
 *                      (интересно для врача/архитектора)
 * @param completions   сколько прохождений привязано к пациентской строке,
 *                      включая незавершённые (интересно для пациента)
 */
public record SuperAdminUserDto(
        UUID accountId,
        UUID userId,
        List<String> roles,
        String email,
        String displayName,
        OffsetDateTime registeredAt,
        int surveys,
        int completions
) {
}
