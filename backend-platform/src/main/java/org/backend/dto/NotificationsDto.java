package org.backend.dto;

import java.util.List;

/**
 * Ответ {@code GET /api/notifications}: страница ленты и общий счётчик
 * непрочитанных.
 *
 * <p>{@code unread} считается по всем уведомлениям пациента, а не по
 * {@code items}: список ограничен {@code limit} и может быть отфильтрован
 * {@code unreadOnly}, а число на значке должно быть настоящим.
 *
 * @param items  уведомления, новые сверху;
 * @param unread сколько всего непрочитанных у пациента
 */
public record NotificationsDto(
        List<NotificationDto> items,
        long unread
) {
}
