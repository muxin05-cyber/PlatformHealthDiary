package org.backend.service;

import org.backend.dto.AssignedByDto;
import org.backend.dto.MySurveyDto;
import org.backend.dto.PatientSurveyCardDto;
import org.backend.model.PublicSurveyId;
import org.backend.model.SurveyAccessRules;
import org.backend.model.enums.AccessLevel;
import org.backend.repository.SurveyCard;
import org.backend.repository.SurveyCardRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Поиск опросов пациентом и список «Мои опросы» (v176).
 *
 * Поиск заменяет прежний каталог «все опросы уровня all»:
 *
 * <ul>
 *   <li>публичные опросы ищутся по названию, по имени врача-создателя и по
 *       точному 6-значному публичному ID;</li>
 *   <li>закрытые — **только** если запрос целиком является их публичным ID,
 *       и только **обезличенной заглушкой** «закрытый опрос, нужен код»:
 *       ни названия, ни описания, ни автора, ни числа вопросов в ответе нет
 *       (аудит: поиск отдавал чужой закрытый опрос названием, автором и
 *       числом вопросов по последовательному ID 111111+). Поиск по подстроке
 *       ID или по названию закрытые не выдаёт.</li>
 * </ul>
 *
 * <b>Почему заглушка, а не пустая выдача.</b> Мобильный клиент рисует по
 * ответу отдельную карточку закрытого опроса с кнопкой «Ввести код»
 * ({@code SurveySearchScreen.kt}, {@code ClosedSurveyCard}), поэтому полный
 * отказ от ветки сломал бы ему сценарий «нашёл по ID → ввёл код». Заглушка
 * оставляет сценарий, но не раскрывает содержимое: клиенту известен только
 * тот ID, который он сам ввёл. Перебору ID мешает лимит
 * {@code GET /api/surveys/search} (см. RateLimitFilter).
 *
 * Если пациент уже получил опрос кодом или назначением, карточка остаётся
 * заглушкой: содержимое он увидит в «Моих опросах» и в прохождении, где
 * доступ уже проверен по назначению.
 *
 * Имя автора в БД зашифровано, поэтому фильтр по автору и сама подпись
 * считаются в Java ({@link SurveyAuthorResolver}), а не в SQL.
 *
 * Карточка опроса (шаблон + последняя published-версия + число вопросов)
 * приходит из {@link SurveyCardRepository} — SQL поиска и ленты больше не
 * дублирует LATERAL-выборку версии.
 *
 * «Мои опросы» — опросы пациента по назначениям: добавленные им самим
 * (публичные), открытые кодом и назначенные врачом, включая уже пройденные.
 * Сортировка: сначала активные (есть незавершённое прохождение), затем по
 * времени последней активности.
 */
@Service
public class PatientSurveyService {

    /** Сколько публичных опросов просматриваем на один поисковый запрос. */
    private static final int SEARCH_SCAN_LIMIT = 500;

    /** Сколько карточек отдаём в ответе. */
    private static final int SEARCH_RESULT_LIMIT = 50;

    /** Название обезличенной карточки: не берётся из БД, одинаково для всех. */
    static final String CLOSED_STUB_TITLE = "Закрытый опрос";

    private final JdbcTemplate jdbc;
    private final PatientResolver patientResolver;
    private final SurveyAuthorResolver authors;
    private final SurveyCardRepository surveyCards;
    private final AssignmentAuthorResolver assigners;

    public PatientSurveyService(
            JdbcTemplate jdbc,
            PatientResolver patientResolver,
            SurveyAuthorResolver authors,
            SurveyCardRepository surveyCards,
            AssignmentAuthorResolver assigners
    ) {
        this.jdbc = jdbc;
        this.patientResolver = patientResolver;
        this.authors = authors;
        this.surveyCards = surveyCards;
        this.assigners = assigners;
    }

    // ── Поиск ───────────────────────────────────────────────────────

    /**
     * Поиск опросов пациентом.
     *
     * Пустой {@code q} — витрина всех публичных опросов (как прежний
     * каталог), иначе {@code 403} не будет: каталог и поиск отличаются
     * только наличием строки.
     */
    @Transactional(readOnly = true)
    public List<PatientSurveyCardDto> search(UUID accountId, String query) {

        UUID patientId = patientResolver.resolvePatientId(accountId);
        String needle = query == null ? "" : query.trim();
        String lowerNeedle = needle.toLowerCase(Locale.ROOT);
        Integer exactId = PublicSurveyId.parseExactQuery(needle).orElse(null);

        /*
         * Кандидаты — публичные опубликованные не архивные шаблоны. Строку
         * ищем в Java (автор зашифрован), поэтому шаблон SQL-фильтра пуст:
         * выборка та же, что у прежнего PUBLIC_CANDIDATES.
         */
        List<SurveyCard> candidates = surveyCards.findCatalog(
                AccessLevel.PUBLIC.code(),
                "",
                SEARCH_SCAN_LIMIT
        );

        Set<UUID> added = surveyCards.findActiveAssignedTemplateIds(
                patientId,
                candidates.stream().map(SurveyCard::templateId).toList()
        );

        Map<UUID, String> names = authorNames(candidates);
        List<PatientSurveyCardDto> result = new ArrayList<>();

        for (SurveyCard candidate : candidates) {
            if (needle.isEmpty() || matches(candidate, names, lowerNeedle, exactId)) {
                result.add(publicCard(
                        candidate,
                        names,
                        added.contains(candidate.templateId())
                ));
            }
        }

        if (exactId != null) {
            closedStub(patientId, exactId).ifPresent(stub -> result.add(0, stub));
        }

        return result.size() > SEARCH_RESULT_LIMIT
                ? new ArrayList<>(result.subList(0, SEARCH_RESULT_LIMIT))
                : result;
    }

    /**
     * Карточка-заглушка закрытого опроса по точному публичному ID (аудит P1-1).
     *
     * В ответ попадают только идентификаторы и признак «уже добавлен»:
     * название, описание, категория, автор и число вопросов — константы/
     * {@code null}, поэтому раскрыть содержимое невозможно даже случайно.
     * Условия прежнего запроса сохранены: шаблон не архивный, закрытый и
     * имеет опубликованную версию.
     */
    private Optional<PatientSurveyCardDto> closedStub(UUID patientId, int publicId) {
        SurveyCard card = surveyCards.findByPublicId(publicId).orElse(null);

        if (card == null
                || card.archived()
                || !card.published()
                || !AccessLevel.CLOSED.code().equals(card.accessLevel())) {
            return Optional.empty();
        }

        boolean alreadyAdded = !surveyCards.findActiveAssignedTemplateIds(
                patientId,
                List.of(card.templateId())
        ).isEmpty();

        return Optional.of(new PatientSurveyCardDto(
                card.templateId(),
                card.publicId(),
                CLOSED_STUB_TITLE,
                null,
                null,
                null,
                AccessLevel.CLOSED.code(),
                true,
                alreadyAdded,
                0
        ));
    }

    // ── «Мои опросы» ────────────────────────────────────────────────

    /**
     * Все опросы пациента: назначенные врачом, добавленные из поиска и
     * открытые кодом. Включая завершённые — экран «Мои опросы» делит их на
     * активные и завершённые по признаку {@code active}.
     *
     * <p>Прохождения и назначения читаются одним запросом (CTE), карточки
     * шаблонов — пачкой из {@link SurveyCardRepository#findByIds}: прежний
     * LEFT JOIN LATERAL за версией и вопросниками больше не нужен.
     *
     * <h2>Карточка (пункт 4)</h2>
     *
     * В ответ добавлены три поля, не меняющие прежних и порядка сортировки:
     *
     * <ul>
     *   <li>{@code assignedBy} — кто назначил: {@link AssignedByDto}
     *       ({@code clinician} — «Фамилия И.О.» из профиля врача, {@code patient}
     *       — добавил себе сам, {@code system} — автор неизвестен). Вид
     *       выводится из ролей аккаунта
     *       ({@link AssignmentAuthorResolver}), а не хранится в назначении;</li>
     *   <li>{@code firstPassedAt} — время первого прохождения: минимум из
     *       {@code started_at} по всем прохождениям этого шаблона у пациента.
     *       В SQL это {@code min(started_at)}: {@code started_at} NOT NULL,
     *       поэтому прохождение без {@code completed_at} не теряется, а
     *       {@code least(started_at, completed_at)} не нужен — в PostgreSQL
     *       {@code least} вернул бы {@code NULL}, если {@code completed_at}
     *       пусто. {@code NULL} — опрос ещё не начинали;</li>
     *   <li>{@code assignedAt} — когда создано назначение; пара
     *       «{@code assignedAt} + {@code assignedBy}» — всё, что нужно для
     *       локального уведомления «назначен новый опрос» при поллинге
     *       (отдельного {@code since}-эндпоинта нет, см.
     *       {@link MySurveyDto}).</li>
     * </ul>
     *
     * <h2>Рекомендованное время (v250)</h2>
     *
     * <p>{@code recommendedTime} — время расписания назначения («HH:mm»),
     * чтобы пациент видел подсказку «Врач рекомендует проходить в HH:mm.
     * Напоминать?». Берётся первая строка <b>активного</b> расписания
     * назначения ({@code survey_assignment_schedules.time_of_day}; порядок —
     * как при чтении расписания в {@code AssignmentService},
     * {@code created_at}): для режима «несколько раз в день»
     * ({@code frequency_type = 'times'}) там уже лежит первое время из
     * {@code survey_schedule_times}, поэтому в него отдельно не ходим.
     * Поле аддитивно и {@code null}, если активного расписания нет или
     * время в нём не задано (старые строки) — клиент тогда просто не
     * показывает подсказку. Автор назначения не важен: расписание опроса
     * пишется и при назначении врачом, и при {@code /take}/вводе кода, и
     * подсказка нужна в обоих случаях (см. {@link #recommendedTime}).
     * Новых колонок и миграции не требуется.
     *
     * <p><b>Только активные назначения.</b> Прежний запрос брал последнее
     * назначение шаблона без фильтра {@code is_active}. Теперь неактивные
     * назначения в ленте не показываются: удаление опроса пациентом
     * ({@code DELETE /api/surveys/{templateId}/assignment}) гасит назначение и
     * его расписание, а не удаляет историю прохождений и ответов (на них
     * ссылаются FK и статистика врача). Раньше неактивных назначений в
     * коде не появлялось, поэтому для существующих данных выдача та же.
     */
    @Transactional(readOnly = true)
    public List<MySurveyDto> mine(UUID accountId) {

        UUID patientId = patientResolver.resolvePatientId(accountId);

        List<MineRow> rows = jdbc.query("""
                        WITH latest_instance AS (
                            SELECT DISTINCT ON (i.template_id)
                                   i.template_id, i.status, i.started_at, i.completed_at
                              FROM surveys.survey_instances i
                             WHERE i.user_id = ?
                             ORDER BY i.template_id, i.started_at DESC
                        ),
                        run_counts AS (
                            SELECT i.template_id, count(*) AS runs
                              FROM surveys.survey_instances i
                             WHERE i.user_id = ?
                             GROUP BY i.template_id
                        ),
                        latest_assignment AS (
                            SELECT DISTINCT ON (a.survey_template_id)
                                   a.id, a.survey_template_id, a.is_active, a.created_at,
                                   a.assigned_by_account_id
                              FROM surveys.survey_assignments a
                             WHERE a.patient_id = ?
                               AND a.is_active = true
                             ORDER BY a.survey_template_id, a.created_at DESC
                        ),
                        first_pass AS (
                            SELECT i.template_id,
                                   min(i.started_at) AS first_passed_at
                              FROM surveys.survey_instances i
                             WHERE i.user_id = ?
                             GROUP BY i.template_id
                        )
                        SELECT a.survey_template_id,
                               a.id AS assignment_id,
                               a.is_active AS assignment_active,
                               a.created_at AS assigned_at,
                               a.assigned_by_account_id,
                               l.status AS last_status,
                               l.started_at AS last_started_at,
                               l.completed_at AS last_completed_at,
                               coalesce(r.runs, 0) AS runs,
                               f.first_passed_at,
                               s.recommended_time
                          FROM latest_assignment a
                          LEFT JOIN latest_instance l ON l.template_id = a.survey_template_id
                          LEFT JOIN run_counts r ON r.template_id = a.survey_template_id
                          LEFT JOIN first_pass f ON f.template_id = a.survey_template_id
                          LEFT JOIN LATERAL (
                                SELECT to_char(sch.time_of_day, 'HH24:MI') AS recommended_time
                                  FROM surveys.survey_assignment_schedules sch
                                 WHERE sch.assignment_id = a.id
                                   AND sch.is_active = true
                                   AND sch.time_of_day IS NOT NULL
                                 ORDER BY sch.created_at, sch.id
                                 LIMIT 1
                          ) s ON true
                        """,
                (rs, rowNum) -> new MineRow(
                        rs.getObject("survey_template_id", UUID.class),
                        rs.getObject("assignment_id", UUID.class),
                        rs.getBoolean("assignment_active"),
                        rs.getString("last_status"),
                        rs.getObject("last_started_at", OffsetDateTime.class),
                        rs.getObject("last_completed_at", OffsetDateTime.class),
                        rs.getInt("runs"),
                        rs.getObject("assigned_by_account_id", UUID.class),
                        rs.getObject("assigned_at", OffsetDateTime.class),
                        rs.getObject("first_passed_at", OffsetDateTime.class),
                        rs.getString("recommended_time")
                ),
                patientId,
                patientId,
                patientId,
                patientId
        );

        Map<UUID, SurveyCard> cards = new HashMap<>();

        for (SurveyCard card : surveyCards.findByIds(
                rows.stream().map(MineRow::templateId).toList())) {
            cards.put(card.templateId(), card);
        }

        Map<UUID, String> names = authors.displayNames(rows.stream()
                .map(row -> cards.get(row.templateId()))
                .filter(Objects::nonNull)
                .map(SurveyCard::createdByAccountId)
                .toList());

        Map<UUID, AssignedByDto> assigners = this.assigners.resolve(rows.stream()
                .map(MineRow::assignedByAccountId)
                .filter(Objects::nonNull)
                .toList());

        List<MySurveyDto> result = new ArrayList<>();

        for (MineRow row : rows) {
            SurveyCard card = cards.get(row.templateId());

            // FK назначения гарантирует карточку; пропуск — только защита от NPE.
            if (card == null) {
                continue;
            }

            boolean completed = "completed".equalsIgnoreCase(row.lastStatus());
            boolean active = row.assignmentActive() && !completed;

            AssignedByDto assignedBy = row.assignedByAccountId() == null
                    ? AssignedByDto.system()
                    : assigners.getOrDefault(row.assignedByAccountId(), AssignedByDto.system());

            result.add(new MySurveyDto(
                    card.templateId(),
                    // templateId — то же, что id: явное имя для связи
                    // с прохождением (GET /api/surveys → templateId).
                    card.templateId(),
                    row.assignmentId(),
                    card.publicId(),
                    card.title(),
                    card.description(),
                    card.category(),
                    names.getOrDefault(card.createdByAccountId(), SurveyAuthorResolver.FALLBACK),
                    AccessLevel.of(card.accessLevel()).code(),
                    active,
                    completed ? "COMPLETED" : "PENDING",
                    card.questionsCount(),
                    row.runs(),
                    row.lastStartedAt(),
                    row.lastCompletedAt(),
                    assignedBy,
                    row.firstPassedAt(),
                    row.assignedAt(),
                    recommendedTime(row.recommendedTime())
            ));
        }

        /*
         * Активные первыми, внутри группы — свежие сверху. Опрос без
         * прохождений активен и идёт по времени назначения.
         */
        result.sort(Comparator
                .comparing(MySurveyDto::active).reversed()
                .thenComparing(MySurveyDto::lastStartedAt,
                        Comparator.nullsLast(Comparator.<OffsetDateTime>reverseOrder()))
                .thenComparing(MySurveyDto::title));

        return result;
    }

    // ── Строки и карточки ───────────────────────────────────────────

    /**
     * Рекомендованное время для карточки (v250): время активного расписания
     * назначения или {@code null}.
     *
     * <p>Время <b>не зависит</b> от того, кто назначил опрос. Расписание
     * назначения — это расписание самого опроса ({@code meta.schedule}
     * версии): оно пишется и при назначении врачом, и при добавлении себе
     * ({@code /take}) или при вводе кода. Поэтому подсказка «Врач
     * рекомендует проходить в HH:mm. Напоминать?» показывается для любого
     * способа добавления, включая опрос, который пациент добавил сам.
     * {@code null} — только если активного расписания нет или в нём не
     * задано время (старые строки, исторический режим {@code custom}).
     *
     * @param scheduleTime {@code "HH:mm"} активного расписания или {@code null}
     */
    static String recommendedTime(String scheduleTime) {

        if (scheduleTime == null || scheduleTime.isBlank()) {
            return null;
        }

        return scheduleTime;
    }

    private static boolean matches(SurveyCard card, Map<UUID, String> names,
                                   String needle, Integer exactId) {
        if (exactId != null && card.publicId() == exactId) {
            return true;
        }

        String title = card.title() == null ? "" : card.title().toLowerCase(Locale.ROOT);
        if (title.contains(needle)) {
            return true;
        }

        String author = names.getOrDefault(card.createdByAccountId(), "")
                .toLowerCase(Locale.ROOT);

        return author.contains(needle);
    }

    private Map<UUID, String> authorNames(List<SurveyCard> cards) {
        List<UUID> ids = new ArrayList<>();
        for (SurveyCard card : cards) {
            if (card.createdByAccountId() != null) {
                ids.add(card.createdByAccountId());
            }
        }
        return authors.displayNames(ids);
    }

    /** Публичная карточка: поля из вьюхи + имя автора и флаг «уже добавлен». */
    private static PatientSurveyCardDto publicCard(
            SurveyCard card,
            Map<UUID, String> authorNames,
            boolean alreadyAdded
    ) {
        AccessLevel level = AccessLevel.PUBLIC;

        boolean codeRequired = SurveyAccessRules.codeRequired(level, false, alreadyAdded);

        return new PatientSurveyCardDto(
                card.templateId(),
                card.publicId(),
                card.title(),
                card.description(),
                card.category(),
                authorNames.getOrDefault(
                        card.createdByAccountId(),
                        SurveyAuthorResolver.FALLBACK
                ),
                level.code(),
                codeRequired,
                alreadyAdded,
                card.questionsCount()
        );
    }

    /** Назначение и последнее прохождение по шаблону (карточка — отдельно). */
    private record MineRow(
            UUID templateId,
            UUID assignmentId,
            boolean assignmentActive,
            String lastStatus,
            OffsetDateTime lastStartedAt,
            OffsetDateTime lastCompletedAt,
            int runs,
            UUID assignedByAccountId,
            OffsetDateTime assignedAt,
            OffsetDateTime firstPassedAt,
            String recommendedTime
    ) {
    }
}
