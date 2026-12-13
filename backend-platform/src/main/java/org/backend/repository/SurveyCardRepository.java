package org.backend.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Чтение карточки опроса (миграция 27, {@code surveys.v_survey_card}).
 *
 * Единственное место, где живёт SQL «шаблон + последняя опубликованная версия
 * + число вопросов». До этой волны такая выборка была скопирована по
 * сервисам ~10 раз (в плане — до 20): {@code AssignmentService},
 * {@code PatientSurveyService}, {@code ClinicianSurveyLibraryService},
 * {@code ClinicianService}, {@code SurveyAccessCodeService}. Копии
 * расходились: одни исключали архив, другие нет; одни считали доступ в SQL,
 * другие в Java. Вьюха сводит состав карточки к одному определению, а
 * фильтры остаются параметрами методов — выдача от этого не меняется.
 *
 * Методы не меняют данные и не открывают транзакцию сами: их вызывают
 * сервисы внутри своей {@code @Transactional}.
 */
@Repository
public class SurveyCardRepository {

    /**
     * Колонки карточки + {@code updated_at}. {@code updated_at} во вьюхе нет
     * намеренно (состав карточки — только поля из плана), но каталог
     * сортируется по нему и отдаёт его клиенту, поэтому он добавляется
     * одним JOIN к шаблону — без LATERAL и без повторного выбора версии.
     */
    private static final String SELECT_CARD = """
            SELECT c.template_id, c.public_id, c.title, c.description, c.category,
                   c.access_level, c.created_by_account_id, c.is_archived,
                   c.version_id, c.version_number, c.respondent_code, c.questions_count,
                   t.updated_at
              FROM surveys.v_survey_card c
              JOIN surveys.survey_templates t ON t.id = c.template_id
            """;

    /** Порядок всех списков каталога/библиотеки: как в прежних запросах. */
    private static final String ORDER = " ORDER BY t.updated_at DESC, c.title";

    private final JdbcTemplate jdbc;

    public SurveyCardRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── Одна карточка ───────────────────────────────────────────────

    /**
     * Карточка шаблона без фильтров: архивный или без опубликованной версии
     * тоже находится. Так вели себя прежние {@code loadTemplate} в
     * {@code AssignmentService} и {@code ClinicianSurveyLibraryService}:
     * отсутствие опубликованной версии — {@code version_id = null}, а не
     * «строки нет», и решение принимает вызывающий.
     */
    public Optional<SurveyCard> findById(UUID templateId) {
        if (templateId == null) {
            return Optional.empty();
        }

        return queryOne(SELECT_CARD + " WHERE c.template_id = ?", templateId);
    }

    /** Карточки пачкой — чтобы лента не делала запрос на каждый шаблон. */
    public List<SurveyCard> findByIds(Collection<UUID> templateIds) {
        List<UUID> ids = distinct(templateIds);

        if (ids.isEmpty()) {
            return List.of();
        }

        return jdbc.query(
                SELECT_CARD + " WHERE c.template_id IN (" + placeholders(ids.size()) + ")" + ORDER,
                mapper(),
                ids.toArray()
        );
    }

    public Optional<SurveyCard> findByPublicId(int publicId) {
        return queryOne(SELECT_CARD + " WHERE c.public_id = ?", publicId);
    }

    // ── Списки ──────────────────────────────────────────────────────

    /**
     * Каталог пациента и выдача поиска: только опубликованные и не архивные
     * шаблоны заданного уровня доступа. {@code search} — подстрока названия
     * или подписи категории (поиск в Java по автору сюда не входит: имя
     * зашифровано). Семантика фильтра повторяет прежний запрос
     * {@code AssignmentService.catalog} дословно: {@code category_label}, а
     * не {@code coalesce(category_label, category_code)} — иначе опрос без
     * подписи начинал бы находиться по коду категории.
     */
    public List<SurveyCard> findCatalog(String accessLevel, String search, int limit) {
        String need = search == null ? "" : search.trim();

        if (need.isEmpty()) {
            return jdbc.query(
                    SELECT_CARD + """
                             WHERE c.is_archived = false
                               AND c.access_level = ?
                               AND c.version_id IS NOT NULL
                            """ + ORDER + " LIMIT ?",
                    mapper(),
                    accessLevel,
                    limit
            );
        }

        String like = "%" + escapeLike(need) + "%";

        return jdbc.query(
                SELECT_CARD + """
                         WHERE c.is_archived = false
                           AND c.access_level = ?
                           AND c.version_id IS NOT NULL
                           AND (c.title ILIKE ? ESCAPE '\\'
                                OR coalesce(t.category_label, '') ILIKE ? ESCAPE '\\')
                        """ + ORDER + " LIMIT ?",
                mapper(),
                accessLevel,
                like,
                like,
                limit
        );
    }

    /**
     * Опубликованные не архивные опросы, доступные врачу: публичные — всем,
     * закрытые — создателю и врачам с grant. Это прежний запрос
     * {@code ClinicianSurveyLibraryService.AVAILABLE} без флага
     * {@code available} в строке: недоступные отсекаются тем же условием
     * {@code WHERE}, поэтому набор и порядок те же.
     */
    public List<SurveyCard> findAvailableForClinician(UUID accountId) {
        return jdbc.query(
                SELECT_CARD + """
                         WHERE c.is_archived = false
                           AND c.version_id IS NOT NULL
                           AND (c.access_level = 'public'
                                OR c.created_by_account_id = ?
                                OR EXISTS (SELECT 1
                                             FROM surveys.clinician_survey_grants g
                                            WHERE g.account_id = ? AND g.template_id = c.template_id))
                        """ + ORDER,
                mapper(),
                accountId,
                accountId
        );
    }

    // ── Флаги «у этого аккаунта» ────────────────────────────────────

    /**
     * Шаблоны с активным назначением у пациента — флаг {@code taken} в
     * каталоге. Один запрос на список вместо {@code EXISTS} в каждой строке;
     * значения те же.
     */
    public Set<UUID> findActiveAssignedTemplateIds(UUID patientId, Collection<UUID> templateIds) {
        List<UUID> ids = distinct(templateIds);

        if (patientId == null || ids.isEmpty()) {
            return Set.of();
        }

        List<Object> args = new ArrayList<>();
        args.add(patientId);
        args.addAll(ids);

        return new HashSet<>(jdbc.query(
                "SELECT survey_template_id FROM surveys.survey_assignments"
                        + " WHERE patient_id = ? AND is_active = true"
                        + " AND survey_template_id IN (" + placeholders(ids.size()) + ")",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                args.toArray()
        ));
    }

    /** Избранные врачом шаблоны из набора — флаг {@code favorite} в библиотеке. */
    public Set<UUID> findFavoriteTemplateIds(UUID accountId, Collection<UUID> templateIds) {
        List<UUID> ids = distinct(templateIds);

        if (accountId == null || ids.isEmpty()) {
            return Set.of();
        }

        List<Object> args = new ArrayList<>();
        args.add(accountId);
        args.addAll(ids);

        return new HashSet<>(jdbc.query(
                "SELECT template_id FROM surveys.clinician_favorites"
                        + " WHERE account_id = ? AND template_id IN (" + placeholders(ids.size()) + ")",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                args.toArray()
        ));
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private Optional<SurveyCard> queryOne(String sql, Object... args) {
        List<SurveyCard> rows = jdbc.query(sql, mapper(), args);

        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private static RowMapper<SurveyCard> mapper() {
        return (rs, rowNum) -> new SurveyCard(
                rs.getObject("template_id", UUID.class),
                rs.getInt("public_id"),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("category"),
                rs.getString("access_level"),
                rs.getObject("created_by_account_id", UUID.class),
                rs.getBoolean("is_archived"),
                rs.getObject("version_id", UUID.class),
                rs.getObject("version_number", Integer.class),
                rs.getString("respondent_code"),
                rs.getInt("questions_count"),
                rs.getObject("updated_at", OffsetDateTime.class)
        );
    }

    /** Значения IN без дублей и {@code null}: порядок вызова не важен. */
    private static List<UUID> distinct(Collection<UUID> values) {
        List<UUID> ids = new ArrayList<>();

        if (values == null) {
            return ids;
        }

        for (UUID value : values) {
            if (value != null && !ids.contains(value)) {
                ids.add(value);
            }
        }

        return ids;
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    /** Экранирование LIKE — дословно как в прежнем запросе каталога. */
    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
