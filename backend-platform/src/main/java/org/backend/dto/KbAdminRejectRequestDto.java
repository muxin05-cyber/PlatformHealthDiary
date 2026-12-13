package org.backend.dto;

/**
 * Тело {@code POST /api/admin/kb/documents/{id}/reject}.
 *
 * {@code reason} не обязателен: таблицы для причины отказа в схеме нет
 * (не изобретаем новую), поэтому причина не сохраняется, а только логируется
 * сервером. Возвращается обновлённый документ со статусом {@code restricted}.
 */
public record KbAdminRejectRequestDto(String reason) {
}
