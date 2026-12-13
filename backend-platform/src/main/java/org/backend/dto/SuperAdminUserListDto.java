package org.backend.dto;

import java.util.List;

/**
 * Страница списка пользователей панели супер-администратора
 * ({@code GET /api/superadmin/users}).
 *
 * <p>{@code total} — число записей <b>после</b> фильтра {@code query}/{@code role},
 * но до нарезки страницы: по нему панель считает число страниц. Фильтр
 * по тексту идёт в Java, потому что почта и имя в БД зашифрованы
 * (AES-256-GCM, см. {@code CryptoService}) и SQL их не сравнивает; на объёме
 * аккаунтов учебного проекта это дешевле, чем поддерживать отдельный
 * blind index для подстроки.
 *
 * @param items  записи текущей страницы
 * @param total  всего подходящих записей
 * @param limit  размер страницы после нормализации (1…200)
 * @param offset смещение после нормализации (≥ 0)
 */
public record SuperAdminUserListDto(
        List<SuperAdminUserDto> items,
        int total,
        int limit,
        int offset
) {
}
