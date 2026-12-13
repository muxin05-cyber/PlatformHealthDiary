package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Одна редакция опроса в истории версий (v234,
 * {@code GET /api/constructor/surveys/{templateId}/versions}).
 *
 * <p>Список показывается в модальном окне «Версии» на карточке опроса: врач
 * видит, какая редакция действует, какой черновик открыт и что было раньше,
 * и может вернуть любую старую редакцию в черновик.
 *
 * <p>Данные — из {@code surveys.survey_template_versions}. Отдельный DTO, а
 * не расширение {@link SurveyDraftSummaryDto}: тот описывает карточку
 * опроса (одна строка на шаблон), а здесь — плоский список версий. Формат
 * JSON-экспорта опроса ({@code format}, {@code formatVersion}) не затрагивается.
 *
 * @param id            surveys.survey_template_versions.id — версия для restore;
 * @param versionNumber номер редакции: 1, 2, 3… (растёт только вверх);
 * @param status        draft | published | retired | legacy — тот же набор,
 *                      что в CHECK-ограничении таблицы; новых статусов нет;
 * @param title         название редакции на момент сохранения;
 * @param publishedAt   когда версия опубликована; {@code null} у черновика и
 *                      у версий, импортированных без публикации;
 * @param createdAt     когда строка версии создана;
 * @param updatedAt     когда версия последний раз менялась;
 * @param questions     сколько вопросов в проекции версии (для строки списка
 *                      «Версия 2 · 9 вопросов»); у старого пустого черновика
 *                      форка — 0.
 */
public record SurveyVersionDto(
        UUID id,
        int versionNumber,
        String status,
        String title,
        OffsetDateTime publishedAt,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        int questions
) {
}
