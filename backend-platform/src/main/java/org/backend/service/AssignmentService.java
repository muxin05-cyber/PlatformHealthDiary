package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.dto.AssignmentResultDto;
import org.backend.dto.CatalogItemDto;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.backend.model.SurveyAccessRules;
import org.backend.model.enums.AccessLevel;
import org.backend.repository.SurveyCard;
import org.backend.repository.SurveyCardRepository;
import org.backend.time.ScheduleTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.sql.Array;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Назначения опросов пациенту: «добавить себе» из поиска/каталога, ввод кода
 * доступа (пациент) и назначение врачом.
 *
 * Все три пути создают одну и ту же пару строк — survey_assignments и
 * survey_assignment_schedules (одно расписание из meta.schedule). Логика
 * намеренно собрана здесь, чтобы take/redeem/assign не расходились в
 * поведении: идемпотентность по паре «пациент + шаблон», политика
 * version_policy = 'latest_published', старт — сейчас.
 *
 * Модель доступа v176 (подробности — {@link SurveyAccessRules}):
 * публичный опрос пациент добавляет себе сам, закрытый — только кодом
 * (код расходуется) или назначением врача. Назначить публичный опрос может
 * любой врач, закрытый — только создатель или врач с grant по коду.
 *
 * Часовой пояс расписания берётся из {@code meta.schedule.timezone}
 * (валидная IANA-зона). Конструктор пишет туда Europe/Moscow; старые
 * опросы без поля получают зону расписания по умолчанию
 * ({@link ScheduleTime#zone()}, {@code app.schedule.timezone}) — расписание
 * пациента живёт по московскому времени, а не по UTC.
 *
 * Каждый путь назначения сразу разворачивает сегодняшнее прохождение
 * ({@link #ensureTodayInstance}): карточка появляется в списке и кабинете
 * сразу, а не после следующего запроса клиента. Повторный take/assign
 * дубля не создаёт: проверка «на сегодня уже есть» и уникальный индекс
 * генератора идемпотентны.
 */
@Service
public class AssignmentService {

    private static final String DEFAULT_TIME = "09:00";

    /**
     * Режимы расписания, по которым генератор действительно создаёт
     * прохождения ({@code SurveyInstanceGenerator.firesOn}). «Свой вариант»
     * (custom) и неизвестные режимы не поддерживаются: пациент получал
     * назначение и пустой список опросов, который никогда не срабатывал.
     * Такие назначения больше не создаются, а существующие читаются.
     */
    private static final Set<String> SUPPORTED_MODES =
            Set.of("daily", "weekly", "weekdays", "monthly", "times");

    /** Отказ на неподдерживаемый режим расписания — одинаковый у назначения и публикации. */
    static final String UNSUPPORTED_MODE_MESSAGE =
            "Режим расписания «свой вариант» не поддерживается — выберите ежедневно, "
                    + "по дням, по числу или несколько раз в день";

    /** Закрытый опрос можно добавить себе только кодом или назначением врача. */
    static final String CLOSED_NOT_SELF_ADDABLE =
            "Опрос закрытый: добавьте его по коду доступа или дождитесь назначения врача";

    /** Коды доступа бывают только у закрытых опросов. */
    static final String CODE_ONLY_FOR_CLOSED =
            "Код доступа действует только для закрытых опросов";

    /** Назначить чужой закрытый опрос может только его создатель или врач с доступом. */
    static final String CLOSED_ASSIGN_FORBIDDEN =
            "Это закрытый опрос: назначить его может только создатель или врач, "
                    + "получивший доступ по коду";

    /**
     * Единый текст отказа для любого неработающего кода (аудит P2-1).
     *
     * Раньше ответы различались: 404 «не найден» / «отозван» /
     * «опрос недоступен» и 409 «срок истёк» / «использован». По этому
     * различию можно было, перебирая коды, узнать, какие из них
     * существовали: «не найден» — кода нет, «истёк» — код был верным.
     * Теперь все неуспешные случаи неотличимы: 404 и один текст.
     */
    static final String INVALID_ACCESS_CODE = ApiErrors.ACCESS_CODE_INVALID;

    private static final Logger log = LoggerFactory.getLogger(AssignmentService.class);

    /** Больше шести напоминаний в день пациент всё равно не соблюдает. */
    private static final int MAX_TIMES = 6;

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PatientResolver patientResolver;
    private final SurveyAccessGuard accessGuard;
    private final SurveyInstanceGenerator instanceGenerator;
    private final ScheduleTime scheduleTime;
    private final ClinicianSurveyGrants grants;
    private final SurveyCardRepository surveyCards;
    private final ClinicianHistoryService clinicianHistory;

    /**
     * Согласие пациента (миграция 44): назначить опрос можно только
     * подтверждённому пациенту — иначе consent обходился бы одним POST
     * назначения.
     */
    private final ClinicianPatientLinks patientLinks;

    public AssignmentService(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            PatientResolver patientResolver,
            SurveyAccessGuard accessGuard,
            SurveyInstanceGenerator instanceGenerator,
            ScheduleTime scheduleTime,
            ClinicianSurveyGrants grants,
            SurveyCardRepository surveyCards,
            ClinicianHistoryService clinicianHistory,
            ClinicianPatientLinks patientLinks
    ) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.patientResolver = patientResolver;
        this.accessGuard = accessGuard;
        this.instanceGenerator = instanceGenerator;
        this.scheduleTime = scheduleTime;
        this.grants = grants;
        this.surveyCards = surveyCards;
        this.clinicianHistory = clinicianHistory;
        this.patientLinks = patientLinks;
    }

    // ── Каталог ─────────────────────────────────────────────────────

    /**
     * Опубликованные публичные опросы, доступные пациенту без назначения
     * врача. taken — есть ли уже активное назначение.
     *
     * Каталог — это «витрина» публичных опросов; закрытые в него не попадают
     * никогда (их находят точным ID и открывают кодом, см. PatientSurveyService).
     */
    @Transactional(readOnly = true)
    public List<CatalogItemDto> catalog(UUID accountId, String query, Integer limit) {
        UUID patientId = patientResolver.resolvePatientId(accountId);
        int cap = limit == null ? 50 : Math.max(1, Math.min(200, limit));

        /*
         * Карточку (шаблон + последняя published-версия + число вопросов)
         * собирает вьюха surveys.v_survey_card; фильтры «публичный, не
         * архивный, опубликован» и порядок выдачи — в репозитории, ровно как
         * в прежнем запросе. Здесь остаётся только флаг «уже добавлен»,
         * который считается по аккаунту пациента.
         */
        List<SurveyCard> cards = surveyCards.findCatalog(
                AccessLevel.PUBLIC.code(),
                query == null ? "" : query.trim(),
                cap
        );

        Set<UUID> taken = surveyCards.findActiveAssignedTemplateIds(
                patientId,
                cards.stream().map(SurveyCard::templateId).toList()
        );

        List<CatalogItemDto> items = new ArrayList<>(cards.size());

        for (SurveyCard card : cards) {
            items.add(new CatalogItemDto(
                    card.templateId(),
                    card.title(),
                    card.description(),
                    card.category(),
                    card.questionsCount(),
                    card.updatedAt(),
                    taken.contains(card.templateId())
            ));
        }

        return items;
    }

    // ── «Добавить себе» ─────────────────────────────────────────────

    /**
     * Пациент добавляет себе публичный опрос (он же `POST /api/surveys/{id}/take`).
     *
     * Идемпотентно: повторный вызов возвращает существующее назначение
     * (`created = false`) и сегодняшнее прохождение, дубля не создаёт.
     * Закрытый опрос этим путём не добавляется (`403`): у него нужен код
     * доступа (у пациента) или назначение врача. Проверка — по правилу
     * {@link SurveyAccessRules#canSelfAdd}, а не сравнением строк.
     */
    @Transactional
    public AssignmentResult addPublic(UUID accountId, UUID templateId) {
        UUID patientId = patientResolver.resolvePatientId(accountId);
        SurveyCard template = loadTemplate(templateId);

        if (template == null || template.archived()) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND);
        }

        if (template.versionId() == null) {
            throw ApiErrors.forbidden(ApiErrors.SURVEY_NOT_PUBLISHED_FOR_TAKE);
        }

        if (!SurveyAccessRules.canSelfAdd(AccessLevel.of(template.accessLevel()))) {
            throw ApiErrors.forbidden(CLOSED_NOT_SELF_ADDABLE);
        }

        return ensureAssignment(patientId, template, accountId);
    }

    /** Обратная совместимость с мобильным клиентом: `take` = «добавить себе». */
    @Transactional
    public AssignmentResult take(UUID accountId, UUID templateId) {
        return addPublic(accountId, templateId);
    }

    // ── Ввод кода доступа ───────────────────────────────────────────

    /**
     * Код доступа — единственный способ пациенту получить закрытый опрос
     * без врача: код передаёт создатель опроса, пациент вводит его и получает
     * назначение. Коды создаются только для закрытых опросов
     * (SurveyAccessCodeService.create), поэтому код от другого уровня —
     * старый код, выданный до v176, или строка, вставленная в обход API — не
     * даёт доступа: уровни не должны быть взаимозаменяемы.
     *
     * Пациентский ввод кода расходует его (used_count + 1), но только при
     * создании нового назначения. Врачебный ввод того же кода код не
     * расходует вовсе — он выдаёт grant (ClinicianSurveyLibraryService).
     */
    @Transactional
    public AssignmentResult redeem(UUID accountId, String rawCode) {
        String code = normalizeAccessCode(rawCode);

        if (code.isEmpty()) {
            throw ApiErrors.badRequest("Введите код доступа");
        }

        UUID patientId = patientResolver.resolvePatientId(accountId);
        CodeRow codeRow = loadCode(code);

        // Аудит P2-1: неверный, отозванный, просроченный и исчерпанный код
        // отвечают одинаково — 404 с одним текстом. Разные тексты/статусы
        // были оракулом: по ним перебором узнавалось, какие коды существуют.
        if (codeRow == null) {
            log.debug("Код доступа не найден: отказ {}", INVALID_ACCESS_CODE);
            throw invalidCode();
        }

        if (!codeRow.active()) {
            log.debug("Код доступа отозван: отказ {}", INVALID_ACCESS_CODE);
            throw invalidCode();
        }

        if (codeRow.expiresAt() != null && codeRow.expiresAt().isBefore(scheduleTime.now())) {
            log.debug("Срок действия кода истёк: отказ {}", INVALID_ACCESS_CODE);
            throw invalidCode();
        }

        if (codeRow.maxUses() != null && codeRow.usedCount() >= codeRow.maxUses()) {
            log.debug("Код использован максимальное число раз: отказ {}", INVALID_ACCESS_CODE);
            throw invalidCode();
        }

        SurveyCard template = loadTemplate(codeRow.templateId());

        if (template == null || template.archived()) {
            log.debug("Опрос по коду недоступен (шаблон архивный/отсутствует): отказ {}",
                    INVALID_ACCESS_CODE);
            throw invalidCode();
        }

        if (template.versionId() == null) {
            throw ApiErrors.conflict(ApiErrors.SURVEY_NOT_PUBLISHED);
        }

        /*
         * Код — ключ от закрытого опроса, а не универсальный ключ: опрос,
         * опубликованный как публичный, по коду не открывается (это был бы
         * второй, невидимый в интерфейсе путь доступа).
         */
        if (!SurveyAccessRules.acceptsPatientCode(AccessLevel.of(template.accessLevel()))) {
            log.warn("Опрос {} не закрытый (access_level={}): код доступа не принимается",
                    template.templateId(), template.accessLevel());
            throw ApiErrors.conflict(CODE_ONLY_FOR_CLOSED);
        }

        AssignmentResult result = ensureAssignment(patientId, template, accountId);

        if (result.created()) {
            int incremented = jdbc.update("""
                    UPDATE surveys.survey_access_codes
                       SET used_count = used_count + 1
                     WHERE id = ?
                       AND is_active = true
                       AND (max_uses IS NULL OR used_count < max_uses)
                    """, codeRow.id());

            if (incremented == 0) {
                // Параллельный ввод исчерпал лимит: назначение не создаём.
                // Для клиента это тот же недействительный код (аудит P2-1),
                // а не отдельный «код больше не действует».
                log.debug("Код исчерпан параллельным вводом: отказ {}", INVALID_ACCESS_CODE);
                throw invalidCode();
            }
        }

        return result;
    }

    /** Единый отказ по коду: 404 и текст {@link #INVALID_ACCESS_CODE}. */
    private static ApiException invalidCode() {
        return ApiErrors.notFound(INVALID_ACCESS_CODE);
    }

    // ── Назначение врачом ───────────────────────────────────────────

    /**
     * Назначение пациенту из кабинета и конструктора.
     *
     * Публичный опрос назначает любой врач, у которого пациент подтвердил
     * связь (миграция 44: иначе — {@code 403}, назначение было бы обходом
     * согласия). Закрытый — только его создатель или врач, получивший доступ
     * кодом (`clinician_survey_grants`); иначе `403`, и уровня «закрытый»
     * не существовало бы. Идемпотентно по паре «пациент + шаблон».
     */
    @Transactional
    public AssignmentResult assign(UUID accountId, UUID templateId, UUID patientId) {
        if (patientId == null) {
            throw ApiErrors.badRequest("Не указан пациент");
        }

        /*
         * Роль проверяем здесь, потому что этот же метод использует и
         * конструктор (/api/constructor/.../assign), куда иначе мог бы
         * обратиться любой аутентифицированный пациент.
         */
        accessGuard.requireCabinetRole(accountId);

        Boolean patientExists = jdbc.query(
                "SELECT 1 FROM users.users WHERE id = ?",
                rs -> rs.next() ? Boolean.TRUE : null,
                patientId
        );

        if (!Boolean.TRUE.equals(patientExists)) {
            throw ApiErrors.notFound(ApiErrors.PATIENT_NOT_FOUND);
        }

        /*
         * Согласие: назначение — это доступ к пациенту, поэтому до approve
         * оно закрыто тем же правилом, что карточка и прохождения. Проверка
         * после 404 «пациента нет»: по коду ответа клиент отличает опечатку
         * в id от «пациент не подтвердил».
         */
        patientLinks.requireAcceptedLink(accountId, patientId);

        SurveyCard template = loadTemplate(templateId);

        if (template == null || template.archived()) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND);
        }

        if (template.versionId() == null) {
            throw ApiErrors.conflict("Назначить можно только опубликованный опрос");
        }

        AccessLevel level = AccessLevel.of(template.accessLevel());
        boolean owner = accountId.equals(template.createdByAccountId());
        boolean granted = grants.hasGrant(accountId, template.templateId());

        if (!SurveyAccessRules.canAssign(level, owner, granted)) {
            log.warn("Аккаунт {} без доступа к закрытому опросу {}: назначение 403",
                    accountId, templateId);
            throw ApiErrors.forbidden(CLOSED_ASSIGN_FORBIDDEN);
        }

        return ensureAssignment(patientId, template, accountId);
    }

    // ── Пациент публикует свой опрос ────────────────────────────────

    /**
     * Закрытый опрос, опубликованный пациентом, назначается ему же.
     *
     * Продукт разрешает пациенту создавать закрытые опросы для личного
     * трекинга (публичные — только кабинет). Без назначения такой опрос не
     * увидит никто — даже автор (в поиске он виден только по коду, а кода у
     * автора ещё нет). Поэтому публикация сама создаёт пару «пациент +
     * шаблон» и сегодняшнее прохождение.
     *
     * Проверки роли врача здесь нет намеренно: assign защищает назначение
     * чужих опросов, а тут пациент назначает себе собственный шаблон
     * (владение проверяет ConstructorSurveyService перед публикацией).
     */
    @Transactional
    public AssignmentResult assignOwnSurveyToSelf(UUID accountId, UUID templateId) {
        UUID patientId = patientResolver.resolvePatientId(accountId);
        return assignInternal(patientId, templateId, accountId);
    }

    /**
     * Прямое назначение пациенту без проверки роли (только для собственного
     * шаблона): проверки шаблона, назначение и сегодняшнее прохождение.
     */
    private AssignmentResult assignInternal(UUID patientId, UUID templateId, UUID assignedBy) {
        SurveyCard template = loadTemplate(templateId);

        if (template == null || template.archived()) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND);
        }

        if (template.versionId() == null) {
            throw ApiErrors.conflict("Назначить можно только опубликованный опрос");
        }

        /*
         * Назначенный опрос должен сразу появиться в кабинете и у пациента,
         * а не после следующей синхронизации: ensureAssignment разворачивает
         * сегодняшнее прохождение генератором и делает это идемпотентно.
         */
        return ensureAssignment(patientId, template, assignedBy);
    }

    /**
     * Создаёт сегодняшнее прохождение по назначению, если его ещё нет.
     *
     * Зона — зона расписания самого назначения ({@code timezone_name}),
     * а не константа: назначение с зоной Pacific/Kiritimati проверяет
     * «сегодня» по своим суткам, иначе генератор и проверка дубля
     * расходились бы на день. Пустая/битая зона даёт зону расписания
     * по умолчанию с {@code WARN} ({@link ScheduleTime#zoneOrDefault}).
     */
    void ensureTodayInstance(UUID patientId, UUID templateId, UUID assignmentId) {
        ZoneId zone = scheduleTime.zoneOrDefault(readAssignmentTimezone(assignmentId));
        ensureTodayInstance(patientId, templateId, zone);
    }

    /**
     * То же для уже разрешённой зоны. Идемпотентно: если прохождение на
     * сегодня (по зоне) уже есть, генератор не вызывается вовсе; если
     * его нет — генератор создаёт недостающие и сам не плодит дубли
     * (уникальный индекс {@code (user_id, template_id, started_at)}).
     */
    void ensureTodayInstance(UUID patientId, UUID templateId, ZoneId zone) {

        LocalDate today = scheduleTime.today(zone);

        Integer existing = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM surveys.survey_instances
                         WHERE user_id = ?
                           AND template_id = ?
                           AND (started_at AT TIME ZONE ?)::date = ?
                        """,
                Integer.class,
                patientId,
                templateId,
                zone.getId(),
                today
        );

        if (existing == null || existing == 0) {
            instanceGenerator.generate(patientId, today, today);
        }
    }

    /** Зона активного расписания назначения; {@code null}, если строки нет. */
    private String readAssignmentTimezone(UUID assignmentId) {
        List<String> rows = jdbc.query("""
                        SELECT timezone_name
                          FROM surveys.survey_assignment_schedules
                         WHERE assignment_id = ? AND is_active = true
                         ORDER BY created_at
                         LIMIT 1
                        """,
                (rs, rowNum) -> rs.getString("timezone_name"),
                assignmentId
        );

        return rows.isEmpty() ? null : rows.get(0);
    }

    // ── Пациент убирает опрос из «Моих опросов» ─────────────────────

    /**
     * Пациент убирает опрос у себя ({@code DELETE /api/surveys/{templateId}/assignment}).
     *
     * <h2>Что именно гасится</h2>
     *
     * Назначение и его расписание помечаются неактивными
     * ({@code survey_assignments.is_active = false},
     * {@code survey_assignment_schedules.is_active = false}). Этого достаточно:
     *
     * <ul>
     *   <li>{@link SurveyInstanceGenerator} читает только активные назначения
     *       с активным расписанием, поэтому новые прохождения больше не
     *       создаются;</li>
     *   <li>«Мои опросы» ({@link PatientSurveyService#mine}) и флаг
     *       {@code taken} в каталоге считаются по активным назначениям —
     *       опрос из ленты исчезает;</li>
     *   <li>{@code POST /api/surveys/{id}/take} после удаления снова создаст
     *       назначение: частичный уникальный индекс занят только активной
     *       строкой.</li>
     * </ul>
     *
     * <h2>Что не удаляется</h2>
     *
     * Прохождения, снимки вопросов и ответы <b>остаются</b>: на
     * {@code survey_instances.assignment_id} стоит FK {@code ON DELETE
     * RESTRICT}, а история пациента и статистика врача не должны исчезать от
     * того, что пациент убрал карточку из списка. Поэтому DELETE — это
     * «скрыть из списка», а не «удалить данные».
     *
     * <h2>Коды ответа</h2>
     *
     * Идемпотентно: повторный вызов (и вызов для шаблона, который пациенту не
     * назначали) — успех без изменений. {@code 404} — только если самого
     * шаблона нет; чужой шаблон неотличим от несуществующего, поэтому для
     * пациента без назначения ответ тоже успешный.
     *
     * <h2>Событие для кабинета</h2>
     *
     * Настоящее изменение (было что гасить) пишет событие
     * {@code survey_removed} всем врачам, у кого пациент в «моих»
     * ({@link ClinicianHistoryService#recordSurveyRemoved}). Повторный
     * идемпотентный DELETE и шаблон без назначения события не создают:
     * лента не должна наполняться «отменами», которых не было. Запись
     * истории — побочное действие в отдельной транзакции, поэтому её сбой
     * не откатывает удаление.
     *
     * @param accountId  аккаунт пациента из токена;
     * @param templateId шаблон из пути
     * @throws org.backend.exception.ApiException 404 «Опрос не найден»
     */
    @Transactional
    public void removeOwnAssignment(UUID accountId, UUID templateId) {

        Optional<SurveyCard> card = surveyCards.findById(templateId);

        if (card.isEmpty()) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND);
        }

        UUID patientId = patientResolver.resolvePatientId(accountId);

        List<UUID> assignmentIds = jdbc.query("""
                        SELECT id
                          FROM surveys.survey_assignments
                         WHERE patient_id = ?
                           AND survey_template_id = ?
                           AND is_active = true
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                patientId,
                templateId
        );

        if (assignmentIds.isEmpty()) {
            return;
        }

        /*
         * Расписание гасим первым: генератор и «Мои опросы» смотрят на
         * пару «активное назначение + активное расписание», и второй
         * запрос не должен успеть увидеть назначение живым без расписания.
         * Оба UPDATE — по одному и тому же набору id, порядок внутри
         * транзакции не наблюдателен снаружи.
         */
        String in = placeholders(assignmentIds.size());

        jdbc.update(
                "UPDATE surveys.survey_assignment_schedules SET is_active = false"
                        + " WHERE assignment_id IN (" + in + ")",
                assignmentIds.toArray()
        );

        jdbc.update(
                "UPDATE surveys.survey_assignments SET is_active = false"
                        + " WHERE id IN (" + in + ")",
                assignmentIds.toArray()
        );

        log.info(
                "Пациент {} убрал опрос {} из «Моих опросов»: назначений погашено {}, "
                        + "история прохождений сохранена",
                patientId,
                templateId,
                assignmentIds.size()
        );

        /*
         * Событие — только после реального гашения: выше уже вернулись, если
         * гасить было нечего. Название опроса берём из карточки шаблона —
         * тем же значением, что пациент видел в «Моих опросах».
         */
        clinicianHistory.recordSurveyRemoved(patientId, templateId, card.get().title());
    }

    /** {@code IN (?,?,…)} для UPDATE по набору назначений. */
    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    // ── Общая часть ─────────────────────────────────────────────────

    private AssignmentResult ensureAssignment(UUID patientId, SurveyCard template, UUID assignedBy) {
        UUID existing = findActiveAssignment(patientId, template.templateId());

        if (existing != null) {
            /*
             * Назначение уже было: возвращаем его, но сначала применяем
             * расписание текущей опубликованной версии (перепубликация
             * могла изменить режим, время или зону), а потом досоздаём
             * сегодняшнее прохождение. Иначе повторный take (или
             * назначение врачом уже назначенного опроса) не показывал бы
             * карточку до следующего запроса списка — а карточка нужна
             * сразу. Операция идемпотентна.
             */
            applyPublishedSchedule(existing, template);
            ensureTodayInstance(patientId, template.templateId(), existing);

            return new AssignmentResult(
                    existing,
                    template.templateId(),
                    template.title(),
                    readSchedule(existing),
                    false
            );
        }

        UUID assignmentId = insertAssignment(patientId, template.templateId(), assignedBy);

        if (assignmentId == null) {
            /*
             * Гонка assign/take (двойной клик): уникальный частичный индекс
             * one_active_assignment_per_patient_template погасил вставку.
             * Перечитываем уже созданное назначение и возвращаем его как
             * существующее (created=false), а не 500.
             */
            UUID raced = findActiveAssignment(patientId, template.templateId());

            if (raced == null) {
                throw new IllegalStateException("Назначение не создано и не найдено");
            }

            ensureTodayInstance(patientId, template.templateId(), raced);

            return new AssignmentResult(
                    raced,
                    template.templateId(),
                    template.title(),
                    readSchedule(raced),
                    false
            );
        }

        writeSchedule(assignmentId, scheduleOf(template.versionId()));

        ensureTodayInstance(patientId, template.templateId(), assignmentId);

        return new AssignmentResult(
                assignmentId,
                template.templateId(),
                template.title(),
                readSchedule(assignmentId),
                true
        );
    }

    /**
     * Вставка назначения без падения на уникальном частичном индексе:
     * {@code ON CONFLICT DO NOTHING} + пустой {@code RETURNING} = «активное
     * назначение уже создано параллельным запросом». Ловить
     * {@code DuplicateKeyException} вместо ON CONFLICT нельзя: в PostgreSQL
     * сбой оператора обрывает транзакцию, и повторное чтение упало бы на
     * «current transaction is aborted».
     *
     * @return id нового назначения либо {@code null}, если его уже создали
     */
    private UUID insertAssignment(UUID patientId, UUID templateId, UUID assignedBy) {
        List<UUID> inserted = jdbc.query("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, assigned_by_account_id,
                             version_policy, starts_at, is_active)
                        VALUES (?, ?, ?, 'latest_published', now(), true)
                        ON CONFLICT DO NOTHING
                        RETURNING id
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                patientId,
                templateId,
                assignedBy
        );

        return inserted.isEmpty() ? null : inserted.get(0);
    }

    /**
     * Расписание активного назначения по текущей опубликованной версии.
     * Применяется на повторном take/assign: раньше ensureAssignment
     * расписание не обновлял вообще, поэтому изменённое (переопубликованное)
     * расписание не доходило до пациента никогда. Строка расписания
     * обновляется на месте — иначе чтение ({@code ORDER BY created_at})
     * возвращало бы старую строку.
     */
    private void applyPublishedSchedule(UUID assignmentId, SurveyCard template) {
        Schedule published = scheduleOf(template.versionId());

        /*
         * Строки расписания нет вовсе (старое назначение) — пишем её, даже
         * если режим совпал с «по умолчанию»: без расписания генератор
         * назначение не видит и прохождений не создаёт.
         */
        if (findActiveScheduleId(assignmentId) != null
                && !scheduleDiffers(published, readSchedule(assignmentId))) {
            return;
        }

        writeSchedule(assignmentId, published);
    }

    /**
     * Отличается ли расписание опубликованной версии от того, что лежит в
     * БД ({@link #readSchedule}). Сравниваются только те ключи, которые
     * реально пишутся и показываются: лишняя перезапись расписания на
     * каждом take не нужна.
     */
    static boolean scheduleDiffers(Schedule schedule, Map<String, Object> current) {

        if (!schedule.frequencyType().equals(current.get("mode"))
                || !schedule.time().equals(current.get("time"))
                || !schedule.timezone().equals(current.get("timezone"))) {
            return true;
        }

        return switch (schedule.frequencyType()) {
            case "weekly", "weekdays" -> {
                // В БД ISO (Пн=1), в модели конструктора 0–6 (Пн=0).
                List<Integer> days = new ArrayList<>();
                for (Integer value : schedule.weekdays() == null ? List.<Integer>of() : schedule.weekdays()) {
                    days.add(value - 1);
                }
                yield !days.equals(current.getOrDefault("days", List.of()));
            }
            case "monthly" -> !Objects.equals(schedule.monthDay(), current.get("monthDay"));
            case "times" -> !schedule.times().equals(current.getOrDefault("times", List.of()));
            default -> false;
        };
    }

    private UUID findActiveAssignment(UUID patientId, UUID templateId) {
        List<UUID> ids = jdbc.query("""
                        SELECT id FROM surveys.survey_assignments
                         WHERE patient_id = ? AND survey_template_id = ? AND is_active = true
                         ORDER BY created_at
                         LIMIT 1
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                patientId,
                templateId
        );

        return ids.isEmpty() ? null : ids.get(0);
    }

    /**
     * Карточка шаблона из вьюхи (миграция 27): архивность и «есть ли
     * опубликованная версия» — её поля, поэтому прежнее поведение
     * сохраняется один в один, включая {@code null} для «нет версии».
     */
    private SurveyCard loadTemplate(UUID templateId) {
        return surveyCards.findById(templateId).orElse(null);
    }

    /** Код под блокировкой строки: параллельный ввод не должен дважды списать лимит. */
    private CodeRow loadCode(String code) {
        List<CodeRow> rows = jdbc.query("""
                        SELECT id, survey_template_id, is_active, expires_at, max_uses, used_count
                          FROM surveys.survey_access_codes
                         WHERE code = ?
                         FOR UPDATE
                        """,
                (rs, rowNum) -> new CodeRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("survey_template_id", UUID.class),
                        rs.getBoolean("is_active"),
                        rs.getObject("expires_at", OffsetDateTime.class),
                        rs.getObject("max_uses", Integer.class),
                        rs.getInt("used_count")
                ),
                code
        );

        return rows.isEmpty() ? null : rows.get(0);
    }

    // ── Расписание ──────────────────────────────────────────────────

    /**
     * Маппинг meta.schedule конструктора в survey_assignment_schedules:
     * daily/weekly/monthly/times; дни конструктора 0–6 (Пн=0),
     * в БД — ISO 1–7.
     *
     * «Свой вариант» (custom) и неизвестный режим новых назначений не
     * создают: генератор по ним прохождений не делает, поэтому пациент
     * видел «назначено» и пустой список. Теперь это {@code 409} с
     * понятным текстом (см. {@link #requireSupportedMode(String)}).
     * Уже существующие назначения с frequency_type='custom' читаются как
     * раньше — их расписание возвращает {@link #readSchedule(UUID)}.
     */
    private Schedule scheduleOf(UUID versionId) {
        JsonNode schedule = scheduleNodeOf(versionId);

        if (schedule == null || !schedule.isObject()) {
            return new Schedule("daily", DEFAULT_TIME, defaultTimezone(), List.of(), null, null, "{}");
        }

        return scheduleFrom(schedule);
    }

    /**
     * Проверка режима расписания опубликованной версии без создания
     * назначения: публикация черновика должна отказать тем же {@code 409},
     * что и назначение, иначе пациент получает опрос, который никогда
     * не сработает.
     */
    public void requireSupportedVersionSchedule(UUID versionId) {
        JsonNode schedule = scheduleNodeOf(versionId);

        if (schedule == null || !schedule.isObject()) {
            return;
        }

        requireSupportedMode(text(schedule, "mode"));
    }

    /** {@code meta.schedule} из definition версии; {@code null}, если его нет или JSON битый. */
    private JsonNode scheduleNodeOf(UUID versionId) {
        String definition = jdbc.query(
                "SELECT definition::text FROM surveys.survey_template_versions WHERE id = ?",
                rs -> rs.next() ? rs.getString(1) : null,
                versionId
        );

        if (definition == null || definition.isBlank()) {
            return null;
        }

        try {
            JsonNode root = mapper.readTree(definition);
            return root.isObject() ? root.path("meta").path("schedule") : null;
        } catch (IOException e) {
            // Битый definition не должен мешать выдать опрос: берём daily 09:00.
            return null;
        }
    }

    /**
     * Режим расписания, которому соответствует генератор прохождений.
     * {@code mode = null} — это daily (поле не задано в определении).
     * custom и неизвестный режим — {@code 409}: молча превращать их в
     * daily значит подменять расписание, а сохранять как есть — выдавать
     * пациенту опрос, который никогда не сработает.
     */
    static void requireSupportedMode(String mode) {
        if (mode == null) {
            return;
        }

        if (!SUPPORTED_MODES.contains(mode.trim().toLowerCase(Locale.ROOT))) {
            throw ApiErrors.conflict(UNSUPPORTED_MODE_MESSAGE);
        }
    }

    /**
     * {@code meta.schedule} → строка расписания. Отделено от чтения БД,
     * чтобы маппинг режимов (включая исторический {@code weekdays})
     * проверялся unit-тестом: молчаливое превращение режима в daily —
     * это подмена расписания.
     */
    Schedule scheduleFrom(JsonNode schedule) {

        String time = normalizeTime(text(schedule, "time"));
        String timezone = resolveTimezone(text(schedule, "timezone"));
        String mode = text(schedule, "mode");

        requireSupportedMode(mode);

        if (mode == null) {
            return new Schedule("daily", time, timezone, List.of(), null, null, "{}");
        }

        return switch (mode.toLowerCase(Locale.ROOT)) {
            case "daily" -> new Schedule("daily", time, timezone, List.of(), null, null, "{}");
            case "weekly", "weekdays" -> {
                /*
                 * weekdays — историческое значение реестра
                 * surveys.schedule_modes («По будням»): дни маппятся так
                 * же, как у weekly (0–6 конструктора → ISO 1–7), а
                 * пустой массив дней генератор трактует как Пн–Пт.
                 */
                List<Integer> weekdays = weekdaysOf(schedule.path("days"));

                yield new Schedule(
                        mode.toLowerCase(Locale.ROOT),
                        time,
                        timezone,
                        List.of(),
                        weekdays.isEmpty() ? null : weekdays,
                        null,
                        "{}"
                );
            }
            case "monthly" -> {
                int monthDay = schedule.path("monthDay").asInt(1);
                monthDay = Math.max(1, Math.min(31, monthDay));
                yield new Schedule("monthly", time, timezone, List.of(), null, monthDay, "{}");
            }
            case "times" -> {
                /*
                 * Несколько прохождений в день. Если список времён пуст
                 * или в нём мусор — остаётся одно время (meta.schedule.time),
                 * чтобы назначение никогда не получилось «без расписания».
                 */
                List<String> times = normalizeTimes(schedule.path("times"), time);
                yield new Schedule("times", times.get(0), timezone, times, null, null, "{}");
            }
            default -> throw new IllegalStateException(
                    "Непроверенный режим расписания: " + mode
            );
        };
    }

    /** Дни недели конструктора (0–6, Пн=0) → ISO (1–7), без дублей и мусора. */
    private static List<Integer> weekdaysOf(JsonNode days) {
        List<Integer> weekdays = new ArrayList<>();

        if (days == null || !days.isArray()) {
            return weekdays;
        }

        for (JsonNode day : days) {
            int value = day.asInt(-1);
            if (value >= 0 && value <= 6 && !weekdays.contains(value + 1)) {
                weekdays.add(value + 1);
            }
        }

        return weekdays;
    }

    /** Зона расписания по умолчанию строкой: так она уходит в БД и в ответ. */
    private String defaultTimezone() {
        return scheduleTime.zone().getId();
    }

    /**
     * Запись расписания назначения. Если активная строка расписания уже
     * есть, она обновляется на месте ({@code id} и {@code created_at}
     * сохраняются): вставка второй строки оставила бы старую активной, а
     * чтение ({@code ORDER BY created_at}) возвращало бы именно её.
     *
     * custom и неизвестный режим сюда не попадают — 409 на уровне
     * {@link #scheduleFrom(JsonNode)} и {@link #requireSupportedMode(String)}.
     */
    private void writeSchedule(UUID assignmentId, Schedule schedule) {
        requireSupportedMode(schedule.frequencyType());

        UUID existingScheduleId = findActiveScheduleId(assignmentId);

        if (existingScheduleId != null) {
            jdbc.update("""
                            UPDATE surveys.survey_assignment_schedules
                               SET frequency_type = ?, time_of_day = ?::time, timezone_name = ?,
                                   weekdays = ?::smallint[], month_day = ?,
                                   custom_config_jsonb = ?::jsonb
                             WHERE id = ?
                            """,
                    schedule.frequencyType(),
                    schedule.time(),
                    schedule.timezone(),
                    schedule.weekdays() == null ? null : toPgSmallintArray(schedule.weekdays()),
                    schedule.monthDay(),
                    schedule.customJson(),
                    existingScheduleId
            );

            replaceScheduleTimes(existingScheduleId, schedule);

            return;
        }

        UUID scheduleId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignment_schedules
                            (assignment_id, frequency_type, time_of_day, timezone_name,
                             weekdays, month_day, custom_config_jsonb, is_active, extra)
                        VALUES (?, ?, ?::time, ?, ?::smallint[], ?, ?::jsonb, true, '{}'::jsonb)
                        RETURNING id
                        """,
                UUID.class,
                assignmentId,
                schedule.frequencyType(),
                schedule.time(),
                schedule.timezone(),
                schedule.weekdays() == null ? null : toPgSmallintArray(schedule.weekdays()),
                schedule.monthDay(),
                schedule.customJson()
        );

        writeScheduleTimes(scheduleId, schedule);
    }

    /** Активная строка расписания назначения; {@code null}, если её ещё нет. */
    private UUID findActiveScheduleId(UUID assignmentId) {
        List<UUID> ids = jdbc.query("""
                        SELECT id
                          FROM surveys.survey_assignment_schedules
                         WHERE assignment_id = ? AND is_active = true
                         ORDER BY created_at
                         LIMIT 1
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                assignmentId
        );

        return ids.isEmpty() ? null : ids.get(0);
    }

    /**
     * Времена режима times при обновлении расписания: набор заменяется
     * целиком. Иначе смена режима (times → daily) оставила бы висеть
     * строки времён, а повторный take с теми же временами — дубли.
     * Порядок и первое время в time_of_day восстанавливает триггер
     * trg_schedule_times_sync.
     */
    private void replaceScheduleTimes(UUID scheduleId, Schedule schedule) {
        jdbc.update("DELETE FROM surveys.survey_schedule_times WHERE schedule_id = ?", scheduleId);
        writeScheduleTimes(scheduleId, schedule);
    }

    /**
     * Времена режима times — дочерние строки survey_schedule_times.
     * time_of_day в самом расписании пересчитывает триггер
     * trg_schedule_times_sync: он держит его равным первому времени.
     */
    private void writeScheduleTimes(UUID scheduleId, Schedule schedule) {
        if (!"times".equals(schedule.frequencyType()) || schedule.times().isEmpty()) {
            return;
        }

        int order = 0;

        for (String time : schedule.times()) {
            jdbc.update("""
                            INSERT INTO surveys.survey_schedule_times
                                (schedule_id, time_of_day, order_number)
                            VALUES (?, ?::time, ?)
                            ON CONFLICT (schedule_id, time_of_day) DO NOTHING
                            """,
                    scheduleId,
                    time,
                    order++
            );
        }
    }

    /** Расписание из БД в модели конструктора: удобно и врачу, и мобильному клиенту. */
    private Map<String, Object> readSchedule(UUID assignmentId) {
        List<ScheduleRow> rows = jdbc.query("""
                        SELECT id, frequency_type, time_of_day, timezone_name,
                               weekdays, month_day, custom_config_jsonb::text AS custom
                          FROM surveys.survey_assignment_schedules
                         WHERE assignment_id = ? AND is_active = true
                         ORDER BY created_at
                         LIMIT 1
                        """,
                (rs, rowNum) -> {
                    LocalTime time = rs.getObject("time_of_day", LocalTime.class);
                    String zone = rs.getString("timezone_name");

                    return new ScheduleRow(
                            rs.getObject("id", UUID.class),
                            rs.getString("frequency_type"),
                            time == null ? DEFAULT_TIME : time.format(TIME_FORMAT),
                            scheduleTime.zoneOrDefault(zone).getId(),
                            readWeekdays(rs.getArray("weekdays")),
                            rs.getObject("month_day", Integer.class),
                            rs.getString("custom")
                    );
                },
                assignmentId
        );

        if (rows.isEmpty()) {
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("mode", "daily");
            fallback.put("time", DEFAULT_TIME);
            fallback.put("timezone", defaultTimezone());
            return fallback;
        }

        ScheduleRow row = rows.get(0);
        Map<String, Object> schedule = new LinkedHashMap<>();
        schedule.put("mode", row.frequencyType());
        schedule.put("time", row.time());
        schedule.put("timezone", row.timezone());

        if ("weekly".equals(row.frequencyType()) || "weekdays".equals(row.frequencyType())) {
            // В БД ISO (Пн=1), в модели конструктора 0–6 (Пн=0).
            List<Integer> days = new ArrayList<>();
            for (Integer value : row.weekdays()) {
                days.add(value - 1);
            }
            schedule.put("days", days);
        }

        if ("monthly".equals(row.frequencyType()) && row.monthDay() != null) {
            schedule.put("monthDay", row.monthDay());
        }

        if ("times".equals(row.frequencyType())) {
            List<String> times = readScheduleTimes(row.id());

            if (!times.isEmpty()) {
                schedule.put("times", times);
                schedule.put("time", times.get(0));
            }
        }

        if ("custom".equals(row.frequencyType())) {
            schedule.put("custom", customText(row.customJson()));
        }

        return schedule;
    }

    /** Времена режима times в порядке показа: order_number, затем время. */
    private List<String> readScheduleTimes(UUID scheduleId) {
        return jdbc.query("""
                        SELECT time_of_day
                          FROM surveys.survey_schedule_times
                         WHERE schedule_id = ?
                         ORDER BY order_number, time_of_day
                        """,
                (rs, rowNum) -> {
                    LocalTime time = rs.getObject("time_of_day", LocalTime.class);
                    return time == null ? null : time.format(TIME_FORMAT);
                },
                scheduleId
        ).stream().filter(java.util.Objects::nonNull).toList();
    }

    private static List<Integer> readWeekdays(Array array) {
        List<Integer> days = new ArrayList<>();

        if (array == null) {
            return days;
        }

        try {
            for (Object value : (Object[]) array.getArray()) {
                if (value instanceof Number number) {
                    days.add(number.intValue());
                }
            }
        } catch (SQLException | RuntimeException e) {
            // Битая колонка дней не должна ломать ответ пациенту.
            days.clear();
        }

        return days;
    }

    private String customText(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }

        try {
            JsonNode node = mapper.readTree(json);
            JsonNode text = node.path("text");
            return text.isMissingNode() || text.isNull() ? null : text.asText(null);
        } catch (IOException e) {
            return null;
        }
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Нормализация кода: убрать пробелы/дефисы, верхний регистр. */
    public static String normalizeAccessCode(String raw) {
        return raw == null ? "" : raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static String normalizeTime(String raw) {
        String normalized = normalizeTimeOrNull(raw);
        return normalized == null ? DEFAULT_TIME : normalized;
    }

    /** «09:00» либо null, если строка не время (пустая, «25:00», мусор). */
    private static String normalizeTimeOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }

        try {
            return LocalTime.parse(raw.trim()).format(TIME_FORMAT);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Список времён режима times: только валидные, без дублей, по
     * возрастанию, не больше {@link #MAX_TIMES}. Пустой список
     * заменяется одним временем из {@code meta.schedule.time}.
     */
    private static List<String> normalizeTimes(JsonNode values, String fallbackTime) {
        List<String> times = new ArrayList<>();

        if (values != null && values.isArray()) {
            for (JsonNode value : values) {
                String normalized = normalizeTimeOrNull(value.asText(""));

                if (normalized != null && !times.contains(normalized)) {
                    times.add(normalized);
                }
            }
        }

        if (times.isEmpty()) {
            times.add(normalizeTime(fallbackTime));
        }

        Collections.sort(times);

        return times.size() > MAX_TIMES
                ? new ArrayList<>(times.subList(0, MAX_TIMES))
                : times;
    }

    /**
     * Валидная IANA-зона из meta.schedule.timezone; пустое или битое
     * значение заменяется зоной расписания по умолчанию
     * ({@link ScheduleTime#zoneOrDefault}, {@code WARN} — без молчаливого UTC).
     */
    private String resolveTimezone(String name) {
        return scheduleTime.zoneOrDefault(name).getId();
    }

    private static String toPgSmallintArray(List<Integer> values) {
        StringBuilder builder = new StringBuilder("{");

        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(values.get(i));
        }

        return builder.append('}').toString();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.path(field);

        if (value == null || value.isMissingNode() || value.isNull()) {
            return null;
        }

        String text = value.asText("").trim();
        return text.isEmpty() ? null : text;
    }

    private record CodeRow(
            UUID id,
            UUID templateId,
            boolean active,
            OffsetDateTime expiresAt,
            Integer maxUses,
            int usedCount
    ) {
    }

    record Schedule(
            String frequencyType,
            String time,
            String timezone,
            List<String> times,
            List<Integer> weekdays,
            Integer monthDay,
            String customJson
    ) {
    }

    /** Строка survey_assignment_schedules в том виде, в каком её отдаём наружу. */
    private record ScheduleRow(
            UUID id,
            String frequencyType,
            String time,
            String timezone,
            List<Integer> weekdays,
            Integer monthDay,
            String customJson
    ) {
    }

    /** Результат плюс признак: назначение создано этим вызовом или уже было. */
    public record AssignmentResult(
            UUID assignmentId,
            UUID templateId,
            String title,
            Map<String, Object> schedule,
            boolean created
    ) {
        public AssignmentResultDto toDto() {
            return new AssignmentResultDto(assignmentId, templateId, title, schedule);
        }
    }
}
