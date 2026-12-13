package org.backend.service;

import org.backend.exception.ApiErrors;
import org.backend.model.enums.AccessLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Единая точка политик доступа к опросам и к кабинету врача (волны 1–2a
 * рефакторинга, {@code docs/backend-refactor-plan.md}).
 *
 * Здесь собраны проверки, которые раньше были размазаны по сервисам:
 * <ul>
 *   <li>владение шаблоном — одна SQL-выборка владельца вместо копий в
 *       {@link ConstructorSurveyService} и {@link KbDocumentService};</li>
 *   <li>роль кабинета и роль {@code admin} — делегируются в
 *       {@link ClinicianAccess}, который остаётся источником SQL по
 *       {@code users.account_roles} (второй список ролей не заводим);</li>
 *   <li>«свой аккаунт» ({@link #requireSameAccount}) — вместо пяти копий
 *       проверки в контроллерах.</li>
 * </ul>
 *
 * Тексты и коды ответов — часть контракта клиента, поэтому они сохранены
 * дословно: 404 «Опрос не найден», 403 «У опроса нет владельца…», 403
 * «Чужой опрос». Слой базы знаний исторически отвечает на чужой объект
 * {@code 404}, а не {@code 403} (чтобы по коду ответа нельзя было перебирать
 * идентификаторы) — для него отдельный метод
 * {@link #requireSurveyOwnerOrNotFound(UUID, UUID, String)}, а не общий
 * «унифицированный» код. Это осознанная разница, а не недоделка: менять её
 * значило бы менять ответ клиенту.
 */
@Component
public class SurveyAccessGuard {

    private static final Logger log = LoggerFactory.getLogger(SurveyAccessGuard.class);

    /** 403: шаблон есть, но владелец обнулён ({@code ON DELETE SET NULL}). */
    static final String NO_OWNER = ApiErrors.SURVEY_NO_OWNER;

    /** 403: шаблон принадлежит другому аккаунту. */
    static final String FOREIGN_SURVEY = ApiErrors.FOREIGN_SURVEY;

    /** 404: строки шаблона нет. */
    static final String SURVEY_NOT_FOUND = ApiErrors.SURVEY_NOT_FOUND;

    private final JdbcTemplate jdbc;
    private final ClinicianAccess clinicianAccess;

    public SurveyAccessGuard(JdbcTemplate jdbc, ClinicianAccess clinicianAccess) {
        this.jdbc = jdbc;
        this.clinicianAccess = clinicianAccess;
    }

    // ── Роли кабинета ───────────────────────────────────────────────

    /**
     * 403 «Нет доступа: у аккаунта нет роли врача», если у аккаунта нет ни
     * одной роли кабинета (clinician / survey_architect / admin).
     *
     * Проверка делегируется в {@link ClinicianAccess#requireClinician}:
     * публичный контракт этого метода не меняется, но точка входа у слоёв
     * теперь одна — guard.
     */
    public void requireCabinetRole(UUID accountId) {
        clinicianAccess.requireClinician(accountId);
    }

    /** true — у аккаунта есть хотя бы одна роль кабинета. */
    public boolean hasCabinetRole(UUID accountId) {
        return clinicianAccess.hasCabinetRole(accountId);
    }

    /**
     * 403 «Нет доступа: у аккаунта нет роли врача», если у аккаунта нет ни
     * роли кабинета, ни роли {@code superadmin}.
     *
     * <p>Единая точка входа для витрин {@code /api/analytics/**} (динамика
     * ответов, ИИ-разбор опроса). Проверка делегируется в
     * {@link ClinicianAccess#requireAnalyticsRole}: второй список ролей в
     * проекте не заводится, а сама политика «кто видит аналитику»
     * задокументирована там же.
     */
    public void requireAnalyticsRole(UUID accountId) {
        clinicianAccess.requireAnalyticsRole(accountId);
    }

    /**
     * 403 «…подтверждать права на документы может только администратор».
     *
     * Роль {@code admin} — отдельное право, не подмножество «врача»:
     * делегируется в {@link ClinicianAccess#requireAdmin}, второй проверки
     * роли в проекте нет.
     */
    public void requireAdmin(UUID accountId) {
        clinicianAccess.requireAdmin(accountId);
    }

    // ── Пациент в кабинете врача ────────────────────────────────────

    /**
     * Доступ к <b>одному пациенту</b> — для витрин, где данные уже не
     * агрегированы по всем респондентам, а принадлежат конкретному человеку
     * (ИИ-разбор по пациенту,
     * {@code POST /api/analytics/surveys/{id}/ai-analysis?patientId=…} и
     * {@code POST /api/analytics/patients/{patientId}/ai-analysis}).
     *
     * <h2>Почему отдельная проверка</h2>
     *
     * Роль кабинета ({@link #requireAnalyticsRole}) отвечает на вопрос «это
     * врач?», но не на «это его пациент?». Общая аналитика опроса обезличена и
     * показывает только счётчики, а разбор по пациенту отдаёт врачу его
     * возраст, заболевания и динамику ответов — это уже данные конкретного
     * человека. Поэтому пациент обязан быть <b>доступен этому врачу</b>.
     *
     * <h2>Что считается доступом (с миграции 44)</h2>
     *
     * <ol>
     *   <li>роль {@code superadmin} — видит платформу целиком (та же политика,
     *       что у {@link ClinicianAccess#hasAnalyticsRole});</li>
     *   <li>у врача есть <b>подтверждённая пациентом</b> связь
     *       ({@code users.clinician_patients.status = 'accepted'}).</li>
     * </ol>
     *
     * <p><b>Что перестало считаться доступом:</b> до миграции 44 пациента
     * открывали ещё назначение опроса этим врачом и прохождение по такому
     * назначению. С моделью согласия это стало обходом: врач назначал опрос и
     * получал разбор пациента, который запрос не подтверждал. Теперь ни
     * назначение, ни прохождение доступа не дают — только {@code accepted}, и
     * назначить опрос неподтверждённому пациенту тоже нельзя
     * ({@link AssignmentService#assign} отвечает {@code 403}).
     *
     * <p>Скрытые этим врачом пациенты ({@code clinician_hidden_patients},
     * deprecated) доступ не отнимают: скрытие — настройка отображения списка,
     * а не запрет на данные; отзывать доступ должно удаление пары из «моих»
     * или {@code DELETE /api/patients/doctors/{id}} на стороне пациента.
     *
     * <p>Коды: {@code 404 «Пациент не найден»} — такого {@code users.users.id}
     * нет; {@code 403 «Чужой пациент»} — пациент есть, но связи с этим врачом
     * нет или она не подтверждена. Разные коды намеренно: по ним клиент
     * отличает опечатку в id от чужого кабинета.
     *
     * @param accountId аккаунт из токена;
     * @param patientId {@code users.users.id} из параметра запроса; {@code null}
     *                  — проверка не нужна (разбор по всем пациентам)
     * @throws org.backend.exception.ApiException 404 — пациента нет,
     *                                            403 — пациент чужой
     */
    public void requirePatientAccess(UUID accountId, UUID patientId) {

        if (patientId == null) {
            return;
        }

        if (!patientExists(patientId)) {
            throw ApiErrors.notFound(ApiErrors.PATIENT_NOT_FOUND);
        }

        if (clinicianAccess.hasRole(accountId, ClinicianAccess.SUPERADMIN)) {
            return;
        }

        if (!hasPatientAccess(accountId, patientId)) {
            log.warn("Аккаунт {} запросил разбор чужого пациента {}: 403", accountId, patientId);
            throw ApiErrors.forbidden(ApiErrors.FOREIGN_PATIENT);
        }
    }

    /** true — такой пациент есть в {@code users.users}. */
    private boolean patientExists(UUID patientId) {

        Integer found = jdbc.queryForObject(
                "SELECT count(*) FROM users.users WHERE id = ?",
                Integer.class,
                patientId
        );

        return found != null && found > 0;
    }

    /**
     * true — пациент доступен врачу, потому что он <b>подтвердил</b> связь
     * ({@code users.clinician_patients.status = 'accepted'}, миграция 44).
     *
     * <p>Единственное условие — согласие пациента. До миграции 44 доступ
     * открывали ещё назначение опроса этим врачом и прохождение по такому
     * назначению; с моделью согласия это стало обходом, поэтому условие
     * сужено осознанно — см. javadoc {@link #requirePatientAccess}.
     */
    private boolean hasPatientAccess(UUID accountId, UUID patientId) {

        Integer found = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM users.clinician_patients cp
                         WHERE cp.clinician_account_id = ?
                           AND cp.patient_id = ?
                           AND cp.status = 'accepted'
                        """,
                Integer.class,
                accountId,
                patientId
        );

        return found != null && found > 0;
    }

    // ── Свой аккаунт ────────────────────────────────────────────────

    /**
     * 403 «Чужой аккаунт», если запрос адресован не тому аккаунту, чей токен
     * предъявлен.
     *
     * <p>Раньше эта проверка была скопирована в пяти контроллерах
     * ({@code SurveyController}, {@code StatisticsController},
     * {@code ProfileController}, {@code MessageController},
     * {@code AuthController} — дважды). Семантика одинаковая и сохранена:
     * {@code requestedAccountId == null} — пропустить (легаси-параметр
     * {@code userId} не обязателен: пациент и так берётся из токена), иначе
     * идентификаторы обязаны совпадать.
     *
     * @param tokenAccountId     аккаунт из токена ({@code accountId} запроса);
     * @param requestedAccountId аккаунт из пути/параметра; {@code null} — не
     *                           проверять
     */
    public void requireSameAccount(UUID tokenAccountId, UUID requestedAccountId) {
        if (requestedAccountId != null && !requestedAccountId.equals(tokenAccountId)) {
            throw ApiErrors.forbidden(ApiErrors.FOREIGN_ACCOUNT);
        }
    }

    // ── Уровень доступа шаблона ─────────────────────────────────────

    /**
     * Уровень доступа, который реально пишется в шаблон при создании,
     * сохранении черновика и копировании: одна политика для {@code createDraft},
     * {@code saveDraft} и {@code copy}.
     *
     * <p>Публичный опрос виден всем пациентам, поэтому аккаунт без роли
     * кабинета получает {@code 403}, а не молчаливое понижение уровня: иначе
     * пациент сохранял бы черновик со значением, которое ему всё равно
     * недоступно, и узнавал бы об отказе только на публикации. Закрытые
     * опросы пациенту доступны — это его личный трекинг.
     *
     * <p>Раньше это правило жило в {@code ConstructorSurveyService}; после
     * распила сервиса ({@code docs/backend-refactor-plan.md}, §2.8) его
     * используют и запись черновика, и публикация — guard уже единая точка
     * политик доступа к опросам, поэтому второй копии проверки роли нет.
     * Тексты и коды ответов прежние: 403 {@link ApiErrors#SURVEY_PUBLIC_FORBIDDEN}.
     */
    public String accessLevelForSave(UUID accountId, String requested) {
        String access = resolveAccessLevel(requested);

        if (AccessLevel.PUBLIC.code().equals(access) && !hasCabinetRole(accountId)) {
            log.warn("Аккаунт {} без роли кабинета запросил публичный опрос: 403", accountId);
            throw ApiErrors.forbidden(ApiErrors.SURVEY_PUBLIC_FORBIDDEN);
        }

        return access;
    }

    /**
     * Уровень доступа из {@code meta.access} конструктора.
     *
     * Поддерживаются два уровня ({@link AccessLevel}): public и closed.
     * Раньше «не задано» становилось {@code all}, то есть публичным
     * каталогом; теперь безопасный дефолт — закрытый. Legacy-значения
     * нормализуются: {@code all} → public (он и был каталогом), остальные
     * ({@code assigned}, {@code link}, {@code private}, {@code organization},
     * {@code groups}) → closed — ровно так миграция 23 переписала старые
     * шаблоны, поэтому сохранение старого опроса не меняет его видимость.
     */
    private String resolveAccessLevel(String access) {
        String raw = access == null ? null : access.trim().toLowerCase(Locale.ROOT);

        if (raw == null || raw.isEmpty()) {
            log.warn("meta.access не задан: сохраняю уровень доступа {}", AccessLevel.DEFAULT.code());
            return AccessLevel.DEFAULT.code();
        }

        Optional<AccessLevel> level = AccessLevel.parse(raw);

        if (level.isPresent()) {
            return level.get().code();
        }

        if ("all".equals(raw)) {
            log.warn("Уровень доступа 'all' не поддерживается с v176 (legacy): сохраняю {}",
                    AccessLevel.PUBLIC.code());
            return AccessLevel.PUBLIC.code();
        }

        if (AccessLevel.isLegacyCode(raw)) {
            log.warn("Уровень доступа '{}' не поддерживается с v176 (legacy): сохраняю {}",
                    raw, AccessLevel.DEFAULT.code());
        } else {
            log.warn("Уровень доступа '{}' неизвестен: сохраняю {}", raw, AccessLevel.DEFAULT.code());
        }

        return AccessLevel.DEFAULT.code();
    }

    // ── Владение шаблоном ───────────────────────────────────────────

    /**
     * Владение шаблоном для конструктора и базы знаний: чужой опрос нельзя
     * открыть, править, публиковать и раздавать.
     *
     * Коды и тексты — контракт:
     * <ul>
     *   <li>404 «Опрос не найден» — строки шаблона нет;</li>
     *   <li>403 {@link #NO_OWNER} — владелец обнулён (аккаунт автора удалён),
     *       редактирование только через администратора;</li>
     *   <li>403 {@link #FOREIGN_SURVEY} — шаблон принадлежит другому.</li>
     * </ul>
     */
    public void requireSurveyOwner(UUID accountId, UUID templateId) {
        List<UUID> owners = ownersOf(templateId);

        if (owners.isEmpty()) {
            throw ApiErrors.notFound(SURVEY_NOT_FOUND);
        }

        UUID owner = owners.get(0);

        // Владелец обнуляется штатно: created_by_account_id_fkey — ON DELETE
        // SET NULL, то есть после удаления аккаунта автора шаблон остаётся
        // в базе «ничьим». Раньше здесь было разрешение для «импортированных»
        // шаблонов — это и была дыра F-04, поэтому «ничей» опрос закрыт.
        if (owner == null) {
            throw ApiErrors.forbidden(NO_OWNER);
        }

        if (!owner.equals(accountId)) {
            throw ApiErrors.forbidden(FOREIGN_SURVEY);
        }
    }

    /**
     * Владение шаблоном для слоя, где чужой объект неотличим от
     * несуществующего: чужой, «ничей» и отсутствующий шаблон дают
     * {@code 404} с текстом вызывающего (в базе знаний — «Документ не найден»).
     *
     * Отдельный метод, а не флаг «унифицировать на 403»: код 404 здесь —
     * сознательный контракт {@code /api/kb/**} (нельзя перебирать чужие
     * идентификаторы по коду ответа). Текст передаёт вызывающий, потому что
     * для клиента объект — документ, а не шаблон.
     */
    public void requireSurveyOwnerOrNotFound(UUID accountId, UUID templateId, String notFoundMessage) {
        List<UUID> owners = ownersOf(templateId);

        if (owners.isEmpty()) {
            throw ApiErrors.notFound(notFoundMessage);
        }

        UUID owner = owners.get(0);

        if (owner == null || !owner.equals(accountId)) {
            throw ApiErrors.notFound(notFoundMessage);
        }
    }

    /**
     * Документ базы знаний вместе с владельцем его опроса — один JOIN вместо
     * двух запросов «найти документ» + «проверить владельца» (§2.8 плана).
     *
     * <p>Коды и тексты те же, что у {@link #requireSurveyOwnerOrNotFound}:
     * отсутствующий, чужой и «ничей» документ неразличимы — 404 с текстом
     * вызывающего (в базе знаний — {@link ApiErrors#DOCUMENT_NOT_FOUND}).
     * Здесь же возвращается {@code storage_key}, чтобы удаление не делало
     * третий запрос за тем же документом.
     *
     * <p>JOIN внутренний: документ без шаблона или с несуществующим шаблоном
     * для клиента неотличим от несуществующего (раньше это давали две
     * последовательные проверки, теперь — отсутствие строки JOIN).
     */
    public KbDocumentOwner requireDocumentOwnerOrNotFound(
            UUID accountId,
            UUID documentId,
            String notFoundMessage
    ) {
        List<KbDocumentOwner> rows = jdbc.query("""
                        SELECT d.id AS document_id, d.storage_key, t.created_by_account_id
                          FROM helper.kb_documents d
                          JOIN surveys.survey_templates t ON t.id = d.survey_template_id
                         WHERE d.id = ?
                        """,
                (rs, rowNum) -> new KbDocumentOwner(
                        rs.getObject("document_id", UUID.class),
                        rs.getObject("created_by_account_id", UUID.class),
                        rs.getString("storage_key")
                ),
                documentId
        );

        if (rows.isEmpty()) {
            throw ApiErrors.notFound(notFoundMessage);
        }

        KbDocumentOwner document = rows.get(0);

        if (document.ownerAccountId() == null || !document.ownerAccountId().equals(accountId)) {
            throw ApiErrors.notFound(notFoundMessage);
        }

        return document;
    }

    /**
     * Документ базы знаний и владелец его опроса.
     *
     * @param documentId    идентификатор документа;
     * @param ownerAccountId владелец шаблона; {@code null} — «ничей» шаблон;
     * @param storageKey    имя файла в {@code app.kb.dir} (может быть {@code null})
     */
    public record KbDocumentOwner(UUID documentId, UUID ownerAccountId, String storageKey) {
    }

    /** Владелец шаблона: пустой список — шаблона нет. Одна выборка на проверку. */
    private List<UUID> ownersOf(UUID templateId) {
        return jdbc.query(
                "SELECT created_by_account_id FROM surveys.survey_templates WHERE id = ?",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                templateId
        );
    }
}
