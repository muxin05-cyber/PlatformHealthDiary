package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.backend.exception.ApiErrors;
import org.backend.model.enums.AccessLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Жизненный цикл редакций опроса: публикация, архив, вилка и копия.
 *
 * <p>Выделено из {@link ConstructorSurveyService} при распиле сервиса по
 * ответственностям ({@code docs/backend-refactor-plan.md}, §2.8). Фасад
 * остаётся единственной публичной точкой входа (контроллер не меняется);
 * здесь — только смена статусов версий и порождение новых шаблонов/версий.
 *
 * <p><b>Порядок проверок и записи сохранён дословно:</b> архив → черновик →
 * уровень доступа → «есть вопросы» → поддерживаемость расписания, и только
 * потом смена статусов. Поэтому повторная публикация по-прежнему даёт
 * {@code 409}, а не {@code 403}, живой опрос не публикуется из архива и не
 * превращается в пустой список прохождений.
 *
 * <p>Коды и тексты ответов — контракт клиента: 404 «Опрос не найден»,
 * 403 «Чужой опрос», 409 «Опрос в архиве: публикация недоступна», 400
 * «Нельзя опубликовать опрос без вопросов», 409 «Нет изменений для
 * публикации: опрос совпадает с версией N» (раньше — «Нет черновика для
 * публикации»; текст остался для опроса без единой версии), 409 режима
 * расписания {@code AssignmentService}. Отказы отката (v234): 409 «Эта
 * версия уже открыта в черновике», «Сначала опубликуйте или закройте
 * текущий черновик», «Версия N пуста: возвращать нечего…», «Это действующая
 * версия: возвращать нечего», 404 «Версия не найдена». Ничего из этого не
 * переписано по смыслу.
 */
@Service
public class SurveyPublicationService {

    /** Статус версии {@code surveys.survey_template_versions.status}. */
    public static final String STATUS_DRAFT = "draft";
    public static final String STATUS_PUBLISHED = "published";
    static final String STATUS_RETIRED = "retired";

    /**
     * 409 «публиковать нечего» (v234): текст называет действующую версию,
     * поэтому это префикс, а не константа целиком.
     */
    static final String NO_CHANGES_PREFIX = "Нет изменений для публикации: опрос совпадает с версией ";

    private static final Logger log = LoggerFactory.getLogger(SurveyPublicationService.class);

    private final JdbcTemplate jdbc;
    private final SurveyDefinitionCodec codec;
    private final SurveyAccessGuard accessGuard;
    private final AssignmentService assignmentService;
    private final SurveyProjectionWriter projections;
    private final SurveyDraftVersionStore versions;
    private final PatientNotificationService notifications;

    public SurveyPublicationService(
            JdbcTemplate jdbc,
            SurveyDefinitionCodec codec,
            SurveyAccessGuard accessGuard,
            AssignmentService assignmentService,
            SurveyProjectionWriter projections,
            SurveyDraftVersionStore versions,
            PatientNotificationService notifications
    ) {
        this.jdbc = jdbc;
        this.codec = codec;
        this.accessGuard = accessGuard;
        this.assignmentService = assignmentService;
        this.projections = projections;
        this.versions = versions;
        this.notifications = notifications;
    }

    // ── Публикация ──────────────────────────────────────────────────

    /**
     * Публикация черновика.
     *
     * Публичный опрос (видят все пациенты) публикует только кабинет:
     * clinician / survey_architect / admin. Закрытый опрос пациент публикует
     * для себя и сразу получает назначение на себя — иначе его не увидел бы
     * никто, включая автора (в поиске закрытый виден только по коду, а кода
     * у автора ещё нет).
     *
     * @return состояние опубликованной версии; {@code definition} пустой —
     *         карточку считает фасад по данным БД (как раньше)
     */
    @Transactional
    public DraftState publish(UUID accountId, UUID templateId) {
        accessGuard.requireSurveyOwner(accountId, templateId);

        List<TemplatePublication> templates = jdbc.query(
                "SELECT is_archived, access_level FROM surveys.survey_templates WHERE id = ?",
                (rs, rowNum) -> new TemplatePublication(
                        rs.getBoolean("is_archived"),
                        rs.getString("access_level")
                ),
                templateId
        );

        if (templates.isEmpty()) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND);
        }

        TemplatePublication template = templates.get(0);

        // Архивный опрос виден только в базе: публиковать его нельзя.
        if (template.archived()) {
            throw ApiErrors.conflict(ApiErrors.SURVEY_ARCHIVED_PUBLISH);
        }

        UUID versionId = versions.findDraftVersion(templateId).orElse(null);

        /*
         * v234: без изменений публиковать нечего. Текст отказа точный: он
         * называет версию, с которой совпадает опрос, — это и есть ответ на
         * вопрос врача «почему кнопка не работает». Первый публичный случай —
         * черновика нет вовсе (сохранение без изменений его не создаёт и
         * убирает прежний идентичный). Прежний текст остался для опроса, у
         * которого нет ни черновика, ни опубликованной версии.
         */
        Integer publishedNumber = versions.findPublishedVersionNumber(templateId).orElse(null);

        if (versionId == null) {
            throw ApiErrors.conflict(publishedNumber == null
                    ? "Нет черновика для публикации"
                    : NO_CHANGES_PREFIX + publishedNumber);
        }

        // Черновик есть, но он повторяет опубликованную версию — статусы не меняем.
        if (publishedNumber != null && versions.repeatsPublishedDefinition(versionId)) {
            throw ApiErrors.conflict(NO_CHANGES_PREFIX + publishedNumber);
        }

        /*
         * Проверка доступа — после проверок архива и черновика, чтобы
         * повторная публикация по-прежнему давала 409, а не 403.
         */
        boolean publicLevel = AccessLevel.of(template.accessLevel()) == AccessLevel.PUBLIC;
        boolean cabinetRole = accessGuard.hasCabinetRole(accountId);

        if (publicLevel && !cabinetRole) {
            throw ApiErrors.forbidden(ApiErrors.SURVEY_PUBLIC_FORBIDDEN);
        }

        Integer questions = jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_template_questions WHERE template_version_id = ?",
                Integer.class,
                versionId
        );

        if (questions == null || questions == 0) {
            throw ApiErrors.badRequest("Нельзя опубликовать опрос без вопросов");
        }

        /*
         * Расписание «свой вариант» (custom) и неизвестный режим генератор
         * прохождений не разворачивает: пациент получил бы назначение и
         * пустой список. Отказываем до смены статусов — тем же 409 и
         * текстом, что и назначение (AssignmentService). Валидация
         * скоринга — отдельная задача, здесь её нет.
         */
        assignmentService.requireSupportedVersionSchedule(versionId);

        /*
         * Публикуется одна действующая версия: предыдущая уходит в retired.
         * Триггер trg_version_immutable запрещает только изменение
         * definition, поэтому смена статуса проходит.
         */
        jdbc.update("""
                UPDATE surveys.survey_template_versions
                   SET status = ?, updated_at = now()
                 WHERE survey_template_id = ? AND status = ? AND id <> ?
                """,
                STATUS_RETIRED,
                templateId,
                STATUS_PUBLISHED,
                versionId
        );

        /*
         * Опубликованная версия неизменяема (триггер fn_forbid_published_change):
         * дальнейшие правки пойдут в новый черновик.
         */
        jdbc.update("""
                UPDATE surveys.survey_template_versions
                   SET status = 'published', published_at = now(), updated_at = now()
                 WHERE id = ?
                """,
                versionId
        );

        jdbc.update(
                "UPDATE surveys.survey_templates SET updated_at = now() WHERE id = ?",
                templateId
        );

        /*
         * Пациент опубликовал свой закрытый опрос — назначаем его ему же.
         * Без этого шага опрос не появится нигде: в поиске закрытый виден
         * только точным ID и открывается кодом, а назначение было бы некому
         * создать. Если назначение не удалось, публикация откатывается.
         */
        if (!publicLevel && !cabinetRole) {
            assignmentService.assignOwnSurveyToSelf(accountId, templateId);
            log.info("Survey template {} published and assigned to its author {}", templateId, accountId);
        }

        String title = jdbc.queryForObject(
                "SELECT title FROM surveys.survey_templates WHERE id = ?",
                String.class,
                templateId
        );

        log.info("Survey template {} published (version {})", templateId, versionId);

        return new DraftState(templateId, versionId, title, STATUS_PUBLISHED, null);
    }

    /** Строка шаблона, нужная публикации: архив и уровень доступа. */
    private record TemplatePublication(boolean archived, String accessLevel) {
    }

    // ── Архив (остановка опроса) ────────────────────────────────────

    /** Минимальная и максимальная длина причины остановки, символы. */
    static final int ARCHIVE_REASON_MIN = 3;
    static final int ARCHIVE_REASON_MAX = 500;

    /** 400: причина остановки обязательна — текст контракта клиента. */
    static final String ARCHIVE_REASON_REQUIRED =
            "Укажите причину удаления (минимум 3 символа)";

    /**
     * Остановка опроса = мягкое удаление с причиной (v235).
     *
     * <p>Раньше здесь был один {@code UPDATE ... is_archived = true}: опрос
     * пропадал из списков, но назначение продолжало жить в «Моих опросах»
     * пациента, открытое прохождение оставалось активным, а почему опрос
     * исчез — не знал никто. Теперь удаление останавливает всё сразу и
     * говорит пациенту причину:
     *
     * <ol>
     *   <li>шаблон архивируется и запоминает дату, причину и автора
     *       ({@code archived_at}, {@code archive_reason},
     *       {@code archived_by_account_id});</li>
     *   <li>активные назначения шаблона гасятся
     *       ({@code is_active = false}, {@code ended_at} — первый раз),
     *       расписания этих назначений — тоже: генератор смотрит на пару
     *       «живое назначение + живое расписание»;</li>
     *   <li>открытые прохождения ({@code active}/{@code partial}) получают
     *       статус {@code abandoned}: прохождение остановлено, но история,
     *       снимки вопросов и ответы остаются;</li>
     *   <li>каждому пациенту, у кого было активное назначение или есть
     *       прохождения этого шаблона, пишется уведомление
     *       ({@code surveys.patient_notifications}) с названием опроса и
     *       причиной.</li>
     * </ol>
     *
     * <p>Всё — в одной транзакции: частично остановленного опроса не
     * бывает. Повторный DELETE уже архивного опроса успешен и ничего не
     * меняет: ни новых уведомлений, ни перезаписи причины и автора (первая
     * остановка — факт, остальные — идемпотентный повтор). Причина при этом
     * всё равно проверяется: {@code 400} «Укажите причину удаления (минимум
     * 3 символа)» одинаков для первого и повторного вызова, поэтому клиент не
     * угадывает, когда тело обязательно.
     *
     * <p>Порядок проверок: владение ({@code 404} «Опрос не найден» /
     * {@code 403} «Чужой опрос» — как раньше) → причина ({@code 400}) →
     * архив (идемпотентность). Причина длиннее 500 символов обрезается:
     * длинный комментарий врача — не повод отказать в удалении.
     *
     * @param accountId  аккаунт врача из токена (он же автор остановки);
     * @param templateId шаблон из пути;
     * @param reason     причина остановки, обязательна
     */
    @Transactional
    public void archive(UUID accountId, UUID templateId, String reason) {
        accessGuard.requireSurveyOwner(accountId, templateId);

        String archiveReason = normalizeArchiveReason(reason);

        Boolean archived = jdbc.queryForObject(
                "SELECT is_archived FROM surveys.survey_templates WHERE id = ?",
                Boolean.class,
                templateId
        );

        if (Boolean.TRUE.equals(archived)) {
            /*
             * Уже остановлен: повторный DELETE — успех без изменений. Причина
             * и автор первой остановки сохраняются, новых уведомлений нет:
             * пациент не должен получать по строке на каждый повтор запроса
             * (мобильный клиент может повторить удаление после обрыва сети).
             */
            log.info("Survey template {} is already archived: повторный DELETE без изменений",
                    templateId);
            return;
        }

        String title = jdbc.queryForObject(
                "SELECT title FROM surveys.survey_templates WHERE id = ?",
                String.class,
                templateId
        );

        /*
         * Адресатов собираем ДО гашения назначений: после UPDATE их уже не
         * отличить от назначений, закрытых раньше. Оба набора объединяются
         * без дублей в PatientNotificationService (один пациент может быть в
         * обоих).
         */
        List<UUID> assignedPatients = jdbc.queryForList(
                "SELECT patient_id FROM surveys.survey_assignments"
                        + " WHERE survey_template_id = ? AND is_active = true",
                UUID.class,
                templateId
        );

        List<UUID> respondents = jdbc.queryForList(
                "SELECT user_id FROM surveys.survey_instances WHERE template_id = ?",
                UUID.class,
                templateId
        );

        jdbc.update("""
                        UPDATE surveys.survey_templates
                           SET is_archived = true,
                               archived_at = now(),
                               archive_reason = ?,
                               archived_by_account_id = ?,
                               updated_at = now()
                         WHERE id = ?
                        """,
                archiveReason,
                accountId,
                templateId
        );

        /*
         * Расписание гасим раньше назначения: генератор и «Мои опросы»
         * смотрят на пару «активное назначение + активное расписание», и
         * второй запрос не должен успеть увидеть назначение живым без
         * расписания. Оба UPDATE — в одной транзакции с остальным.
         */
        jdbc.update("""
                        UPDATE surveys.survey_assignment_schedules
                           SET is_active = false
                         WHERE assignment_id IN (
                               SELECT id FROM surveys.survey_assignments
                                WHERE survey_template_id = ? AND is_active = true
                         )
                        """,
                templateId
        );

        jdbc.update("""
                        UPDATE surveys.survey_assignments
                           SET is_active = false,
                               ended_at = coalesce(ended_at, now())
                         WHERE survey_template_id = ? AND is_active = true
                        """,
                templateId
        );

        /*
         * Прохождение «останавливается», а не удаляется: completed_at не
         * заполняем — это не завершённое прохождение, и статистика не должна
         * считать его пройденным. Ответы и снимки вопросов остаются как были.
         */
        jdbc.update("""
                        UPDATE surveys.survey_instances
                           SET status = 'abandoned'
                         WHERE template_id = ? AND status IN ('active', 'partial')
                        """,
                templateId
        );

        List<UUID> recipients = new ArrayList<>(assignedPatients);
        recipients.addAll(respondents);

        int notified = notifications.notifySurveyArchived(recipients, templateId, title, archiveReason);

        log.info(
                "Survey template {} archived by {}: назначений погашено {}, прохождений остановлено, "
                        + "уведомлений {}, причина «{}»",
                templateId,
                accountId,
                assignedPatients.size(),
                notified,
                archiveReason
        );
    }

    /**
     * Проверка и нормализация причины удаления.
     *
     * <p>Пробелы по краям не считаются: «   » — это пустая причина, а
     * «  боль  » — допустимая. Длина считается в символах
     * ({@link String#codePointCount}), а не в {@code char}: эмодзи и
     * суррогатные пары не должны превращаться в обрезанную половину.
     *
     * @throws org.backend.exception.ApiException 400 с текстом
     *         {@link #ARCHIVE_REASON_REQUIRED}
     */
    static String normalizeArchiveReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        int length = trimmed.codePointCount(0, trimmed.length());

        if (length < ARCHIVE_REASON_MIN) {
            throw ApiErrors.badRequest(ARCHIVE_REASON_REQUIRED);
        }

        if (length > ARCHIVE_REASON_MAX) {
            return trimmed.substring(0, trimmed.offsetByCodePoints(0, ARCHIVE_REASON_MAX));
        }

        return trimmed;
    }

    // ── Форк опубликованного опроса ─────────────────────────────────

    /**
     * Правка опубликованного опроса не трогает опубликованную версию:
     * создаётся черновик следующей версии — точная копия текущей.
     *
     * Пациенты продолжают проходить старую версию (у прохождения есть
     * template_version_id и снимки вопросов), а новая редакция ждёт
     * публикации. Повторный форк возвращает уже открытый черновик:
     * в БД уникальный индекс one_open_draft_per_template.
     */
    @Transactional
    public DraftState fork(UUID accountId, UUID templateId) {
        accessGuard.requireSurveyOwner(accountId, templateId);

        UUID existingDraft = versions.findDraftVersion(templateId).orElse(null);

        if (existingDraft != null) {
            String draftTitle = jdbc.queryForObject(
                    "SELECT title FROM surveys.survey_template_versions WHERE id = ?",
                    String.class,
                    existingDraft
            );
            return new DraftState(templateId, existingDraft, draftTitle, STATUS_DRAFT, null);
        }

        JsonNode source = jdbc.query("""
                        SELECT v.title, v.description, v.category_code, v.category_label,
                               v.instruction, v.respondent_code, v.definition::text AS definition
                          FROM surveys.survey_template_versions v
                         WHERE v.survey_template_id = ?
                         ORDER BY (v.status = 'published') DESC, v.version_number DESC
                         LIMIT 1
                        """,
                rs -> rs.next() ? JsonNodeFactory.instance.objectNode()
                        .put("title", rs.getString("title"))
                        .put("description", rs.getString("description"))
                        .put("categoryCode", rs.getString("category_code"))
                        .put("categoryLabel", rs.getString("category_label"))
                        .put("instruction", rs.getString("instruction"))
                        .put("respondentCode", rs.getString("respondent_code"))
                        .put("definition", rs.getString("definition")) : null,
                templateId
        );

        if (source == null) {
            throw ApiErrors.notFound("Нет версии для копирования");
        }

        String title = codec.textOf(source, "title");
        String definitionText = source.path("definition").asText("{}");

        UUID versionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, description, category_code,
                             category_label, instruction, status, definition, definition_schema,
                             respondent_code, created_by_account_id, normalized_at, extra, updated_at)
                        VALUES (?, (SELECT coalesce(max(version_number), 0) + 1
                                      FROM surveys.survey_template_versions
                                     WHERE survey_template_id = ?),
                                ?, ?, ?, ?, ?, 'draft', ?::jsonb, 1, ?, ?, now(), '{}'::jsonb, now())
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                templateId,
                title,
                codec.textOf(source, "description"),
                codec.textOf(source, "categoryCode"),
                codec.textOf(source, "categoryLabel"),
                codec.textOf(source, "instruction"),
                definitionText,
                codec.fallback(codec.textOf(source, "respondentCode"), "patient"),
                accountId
        );

        ObjectNode survey = codec.definitionObject(definitionText);
        // Вилка копирует уже принятое определение: размеры картинок повторно
        // не проверяются, иначе старый опрос с большой картинкой не форкнуть.
        projections.writeProjections(versionId, accountId, survey, false);
        versions.refreshDigest(versionId);

        log.info("Survey template {} forked into draft {}", templateId, versionId);

        return new DraftState(templateId, versionId, title, STATUS_DRAFT, survey);
    }

    // ── Откат: прежняя версия становится черновиком ─────────────────

    /**
     * Откат на прежнюю редакцию (v234): содержимое выбранной версии —
     * {@code definition}, название, описание, категория, инструкция и
     * респондент — копируется в НОВЫЙ черновик следующего номера.
     *
     * <p>Так действующая опубликованная версия не меняется до публикации:
     * врач видит старую редакцию в списке, возвращает её в черновик,
     * проверяет и публикует как новую версию. Строка шаблона (название,
     * уровень доступа для пациентов) тоже не трогается — иначе живой опрос
     * сменил бы название ещё до публикации.
     *
     * <p>Порядок проверок: владение → архив → версия принадлежит шаблону
     * (иначе 404) → версия не пустая → версия не открыта черновиком → нет
     * другого открытого черновика. Все отказы — до любых INSERT'ов.
     */
    @Transactional
    public DraftState restore(UUID accountId, UUID templateId, UUID versionId) {
        accessGuard.requireSurveyOwner(accountId, templateId);

        Boolean archived = jdbc.queryForObject(
                "SELECT is_archived FROM surveys.survey_templates WHERE id = ?",
                Boolean.class,
                templateId
        );

        if (Boolean.TRUE.equals(archived)) {
            throw ApiErrors.conflict(ApiErrors.SURVEY_ARCHIVED_EDIT);
        }

        List<RestoreSource> sources = jdbc.query("""
                        SELECT v.version_number, v.title, v.description, v.category_code,
                               v.category_label, v.instruction, v.respondent_code,
                               v.definition::text AS definition
                          FROM surveys.survey_template_versions v
                         WHERE v.id = ? AND v.survey_template_id = ?
                        """,
                (rs, rowNum) -> new RestoreSource(
                        rs.getInt("version_number"),
                        rs.getString("title"),
                        rs.getString("description"),
                        rs.getString("category_code"),
                        rs.getString("category_label"),
                        rs.getString("instruction"),
                        rs.getString("respondent_code"),
                        rs.getString("definition")
                ),
                versionId,
                templateId
        );

        if (sources.isEmpty()) {
            throw ApiErrors.notFound("Версия не найдена");
        }

        RestoreSource source = sources.get(0);
        ObjectNode survey = codec.definitionObject(source.definition());

        /*
         * Пустое определение — след старой вилки: строка версии есть, а
         * содержимого в ней нет. Возвращать нечего, говорим об этом прямо.
         */
        if (survey.size() == 0) {
            throw ApiErrors.conflict("Версия " + source.versionNumber()
                    + " пуста: возвращать нечего. Выберите другую версию");
        }

        UUID openDraft = versions.findDraftVersion(templateId).orElse(null);

        if (versionId.equals(openDraft)) {
            throw ApiErrors.conflict("Эта версия уже открыта в черновике");
        }

        if (openDraft != null) {
            throw ApiErrors.conflict("Сначала опубликуйте или закройте текущий черновик");
        }

        /*
         * Действующую published-версию возвращать в черновик нечего: получился
         * бы черновик, совпадающий с опубликованным, а публикация такого
         * отвечает 409 «Нет изменений для публикации».
         */
        UUID publishedVersionId = versions.findPublishedVersion(templateId)
                .map(SurveyDraftVersionStore.PublishedVersion::id)
                .orElse(null);

        if (versionId.equals(publishedVersionId)) {
            throw ApiErrors.conflict("Это действующая версия: возвращать нечего");
        }

        UUID versionIdNew = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, description, category_code,
                             category_label, instruction, status, definition, definition_schema,
                             respondent_code, created_by_account_id, normalized_at, extra, updated_at)
                        VALUES (?, (SELECT coalesce(max(version_number), 0) + 1
                                      FROM surveys.survey_template_versions
                                     WHERE survey_template_id = ?),
                                ?, ?, ?, ?, ?, 'draft', ?::jsonb, 1, ?, ?, now(), '{}'::jsonb, now())
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                templateId,
                codec.fallback(source.title(), "Без названия"),
                source.description(),
                source.categoryCode(),
                source.categoryLabel(),
                source.instruction(),
                survey.toString(),
                codec.fallback(source.respondentCode(), "patient"),
                accountId
        );

        // Версия уже была сохранена раньше: картинки повторно не проверяются
        // (как у вилки и копии), иначе старый опрос с большой картинкой
        // вернуть было бы нельзя.
        projections.writeProjections(versionIdNew, accountId, survey, false);
        versions.refreshDigest(versionIdNew);

        log.info("Survey template {} restored version {} into new draft {}",
                templateId, versionId, versionIdNew);

        return new DraftState(
                templateId,
                versionIdNew,
                codec.fallback(source.title(), "Без названия"),
                STATUS_DRAFT,
                survey
        );
    }

    /** Строка выбранной для отката версии: метаданные и definition. */
    private record RestoreSource(
            int versionNumber,
            String title,
            String description,
            String categoryCode,
            String categoryLabel,
            String instruction,
            String respondentCode,
            String definition
    ) {
    }

    // ── Копия опроса ────────────────────────────────────────────────

    /**
     * Копия как отдельный опрос: новый шаблон и версия v1 (draft).
     * Копируется definition текущей редакции (черновик, если открыт,
     * иначе последняя версия) и метаданные шаблона. Идентичность новая,
     * поэтому копию можно публиковать и менять независимо от оригинала.
     */
    @Transactional
    public DraftState copy(UUID accountId, UUID templateId) {
        accessGuard.requireSurveyOwner(accountId, templateId);

        List<CopySource> sources = jdbc.query("""
                        SELECT t.title, t.description, t.category_code, t.category_label, t.icon,
                               t.instruction, t.access_level, t.respondent_code, t.assignment_policy,
                               t.tags, t.repeat_mode, t.repeat_cycle_days, t.repeat_low_score_percent,
                               t.repeat_low_score_absolute,
                               v.definition::text AS definition
                          FROM surveys.survey_templates t
                          JOIN LATERAL (
                               SELECT vv.definition
                                 FROM surveys.survey_template_versions vv
                                WHERE vv.survey_template_id = t.id
                                ORDER BY (vv.status = 'draft') DESC, vv.version_number DESC
                                LIMIT 1
                          ) v ON true
                         WHERE t.id = ?
                        """,
                (rs, rowNum) -> {
                    List<String> tags = new ArrayList<>();
                    Array tagsArray = rs.getArray("tags");

                    if (tagsArray != null) {
                        for (Object tag : (Object[]) tagsArray.getArray()) {
                            tags.add(String.valueOf(tag));
                        }
                    }

                    return new CopySource(
                            rs.getString("title"),
                            rs.getString("description"),
                            rs.getString("category_code"),
                            rs.getString("category_label"),
                            rs.getString("icon"),
                            rs.getString("instruction"),
                            rs.getString("access_level"),
                            rs.getString("respondent_code"),
                            rs.getString("assignment_policy"),
                            tags,
                            SurveyRepeatSettings.of(
                                    rs.getString("repeat_mode"),
                                    rs.getObject("repeat_cycle_days", Integer.class),
                                    rs.getObject("repeat_low_score_percent", Integer.class),
                                    rs.getObject("repeat_low_score_absolute", Integer.class)
                            ),
                            rs.getString("definition")
                    );
                },
                templateId
        );

        if (sources.isEmpty()) {
            throw ApiErrors.notFound("Нет версии для копирования");
        }

        CopySource source = sources.get(0);
        String title = source.title() + " (Копия)";
        String respondent = codec.fallback(source.respondentCode(), "patient");
        /*
         * Копия — тоже запись уровня доступа в новый шаблон, поэтому проходит
         * ту же политику, что create/save: «для всех» копирует только кабинет,
         * legacy organization/groups становятся assigned.
         */
        String accessLevel = accessGuard.accessLevelForSave(accountId, source.accessLevel());

        ObjectNode survey = codec.definitionObject(source.definition());
        JsonNode metaNode = survey.path("meta");
        ObjectNode meta = metaNode instanceof ObjectNode object
                ? object
                : survey.putObject("meta");
        meta.put("title", title);

        UUID newTemplateId = jdbc.queryForObject("""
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
                source.description(),
                source.categoryCode(),
                source.categoryLabel(),
                source.icon(),
                accessLevel,
                accountId,
                source.instruction(),
                source.assignmentPolicy(),
                codec.toPgArray(source.tags()),
                respondent,
                source.repeat().mode(),
                source.repeat().cycleDays(),
                source.repeat().lowScorePercent(),
                source.repeat().lowScoreAbsolute()
        );

        UUID versionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, description, category_code,
                             category_label, instruction, status, definition, definition_schema,
                             respondent_code, created_by_account_id, normalized_at, extra, updated_at)
                        VALUES (?, 1, ?, ?, ?, ?, ?, 'draft', ?::jsonb, 1, ?, ?, now(), '{}'::jsonb, now())
                        RETURNING id
                        """,
                UUID.class,
                newTemplateId,
                title,
                source.description(),
                source.categoryCode(),
                source.categoryLabel(),
                source.instruction(),
                survey.toString(),
                respondent,
                accountId
        );

        // Копия — тоже уже сохранённое определение: картинки не перепроверяем.
        projections.writeProjections(versionId, accountId, survey, false);
        versions.refreshDigest(versionId);

        log.info("Survey template {} copied into template {}", templateId, newTemplateId);

        return new DraftState(newTemplateId, versionId, title, STATUS_DRAFT, survey);
    }

    private record CopySource(
            String title,
            String description,
            String categoryCode,
            String categoryLabel,
            String icon,
            String instruction,
            String accessLevel,
            String respondentCode,
            String assignmentPolicy,
            List<String> tags,
            // Режим повторных прохождений копируется вместе с опросом
            // (миграция 35): копия — самостоятельный опрос, но правило
            // «полное → короткие» относится к нему же.
            SurveyRepeatSettings repeat,
            String definition
    ) {
    }

    /**
     * Результат операции над редакцией: из него фасад собирает
     * {@code SurveyDraftSummaryDto} (карточку) — форма ответа клиенту
     * остаётся в одном месте.
     *
     * @param definition definition версии, если операция уже держит его в
     *                   памяти (вилка, копия): тогда количество вопросов и
     *                   разделов считается по нему; {@code null} — считать
     *                   по БД (публикация, повторная вилка)
     */
    public record DraftState(
            UUID templateId,
            UUID versionId,
            String title,
            String status,
            ObjectNode definition
    ) {
    }
}
