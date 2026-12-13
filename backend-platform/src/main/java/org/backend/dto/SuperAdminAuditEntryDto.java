package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;

/**
 * Запись журнала действий супер-администратора
 * ({@code GET /api/superadmin/audit}, таблица {@code users.admin_audit_log},
 * миграция 34).
 *
 * @param id              порядковый номер записи (bigserial): стабильный
 *                        порядок записей с одинаковым {@code createdAt}
 * @param actorAccountId  кто выполнил действие; {@code null} — аккаунт
 *                        администратора удалён позже
 *                        ({@code ON DELETE SET NULL}, email на момент
 *                        действия лежит в {@code details.actorEmail})
 * @param action          {@code login} / {@code delete_patient} /
 *                        {@code delete_doctor} / {@code delete_account}
 * @param targetUserId    users.users.id цели ({@code null} — цели нет,
 *                        например у действия {@code login} её не было)
 * @param targetAccountId users.accounts.id цели
 * @param targetRole      роль цели на момент действия
 * @param details         краткая сводка действия (JSON как объект)
 * @param createdAt       когда действие произошло
 */
public record SuperAdminAuditEntryDto(
        long id,
        UUID actorAccountId,
        String action,
        UUID targetUserId,
        UUID targetAccountId,
        String targetRole,
        Map<String, Object> details,
        OffsetDateTime createdAt
) {
}
