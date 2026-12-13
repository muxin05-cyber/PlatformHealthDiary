package org.backend.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * История пройденных опросов пациента, которые больше не актуальны.
 *
 * <h2>Что попадает в историю</h2>
 *
 * Только завершённые прохождения, назначение которых уже не действует:
 * <ul>
 *   <li>{@code a.is_active = false} — опрос удалён пациентом
 *       ({@code DELETE /api/surveys/{templateId}/assignment});</li>
 *   <li>либо {@code a.ends_at < now()} — срок назначения истёк
 *       (само назначение при этом может оставаться активным).</li>
 * </ul>
 *
 * <p><b>Активные опросы сюда не попадают</b>: они видны в «Моих опросах»
 * и истории о прошедшем не образуют. Прохождения без назначения
 * ({@code assignment_id IS NULL} — публичный/старый сценарий и опрос
 * «на приёме» у врача) тоже не попадают: история — это именно снятые
 * с пациента опросы. Внутренний {@code JOIN} по
 * {@code surveys.survey_assignments} отсекает {@code NULL}-назначения сам.
 *
 * <h2>Почему SQL, а не JPA-сущность</h2>
 *
 * Сущности назначения в JPA нет (в {@code survey_instances.assignment_id}
 * лежит сырой UUID), поэтому флаги {@code removed}/{@code expired} нельзя
 * прочитать через связи. Один запрос с {@code JOIN} сразу отдаёт и строку
 * прохождения, и состояние назначения: {@code limit} применяется уже после
 * фильтра и сортировки, а на строку не делается дополнительных запросов
 * (N+1).
 *
 * <p>Порядок — как у прежнего {@code findByUserIdAndStatus}:
 * {@code completed_at DESC NULLS LAST}, {@code started_at DESC}, {@code id DESC}.
 * {@code NULLS LAST} нужен для битых строк «completed, но completed_at пуст»:
 * они не должны вытеснять настоящие записи с первой страницы (в PostgreSQL
 * {@code DESC} по умолчанию ставит NULL первыми).
 *
 * <p>Метод не меняет данные и не открывает транзакцию сам: его вызывает
 * {@link org.backend.service.StatisticsService#getHistory} внутри
 * {@code @Transactional(readOnly = true)}.
 */
@Repository
public class StatisticsHistoryRepository {

    private final JdbcTemplate jdbc;

    public StatisticsHistoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Строки истории пациента, новые сверху.
     *
     * @param patientId {@code surveys.survey_instances.user_id}
     * @param limit     сколько строк вернуть; {@code limit} применяется
     *                  в SQL после фильтра, поэтому активные прохождения
     *                  не занимают место в ленте
     */
    public List<HistoryRow> findHistory(UUID patientId, int limit) {

        if (patientId == null || limit < 1) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT i.id                   AS instance_id,
                               i.template_id          AS template_id,
                               t.title                AS template_title,
                               v.title                AS version_title,
                               t.category_code        AS category_code,
                               t.category_label       AS category_label,
                               i.completed_at         AS completed_at,
                               i.status               AS status,
                               i.repeat_type          AS repeat_type,
                               i.questions_answered   AS questions_answered,
                               i.questions_total      AS questions_total,
                               (a.is_active = false)  AS removed,
                               (a.ends_at IS NOT NULL
                                AND a.ends_at < now()) AS expired
                          FROM surveys.survey_instances i
                          JOIN surveys.survey_assignments a
                            ON a.id = i.assignment_id
                          LEFT JOIN surveys.survey_templates t
                            ON t.id = i.template_id
                          LEFT JOIN surveys.survey_template_versions v
                            ON v.id = i.template_version_id
                         WHERE i.user_id = ?
                           AND i.status = 'completed'
                           AND (a.is_active = false
                                OR (a.ends_at IS NOT NULL AND a.ends_at < now()))
                         ORDER BY i.completed_at DESC NULLS LAST,
                                  i.started_at DESC,
                                  i.id DESC
                         LIMIT ?
                        """,
                (rs, rowNum) -> new HistoryRow(
                        rs.getObject("instance_id", UUID.class),
                        rs.getObject("template_id", UUID.class),
                        rs.getString("template_title"),
                        rs.getString("version_title"),
                        rs.getString("category_code"),
                        rs.getString("category_label"),
                        rs.getObject("completed_at", OffsetDateTime.class),
                        rs.getString("status"),
                        rs.getString("repeat_type"),
                        rs.getInt("questions_answered"),
                        rs.getInt("questions_total"),
                        rs.getBoolean("removed"),
                        rs.getBoolean("expired")
                ),
                patientId,
                limit
        );
    }

    /**
     * Строка истории до сборки DTO.
     *
     * <p>Название и категория отдаются сырыми: приоритет снимка версии над
     * шаблоном и подписи категории над кодом решает
     * {@link org.backend.service.StatisticsService} теми же правилами, что
     * и раньше.
     *
     * @param instanceId       {@code survey_instances.id}; нужен только для
     *                         WARN о битой строке без {@code completed_at};
     * @param templateId       {@code survey_templates.id};
     * @param templateTitle    название шаблона (fallback);
     * @param versionTitle     название версии, по которой проходили (снимок);
     *                         {@code null} или пусто — берётся шаблон;
     * @param categoryCode     {@code survey_templates.category_code};
     * @param categoryLabel    подпись категории; {@code null} — берётся код;
     * @param completedAt      время завершения; {@code null} — битые данные,
     *                         в ленту не попадает;
     * @param status           статус прохождения (в выборке всегда
     *                         {@code completed});
     * @param repeatType       тип прохождения (миграция 35): {@code full} —
     *                         полный набор вопросов, {@code focused} —
     *                         короткое прохождение по «слабым» вопросам;
     * @param questionsAnswered сколько вопросов отвечено;
     * @param questionsTotal    сколько вопросов было;
     * @param removed          {@code true} — назначение погашено
     *                         ({@code is_active = false});
     * @param expired          {@code true} — срок назначения истёк
     *                         ({@code ends_at} в прошлом).
     */
    public record HistoryRow(
            UUID instanceId,
            UUID templateId,
            String templateTitle,
            String versionTitle,
            String categoryCode,
            String categoryLabel,
            OffsetDateTime completedAt,
            String status,
            String repeatType,
            int questionsAnswered,
            int questionsTotal,
            boolean removed,
            boolean expired
    ) {
    }
}
