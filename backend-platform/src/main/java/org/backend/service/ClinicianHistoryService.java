package org.backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.dto.ClinicianHistoryEventDto;
import org.backend.security.CryptoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Лента событий кабинета врача (миграция 31, таблица
 * {@code users.clinician_history}).
 *
 * <h2>Что попадает в ленту</h2>
 *
 * <ul>
 *   <li>{@link #PATIENT_ADDED} — врач добавил пациента в «мои»
 *       (POST .../mine);</li>
 *   <li>{@link #PATIENT_REMOVED} — врач убрал пациента из «моих»
 *       (DELETE .../mine);</li>
 *   <li>{@link #PATIENT_RESTORED} — вернул из «удалённых»
 *       (POST .../restore);</li>
 *   <li>{@link #NOTE_ADDED} — в кабинете добавлена заметка по пациенту.
 *       Пишется <b>всем</b> врачам, у кого пациент в «моих»: заметка личная,
 *       но факт «врач работал с пациентом» — часть ленты кабинета;</li>
 *   <li>{@link #SURVEY_COMPLETED} — прохождение пациента завершено
 *       (переход статуса в {@code completed} в
 *       {@link SurveyService#recomputeProgress}). Пишется так же — всем, у кого
 *       пациент в «моих».</li>
 *   <li>{@link #SURVEY_REMOVED} — пациент отменил прохождение опроса:
 *       убрал его из «Моих опросов»
 *       ({@link AssignmentService#removeOwnAssignment}). Пишется так же — всем,
 *       у кого пациент в «моих»; блок новостей кабинета аналитика показывает
 *       это как «пациент отменил опрос».</li>
 *   <li>{@link #PATIENT_REQUESTED} — врач отправил пациенту запрос на
 *       добавление ({@link ClinicianPatientsService#addMine});</li>
 *   <li>{@link #PATIENT_ACCEPTED} / {@link #PATIENT_DECLINED} — пациент
 *       ответил на запрос ({@link PatientDoctorsService#approve} /
 *       {@link PatientDoctorsService#decline}): это и есть уведомление врача
 *       о решении — отдельной почтовой рассылки в проекте нет;</li>
 *   <li>{@link #PATIENT_UNLINKED} — пациент убрал врача из своих
 *       ({@link PatientDoctorsService#removeDoctor}).</li>
 * </ul>
 *
 * <h2>Почему отдельная таблица, а не «скрытые»</h2>
 *
 * {@code users.clinician_hidden_patients} (миграция 30) хранит только текущее
 * состояние «скрыт / не скрыт» — из него нельзя получить ни тип события, ни
 * дату удаления, ни текст заметки. Лента — это последовательность событий, и
 * для неё нужна своя таблица. Скрытие остаётся как есть (deprecated, см.
 * {@link ClinicianHiddenPatientsService}).
 *
 * <h2>Событие переживает пациента</h2>
 *
 * {@code patient_id} — {@code ON DELETE SET NULL}: когда аккаунт пациента
 * удаляют, события остаются, а имя, зафиксированное на момент события, лежит
 * в {@code details.displayName} и отдаётся вместо ссылки на пациента.
 *
 * <h2>Ошибки истории не ломают основной сценарий</h2>
 *
 * Запись события — побочное действие: заметка или удаление опроса должны
 * сохраниться, даже если лента недоступна. Поэтому {@link #recordNoteAdded},
 * {@link #recordSurveyCompleted}, {@link #recordSurveyRemoved} и
 * {@link #recordPatientEvent} выполняются в отдельной транзакции
 * ({@code REQUIRES_NEW}) и гасят исключение внутри, записывая WARN.
 * Отдельная транзакция важна не только ради чистоты: сбой SQL
 * в той же транзакции, что основная операция, переводит её в состояние
 * {@code aborted} (PostgreSQL) — даже пойманный {@code DataAccessException}
 * оборачивался бы в {@code UnexpectedRollbackException} при коммите заметки
 * или завершения опроса. Вложенный сбой не помечает родительскую транзакцию,
 * потому что исключение не покидает метод истории. Сама таблица проверяется
 * {@code SchemaVerifier} до старта.
 */
@Service
public class ClinicianHistoryService {

    private static final Logger log = LoggerFactory.getLogger(ClinicianHistoryService.class);

    /** Тип события: пациент добавлен в «мои». */
    public static final String PATIENT_ADDED = "patient_added";

    /** Тип события: пациент убран из «моих». */
    public static final String PATIENT_REMOVED = "patient_removed";

    /** Тип события: пациент возвращён из «удалённых». */
    public static final String PATIENT_RESTORED = "patient_restored";

    /** Тип события: добавлена заметка врача. */
    public static final String NOTE_ADDED = "note_added";

    /** Тип события: пациент завершил прохождение. */
    public static final String SURVEY_COMPLETED = "survey_completed";

    /** Тип события: пациент отменил прохождение (убрал опрос из «Моих опросов»). */
    public static final String SURVEY_REMOVED = "survey_removed";

    /**
     * Тип события: врач отправил пациенту запрос на добавление в «Мои
     * пациенты» (миграция 44). До согласия это единственный след: врач видит
     * пациента только в списке «Запросы».
     */
    public static final String PATIENT_REQUESTED = "patient_requested";

    /** Тип события: пациент подтвердил запрос — связь действует. */
    public static final String PATIENT_ACCEPTED = "patient_accepted";

    /** Тип события: пациент отклонил запрос — доступа нет. */
    public static final String PATIENT_DECLINED = "patient_declined";

    /**
     * Тип события: пациент убрал врача из своих
     * ({@code DELETE /api/patients/doctors/{id}}): доступ закрыт, данные
     * остаются в базе.
     */
    public static final String PATIENT_UNLINKED = "patient_unlinked";

    /** Сколько событий отдаёт лента по умолчанию. */
    public static final int DEFAULT_LIMIT = 50;

    /**
     * Потолок ленты: экран «История» показывает последние события, а не
     * выгрузку всей таблицы. Больше — отдельная задача с постраничностью.
     */
    public static final int MAX_LIMIT = 200;

    /** Имя пациента, когда имени нет вовсе (то же правило, что в списке). */
    private static final String UNKNOWN_PATIENT = "Пациент";

    private static final TypeReference<Map<String, Object>> DETAILS_TYPE = new TypeReference<>() {
    };

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final ObjectMapper objectMapper;

    public ClinicianHistoryService(JdbcTemplate jdbc, CryptoService crypto, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.objectMapper = objectMapper;
    }

    // ── Запись событий ──────────────────────────────────────────────

    /**
     * Событие про пациента для одного врача (добавил / убрал / восстановил).
     *
     * @param displayName имя на момент события; сохраняется в
     *                    {@code details.displayName}, чтобы лента осталась
     *                    читаемой после удаления пациента
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordPatientEvent(
            UUID clinicianAccountId,
            UUID patientId,
            String eventType,
            String displayName
    ) {

        try {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("displayName", displayName);

            insert(clinicianAccountId, patientId, eventType, details);
        } catch (RuntimeException exception) {
            // Добавление/удаление/восстановление пациента важнее ленты: сбой
            // истории не должен откатывать изменение списка «моих».
            log.warn("Не удалось записать событие {} по пациенту {}",
                    eventType, patientId, exception);
        }
    }

    /**
     * «Добавлена заметка»: событие каждому врачу, у кого пациент в «моих».
     *
     * <p>В событие попадает только сам факт и id заметки: текст заметки
     * личный и шифрованный ({@code clinician_patient_notes.body_encrypted}),
     * его в ленте быть не должно — иначе он утёк бы всем врачам, у кого
     * пациент в «моих».
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordNoteAdded(UUID patientId, UUID noteId) {

        try {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("displayName", displayNameOf(patientId));
            details.put("noteId", noteId == null ? null : noteId.toString());

            fanOut(patientId, NOTE_ADDED, details);
        } catch (RuntimeException exception) {
            // Заметка важнее ленты: сбой истории не должен её откатывать.
            log.warn("Не удалось записать событие note_added по пациенту {}", patientId, exception);
        }
    }

    /**
     * «Опрос пройден»: событие каждому врачу, у кого пациент в «моих».
     *
     * <p>Название опроса берётся из снимка версии прохождения — тем же
     * значением, что видит кабинет в карточке пациента; ленивые связи
     * JPA-сущности не используются, запрос идёт по id прохождения.
     *
     * @param instanceId {@code surveys.survey_instances.id}
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSurveyCompleted(UUID instanceId) {

        if (instanceId == null) {
            return;
        }

        try {
            List<CompletedInstance> rows = jdbc.query("""
                            SELECT i.user_id, v.title
                              FROM surveys.survey_instances i
                              JOIN surveys.survey_template_versions v
                                ON v.id = i.template_version_id
                             WHERE i.id = ?
                            """,
                    (rs, rowNum) -> new CompletedInstance(
                            rs.getObject("user_id", UUID.class),
                            rs.getString("title")
                    ),
                    instanceId
            );

            if (rows.isEmpty()) {
                return;
            }

            UUID patientId = rows.get(0).patientId();

            Map<String, Object> details = new LinkedHashMap<>();
            details.put("displayName", displayNameOf(patientId));
            details.put("surveyTitle", rows.get(0).title());
            details.put("instanceId", instanceId.toString());

            fanOut(patientId, SURVEY_COMPLETED, details);
        } catch (RuntimeException exception) {
            log.warn("Не удалось записать событие survey_completed по прохождению {}",
                    instanceId, exception);
        }
    }

    /**
     * «Опрос отменён»: пациент убрал опрос из «Моих опросов», событие каждому
     * врачу, у кого пациент в «моих».
     *
     * <p>Название опроса приходит от вызывающего: у назначения нет собственной
     * версии, а {@link AssignmentService#removeOwnAssignment} уже читает
     * карточку шаблона (название из {@code surveys.v_survey_card} — то же,
     * что пациент видит в «Моих опросах»). Снимок не берётся: отмена не
     * привязана к конкретному прохождению, и перепубликация шаблона после
     * события название в ленте не меняет.
     *
     * @param patientId   {@code users.users.id} пациента, отменившего опрос;
     * @param templateId  {@code surveys.survey_templates.id} отменённого опроса;
     * @param surveyTitle название опроса на момент события (может быть
     *                    {@code null}, если карточка его не дала)
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSurveyRemoved(UUID patientId, UUID templateId, String surveyTitle) {

        if (patientId == null) {
            return;
        }

        try {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("displayName", displayNameOf(patientId));
            details.put("surveyTitle", blankToNull(surveyTitle));
            details.put("templateId", templateId == null ? null : templateId.toString());

            fanOut(patientId, SURVEY_REMOVED, details);
        } catch (RuntimeException exception) {
            // Отмена опроса важнее ленты: сбой истории не должен её откатывать.
            log.warn("Не удалось записать событие survey_removed по пациенту {}",
                    patientId, exception);
        }
    }

    /**
     * Одна строка истории на каждого врача, у которого пациент в «моих» —
     * то есть у кого связь <b>подтверждена</b> ({@code status = 'accepted'},
     * миграция 44).
     *
     * <p>Врач с {@code pending}-запросом события не получает: он ещё не
     * допущен к пациенту, и «заметка о пациенте» в его ленте означала бы
     * утечку факта наблюдения. Отклонённые ({@code declined}) — тоже нет.
     * Пациента нет ни у кого — ноль строк и ноль записей: лента кабинета
     * не должна получать события о чужих пациентах.
     */
    private void fanOut(UUID patientId, String eventType, Map<String, Object> details) {

        if (patientId == null) {
            return;
        }

        int inserted = jdbc.update("""
                        INSERT INTO users.clinician_history
                            (clinician_account_id, patient_id, event_type, details)
                        SELECT cp.clinician_account_id, cp.patient_id, ?, ?::jsonb
                          FROM users.clinician_patients cp
                         WHERE cp.patient_id = ?
                           AND cp.status = 'accepted'
                        """,
                eventType,
                json(details),
                patientId
        );

        if (inserted > 0) {
            log.debug("Записано {} событий {} по пациенту {}", inserted, eventType, patientId);
        }
    }

    private void insert(
            UUID clinicianAccountId,
            UUID patientId,
            String eventType,
            Map<String, Object> details
    ) {

        jdbc.update("""
                        INSERT INTO users.clinician_history
                            (clinician_account_id, patient_id, event_type, details)
                        VALUES (?, ?, ?, ?::jsonb)
                        """,
                clinicianAccountId,
                patientId,
                eventType,
                json(details)
        );
    }

    // ── Чтение ленты ────────────────────────────────────────────────

    /**
     * Лента событий текущего врача, новые сверху.
     *
     * @param limit сколько событий вернуть; {@code null}/&lt;=0 — значение по
     *              умолчанию, больше {@link #MAX_LIMIT} — обрезается до него
     */
    @Transactional(readOnly = true)
    public List<ClinicianHistoryEventDto> history(UUID clinicianAccountId, Integer limit) {

        return jdbc.query("""
                        SELECT h.id,
                               h.event_type,
                               h.created_at,
                               h.patient_id,
                               h.details::text AS details_text,
                               u.name,
                               u.surname,
                               linked.email
                          FROM users.clinician_history h
                          LEFT JOIN users.users u ON u.id = h.patient_id
                          LEFT JOIN LATERAL (
                               SELECT a.email
                                 FROM users.account_patient_links l
                                 JOIN users.accounts a ON a.id = l.account_id
                                WHERE l.patient_id = u.id
                                ORDER BY (a.disabled_at IS NULL) DESC, l.created_at
                                LIMIT 1
                          ) linked ON true
                         WHERE h.clinician_account_id = ?
                         ORDER BY h.created_at DESC, h.id
                         LIMIT ?
                        """,
                this::mapEvent,
                clinicianAccountId,
                clampLimit(limit)
        );
    }

    /** Ограничение ленты: по умолчанию {@link #DEFAULT_LIMIT}, не больше {@link #MAX_LIMIT}. */
    static int clampLimit(Integer limit) {

        if (limit == null || limit <= 0) {
            return DEFAULT_LIMIT;
        }

        return Math.min(limit, MAX_LIMIT);
    }

    private ClinicianHistoryEventDto mapEvent(ResultSet rs, int rowNum) throws SQLException {

        UUID patientId = rs.getObject("patient_id", UUID.class);
        Map<String, Object> details = readDetails(rs.getString("details_text"));

        String storedName = storedName(details);

        String displayName = patientId == null
                ? storedName
                : displayNameOf(rs.getString("name"), rs.getString("surname"), rs.getString("email"));

        String type = rs.getString("event_type");

        return new ClinicianHistoryEventDto(
                rs.getObject("id", UUID.class),
                type,
                rs.getObject("created_at", OffsetDateTime.class),
                new ClinicianHistoryEventDto.Patient(
                        patientId,
                        displayName == null ? UNKNOWN_PATIENT : displayName
                ),
                summary(type, details, displayName),
                details
        );
    }

    /**
     * Строка для ленты. Собирается на сервере, потому что она одинаковая для
     * веба и для будущего мобильного кабинета; машинные данные остаются в
     * {@code details}.
     */
    private static String summary(String type, Map<String, Object> details, String displayName) {

        String who = displayName == null ? UNKNOWN_PATIENT : displayName;

        return switch (type == null ? "" : type) {
            case PATIENT_ADDED -> "Пациент " + who + " добавлен в «Мои пациенты»";
            case PATIENT_REMOVED -> "Пациент " + who + " убран из «Моих пациентов»";
            case PATIENT_RESTORED -> "Пациент " + who + " восстановлен в «Моих пациентах»";
            case PATIENT_REQUESTED ->
                    "Пациенту " + who + " отправлен запрос на добавление в «Мои пациенты»";
            case PATIENT_ACCEPTED -> "Пациент " + who + " подтвердил добавление врача";
            case PATIENT_DECLINED -> "Пациент " + who + " отклонил запрос врача";
            case PATIENT_UNLINKED -> "Пациент " + who + " убрал врача из своих";
            case NOTE_ADDED -> "Новая заметка о пациенте " + who;
            case SURVEY_COMPLETED -> {
                String title = textValue(details, "surveyTitle");
                yield title == null
                        ? "Пациент " + who + " завершил прохождение опроса"
                        : "Пациент " + who + " завершил опрос «" + title + "»";
            }
            case SURVEY_REMOVED -> {
                String title = textValue(details, "surveyTitle");
                yield title == null
                        ? "Пациент " + who + " отменил опрос"
                        : "Пациент " + who + " отменил опрос «" + title + "»";
            }
            default -> "Событие по пациенту " + who;
        };
    }

    private static String textValue(Map<String, Object> details, String key) {

        Object value = details.get(key);

        return value == null ? null : blankToNull(value.toString());
    }

    /**
     * Имя, сохранённое в событии ({@code details.displayName}): оно остаётся
     * читаемым и после удаления пациента, когда {@code patient_id} стал
     * {@code null}. Чужой/битый JSON — {@code null}, без исключения.
     */
    public String storedNameOf(String detailsText) {

        return storedName(readDetails(detailsText));
    }

    private static String storedName(Map<String, Object> details) {

        Object value = details.get("displayName");

        return value == null ? null : blankToNull(value.toString());
    }

    // ── Имя пациента ────────────────────────────────────────────────

    /**
     * Отображаемое имя пациента по {@code users.users.id}; {@code null} —
     * строки нет (пациент удалён) или имя не расшифровалось.
     *
     * <p>Правило имени то же, что в списке кабинета (расшифрованные имя и
     * фамилия, иначе почта, иначе «Пациент»): событие и список не должны
     * называть одного пациента по-разному.
     */
    @Transactional(readOnly = true)
    public String displayNameOf(UUID patientId) {

        if (patientId == null) {
            return null;
        }

        List<String> names = jdbc.query("""
                        SELECT u.name,
                               u.surname,
                               linked.email
                          FROM users.users u
                          LEFT JOIN LATERAL (
                               SELECT a.email
                                 FROM users.account_patient_links l
                                 JOIN users.accounts a ON a.id = l.account_id
                                WHERE l.patient_id = u.id
                                ORDER BY (a.disabled_at IS NULL) DESC, l.created_at
                                LIMIT 1
                          ) linked ON true
                         WHERE u.id = ?
                        """,
                (rs, rowNum) -> displayNameOf(
                        rs.getString("name"),
                        rs.getString("surname"),
                        rs.getString("email")
                ),
                patientId
        );

        return names.isEmpty() ? null : names.get(0);
    }

    /** Расшифровка и правило имени: имя + фамилия, иначе почта, иначе {@code null}. */
    private String displayNameOf(String encryptedName, String encryptedSurname, String encryptedEmail) {

        String name = crypto.decryptOrNull(encryptedName);
        String surname = crypto.decryptOrNull(encryptedSurname);
        String email = crypto.decryptOrNull(encryptedEmail);

        String displayName = ((name == null ? "" : name) + " " + (surname == null ? "" : surname)).trim();

        if (!displayName.isEmpty()) {
            return displayName;
        }

        return email == null || email.isBlank() ? null : email;
    }

    // ── JSON ────────────────────────────────────────────────────────

    private String json(Map<String, Object> details) {

        try {
            return objectMapper.writeValueAsString(details);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            // Такого случиться не должно: в details только строки.
            log.warn("Не удалось сериализовать details события кабинета", exception);
            return "{}";
        }
    }

    private Map<String, Object> readDetails(String text) {

        if (text == null || text.isBlank()) {
            return new LinkedHashMap<>();
        }

        try {
            Map<String, Object> details = objectMapper.readValue(text, DETAILS_TYPE);
            return details == null ? new LinkedHashMap<>() : details;
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            log.warn("Не удалось разобрать details события кабинета — отдаём пустой объект", exception);
            return new LinkedHashMap<>();
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Прохождение, которое завершилось: пациент и название опроса. */
    private record CompletedInstance(UUID patientId, String title) {
    }
}
