package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.backend.dto.SurveyDefinitionDto;
import org.backend.dto.SurveyDraftSummaryDto;
import org.backend.dto.SurveyVersionDto;
import org.backend.exception.ApiErrors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Сохранение опроса из браузерного конструктора в таблицы surveys.*.
 *
 * <p>Источник истины — {@code definition} (объект {@code {id, meta, sections,
 * questions, rules}}), он пишется в survey_template_versions целиком.
 * Таблицы-проекции (разделы, вопросы, варианты, картинки) строятся из него
 * заново при каждом сохранении: проще удалить и записать, чем вычислять дифф,
 * и это совпадает с тем, как схема описана в db/README.md.
 *
 * <p><b>Фасад после распила</b> ({@code docs/backend-refactor-plan.md}, §2.8).
 * Публичные методы и их сигнатуры не изменились — контроллер
 * ({@code ConstructorSurveyController}) и вызывающие сервисы
 * ({@code KbDocumentService}, {@code SurveyAccessCodeService}) по-прежнему
 * работают с этим классом. Детали разложены по компонентам:
 * <ul>
 *   <li>{@link SurveyDefinitionCodec} — чтение/запись JSONB {@code definition};</li>
 *   <li>{@link SurveyPayloadValidator} — пределы payload (50/500/50, тексты
 *       4000/10000) до любых записей;</li>
 *   <li>{@link SurveyProjectionWriter} — проекции: разделы, вопросы,
 *       варианты, {@code config_jsonb};</li>
 *   <li>{@link SurveyMediaService} — картинки вопросов: magic bytes, размер,
 *       файл в {@code app.media.dir}, {@code media_assets};</li>
 *   <li>{@link SurveyDraftVersionStore} — открытый черновик, следующая
 *       версия, digest определения;</li>
 *   <li>{@link SurveyPublicationService} — публикация, архив, вилка, копия;</li>
 *   <li>{@link SurveyAccessGuard} — владение шаблоном, роль кабинета и
 *       политика уровня доступа при создании/сохранении/копировании.</li>
 * </ul>
 *
 * <p>Здесь осталось то, что и является ответственностью фасада: запись
 * черновика (шаблон + версия), чтение списка и определения и сборка карточки
 * {@link SurveyDraftSummaryDto} — форма ответа клиенту живёт в одном месте.
 * Тексты ошибок, HTTP-коды, порядок проверок и формат {@code definition} —
 * без изменений.
 */
@Service
public class ConstructorSurveyService {

    private static final Logger log = LoggerFactory.getLogger(ConstructorSurveyService.class);

    private static final Set<String> ASSIGNMENT_POLICIES =
            Set.of("all", "new_patients", "existing_patients", "followup", "manual");

    private static final Set<String> RESPONDENTS = Set.of("patient", "clinician", "mixed");

    private final JdbcTemplate jdbc;
    private final SurveyDefinitionCodec codec;
    private final SurveyPayloadValidator validator;
    private final SurveyProjectionWriter projections;
    private final SurveyDraftVersionStore versions;
    private final SurveyPublicationService publication;
    private final SurveyAccessGuard accessGuard;

    public ConstructorSurveyService(
            JdbcTemplate jdbc,
            SurveyDefinitionCodec codec,
            SurveyPayloadValidator validator,
            SurveyProjectionWriter projections,
            SurveyDraftVersionStore versions,
            SurveyPublicationService publication,
            SurveyAccessGuard accessGuard
    ) {
        this.jdbc = jdbc;
        this.codec = codec;
        this.validator = validator;
        this.projections = projections;
        this.versions = versions;
        this.publication = publication;
        this.accessGuard = accessGuard;
    }

    // ── Создание ────────────────────────────────────────────────────

    @Transactional
    public SurveyDraftSummaryDto createDraft(UUID accountId, JsonNode payload) {
        ObjectNode survey = codec.normalize(payload);
        validator.validatePayload(survey);
        ObjectNode meta = codec.metaOf(survey);

        String title = codec.requireTitle(meta);
        String categoryLabel = codec.str(meta, "category");
        String categoryCode = resolveCategoryCode(categoryLabel);
        String accessLevel = accessGuard.accessLevelForSave(accountId, codec.str(meta, "access"));

        /*
         * Режим повторных прохождений (миграции 35 и 38): у нового опроса по
         * умолчанию выключен, абсолютный порог не задан (проценты).
         * Неизвестный режим или значение вне диапазона — 400 до любых
         * INSERT (правило проверки — SurveyRepeatSettings).
         */
        SurveyRepeatSettings repeat = SurveyRepeatSettings.fromMeta(
                meta, SurveyRepeatSettings.DEFAULT);

        UUID templateId = jdbc.queryForObject("""
                INSERT INTO surveys.survey_templates
                    (title, description, category_code, category_label, icon, access_level,
                     created_by_account_id, instruction, assignment_policy, tags, respondent_code, extra,
                     repeat_mode, repeat_cycle_days, repeat_low_score_percent,
                     repeat_low_score_absolute)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::text[], ?, '{}'::jsonb, ?, ?, ?, ?::integer)
                RETURNING id
                """,
                UUID.class,
                title,
                codec.str(meta, "description"),
                categoryCode,
                categoryLabel,
                codec.str(meta, "icon"),
                accessLevel,
                accountId,
                codec.str(meta, "instruction"),
                resolveAssignmentPolicy(codec.str(meta, "assignment")),
                codec.toPgArray(codec.tagsOf(meta)),
                resolveRespondent(codec.str(meta, "respondent")),
                repeat.mode(),
                repeat.cycleDays(),
                repeat.lowScorePercent(),
                repeat.lowScoreAbsolute()
        );

        UUID versionId = jdbc.queryForObject("""
                INSERT INTO surveys.survey_template_versions
                    (survey_template_id, version_number, title, description, category_code, category_label,
                     instruction, status, definition, definition_schema, respondent_code,
                     created_by_account_id, normalized_at, extra, updated_at)
                VALUES (?, 1, ?, ?, ?, ?, ?, 'draft', ?::jsonb, 1, ?, ?, now(), '{}'::jsonb, now())
                RETURNING id
                """,
                UUID.class,
                templateId,
                title,
                codec.str(meta, "description"),
                categoryCode,
                categoryLabel,
                codec.str(meta, "instruction"),
                survey.toString(),
                resolveRespondent(codec.str(meta, "respondent")),
                accountId
        );

        projections.writeProjections(versionId, accountId, survey, true);
        versions.refreshDigest(versionId);

        return summary(templateId, versionId, title, SurveyPublicationService.STATUS_DRAFT, survey);
    }

    // ── Сохранение черновика ────────────────────────────────────────

    @Transactional
    public SurveyDraftSummaryDto saveDraft(UUID accountId, UUID templateId, JsonNode payload) {
        requireOwnership(accountId, templateId);

        /*
         * Архивный опрос править нельзя: раньше saveDraft молча
         * перезаписывал название, категорию и определение архивного
         * опроса. Проверка — до всех апдейтов и в той же транзакции.
         */
        requireNotArchived(templateId);

        ObjectNode survey = codec.normalize(payload);
        validator.validatePayload(survey);
        ObjectNode meta = codec.metaOf(survey);

        String title = codec.requireTitle(meta);

        /*
         * v234: сохранение без изменений не создаёт новую версию. Сравнение —
         * jsonb-равенством в SQL (см. {@link SurveyDraftVersionStore#definitionEquals}):
         * порядок ключей и пробелы в тексте не важны, поэтому «открыл и
         * сохранил» больше не превращается в «готовится v2».
         */
        Optional<SurveyDraftVersionStore.PublishedVersion> published =
                versions.findPublishedVersion(templateId);

        if (published.isPresent() && versions.definitionEquals(published.get().id(), survey.toString())) {
            return unchanged(templateId, published.get(), survey);
        }

        String categoryLabel = codec.str(meta, "category");
        String categoryCode = resolveCategoryCode(categoryLabel);
        String respondent = resolveRespondent(codec.str(meta, "respondent"));
        String accessLevel = accessGuard.accessLevelForSave(accountId, codec.str(meta, "access"));

        UUID versionId = versions.findDraftVersion(templateId)
                .orElseGet(() -> versions.createNextDraftVersion(templateId, accountId, title, respondent));

        /*
         * Режим повторных прохождений (миграции 35 и 38). Клиент, ещё не
         * знающий о настройке, не присылает ни одного ключа — тогда COALESCE
         * в UPDATE оставляет текущее значение шаблона, а не сбрасывает
         * настройку врача. Присланные значения проверяются до записи, а
         * отсутствующие в payload поля берут текущие значения шаблона:
         * частичный payload (например, только абсолютный порог) не должен
         * молча возвращать режим и процент к значениям по умолчанию.
         */
        SurveyRepeatSettings repeat = SurveyRepeatSettings.present(meta)
                ? SurveyRepeatSettings.fromMeta(meta, currentRepeatSettings(templateId))
                : null;

        /*
         * Абсолютный порог (миграция 38) — единственное nullable-поле
         * режима, поэтому COALESCE для него не годится: он не отличает
         * «ключа не было» (оставить) от «прислан null» (вернуться к
         * процентам). Флаг в CASE ставит абсолютный порог явно присланным,
         * а значение null в этом случае очищает колонку.
         */
        boolean absoluteSpecified = SurveyRepeatSettings.absoluteSpecified(meta);

        jdbc.update("""
                UPDATE surveys.survey_templates
                   SET title = ?, description = ?, category_code = ?, category_label = ?,
                       icon = ?, access_level = ?, instruction = ?, assignment_policy = ?,
                       tags = ?::text[], respondent_code = ?,
                       repeat_mode = COALESCE(?::text, repeat_mode),
                       repeat_cycle_days = COALESCE(?::integer, repeat_cycle_days),
                       repeat_low_score_percent = COALESCE(?::integer, repeat_low_score_percent),
                       repeat_low_score_absolute = CASE WHEN ?::boolean
                                                        THEN ?::integer
                                                        ELSE repeat_low_score_absolute END,
                       updated_at = now()
                 WHERE id = ?
                """,
                title,
                codec.str(meta, "description"),
                categoryCode,
                categoryLabel,
                codec.str(meta, "icon"),
                accessLevel,
                codec.str(meta, "instruction"),
                resolveAssignmentPolicy(codec.str(meta, "assignment")),
                codec.toPgArray(codec.tagsOf(meta)),
                respondent,
                repeat == null ? null : repeat.mode(),
                repeat == null ? null : Integer.valueOf(repeat.cycleDays()),
                repeat == null ? null : Integer.valueOf(repeat.lowScorePercent()),
                absoluteSpecified,
                absoluteSpecified && repeat != null ? repeat.lowScoreAbsolute() : null,
                templateId
        );

        jdbc.update("""
                UPDATE surveys.survey_template_versions
                   SET title = ?, description = ?, category_code = ?, category_label = ?,
                       instruction = ?, respondent_code = ?, definition = ?::jsonb,
                       normalized_at = now(), updated_at = now()
                 WHERE id = ?
                """,
                title,
                codec.str(meta, "description"),
                categoryCode,
                categoryLabel,
                codec.str(meta, "instruction"),
                respondent,
                survey.toString(),
                versionId
        );

        projections.clearProjections(versionId);
        projections.writeProjections(versionId, accountId, survey, true);
        versions.refreshDigest(versionId);

        return summary(templateId, versionId, title, SurveyPublicationService.STATUS_DRAFT, survey);
    }

    /**
     * Ответ «сохранение без изменений» (v234).
     *
     * <p>Ничего не пишется: ни шаблон, ни версия, ни проекции — номера
     * версий не растут, {@code updated_at} не меняется. В ответе — карточка
     * действующей опубликованной версии с {@code unchanged = true},
     * {@code hasDraft = false} и {@code status = published}.
     *
     * <p>Если открытый черновик уже был (его создала вилка или предыдущее
     * сохранение) и он повторяет опубликованную версию, черновик удаляется
     * вместе с проекциями: иначе в карточке оставалось бы «готовится v2», а
     * публикация отвечала бы отказом. Строка версии остаётся, если на неё уже
     * ссылаются прохождения или назначения ({@code ON DELETE RESTRICT}):
     * данные прохождения не теряются, карточка просто не показывает черновик.
     */
    private SurveyDraftSummaryDto unchanged(UUID templateId,
                                            SurveyDraftVersionStore.PublishedVersion published,
                                            ObjectNode survey) {
        UUID draftId = versions.findDraftVersion(templateId).orElse(null);

        if (draftId != null) {
            if (discardRepeatedDraft(draftId)) {
                log.info("Survey template {}: draft {} repeats published version {} and was removed",
                        templateId, draftId, published.id());
            } else {
                log.warn("Survey template {}: draft {} repeats published version {} but is referenced "
                                + "by instances/assignments, so the row stays",
                        templateId, draftId, published.id());
            }
        }

        return summary(templateId, published.id(), published.title(),
                SurveyPublicationService.STATUS_PUBLISHED, survey, true, false);
    }

    /**
     * Удалить черновик, который повторяет опубликованную версию.
     *
     * <p>Порядок важен: сначала проекции (варианты → вопросы → разделы, это
     * делает {@link SurveyProjectionWriter#clearProjections}), затем строка
     * версии. Перед удалением проверяются внешние ключи
     * {@code ON DELETE RESTRICT} — прохождения, назначения, узлы/переходы,
     * профили баллов и правила видимости: если хоть одна ссылка есть, ничего
     * не удаляется.
     *
     * @return {@code true} — строка черновика удалена; {@code false} — на неё
     *         ссылаются, черновик оставлен
     */
    private boolean discardRepeatedDraft(UUID draftId) {
        Integer references = jdbc.queryForObject(
                """
                        SELECT ((SELECT count(*) FROM surveys.survey_instances i
                                  WHERE i.template_version_id = ?)
                              + (SELECT count(*) FROM surveys.survey_assignments a
                                  WHERE a.pinned_version_id = ?)
                              + (SELECT count(*) FROM surveys.survey_flow_nodes f
                                  WHERE f.template_version_id = ?)
                              + (SELECT count(*) FROM surveys.survey_transitions t
                                  WHERE t.template_version_id = ?)
                              + (SELECT count(*) FROM surveys.survey_scoring_profiles s
                                  WHERE s.template_version_id = ?)
                              + (SELECT count(*) FROM surveys.survey_visibility_rules r
                                  WHERE r.template_version_id = ?))
                        """,
                Integer.class,
                draftId,
                draftId,
                draftId,
                draftId,
                draftId,
                draftId
        );

        if (references != null && references > 0) {
            return false;
        }

        projections.clearProjections(draftId);
        jdbc.update(
                "DELETE FROM surveys.survey_template_versions WHERE id = ? AND status = 'draft'",
                draftId
        );

        return true;
    }

    // ── Публикация, архив, вилка, копия ─────────────────────────────

    /** Публикация черновика; поведение и порядок проверок — в сервисе публикации. */
    @Transactional
    public SurveyDraftSummaryDto publish(UUID accountId, UUID templateId) {
        return summary(publication.publish(accountId, templateId));
    }

    /**
     * Остановка опроса (мягкое удаление): шаблон уходит в архив с причиной,
     * активные назначения гасятся, открытые прохождения становятся
     * {@code abandoned}, пациенты получают уведомление. Поведение, порядок
     * проверок и тексты — в {@link SurveyPublicationService#archive}.
     *
     * @param reason причина остановки, обязательна (минимум 3 символа)
     */
    @Transactional
    public void archive(UUID accountId, UUID templateId, String reason) {
        publication.archive(accountId, templateId, reason);
    }

    /**
     * Черновик следующей версии опубликованного опроса (идемпотентно:
     * открытый черновик возвращается как есть).
     */
    @Transactional
    public SurveyDraftSummaryDto fork(UUID accountId, UUID templateId) {
        return summary(publication.fork(accountId, templateId));
    }

    /** Копия опроса как отдельный шаблон: новая идентичность, версия v1 (draft). */
    @Transactional
    public SurveyDraftSummaryDto copy(UUID accountId, UUID templateId) {
        return summary(publication.copy(accountId, templateId));
    }

    /**
     * Откат: выбранная версия становится новым черновиком следующего номера
     * (v234). Действующая опубликованная версия до публикации не меняется —
     * возвращённая редакция ждёт проверки и публикации, как обычный черновик.
     */
    @Transactional
    public SurveyDraftSummaryDto restore(UUID accountId, UUID templateId, UUID versionId) {
        return summary(publication.restore(accountId, templateId, versionId));
    }

    // ── История версий ──────────────────────────────────────────────

    /**
     * Все редакции шаблона, новые сверху (v234): номер, статус, даты и
     * количество вопросов. Используется модальным окном «Версии» на карточке
     * опроса. Владение проверяется тем же {@link #requireOwnership}, что и у
     * остальных операций: чужой опрос — 403, отсутствующий — 404.
     */
    @Transactional(readOnly = true)
    public List<SurveyVersionDto> listVersions(UUID accountId, UUID templateId) {
        requireOwnership(accountId, templateId);

        return jdbc.query("""
                        SELECT v.id, v.version_number, v.status, v.title,
                               v.published_at, v.created_at, v.updated_at,
                               (SELECT count(*) FROM surveys.survey_template_questions q
                                 WHERE q.template_version_id = v.id) AS questions
                          FROM surveys.survey_template_versions v
                         WHERE v.survey_template_id = ?
                         ORDER BY v.version_number DESC
                        """,
                (rs, rowNum) -> new SurveyVersionDto(
                        rs.getObject("id", UUID.class),
                        rs.getInt("version_number"),
                        rs.getString("status"),
                        rs.getString("title"),
                        rs.getObject("published_at", OffsetDateTime.class),
                        rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getInt("questions")
                ),
                templateId
        );
    }

    // ── Чтение ──────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public SurveyDefinitionDto getDefinition(UUID accountId, UUID templateId) {
        requireOwnership(accountId, templateId);

        return jdbc.queryForObject("""
                        SELECT v.id, v.version_number, v.status, v.updated_at, v.definition::text AS definition,
                               t.repeat_mode, t.repeat_cycle_days, t.repeat_low_score_percent,
                               t.repeat_low_score_absolute
                          FROM surveys.survey_template_versions v
                          JOIN surveys.survey_templates t
                            ON t.id = v.survey_template_id
                         WHERE v.survey_template_id = ?
                         ORDER BY (v.status = 'draft') DESC, v.version_number DESC
                         LIMIT 1
                        """,
                (rs, rowNum) -> {
                    SurveyRepeatSettings repeat = SurveyRepeatSettings.of(
                            rs.getString("repeat_mode"),
                            rs.getObject("repeat_cycle_days", Integer.class),
                            rs.getObject("repeat_low_score_percent", Integer.class),
                            rs.getObject("repeat_low_score_absolute", Integer.class)
                    );

                    return new SurveyDefinitionDto(
                            templateId,
                            rs.getObject("id", UUID.class),
                            rs.getInt("version_number"),
                            rs.getString("status"),
                            rs.getObject("updated_at", OffsetDateTime.class),
                            codec.readJson(rs.getString("definition")),
                            repeat.mode(),
                            repeat.cycleDays(),
                            repeat.lowScorePercent(),
                            repeat.lowScoreAbsolute()
                    );
                },
                templateId
        );
    }

    /**
     * Текущие настройки режима повторных прохождений шаблона (миграции 35 и 38).
     *
     * <p>Нужны сохранению черновика как {@code fallback} для полей, которых
     * нет в payload: иначе клиент, присылающий только часть ключей (например,
     * один абсолютный порог), молча сбрасывал бы режим и процент к значениям
     * по умолчанию. Нет шаблона или битые значения — значения по умолчанию:
     * сохранение не должно падать из-за настройки.
     */
    private SurveyRepeatSettings currentRepeatSettings(UUID templateId) {

        List<SurveyRepeatSettings> rows = jdbc.query(
                """
                        SELECT repeat_mode, repeat_cycle_days, repeat_low_score_percent,
                               repeat_low_score_absolute
                          FROM surveys.survey_templates
                         WHERE id = ?
                        """,
                (rs, rowNum) -> SurveyRepeatSettings.of(
                        rs.getString("repeat_mode"),
                        rs.getObject("repeat_cycle_days", Integer.class),
                        rs.getObject("repeat_low_score_percent", Integer.class),
                        rs.getObject("repeat_low_score_absolute", Integer.class)
                ),
                templateId
        );

        return rows.isEmpty() ? SurveyRepeatSettings.DEFAULT : rows.get(0);
    }

    @Transactional(readOnly = true)
    public List<SurveyDraftSummaryDto> listMine(UUID accountId) {
        return jdbc.query("""
                        SELECT t.id, t.title, t.updated_at, t.access_level, t.public_id,
                               v.id AS version_id, v.version_number, v.status,
                               (SELECT count(*) FROM surveys.survey_template_questions q
                                 WHERE q.template_version_id = v.id) AS questions,
                               (SELECT count(*) FROM surveys.survey_sections s
                                 WHERE s.template_version_id = v.id) AS sections,
                               (SELECT count(*) FROM surveys.survey_template_versions d
                                 WHERE d.survey_template_id = t.id AND d.status = 'draft') AS draft_versions,
                               (SELECT max(p.version_number) FROM surveys.survey_template_versions p
                                 WHERE p.survey_template_id = t.id AND p.status = 'published')
                                   AS published_version_number
                          FROM surveys.survey_templates t
                          LEFT JOIN LATERAL (
                               SELECT id, version_number, status
                                 FROM surveys.survey_template_versions
                                WHERE survey_template_id = t.id
                                ORDER BY (status = 'draft') DESC, version_number DESC
                                LIMIT 1
                           ) v ON true
                         WHERE t.created_by_account_id = ? AND t.is_archived = false
                         ORDER BY t.updated_at DESC
                        """,
                (rs, rowNum) -> new SurveyDraftSummaryDto(
                        rs.getObject("id", UUID.class),
                        rs.getObject("version_id", UUID.class),
                        rs.getInt("version_number"),
                        rs.getString("title"),
                        rs.getString("status"),
                        rs.getInt("questions"),
                        rs.getInt("sections"),
                        rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getInt("draft_versions") > 0,
                        rs.getObject("published_version_number", Integer.class),
                        rs.getString("access_level"),
                        rs.getInt("public_id"),
                        false
                ),
                accountId
        );
    }

    // ── Карточка опроса ─────────────────────────────────────────────

    /**
     * Карточка для ответа клиенту. Считает вопросы/разделы по definition,
     * если операция его уже держит (создание, сохранение, вилка, копия), и
     * по БД — если нет (публикация, повторная вилка): так было и раньше.
     */
    private SurveyDraftSummaryDto summary(SurveyPublicationService.DraftState state) {
        return summary(
                state.templateId(),
                state.versionId(),
                state.title(),
                state.status(),
                state.definition()
        );
    }

    private SurveyDraftSummaryDto summary(UUID templateId, UUID versionId, String title,
                                          String status, ObjectNode survey) {
        return summary(templateId, versionId, title, status, survey, false, null);
    }

    /**
     * Карточка с признаком «без изменений» (v234).
     *
     * @param unchanged         {@code true} — присланное определение совпало с
     *                          опубликованной версией, ничего не записано;
     * @param hasDraftOverride  {@code null} — считать черновик по БД (как
     *                          раньше); {@code false} — в ответе «изменений
     *                          нет» черновика не показывать, даже если строку
     *                          нельзя было удалить из-за ссылок
     */
    private SurveyDraftSummaryDto summary(UUID templateId, UUID versionId, String title,
                                          String status, ObjectNode survey,
                                          boolean unchanged, Boolean hasDraftOverride) {
        int questions = survey == null ? countQuestions(versionId) : sizeOf(survey.path("questions"));
        int sections = survey == null ? countSections(versionId) : sizeOf(survey.path("sections"));

        return jdbc.queryForObject("""
                        SELECT t.updated_at, t.access_level, t.public_id, v.version_number,
                               (SELECT count(*) FROM surveys.survey_template_versions d
                                 WHERE d.survey_template_id = t.id AND d.status = 'draft') AS draft_versions,
                               (SELECT max(p.version_number) FROM surveys.survey_template_versions p
                                 WHERE p.survey_template_id = t.id AND p.status = 'published')
                                   AS published_version_number
                          FROM surveys.survey_templates t
                          JOIN surveys.survey_template_versions v ON v.id = ?
                         WHERE t.id = ?
                        """,
                (rs, rowNum) -> new SurveyDraftSummaryDto(
                        templateId,
                        versionId,
                        rs.getInt("version_number"),
                        title,
                        status,
                        questions,
                        sections,
                        rs.getObject("updated_at", OffsetDateTime.class),
                        hasDraftOverride != null ? hasDraftOverride : rs.getInt("draft_versions") > 0,
                        rs.getObject("published_version_number", Integer.class),
                        rs.getString("access_level"),
                        rs.getInt("public_id"),
                        unchanged
                ),
                versionId,
                templateId
        );
    }

    private int countQuestions(UUID versionId) {
        Integer value = jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_template_questions WHERE template_version_id = ?",
                Integer.class,
                versionId
        );
        return value == null ? 0 : value;
    }

    private int countSections(UUID versionId) {
        Integer value = jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_sections WHERE template_version_id = ?",
                Integer.class,
                versionId
        );
        return value == null ? 0 : value;
    }

    private static int sizeOf(JsonNode node) {
        return node.isArray() ? node.size() : 0;
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Опрос в архиве: сохранение черновика — {@code 409}. */
    private void requireNotArchived(UUID templateId) {
        Boolean archived = jdbc.queryForObject(
                "SELECT is_archived FROM surveys.survey_templates WHERE id = ?",
                Boolean.class,
                templateId
        );

        if (Boolean.TRUE.equals(archived)) {
            throw ApiErrors.conflict(ApiErrors.SURVEY_ARCHIVED_EDIT);
        }
    }

    /**
     * Владение шаблоном: делегирует в {@link SurveyAccessGuard#requireSurveyOwner}
     * (единая SQL-выборка владельца). Метод оставлен публичным, потому что его
     * используют {@link KbDocumentService} и {@link SurveyAccessCodeService};
     * коды и тексты ответов — те же: 404 «Опрос не найден», 403 «У опроса нет
     * владельца…», 403 «Чужой опрос».
     */
    public void requireOwnership(UUID accountId, UUID templateId) {
        accessGuard.requireSurveyOwner(accountId, templateId);
    }

    private String resolveCategoryCode(String label) {
        if (label == null) {
            return "other";
        }

        String normalized = label.trim().toLowerCase(Locale.ROOT);

        for (var row : jdbc.queryForList(
                "SELECT label, category_code FROM surveys.category_labels")) {

            String knownLabel = String.valueOf(row.get("label")).trim().toLowerCase(Locale.ROOT);

            if (knownLabel.equals(normalized)) {
                return String.valueOf(row.get("category_code"));
            }
        }

        return "other";
    }

    private String resolveAssignmentPolicy(String policy) {
        if (policy == null) {
            return null;
        }
        String normalized = policy.trim().toLowerCase(Locale.ROOT);
        return ASSIGNMENT_POLICIES.contains(normalized) ? normalized : null;
    }

    private String resolveRespondent(String respondent) {
        if (respondent == null) {
            return "patient";
        }
        String normalized = respondent.trim().toLowerCase(Locale.ROOT);
        return RESPONDENTS.contains(normalized) ? normalized : "patient";
    }
}
