package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Одна строка ленты уведомлений пациента ({@code GET /api/notifications}).
 *
 * <p>{@code title} и {@code body} — готовый к показу русский текст: клиент
 * (web и mobile) выводит его как есть и не собирает фразу из полей. Так
 * формулировка живёт в одном месте (сервер), а приложение не расходится с
 * ним в склонениях и кавычках.
 *
 * @param id               идентификатор уведомления ({@code bigserial});
 * @param kind             вид; сейчас единственный — {@code survey_archived};
 * @param title            заголовок, например «Опрос остановлен»;
 * @param body             тело: «Врач остановил прохождение опроса «…». Причина: …»;
 * @param createdAt        когда создано (серверное время);
 * @param readAt           когда прочитано; {@code null} — непрочитано;
 * @param surveyTemplateId опрос, о котором уведомление; {@code null} — шаблон
 *                         удалён жёстко ({@code ON DELETE SET NULL});
 * @param surveyTitle      название опроса из шаблона; {@code null} — шаблона
 *                         уже нет, название осталось только в {@code body}
 */
public record NotificationDto(
        long id,
        String kind,
        String title,
        String body,
        OffsetDateTime createdAt,
        OffsetDateTime readAt,
        UUID surveyTemplateId,
        String surveyTitle
) {
}
