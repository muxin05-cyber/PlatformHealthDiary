package org.backend.service;

import org.backend.dto.AnswerDto;
import org.backend.dto.ClinicianInstanceDto;
import org.backend.dto.ClinicianPatientDetailDto;
import org.backend.dto.ClinicianPatientDto;
import org.backend.dto.ClinicianPatientSurveyDto;
import org.backend.dto.ClinicianSurveyDto;
import org.backend.dto.ProfileDto;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.backend.model.SurveyAccessRules;
import org.backend.model.SurveyProgressRules;
import org.backend.model.enums.AccessLevel;
import org.backend.repository.SurveyCard;
import org.backend.repository.SurveyCardRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.backend.time.ScheduleTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Кабинет врача: пациенты, их прохождения и ответы, назначение опроса и
 * заполнение на приёме.
 *
 * Доступ к каждому вызову проверяет {@link ClinicianAccess} (роль
 * clinician / survey_architect / admin). С миграции 44 к роли добавляется
 * согласие пациента: данные конкретного пациента ({@link #patientDetail},
 * {@link #patientSurveys}, {@link #startForPatient}, {@link #assign},
 * {@link #instance}, {@link #saveAnswers}) открываются только при
 * подтверждённой связи ({@link ClinicianPatientLinks#requireAcceptedLink}) —
 * иначе {@code 403}. Несуществующий пациент по-прежнему {@code 404}: разные
 * коды позволяют отличить опечатку в id от «пациент не дал согласия».
 *
 * <h2>«Мои пациенты» (миграция 31)</h2>
 *
 * <p>Кабинет по умолчанию показывает только тех пациентов, кого врач сам
 * добавил и кто подтвердил добавление ({@link #myPatients} —
 * {@code GET /api/clinician/patients}), а общий список остаётся источником для
 * добавления ({@link #listPatients} — {@code GET /api/clinician/patients/all}).
 * Аналитика кабинета считается по тем же подтверждённым пациентам. Личное
 * скрытие (пункт 10, {@link ClinicianHiddenPatientsService}) остаётся рабочим
 * до переделки веба и исключает пациента и из «моих», и из аналитики — списки
 * не расходятся.
 *
 * Дата прохождения в списке считается в зоне расписания ({@link ScheduleTime},
 * {@code app.schedule.timezone}, по умолчанию Europe/Moscow) — той же, что
 * у списка прохождений, календаря и генератора, поэтому ночные прохождения
 * не попадают во «вчера» и кабинет не расходится с приложением пациента.
 * Полное время начала отдаётся в startedAt.
 *
 * <h2>Прохождения из будущего (v235)</h2>
 *
 * <p>Генератор создаёт экземпляры на месяц вперёд, поэтому у пациента уже
 * есть «завтра 09:00». В витринах кабинета — списке пациентов (счётчики и
 * последняя активность), карточке пациента и списке прохождений — участвуют
 * только состоявшиеся прохождения: {@code i.started_at <= now()}. Правило
 * одно на все запросы ниже: запланированное прохождение не считается
 * прошедшим, иначе оно перебивало реальную активность и «дата последнего
 * прохождения» приходила из будущего. Мобильная выдача и генератор не
 * менялись: пациент по-прежнему видит запланированные прохождения.
 */
@Service
public class ClinicianService {

    /**
     * Время «прохождения на приёме» — 09:00 в зоне расписания, как у
     * генератора по умолчанию. Фиксированное время, а не now: иначе
     * повторный start через минуту создал бы второе прохождение, потому
     * что уникальность держится на точном started_at.
     */
    private static final LocalTime APPOINTMENT_TIME = LocalTime.of(9, 0);

    /** Опрос заполняет врач (или и врач, и пациент). */
    private static final List<String> CLINICIAN_RESPONDENTS = List.of("clinician", "mixed");

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final SurveyService surveyService;
    private final SurveyInstanceGenerator instanceGenerator;
    private final AssignmentService assignmentService;
    private final ScheduleTime scheduleTime;
    private final ClinicianSurveyGrants grants;
    private final ProfileService profileService;
    private final SurveyCardRepository surveyCards;
    private final NameHasher nameHasher;

    /**
     * Согласие пациента (миграция 44): без подтверждённой связи врачебные
     * методы по пациенту отвечают {@code 403}. Проверка вынесена в отдельный
     * компонент, потому что то же правило нужно заметкам
     * ({@link ClinicianNotesService}), назначению ({@link AssignmentService}) и
     * аналитике по пациенту ({@link SurveyAccessGuard}).
     */
    private final ClinicianPatientLinks links;

    /**
     * Аварийный выключатель blind index (§2.6): {@code false} возвращает
     * прежний поиск перебором расшифрованных строк — целиком, без хэшей.
     * Нужен, если индекс в базе заполнен не тем ключом: выключателя достаточно,
     * чтобы кабинет искал по-старому до пересчёта backfill'ом.
     */
    private final boolean nameHashEnabled;

    public ClinicianService(
            JdbcTemplate jdbc,
            CryptoService crypto,
            SurveyService surveyService,
            SurveyInstanceGenerator instanceGenerator,
            AssignmentService assignmentService,
            ScheduleTime scheduleTime,
            ClinicianSurveyGrants grants,
            ProfileService profileService,
            SurveyCardRepository surveyCards,
            NameHasher nameHasher,
            ClinicianPatientLinks links,
            @Value("${app.search.name-hash-enabled:false}") boolean nameHashEnabled
    ) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.surveyService = surveyService;
        this.instanceGenerator = instanceGenerator;
        this.assignmentService = assignmentService;
        this.scheduleTime = scheduleTime;
        this.grants = grants;
        this.profileService = profileService;
        this.surveyCards = surveyCards;
        this.nameHasher = nameHasher;
        this.links = links;
        this.nameHashEnabled = nameHashEnabled;
    }

    // ── Пациенты ────────────────────────────────────────────────────

    /**
     * Отбор пациента кабинета: не отключён, есть роль {@code patient} и нет
     * служебной роли. Демо-врач по регистрации тоже patient, и показывать его
     * в списке собственных пациентов бессмысленно.
     *
     * Вынесено в константу, потому что те же условия нужны двум запросам:
     * списку пациентов и проверке «есть ли строки без хэша» перед fallback'ом.
     */
    private static final String PATIENT_FILTERS = """
            a.disabled_at IS NULL
              AND EXISTS (SELECT 1 FROM users.account_roles r
                           WHERE r.account_id = a.id
                             AND r.role_code = 'patient')
              AND NOT EXISTS (SELECT 1 FROM users.account_roles r
                               WHERE r.account_id = a.id
                                 AND r.role_code IN ('clinician', 'survey_architect', 'admin'))
            """;

    /** Строки пациента кабинета: те же поля и тот же порядок, что до §2.6. */
    private static final String PATIENTS_SELECT = """
            SELECT a.id AS account_id,
                   l.patient_id,
                   u.name,
                   u.surname,
                   a.email,
                   stats.total,
                   stats.completed,
                   last_instance.last_activity,
                   last_version.title AS last_survey_title,
                   last_instance.status AS last_survey_status,
                   NULL::timestamptz AS added_at,
                   NULL::timestamptz AS accepted_at
              FROM users.accounts a
              JOIN users.account_patient_links l ON l.account_id = a.id
              JOIN users.users u ON u.id = l.patient_id
              LEFT JOIN LATERAL (
                    SELECT count(*) AS total,
                           count(*) FILTER (WHERE i.status = 'completed') AS completed
                      FROM surveys.survey_instances i
                     WHERE i.user_id = l.patient_id
                       AND i.started_at <= now()
              ) stats ON true
              LEFT JOIN LATERAL (
                    SELECT coalesce(i.completed_at, i.started_at) AS last_activity,
                           i.template_version_id,
                           i.status
                      FROM surveys.survey_instances i
                     WHERE i.user_id = l.patient_id
                       AND i.started_at <= now()
                     ORDER BY coalesce(i.completed_at, i.started_at) DESC NULLS LAST,
                              i.id
                     LIMIT 1
              ) last_instance ON true
              LEFT JOIN surveys.survey_template_versions last_version
                ON last_version.id = last_instance.template_version_id
             WHERE
            """ + PATIENT_FILTERS;

    /**
     * Строки «моих пациентов» (миграция 31): те же поля, что в общем списке,
     * плюс дата добавления и дата согласия, но набор пациентов — только пары
     * из {@code users.clinician_patients} для текущего врача.
     *
     * <p><b>Только подтверждённые связи</b> (миграция 44): фильтр
     * {@code mine.status = 'accepted'} — врач видит пациента в «Моих
     * пациентах» лишь после того, как пациент подтвердил добавление. Запросы
     * без ответа живут в отдельном списке
     * ({@link ClinicianPatientsService#pendingRequests}).
     *
     * <p>Запрос начинается с пары «врач + пациент», поэтому чужие пациенты в
     * выдачу не попадают в принципе, а не отсекаются после выборки. Аккаунт
     * пациента выбирается латералом по тому же правилу, что в карточке
     * («живой» аккаунт, затем самый старый): у пациента может быть несколько
     * связей, а строка в списке — одна.
     *
     * <p>{@code accepted_at} — «пациент у врача с …»: момент ответа пациента
     * ({@code responded_at}), а у связей, существовавших до миграции 44,
     * {@code added_at} (ответа не было, связь была действующей).
     */
    private static final String MY_PATIENTS_SELECT = """
            SELECT a.id AS account_id,
                   mine.patient_id,
                   u.name,
                   u.surname,
                   a.email,
                   stats.total,
                   stats.completed,
                   last_instance.last_activity,
                   last_version.title AS last_survey_title,
                   last_instance.status AS last_survey_status,
                   mine.added_at,
                   CASE WHEN mine.status = 'accepted'
                        THEN coalesce(mine.responded_at, mine.added_at)
                   END AS accepted_at
              FROM users.clinician_patients mine
              JOIN users.users u ON u.id = mine.patient_id
              JOIN LATERAL (
                    SELECT acc.id AS account_id,
                           acc.email,
                           link.created_at
                      FROM users.account_patient_links link
                      JOIN users.accounts acc ON acc.id = link.account_id
                     WHERE link.patient_id = u.id
                     ORDER BY (acc.disabled_at IS NULL) DESC, link.created_at
                     LIMIT 1
              ) l ON true
              JOIN users.accounts a ON a.id = l.account_id
              LEFT JOIN LATERAL (
                    SELECT count(*) AS total,
                           count(*) FILTER (WHERE i.status = 'completed') AS completed
                      FROM surveys.survey_instances i
                     WHERE i.user_id = mine.patient_id
                       AND i.started_at <= now()
              ) stats ON true
              LEFT JOIN LATERAL (
                    SELECT coalesce(i.completed_at, i.started_at) AS last_activity,
                           i.template_version_id,
                           i.status
                      FROM surveys.survey_instances i
                     WHERE i.user_id = mine.patient_id
                       AND i.started_at <= now()
                     ORDER BY coalesce(i.completed_at, i.started_at) DESC NULLS LAST,
                              i.id
                     LIMIT 1
              ) last_instance ON true
              LEFT JOIN surveys.survey_template_versions last_version
                ON last_version.id = last_instance.template_version_id
             WHERE mine.clinician_account_id = ?
               AND mine.status = 'accepted'
               AND
            """ + PATIENT_FILTERS;

    /** Тот же порядок, что прежний ORDER BY: новые сверху, затем по имени. */
    private static final String PATIENTS_ORDER = """

             ORDER BY last_instance.last_activity DESC NULLS LAST, l.created_at
            """;

    /**
     * Точное совпадение blind index (§2.6): один хэш запроса сравнивается с
     * хэшем имени, фамилии и почты. Хэши считаются одним механизмом и одним
     * ключом (см. {@link NameHasher}), поэтому параметр подставляется трижды.
     * {@code email_hash} — существующий индекс миграции 18: точная почта
     * находилась бы и без имени.
     */
    private static final String HASH_MATCH = """
              AND (u.name_hash = ? OR u.surname_hash = ? OR a.email_hash = ?)
            """;

    /**
     * Строки, для которых blind index ещё не посчитан (backfill не выполнен
     * или имя/фамилию не удалось расшифровать). Только они обрабатываются
     * прежним перебором: у остальных строк поиск идёт по индексу.
     */
    private static final String UNHASHED = """
              AND u.name_hash IS NULL
              AND u.surname_hash IS NULL
            """;

    private static final String HAS_UNHASHED = """
            SELECT EXISTS (
                SELECT 1
                  FROM users.accounts a
                  JOIN users.account_patient_links l ON l.account_id = a.id
                  JOIN users.users u ON u.id = l.patient_id
                 WHERE
            """ + PATIENT_FILTERS + UNHASHED + ")";

    /** Порядок выдачи: последняя активность, затем отображаемое имя. */
    private static final Comparator<ClinicianPatientDto> PATIENT_ORDER = Comparator
            .comparing(ClinicianPatientDto::lastActivityAt,
                    Comparator.nullsLast(Comparator.<OffsetDateTime>reverseOrder()))
            .thenComparing(ClinicianPatientDto::displayName);

    /**
     * Все пациенты кабинета; {@code q} — поиск.
     *
     * <p>До §2.6 поиск расшифровывал имя, фамилию и почту каждого пациента и
     * фильтровал строки в памяти: SQL не сравнивает шифротекст, поэтому
     * индекс не мог помочь. Теперь точное совпадение ищется в базе по
     * {@code users.users.name_hash} / {@code surname_hash} (миграция 28) и по
     * {@code users.accounts.email_hash} (миграция 18), а расшифровываются
     * только найденные строки — их обычно единицы.
     *
     * <p><b>Перебор остался fallback'ом</b> ровно для строк без blind index
     * (backfill ещё не выполнен, имя/фамилия не расшифровываются): они
     * находятся прежней подстрокой по отображаемому имени и почте. Если таких
     * строк нет, запрос — один индексный поиск.
     *
     * <p><b>Ограничение (сознательное, следует из HMAC):</b> хэш не сохраняет
     * подстроки и префиксы, поэтому у пациентов с заполненным индексом поиск
     * точный — по целому имени или целой фамилии (регистр и лишние пробелы не
     * мешают, см. {@link NameHasher#normalize}). Запрос «Анн» больше не
     * находит «Анна», запрос из имени и фамилии сразу («анна петрова») —
     * только если такое значение совпало с одним из полей. Перебор всех строк
     * ради подстроки вернул бы прежнее поведение, но и прежнюю цену: полную
     * расшифровку кабинета на каждый запрос. Варианты префиксного поиска —
     * триграммы или отдельные хэши префиксов (§2.6 плана, «обсудить»).
     *
     * <p>Набор полей, порядок, пустой результат и «без имени» не меняются:
     * оба пути отдают те же {@link ClinicianPatientDto} в том же порядке
     * (последняя активность, затем отображаемое имя).
     *
     * <p><b>Скрытые пациенты (пункт 10).</b> Пациенты, которых этот врач
     * скрыл ({@code users.clinician_hidden_patients}, миграция 30), из выдачи
     * исключаются — после обоих путей, в {@link #withoutHidden}. Фильтр именно
     * по {@code clinician_account_id} текущего врача: скрытие личное, другой
     * врач видит пациента как раньше. Один дополнительный запрос на список,
     * а не EXISTS в каждой строке: скрытых у врача обычно единицы.
     *
     * @param clinicianAccountId аккаунт врача из токена — по нему
     *                           отсекаются скрытые им пациенты; {@code null}
     *                           фильтр не применяется (unit-тесты прежней
     *                           выдачи; из контроллера всегда приходит
     *                           аккаунт, роль уже проверена)
     * @param query              строка поиска; пустая/пробельная — все пациенты
     */
    @Transactional(readOnly = true)
    public List<ClinicianPatientDto> listPatients(UUID clinicianAccountId, String query) {

        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);

        /*
         * Пустой запрос — все пациенты (как до §2.6: фильтровать нечего).
         * Флаг app.search.name-hash-enabled=false возвращает прежнее поведение
         * целиком: аварийный выключатель, если blind index в базе окажется
         * заполнен не тем ключом.
         */
        if (needle.isEmpty() || !nameHashEnabled) {
            return withoutHidden(
                    clinicianAccountId,
                    sortPatients(filterAndScan(loadPatients("", List.of()), needle))
            );
        }

        String hash = nameHasher.hashOrNull(needle);

        List<ClinicianPatientDto> found = hash == null
                ? new ArrayList<>()
                : loadPatients(HASH_MATCH, List.of(hash, hash, hash));

        if (hasUnhashedPatients()) {
            found.addAll(filterAndScan(loadPatients(UNHASHED, List.of()), needle));
        }

        return withoutHidden(clinicianAccountId, dedupeAndSort(found));
    }

    /**
     * «Мои пациенты» — только те, кого этот врач сам добавил
     * ({@code users.clinician_patients}, миграция 31).
     *
     * <p>Это то, что кабинет показывает по умолчанию («Мои пациенты»), и то,
     * по чему считается аналитика кабинета. Набор пациентов задаёт SQL
     * ({@link #MY_PATIENTS_SELECT}: запрос начинается с пары «врач + пациент»),
     * поэтому чужие пациенты не попадают в выдачу даже при поиске по имени.
     *
     * <p>Поиск — тот же, что в общем списке: точное совпадение по blind index
     * (§2.6) и перебор по расшифрованным полям для строк без хэша. Порядок и
     * набор полей те же, что у {@link #listPatients(UUID, String)}; отличие —
     * заполненный {@code addedAt} (когда врач добавил пациента) и сам набор
     * строк.
     *
     * <p>Скрытые (deprecated «скрытые пациенты», миграция 30) из «моих» тоже
     * исключаются: скрытие осталось личным «не показывать и не считать» до
     * переделки веба, и список не должен расходиться с аналитикой.
     *
     * @param clinicianAccountId аккаунт врача из токена; {@code null} — пустой
     *                           список (без врача «моих» пациентов быть не может)
     * @param query              строка поиска; пустая/пробельная — все «мои»
     */
    @Transactional(readOnly = true)
    public List<ClinicianPatientDto> myPatients(UUID clinicianAccountId, String query) {

        if (clinicianAccountId == null) {
            return List.of();
        }

        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);

        if (needle.isEmpty() || !nameHashEnabled) {
            return withoutHidden(
                    clinicianAccountId,
                    sortPatients(filterAndScan(
                            loadMyPatients(clinicianAccountId, "", List.of()),
                            needle
                    ))
            );
        }

        String hash = nameHasher.hashOrNull(needle);

        List<ClinicianPatientDto> found = hash == null
                ? new ArrayList<>()
                : loadMyPatients(clinicianAccountId, HASH_MATCH, List.of(hash, hash, hash));

        if (hasUnhashedPatients()) {
            found.addAll(filterAndScan(
                    loadMyPatients(clinicianAccountId, UNHASHED, List.of()),
                    needle
            ));
        }

        return withoutHidden(clinicianAccountId, dedupeAndSort(found));
    }

    /**
     * Строки «моих пациентов» по дополнительному условию {@code condition}.
     * Первый параметр — всегда аккаунт врача (он в {@code WHERE} самой
     * выборки), остальные — параметры условия.
     */
    private List<ClinicianPatientDto> loadMyPatients(
            UUID clinicianAccountId,
            String condition,
            List<Object> extraParams
    ) {

        List<Object> args = new ArrayList<>();
        args.add(clinicianAccountId);
        args.addAll(extraParams);

        return jdbc.query(
                MY_PATIENTS_SELECT + condition + PATIENTS_ORDER,
                this::mapPatient,
                args.toArray()
        );
    }

    /**
     * Без скрытых этим врачом: один запрос за набором id, если фильтр вообще
     * нужен. Пациент, скрытый другим врачом или скрытый этим врачом у другого
     * — разные строки (PK — пара «врач + пациент»).
     */
    private List<ClinicianPatientDto> withoutHidden(
            UUID clinicianAccountId,
            List<ClinicianPatientDto> patients
    ) {

        if (clinicianAccountId == null || patients.isEmpty()) {
            return patients;
        }

        Set<UUID> hidden = new HashSet<>(jdbc.query(
                "SELECT patient_id FROM users.clinician_hidden_patients"
                        + " WHERE clinician_account_id = ?",
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                clinicianAccountId
        ));

        if (hidden.isEmpty()) {
            return patients;
        }

        List<ClinicianPatientDto> visible = new ArrayList<>(patients.size());

        for (ClinicianPatientDto patient : patients) {
            if (!hidden.contains(patient.patientId())) {
                visible.add(patient);
            }
        }

        return visible;
    }

    /**
     * Строки пациентов по дополнительному условию {@code condition}
     * (пустая строка — без условия). Расшифровка — только выбранных строк.
     */
    private List<ClinicianPatientDto> loadPatients(String condition, List<Object> params) {

        String sql = PATIENTS_SELECT + condition + PATIENTS_ORDER;

        return params.isEmpty()
                ? jdbc.query(sql, this::mapPatient)
                : jdbc.query(sql, this::mapPatient, params.toArray());
    }

    /**
     * Есть ли пациенты без blind index: только тогда нужен перебор.
     *
     * Проверка дешёвая (EXISTS по частичным индексам не нужен — достаточно
     * того, что NULL-строки не попадают в индекс), а от неё зависит, будет ли
     * запрос расшифровывать строки в памяти.
     */
    private boolean hasUnhashedPatients() {

        Boolean found = jdbc.queryForObject(HAS_UNHASHED, Boolean.class);

        return Boolean.TRUE.equals(found);
    }

    /** Прежний фильтр по расшифрованным полям — для строк без хэша. */
    private static List<ClinicianPatientDto> filterAndScan(
            List<ClinicianPatientDto> patients,
            String needle
    ) {

        if (needle.isEmpty()) {
            return patients;
        }

        List<ClinicianPatientDto> filtered = new ArrayList<>();

        for (ClinicianPatientDto patient : patients) {
            if (matches(patient, needle)) {
                filtered.add(patient);
            }
        }

        return filtered;
    }

    /**
     * Совпадение прежним правилом: подстрока в отображаемом имени («Имя
     * Фамилия») или в почте, без учёта регистра. Осталось ровно для строк без
     * blind index — у них поведение обязано быть прежним.
     */
    private static boolean matches(ClinicianPatientDto patient, String needle) {
        String name = patient.displayName() == null ? "" : patient.displayName().toLowerCase(Locale.ROOT);
        String email = patient.email() == null ? "" : patient.email().toLowerCase(Locale.ROOT);
        return name.contains(needle) || email.contains(needle);
    }

    /**
     * Дедупликация и сортировка: строка с пустым именем и заполненной почтой
     * может прийти из обоих запросов (хэш совпал с {@code email_hash}, а
     * {@code name_hash}/{@code surname_hash} пусты). Пациент в выдаче — один.
     */
    private static List<ClinicianPatientDto> dedupeAndSort(List<ClinicianPatientDto> patients) {

        Map<UUID, ClinicianPatientDto> unique = new LinkedHashMap<>();

        for (ClinicianPatientDto patient : patients) {
            unique.putIfAbsent(patient.patientId(), patient);
        }

        return sortPatients(new ArrayList<>(unique.values()));
    }

    private static List<ClinicianPatientDto> sortPatients(List<ClinicianPatientDto> patients) {

        // Копия: jdbc.query может вернуть неизменяемый список (List.of в тестах).
        List<ClinicianPatientDto> sorted = new ArrayList<>(patients);
        sorted.sort(PATIENT_ORDER);

        return sorted;
    }

    /** Строка выдачи в DTO: расшифровка имени, фамилии и почты — как было. */
    private ClinicianPatientDto mapPatient(ResultSet rs, int rowNum) throws SQLException {

        String name = crypto.decryptOrNull(rs.getString("name"));
        String surname = crypto.decryptOrNull(rs.getString("surname"));
        String email = crypto.decryptOrNull(rs.getString("email"));

        return new ClinicianPatientDto(
                rs.getObject("patient_id", UUID.class),
                rs.getObject("account_id", UUID.class),
                displayName(name, surname, email),
                email,
                rs.getInt("completed"),
                rs.getInt("total"),
                rs.getObject("last_activity", OffsetDateTime.class),
                rs.getString("last_survey_title"),
                rs.getString("last_survey_status"),
                rs.getObject("added_at", OffsetDateTime.class),
                rs.getObject("accepted_at", OffsetDateTime.class)
        );
    }

    /**
     * Отображаемое имя: расшифрованные имя и фамилия; пусто — почта; пусто и
     * там — «Пациент». Правило не менялось: набор полей и «без имени» — часть
     * контракта ответа.
     */
    private static String displayName(String name, String surname, String email) {

        String displayName = ((name == null ? "" : name) + " "
                + (surname == null ? "" : surname)).trim();

        if (displayName.isEmpty()) {
            displayName = email == null || email.isBlank() ? "Пациент" : email;
        }

        return displayName;
    }

    // ── Карточка пациента ───────────────────────────────────────────

    /**
     * Карточка пациента для полноэкранного экрана кабинета: те же поля, что
     * в списке, плюс медицинский профиль.
     *
     * <p><b>Доступ — только по согласию</b> (миграция 44): без подтверждённой
     * пациентом связи карточка отвечает {@code 403} (текст
     * {@link ClinicianPatientLinks#NOT_ACCEPTED}), а несуществующий пациент —
     * {@code 404} ({@link #requirePatient} отвечает первым). Раньше карточка
     * открывалась любому врачу кабинета по UUID, то есть пациент не мог
     * помешать незнакомому врачу читать свой профиль.
     *
     * Профиль берётся из {@link ProfileService#getProfile(UUID)} — там уже
     * расшифровка и правила пустых значений, поэтому второй расшифровки
     * здесь нет. Если у пациента нет связи с аккаунтом (старые/тестовые
     * данные), карточка отдаётся без профиля ({@code null}), а не 404:
     * прохождения у такой записи всё равно есть.
     *
     * Наружу уходят только имя, почта и медицинские поля профиля; пароли,
     * токены и прочие колонки аккаунта не читаются.
     *
     * <p>Счётчики и последняя активность считаются только по состоявшимся
     * прохождениям ({@code i.started_at <= now()}, v235): запланированное
     * генератором «завтра 09:00» — не результат и не активность.
     *
     * @param clinicianAccountId аккаунт врача из токена — по нему проверяется
     *                           подтверждённая связь и берутся даты «добавлен»
     *                           и «у пациента с …»
     */
    @Transactional(readOnly = true)
    public ClinicianPatientDetailDto patientDetail(UUID clinicianAccountId, UUID patientId) {

        requirePatient(patientId);
        links.requireAcceptedLink(clinicianAccountId, patientId);

        List<ClinicianPatientDetailDto> rows = jdbc.query("""
                        SELECT linked.account_id,
                               u.name,
                               u.surname,
                               linked.email,
                               mine.added_at,
                               CASE WHEN mine.status = 'accepted'
                                    THEN coalesce(mine.responded_at, mine.added_at)
                               END AS accepted_at,
                               (SELECT count(*) FROM surveys.survey_instances i
                                 WHERE i.user_id = u.id
                                   AND i.started_at <= now()) AS total,
                               (SELECT count(*) FROM surveys.survey_instances i
                                 WHERE i.user_id = u.id
                                   AND i.started_at <= now()
                                   AND i.status = 'completed') AS completed,
                               (SELECT max(coalesce(i.completed_at, i.started_at))
                                  FROM surveys.survey_instances i
                                 WHERE i.user_id = u.id
                                   AND i.started_at <= now()) AS last_activity
                          FROM users.users u
                          LEFT JOIN users.clinician_patients mine
                            ON mine.patient_id = u.id
                           AND mine.clinician_account_id = ?
                          LEFT JOIN LATERAL (
                               SELECT a.id AS account_id, a.email
                                 FROM users.account_patient_links l
                                 JOIN users.accounts a ON a.id = l.account_id
                                WHERE l.patient_id = u.id
                                ORDER BY (a.disabled_at IS NULL) DESC, l.created_at
                                LIMIT 1
                          ) linked ON true
                         WHERE u.id = ?
                        """,
                (rs, rowNum) -> {
                    String name = crypto.decryptOrNull(rs.getString("name"));
                    String surname = crypto.decryptOrNull(rs.getString("surname"));
                    String email = crypto.decryptOrNull(rs.getString("email"));
                    String displayName = ((name == null ? "" : name) + " "
                            + (surname == null ? "" : surname)).trim();

                    if (displayName.isEmpty()) {
                        displayName = email == null || email.isBlank() ? "Пациент" : email;
                    }

                    return new ClinicianPatientDetailDto(
                            patientId,
                            rs.getObject("account_id", UUID.class),
                            displayName,
                            email,
                            rs.getInt("completed"),
                            rs.getInt("total"),
                            rs.getObject("last_activity", OffsetDateTime.class),
                            null,
                            rs.getObject("added_at", OffsetDateTime.class),
                            rs.getObject("accepted_at", OffsetDateTime.class)
                    );
                },
                clinicianAccountId,
                patientId
        );

        if (rows.isEmpty()) {
            throw ApiErrors.notFound(ApiErrors.PATIENT_NOT_FOUND);
        }

        ClinicianPatientDetailDto base = rows.get(0);

        return new ClinicianPatientDetailDto(
                base.patientId(),
                base.accountId(),
                base.displayName(),
                base.email(),
                base.completed(),
                base.total(),
                base.lastActivityAt(),
                loadProfile(base.accountId()),
                base.addedAt(),
                base.acceptedAt()
        );
    }

    /** Профиль пациента; null — связи с аккаунтом нет или профиль недоступен. */
    private ProfileDto loadProfile(UUID accountId) {

        if (accountId == null) {
            return null;
        }

        try {
            return profileService.getProfile(accountId);
        } catch (ApiException exception) {
            if (exception.status() == HttpStatus.NOT_FOUND) {
                return null;
            }
            throw exception;
        }
    }

    // ── Прохождения пациента ────────────────────────────────────────

    /**
     * Состоявшиеся прохождения пациента, новые сверху.
     *
     * <p>Запланированные на будущее экземпляры генератора
     * ({@code i.started_at > now()}) в выдачу не попадают: кабинет показывает
     * прошедшее, а не расписание (v235, правило — в javadoc класса).
     *
     * {@code assignedByMe} считается одним EXISTS по
     * {@code surveys.survey_assignments}: было ли назначение этого шаблона
     * этому пациенту от текущего врача. Прохождение, начатое пациентом
     * самостоятельно, назначения не имеет — оно попадает в «Выбрано
     * самостоятельно». Отдельного запроса на назначения не нужно.
     */
    @Transactional(readOnly = true)
    public List<ClinicianPatientSurveyDto> patientSurveys(UUID patientId, UUID clinicianAccountId) {

        requirePatient(patientId);
        links.requireAcceptedLink(clinicianAccountId, patientId);

        /*
         * Название — из снимка версии (survey_template_versions), а не из
         * изменяемого survey_templates: правка черновика (переименование
         * или смена категории) не должна переписывать историю пациента.
         */
        return jdbc.query("""
                        SELECT i.id, i.template_id, v.title, i.started_at, i.completed_at,
                               i.status, i.repeat_type,
                               i.questions_answered, i.questions_total,
                               v.respondent_code,
                               EXISTS (SELECT 1
                                         FROM surveys.survey_assignments a
                                        WHERE a.patient_id = i.user_id
                                          AND a.survey_template_id = i.template_id
                                          AND a.assigned_by_account_id = ?) AS assigned_by_me
                          FROM surveys.survey_instances i
                          JOIN surveys.survey_template_versions v ON v.id = i.template_version_id
                         WHERE i.user_id = ?
                           AND i.started_at <= now()
                         ORDER BY i.started_at DESC
                        """,
                (rs, rowNum) -> {
                    OffsetDateTime startedAt = rs.getObject("started_at", OffsetDateTime.class);
                    String statusCode = rs.getString("status");
                    int questionsAnswered = rs.getInt("questions_answered");
                    int questionsTotal = rs.getInt("questions_total");

                    return new ClinicianPatientSurveyDto(
                            rs.getObject("id", UUID.class),
                            rs.getObject("template_id", UUID.class),
                            rs.getString("title"),
                            dateOf(startedAt),
                            clientStatus(statusCode),
                            statusCode,
                            questionsAnswered,
                            questionsTotal,
                            rs.getString("respondent_code"),
                            startedAt,
                            rs.getObject("completed_at", OffsetDateTime.class),
                            rs.getBoolean("assigned_by_me"),
                            rs.getString("repeat_type"),
                            // Процент считает сервер: у завершённого опроса с
                            // ветвлением answered < total, но опрос пройден.
                            SurveyProgressRules.percent(
                                    statusCode, questionsAnswered, questionsTotal)
                    );
                },
                clinicianAccountId,
                patientId
        );
    }

    // ── Прохождение с ответами ──────────────────────────────────────

    /**
     * Прохождение с расшифрованными ответами.
     *
     * <p>Доступ проверяется по пациенту прохождения (миграция 44): без
     * подтверждённой связи — {@code 403}, а несуществующее прохождение —
     * {@code 404} «Прохождение не найдено». Иначе, зная UUID прохождения,
     * врач мог бы прочитать ответы пациента, которого не добавлял.
     */
    @Transactional(readOnly = true)
    public ClinicianInstanceDto instance(UUID clinicianAccountId, UUID instanceId) {

        links.requireAcceptedInstance(clinicianAccountId, instanceId);

        return instanceOf(instanceId);
    }

    /**
     * Прохождение с ответами без проверки доступа — только для вызовов, где
     * доступ уже проверен по пациенту ({@link #startForPatient}).
     */
    private ClinicianInstanceDto instanceOf(UUID instanceId) {

        InstanceRow instance = loadInstance(instanceId);
        Map<UUID, AnswerRow> answers = loadAnswers(instanceId);

        List<QuestionRow> questions = loadQuestions(instanceId);
        Map<UUID, List<String>> options = loadOptions(questions.stream()
                .map(QuestionRow::templateQuestionId)
                .distinct()
                .toList());

        List<ClinicianInstanceDto.Question> questionDtos = new ArrayList<>(questions.size());

        for (QuestionRow question : questions) {
            AnswerRow answer = answers.get(question.id());

            questionDtos.add(new ClinicianInstanceDto.Question(
                    question.id(),
                    question.text(),
                    question.type(),
                    options.getOrDefault(question.templateQuestionId(), List.of()),
                    answer == null ? null : answer.value(),
                    answer == null ? null : answer.answeredAt(),
                    answer == null ? null : answer.source(),
                    answer == null ? null : answer.authorAccountId()
            ));
        }

        return new ClinicianInstanceDto(
                instance.id(),
                instance.title(),
                dateOf(instance.startedAt()),
                clientStatus(instance.status()),
                instance.status(),
                questionDtos,
                instance.repeatType()
        );
    }

    /**
     * Ответы прохождения: последний ответ на каждый вопрос. Повторное
     * сохранение создаёт новую строку (как у пациента), поэтому для
     * карточки достаточно DISTINCT ON по вопросу.
     */
    private Map<UUID, AnswerRow> loadAnswers(UUID instanceId) {

        Map<UUID, AnswerRow> answers = new HashMap<>();

        List<AnswerRow> rows = jdbc.query("""
                        SELECT DISTINCT ON (a.instance_question_id)
                               a.instance_question_id,
                               a.value_text,
                               a.answered_at,
                               a.source,
                               a.author_account_id
                          FROM surveys.answers a
                          JOIN surveys.survey_instance_questions q
                            ON q.id = a.instance_question_id
                         WHERE q.instance_id = ?
                         ORDER BY a.instance_question_id, a.answered_at DESC
                        """,
                (rs, rowNum) -> new AnswerRow(
                        rs.getObject("instance_question_id", UUID.class),
                        crypto.decryptOrNull(rs.getString("value_text")),
                        rs.getObject("answered_at", OffsetDateTime.class),
                        rs.getString("source"),
                        rs.getObject("author_account_id", UUID.class)
                ),
                instanceId
        );

        for (AnswerRow row : rows) {
            answers.put(row.questionId(), row);
        }

        return answers;
    }

    /**
     * Вопросы прохождения в порядке опроса. Читаются одним запросом;
     * варианты ответа к ним грузятся пачкой отдельно (см.
     * {@link #loadOptions(List)}), а не по запросу на каждый вопрос.
     */
    private List<QuestionRow> loadQuestions(UUID instanceId) {
        return jdbc.query("""
                        SELECT id, template_question_id, question_text_snapshot,
                               question_type_snapshot
                          FROM surveys.survey_instance_questions
                         WHERE instance_id = ?
                         ORDER BY order_number
                        """,
                (rs, rowNum) -> new QuestionRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("template_question_id", UUID.class),
                        rs.getString("question_text_snapshot"),
                        rs.getString("question_type_snapshot")
                ),
                instanceId
        );
    }

    /**
     * Варианты ответа пачки вопросов одним запросом по {@code IN (...)}
     * вместо запроса на каждый вопрос (N+1). Внутри вопроса порядок —
     * {@code order_number}, как у прежнего одиночного запроса.
     */
    private Map<UUID, List<String>> loadOptions(List<UUID> templateQuestionIds) {

        if (templateQuestionIds.isEmpty()) {
            return Map.of();
        }

        String sql = "SELECT template_question_id, label "
                + "FROM surveys.survey_question_options "
                + "WHERE template_question_id IN (" + placeholders(templateQuestionIds.size()) + ") "
                + "ORDER BY template_question_id, order_number";

        Map<UUID, List<String>> options = new LinkedHashMap<>();

        jdbc.query(
                sql,
                (RowCallbackHandler) rs -> {
                    UUID questionId = rs.getObject("template_question_id", UUID.class);
                    options
                            .computeIfAbsent(questionId, key -> new ArrayList<>())
                            .add(rs.getString("label"));
                },
                templateQuestionIds.toArray()
        );

        return options;
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    // ── Начало прохождения на приёме ────────────────────────────────

    /**
     * Начать (или получить уже существующее) прохождение на сегодня для
     * заполнения врачом.
     *
     * Создаётся по последней опубликованной версии, как у генератора; время
     * начала — сегодня 09:00 по Москве. Повторный вызов идемпотентен:
     * уникальный индекс (user_id, template_id, started_at) возвращает то же
     * прохождение. Если пациент уже ответил на часть вопросов — они
     * придут в ответе, форма их покажет.
     *
     * Доступ к чужому закрытому опросу проверяется тем же правилом, что и
     * назначение ({@link SurveyAccessRules#visibleToClinician}): публичный
     * опрос доступен всем врачам, закрытый — создателю и врачу с grant.
     * Раньше заполнить на приёме можно было любой опубликованный опрос по
     * UUID, то есть в обход модели «закрытый» (v176).
     */
    @Transactional
    public ClinicianInstanceDto startForPatient(UUID accountId, UUID patientId, UUID templateId) {

        requirePatient(patientId);
        links.requireAcceptedLink(accountId, patientId);

        /*
         * Карточка опроса (v_survey_card, миграция 27): архивность, уровень
         * доступа, владелец, последняя опубликованная версия и respondent_code
         * — те же значения, что раньше давали два запроса (loadTemplate +
         * loadPublishedVersion), но одним чтением.
         */
        SurveyCard template = surveyCards.findById(templateId).orElse(null);

        if (template == null) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND);
        }

        if (template.archived()) {
            throw ApiErrors.conflict(ApiErrors.SURVEY_ARCHIVED_FOR_CLINICIAN);
        }

        boolean owner = accountId != null && accountId.equals(template.createdByAccountId());
        boolean available = SurveyAccessRules.visibleToClinician(
                AccessLevel.of(template.accessLevel()),
                owner,
                grants.hasGrant(accountId, templateId)
        );

        if (!available) {
            throw ApiErrors.forbidden(ClinicianSurveyLibraryService.NOT_AVAILABLE);
        }

        if (!template.published()) {
            throw ApiErrors.conflict(ApiErrors.SURVEY_NOT_PUBLISHED_FOR_CLINICIAN);
        }

        if (!CLINICIAN_RESPONDENTS.contains(normalize(template.respondentCode()))) {
            throw ApiErrors.conflict("Этот опрос заполняет пациент — форма врача недоступна");
        }

        OffsetDateTime startedAt = ZonedDateTime
                .of(scheduleTime.today(), APPOINTMENT_TIME, scheduleTime.zone())
                .toOffsetDateTime();

        UUID instanceId = instanceGenerator.ensureInstance(
                patientId,
                template.templateId(),
                template.versionId(),
                startedAt
        );

        return instanceOf(instanceId);
    }

    // ── Ответы врача ────────────────────────────────────────────────

    /**
     * Сохранить ответы врача за пациента: та же запись, что у пациента, но
     * автором фиксируется аккаунт врача ({@code accountId}).
     *
     * <p>Доступ проверяется по пациенту прохождения (миграция 44): запись
     * ответа — такое же чтение/изменение данных пациента, как и чтение, и
     * без подтверждённой связи отвечает {@code 403}.
     */
    @Transactional
    public void saveAnswers(UUID instanceId, List<AnswerDto> answers, UUID accountId) {

        links.requireAcceptedInstance(accountId, instanceId);

        surveyService.saveAnswersAsClinician(instanceId, answers, accountId);
    }

    // ── Назначение опроса ───────────────────────────────────────────

    /**
     * Назначить опрос пациенту. Владение шаблоном проверяет
     * AssignmentService (как в существующем /api/constructor/.../assign):
     * любой врач видит своих пациентов, но назначает свои опросы.
     *
     * <p>До подтверждённой пациентом связи назначение недоступно
     * ({@code 403}, миграция 44): иначе consent обходился бы одним POST.
     */
    @Transactional
    public AssignmentService.AssignmentResult assign(
            UUID accountId,
            UUID patientId,
            UUID templateId
    ) {
        requirePatient(patientId);
        links.requireAcceptedLink(accountId, patientId);

        if (templateId == null) {
            throw ApiErrors.badRequest("Не указан опрос");
        }

        return assignmentService.assign(accountId, templateId, patientId);
    }

    // ── Опубликованные опросы врача ─────────────────────────────────

    /**
     * Опубликованные опросы для панелей «Назначить» и «Заполнить на приёме».
     *
     * С v176 список — только доступное врачу: публичные опросы и закрытые,
     * где он создатель или получил доступ кодом. Раньше отдавались все
     * опубликованные, и чужой закрытый опрос появлялся в списке, а
     * назначение падало с `403`. Отдельный список, потому что
     * GET /api/constructor/surveys не отдаёт respondent_code.
     */
    @Transactional(readOnly = true)
    public List<ClinicianSurveyDto> publishedSurveys(UUID accountId) {

        /*
         * Карточку и условие доступности (публичный OR создатель OR grant)
         * даёт репозиторий вьюхи v_survey_card (миграция 27) — тот же набор
         * и тот же порядок, что у прежнего запроса с JOIN LATERAL.
         */
        return surveyCards.findAvailableForClinician(accountId).stream()
                .map(card -> new ClinicianSurveyDto(
                        card.templateId(),
                        card.title(),
                        card.respondentCode(),
                        card.questionsCount(),
                        card.versionNumber() == null ? 0 : card.versionNumber()
                ))
                .toList();
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /**
     * Проверить, что пациент существует; иначе {@code 404}.
     *
     * Публичный, потому что это же правило нужно записям врача (заметки,
     * дата приёма): несуществующий UUID пациента — 404 до любых чтений и
     * записей, а не пустой список и не строка в новой таблице.
     */
    public void requirePatient(UUID patientId) {

        if (patientId == null) {
            throw ApiErrors.notFound(ApiErrors.PATIENT_NOT_FOUND);
        }

        Integer found = jdbc.queryForObject(
                "SELECT count(*) FROM users.users WHERE id = ?",
                Integer.class,
                patientId
        );

        if (found == null || found == 0) {
            throw ApiErrors.notFound(ApiErrors.PATIENT_NOT_FOUND);
        }
    }

    /**
     * Проверить, что это пациент, а не произвольная строка
     * {@code users.users}; иначе {@code 404}.
     *
     * <p>Строже, чем {@link #requirePatient}: тот проверяет только
     * существование. Здесь же — условие «пациента кабинета» из
     * {@link #PATIENT_FILTERS}: есть живой аккаунт с ролью {@code patient}
     * и нет служебных ролей ({@code clinician}/{@code survey_architect}/
     * {@code admin}). Нужно записи состава «моих» (миграция 31): врач не
     * должен добавлять в список другого врача или архитектора, у которых
     * тоже есть строка в {@code users.users}.
     */
    public void requirePatientRole(UUID patientId) {

        requirePatient(patientId);

        Boolean isPatient = jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1
                              FROM users.account_patient_links l
                              JOIN users.accounts a ON a.id = l.account_id
                             WHERE l.patient_id = ?
                               AND a.disabled_at IS NULL
                               AND EXISTS (SELECT 1 FROM users.account_roles r
                                            WHERE r.account_id = a.id
                                              AND r.role_code = 'patient')
                               AND NOT EXISTS (SELECT 1 FROM users.account_roles r
                                                WHERE r.account_id = a.id
                                                  AND r.role_code IN
                                                      ('clinician', 'survey_architect', 'admin'))
                        )
                        """,
                Boolean.class,
                patientId
        );

        if (!Boolean.TRUE.equals(isPatient)) {
            throw ApiErrors.notFound(ApiErrors.PATIENT_NOT_FOUND);
        }
    }

    private InstanceRow loadInstance(UUID instanceId) {

        // Название тоже из снимка версии: карточка прохождения не должна
        // зависеть от текущего названия редактируемого шаблона.
        List<InstanceRow> rows = jdbc.query("""
                        SELECT i.id, v.title, i.started_at, i.status, i.repeat_type
                          FROM surveys.survey_instances i
                          JOIN surveys.survey_template_versions v ON v.id = i.template_version_id
                         WHERE i.id = ?
                        """,
                (rs, rowNum) -> new InstanceRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("title"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getString("status"),
                        rs.getString("repeat_type")
                ),
                instanceId
        );

        if (rows.isEmpty()) {
            throw ApiErrors.notFound("Прохождение не найдено");
        }

        return rows.get(0);
    }

    private String dateOf(OffsetDateTime moment) {
        LocalDate date = scheduleTime.dateOf(moment);
        return date == null ? null : date.toString();
    }

    private static String clientStatus(String status) {
        return "completed".equalsIgnoreCase(status == null ? "" : status)
                ? "COMPLETED"
                : "PENDING";
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private record InstanceRow(
            UUID id,
            String title,
            OffsetDateTime startedAt,
            String status,
            String repeatType
    ) {
    }

    private record QuestionRow(
            UUID id,
            UUID templateQuestionId,
            String text,
            String type
    ) {
    }

    private record AnswerRow(
            UUID questionId,
            String value,
            OffsetDateTime answeredAt,
            String source,
            UUID authorAccountId
    ) {
    }
}
