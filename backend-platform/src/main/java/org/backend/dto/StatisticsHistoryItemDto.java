package org.backend.dto;

import org.backend.model.SurveyProgressRules;

import java.util.UUID;

/**
 * Строка истории пройденных опросов (`GET /api/statistics/history`).
 *
 * <p>Один элемент — одно <b>завершённое</b> прохождение, а не опрос: у одного
 * шаблона может быть сколько угодно прохождений, и пациенту нужна именно
 * лента «когда что проходил». Порядок в ответе — новые сверху по
 * {@code completedAt}.
 *
 * <p><b>История — это только неактуальные опросы.</b> В ленту попадают
 * прохождения, чьё назначение больше не действует: опрос удалён пациентом
 * ({@code survey_assignments.is_active = false}, флаг {@link #removed}) или
 * срок назначения истёк ({@code ends_at} в прошлом, флаг {@link #expired}).
 * Действующие опросы в историю не попадают — они видны в «Моих опросах»,
 * а не в списке прошедшего. Прохождения без назначения
 * ({@code assignment_id IS NULL}: публичный/старый сценарий и опрос
 * «на приёме» у врача) история тоже не включает.
 *
 * <p>Удаление опроса не стирает прохождения и ответы: сервер лишь гасит
 * назначение, а прохождения остаются в БД (на них ссылаются FK и статистика
 * врача). Поэтому в истории они остаются — с флагом {@link #removed}, чтобы
 * клиент мог подписать их «опрос удалён». Иначе пациент, удалив опрос,
 * потерял бы и память о том, что его проходил.
 *
 * @param templateId  {@code surveys.survey_templates.id}: тот же
 *                    {@code templateId}, что у прохождения и у «Моих опросов»;
 * @param title       название опроса: снимок версии, по которой проходили
 *                    ({@code survey_template_versions.title}), иначе название
 *                    шаблона. Снимок важнее: шаблон могли переименовать уже
 *                    после прохождения;
 * @param category    человекочитаемая подпись категории
 *                    ({@code category_label}), иначе код категории
 *                    ({@code neuro}, …), иначе {@code other} — то же правило,
 *                    что у {@link CategoryStatsDto#getCategory()};
 * @param completedAt время завершения ({@code completed_at}) в ISO-8601
 *                    со смещением, например {@code 2026-10-24T09:00+03:00};
 * @param answers     {@code questions_answered}: на сколько вопросов ответили;
 * @param total       {@code questions_total}: сколько вопросов было;
 * @param status      статус прохождения; в этой ленте всегда {@code completed}
 *                    (фильтр сервера), поле оставлено для явности контракта;
 * @param removed     {@code true} — назначение погашено: опрос удалён
 *                    пациентом ({@code is_active = false});
 *                    {@code false} — назначение не погашено (например,
 *                    истекло по сроку, см. {@link #expired});
 * @param expired     {@code true} — срок назначения истёк: у назначения есть
 *                    {@code ends_at}, и он в прошлом ({@code ends_at < now()});
 *                    {@code false} — иначе, в том числе когда назначения нет.
 *                    Флаги независимы: назначение может быть одновременно
 *                    погашено и просрочено — тогда оба флага {@code true}.
 * @param repeatType  тип прохождения (миграция 35): {@code full} — полный
 *                    набор вопросов, {@code focused} — короткое прохождение по
 *                    «слабым» вопросам адаптивного режима. Поле аддитивное
 *                    (в конце записи), старые клиенты его не читают.
 * @param completionPercent процент прохождения, 0..100, по правилу
 *                    {@link SurveyProgressRules}. В этой ленте всегда
 *                    {@code 100}: фильтр сервера оставляет только
 *                    {@code status = completed}, а завершённый опрос — это
 *                    100% даже при ветвлении, где {@code answers < total}.
 *                    Поле нужно, чтобы клиент не считал
 *                    {@code answers / total} сам и не показывал «84%» у
 *                    полностью пройденного ветвящегося опроса. Аддитивное
 *                    (в конце записи).
 */
public record StatisticsHistoryItemDto(
        UUID templateId,
        String title,
        String category,
        String completedAt,
        int answers,
        int total,
        String status,
        boolean removed,
        boolean expired,
        String repeatType,
        int completionPercent
) {
}
