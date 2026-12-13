package org.backend.dto;

import java.util.List;
import java.util.UUID;

/**
 * Итог жёсткого удаления пользователя
 * ({@code DELETE /api/superadmin/users/{userId}}, ответ 200).
 *
 * <p>Панель показывает это как подтверждение: что именно стёрто, под какой
 * ролью и в какую запись журнала попало. Удаление необратимо — ответ
 * приходит уже после коммита транзакции.
 *
 * @param accountId         users.accounts.id удалённого аккаунта
 * @param userId            users.users.id удалённой пациентской строки;
 *                          {@code null} — строки не было
 * @param roles             роли аккаунта на момент удаления
 * @param action            запись журнала: {@code delete_patient} или
 *                          {@code delete_doctor}
 * @param templatesDeleted  сколько шаблонов опросов удалено вместе с автором
 * @param mediaRows         сколько строк {@code surveys.media_assets} просмотрено
 * @param mediaFiles        сколько файлов медиа удалено после коммита
 * @param auditId           id записи в {@code users.admin_audit_log}
 */
public record SuperAdminDeleteResultDto(
        UUID accountId,
        UUID userId,
        List<String> roles,
        String action,
        int templatesDeleted,
        int mediaRows,
        int mediaFiles,
        long auditId
) {
}
