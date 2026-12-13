package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Опрос пациента в списке «Мои опросы» (`GET /api/surveys/mine`).
 *
 * Один элемент — один опрос, а не одно прохождение: пациенту нужен список
 * того, что у него есть (добавил сам или назначил врач), а история
 * прохождений живёт в `GET /api/surveys`.
 *
 * @param id          surveys.survey_templates.id;
 * @param templateId  тот же surveys.survey_templates.id, что и {@code id}:
 *                    явное имя для связи с прохождением (`GET /api/surveys`
 *                    отдаёт то же поле `templateId`). Дублирование осознанно:
 *                    {@code id} остаётся для старых клиентов, а новый код
 *                    не угадывает, что «id опроса» — это id шаблона;
 * @param assignmentId назначение, по которому опрос у пациента;
 * @param publicId    публичный 6-значный ID (его диктуют/ищут);
 * @param access      public | closed;
 * @param active      есть незавершённое прохождение: опрос «в работе»;
 *                    {@code false} — последнее прохождение закрыто
 *                    (карточка уходит в «Завершённые»). Если прохождений
 *                    ещё нет, опрос активен;
 * @param status      PENDING | COMPLETED — статус последнего прохождения;
 * @param questions   число вопросов действующей опубликованной версии;
 * @param runs        сколько прохождений было всего;
 * @param lastStartedAt   начало последнего прохождения, может быть null;
 * @param lastCompletedAt завершение последнего прохождения, может быть null;
 * @param assignedBy  кто назначил опрос: {@code {kind, displayName}} —
 *                    {@code clinician} («Фамилия И.О.»), {@code patient}
 *                    (сам себе) или {@code system} (автор неизвестен), см.
 *                    {@link AssignedByDto}. Никогда не {@code null};
 * @param firstPassedAt время первого прохождения опроса: минимум из
 *                    {@code started_at} и {@code completed_at} всех
 *                    прохождений этого шаблона у пациента, {@code null} —
 *                    прохождений ещё не было (опрос назначен, но не начат);
 * @param assignedAt  когда создано назначение {@code assignmentId};
 *                    {@code null} назначения нет (в этой ленте не бывает);
 * @param recommendedTime рекомендованное время прохождения в формате
 *                    {@code "HH:mm"} или {@code null} — подсказка из
 *                    расписания опроса, для <b>любого</b> способа
 *                    добавления (назначил врач, пациент добавил сам из
 *                    каталога или по коду): это первое время активного
 *                    расписания назначения
 *                    ({@code surveys.survey_assignment_schedules.time_of_day};
 *                    для режима «несколько раз в день» там первое из
 *                    {@code survey_schedule_times}). {@code null} —
 *                    расписания или времени в нём нет (в том числе опрос
 *                    без назначения, что в этой ленте не встречается).
 *                    Поле аддитивное: старые клиенты его игнорируют.
 *                    Диалог показывает «Врач рекомендует проходить в HH:mm.
 *                    Напоминать?»; это подсказка, а не ограничение — открыть
 *                    и пройти прохождение можно в любое время.
 *
 * <h2>Поллинг «новых назначений» (пункт 6)</h2>
 *
 * Отдельного потока/websocket нет: приложение раз в 15–30 минут опрашивает
 * {@code GET /api/surveys/mine} и сравнивает {@code assignedAt} со временем
 * последнего показа: всё, что новее, — новые назначения, для которых
 * {@code assignedBy.displayName} даёт подпись «Назначил(а) …». Отдельный
 * {@code since} не нужен: лента уже отдаёт и время назначения, и автора,
 * поэтому локальное уведомление строится без второго запроса.
 */
public record MySurveyDto(
        UUID id,
        UUID templateId,
        UUID assignmentId,
        int publicId,
        String title,
        String description,
        String category,
        String authorName,
        String access,
        boolean active,
        String status,
        int questions,
        int runs,
        OffsetDateTime lastStartedAt,
        OffsetDateTime lastCompletedAt,
        AssignedByDto assignedBy,
        OffsetDateTime firstPassedAt,
        OffsetDateTime assignedAt,
        String recommendedTime
) {
}
