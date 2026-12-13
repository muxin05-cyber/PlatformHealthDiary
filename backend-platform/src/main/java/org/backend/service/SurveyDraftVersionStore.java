package org.backend.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Версии черновика шаблона: поиск открытого черновика, создание следующей
 * версии и пересчёт digest определения.
 *
 * <p>Выделено из {@link ConstructorSurveyService} при распиле сервиса по
 * ответственностям ({@code docs/backend-refactor-plan.md}, §2.8): и запись
 * черновика, и публикация/вилка пользуются одними и теми же версиями, а
 * копировать SQL поиска черновика в два сервиса план прямо запрещает.
 *
 * <p>В БД действует уникальный индекс {@code one_open_draft_per_template},
 * поэтому «черновик» — это одна строка на шаблон; все запросы сохраняют
 * прежний порядок и текст дословно.
 */
@Component
public class SurveyDraftVersionStore {

    private final JdbcTemplate jdbc;

    public SurveyDraftVersionStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Открытый черновик шаблона: последняя по номеру версия со статусом
     * {@code draft}. Пусто — черновика нет (публиковать и форкать нечего).
     */
    public Optional<UUID> findDraftVersion(UUID templateId) {
        return jdbc.query(
                """
                        SELECT id FROM surveys.survey_template_versions
                         WHERE survey_template_id = ? AND status = 'draft'
                         ORDER BY version_number DESC
                         LIMIT 1
                        """,
                rs -> rs.next()
                        ? Optional.of(rs.getObject(1, UUID.class))
                        : Optional.empty(),
                templateId
        );
    }

    /**
     * Действующая опубликованная версия шаблона — максимальный номер со
     * статусом {@code published}. Публикация переводит прежнюю версию в
     * {@code retired}, поэтому такая версия одна; пусто — опрос ещё не
     * публиковался (v234, история версий и «без изменений»).
     */
    public Optional<PublishedVersion> findPublishedVersion(UUID templateId) {
        List<PublishedVersion> rows = jdbc.query(
                """
                        SELECT id, version_number, title
                          FROM surveys.survey_template_versions
                         WHERE survey_template_id = ? AND status = 'published'
                         ORDER BY version_number DESC
                         LIMIT 1
                        """,
                (rs, rowNum) -> new PublishedVersion(
                        rs.getObject("id", UUID.class),
                        rs.getInt("version_number"),
                        rs.getString("title")
                ),
                templateId
        );

        return rows == null || rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Номер действующей опубликованной версии; пусто — публикации ещё не
     * было. Отдельный запрос нужен публикации: она решает по номеру, что
     * публиковать нечего, и называет версию в тексте отказа (v234).
     */
    public Optional<Integer> findPublishedVersionNumber(UUID templateId) {
        List<Integer> rows = jdbc.queryForList(
                """
                        SELECT version_number
                          FROM surveys.survey_template_versions
                         WHERE survey_template_id = ? AND status = 'published'
                         ORDER BY version_number DESC
                         LIMIT 1
                        """,
                Integer.class,
                templateId
        );

        return rows == null || rows.isEmpty() || rows.get(0) == null
                ? Optional.empty()
                : Optional.of(rows.get(0));
    }

    /**
     * Совпадает ли {@code definition} версии с присланным JSON.
     *
     * <p>Сравнение делает PostgreSQL: {@code ?::jsonb} разбирает текст в
     * jsonb, а jsonb нормализован (ключи отсортированы, пробелы выброшены).
     * Поэтому ответ не зависит от того, как клиент сериализовал объект, —
     * ложных «изменений» из-за порядка ключей не будет.
     */
    public boolean definitionEquals(UUID versionId, String definitionJson) {
        Boolean same = jdbc.queryForObject(
                """
                        SELECT definition = ?::jsonb
                          FROM surveys.survey_template_versions
                         WHERE id = ?
                        """,
                Boolean.class,
                definitionJson,
                versionId
        );

        return Boolean.TRUE.equals(same);
    }

    /**
     * Повторяет ли открытый черновик опубликованную версию — то же
     * jsonb-равенство, только между двумя строками таблицы. Так публикация
     * понимает, что публиковать нечего (v234).
     */
    public boolean repeatsPublishedDefinition(UUID draftVersionId) {
        Boolean repeats = jdbc.queryForObject(
                """
                        SELECT EXISTS (
                            SELECT 1
                              FROM surveys.survey_template_versions d
                              JOIN surveys.survey_template_versions p
                                ON p.survey_template_id = d.survey_template_id
                               AND p.status = 'published'
                             WHERE d.id = ?
                               AND d.definition IS NOT DISTINCT FROM p.definition
                        )
                        """,
                Boolean.class,
                draftVersionId
        );

        return Boolean.TRUE.equals(repeats);
    }

    /**
     * Новый черновик следующей версии. Определение пустое: его запишет
     * сохранение черновика, как и раньше.
     */
    public UUID createNextDraftVersion(UUID templateId, UUID accountId, String title, String respondent) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, status, definition,
                             definition_schema, respondent_code, created_by_account_id, extra, updated_at)
                        VALUES (?, (SELECT coalesce(max(version_number), 0) + 1
                                      FROM surveys.survey_template_versions
                                     WHERE survey_template_id = ?),
                                ?, 'draft', '{}'::jsonb, 1, ?, ?, '{}'::jsonb, now())
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                templateId,
                title,
                respondent,
                accountId
        );
    }

    /** Пересчитать digest определения после записи (функция БД, как раньше). */
    public void refreshDigest(UUID versionId) {
        jdbc.queryForObject(
                "SELECT surveys.refresh_definition_digest(?)",
                String.class,
                versionId
        );
    }

    /**
     * Действующая опубликованная версия: {@code id}, номер и название.
     * Название нужно карточке ответа «изменений нет» — там ничего не
     * переписывается и в ответ идёт то, что уже лежит в БД.
     */
    public record PublishedVersion(UUID id, int versionNumber, String title) {
    }
}
