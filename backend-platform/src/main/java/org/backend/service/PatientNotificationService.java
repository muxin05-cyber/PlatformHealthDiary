package org.backend.service;

import org.backend.dto.NotificationDto;
import org.backend.dto.NotificationsDto;
import org.backend.exception.ApiErrors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Лента уведомлений пациента и запись уведомлений при событиях опроса.
 *
 * <p>Пациент в API — это аккаунт из токена; строки {@code users.users}
 * находятся через {@link PatientResolver}, поэтому «свои» уведомления
 * пациента определяются токеном, а не параметром запроса: подставить чужой
 * {@code patientId} нельзя.
 *
 * <p><b>Кто пишет уведомления.</b> Сейчас единственный источник — остановка
 * опроса врачом: {@link SurveyPublicationService#archive} собирает адресатов
 * (у кого было активное назначение или есть прохождения этого шаблона) и
 * вызывает {@link #notifySurveyArchived}. Текст приходит готовым, из этого
 * класса, чтобы формулировка не зависела от того, какой экран её покажет.
 *
 * <p><b>Адресаты без дублей.</b> Один пациент может попасть в оба набора
 * (и назначение, и прохождение) — дубликаты убираются здесь, поэтому
 * {@code LinkedHashSet}: повторное уведомление об одном и том же событии
 * пациент получать не должен, а порядок строк остаётся предсказуемым.
 *
 * <p><b>Чтение идемпотентно.</b> Повторная отметка о прочтении не меняет
 * время первого прочтения ({@code coalesce(read_at, now())}): лента не
 * «прыгает», а «отметить всё прочитанным» можно вызывать сколько угодно раз.
 */
@Service
public class PatientNotificationService {

    private static final Logger log = LoggerFactory.getLogger(PatientNotificationService.class);

    /** Вид уведомления {@code surveys.patient_notifications.kind}. */
    public static final String KIND_SURVEY_ARCHIVED = "survey_archived";

    /** Заголовок уведомления об остановке опроса — контракт клиента. */
    public static final String SURVEY_ARCHIVED_TITLE = "Опрос остановлен";

    /**
     * Тело уведомления об остановке — контракт клиента: название опроса в
     * кавычках-«ёлочках», причина дословно. Собирается на сервере, чтобы web
     * и mobile показывали одну и ту же фразу.
     */
    static final String SURVEY_ARCHIVED_BODY =
            "Врач остановил прохождение опроса «%s». Причина: %s";

    /** Размер страницы по умолчанию и пределы {@code limit} (1–100). */
    static final int DEFAULT_LIMIT = 20;
    static final int MIN_LIMIT = 1;
    static final int MAX_LIMIT = 100;

    private static final String INSERT_NOTIFICATION = """
            INSERT INTO surveys.patient_notifications
                (patient_id, survey_template_id, kind, title, body, reason)
            VALUES (?, ?, ?, ?, ?, ?)
            """;

    private static final String SELECT_NOTIFICATIONS = """
            SELECT n.id, n.kind, n.title, n.body, n.created_at, n.read_at,
                   n.survey_template_id, t.title AS survey_title
              FROM surveys.patient_notifications n
              LEFT JOIN surveys.survey_templates t ON t.id = n.survey_template_id
             WHERE n.patient_id = ?
            """;

    /**
     * Новые сверху. {@code id DESC} — второй ключ порядка: у строк,
     * созданных одной транзакцией, {@code created_at} совпадает до
     * микросекунды, и без него порядок был бы недетерминирован.
     */
    private static final String ORDER_AND_LIMIT = """
             ORDER BY n.created_at DESC, n.id DESC
             LIMIT ?
            """;

    private static final String UNREAD_FILTER = " AND n.read_at IS NULL\n";

    private static final String COUNT_UNREAD = """
            SELECT count(*) FROM surveys.patient_notifications
             WHERE patient_id = ? AND read_at IS NULL
            """;

    private final JdbcTemplate jdbc;
    private final PatientResolver patientResolver;

    public PatientNotificationService(JdbcTemplate jdbc, PatientResolver patientResolver) {
        this.jdbc = jdbc;
        this.patientResolver = patientResolver;
    }

    // ── Запись: остановка опроса ────────────────────────────────────

    /**
     * Уведомить пациентов об остановке опроса.
     *
     * <p>Вызывается внутри транзакции удаления опроса: если уведомления не
     * записались, откатывается и архивация — пациент не должен остаться с
     * остановленным опросом без объяснения. Пустой список адресатов — не
     * ошибка: у опроса могло не быть ни назначений, ни прохождений.
     *
     * @param patientIds   адресаты ({@code users.users.id}); дубликаты
     *                     убираются, {@code null} игнорируется;
     * @param templateId   шаблон, о котором уведомление;
     * @param surveyTitle  название опроса на момент остановки;
     * @param reason       причина остановки (уже проверена и обрезана API)
     * @return сколько строк уведомлений записано (0 — адресатов не было)
     */
    @Transactional
    public int notifySurveyArchived(
            Collection<UUID> patientIds,
            UUID templateId,
            String surveyTitle,
            String reason
    ) {
        if (patientIds == null || patientIds.isEmpty()) {
            return 0;
        }

        LinkedHashSet<UUID> recipients = new LinkedHashSet<>();

        for (UUID patientId : patientIds) {
            if (patientId != null) {
                recipients.add(patientId);
            }
        }

        if (recipients.isEmpty()) {
            return 0;
        }

        String body = SURVEY_ARCHIVED_BODY.formatted(surveyTitle, reason);
        List<Object[]> rows = new ArrayList<>(recipients.size());

        for (UUID patientId : recipients) {
            rows.add(new Object[]{
                    patientId,
                    templateId,
                    KIND_SURVEY_ARCHIVED,
                    SURVEY_ARCHIVED_TITLE,
                    body,
                    reason
            });
        }

        jdbc.batchUpdate(INSERT_NOTIFICATION, rows);

        log.info(
                "Опрос {} остановлен: уведомлений записано {} (адресатов без дублей {})",
                templateId,
                rows.size(),
                recipients.size()
        );

        return rows.size();
    }

    // ── Чтение: лента пациента ──────────────────────────────────────

    /**
     * Лента уведомлений пациента по токену, новые сверху.
     *
     * @param accountId  аккаунт из токена;
     * @param limit      размер страницы; {@code null} — 20, вне 1–100 —
     *                   приводится к границе (а не 400: значение носит
     *                   технический характер и не должно ломать ленту);
     * @param unreadOnly только непрочитанные
     */
    @Transactional(readOnly = true)
    public NotificationsDto list(UUID accountId, Integer limit, boolean unreadOnly) {
        UUID patientId = patientResolver.resolvePatientId(accountId);
        int pageSize = normalizeLimit(limit);

        List<NotificationDto> items = jdbc.query(
                SELECT_NOTIFICATIONS + (unreadOnly ? UNREAD_FILTER : "") + ORDER_AND_LIMIT,
                (rs, rowNum) -> new NotificationDto(
                        rs.getLong("id"),
                        rs.getString("kind"),
                        rs.getString("title"),
                        rs.getString("body"),
                        rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("read_at", OffsetDateTime.class),
                        rs.getObject("survey_template_id", UUID.class),
                        rs.getString("survey_title")
                ),
                patientId,
                pageSize
        );

        Long unread = jdbc.queryForObject(COUNT_UNREAD, Long.class, patientId);

        return new NotificationsDto(items, unread == null ? 0L : unread);
    }

    // ── Отметки о прочтении ─────────────────────────────────────────

    /**
     * Отметить одно уведомление прочитанным. Идемпотентно: повторный вызов
     * возвращает 204 и не сдвигает время первого прочтения.
     *
     * @throws org.backend.exception.ApiException 404 «Уведомление не найдено» —
     *         уведомления нет или оно чужое (неразличимы намеренно)
     */
    @Transactional
    public void markRead(UUID accountId, long notificationId) {
        UUID patientId = patientResolver.resolvePatientId(accountId);

        int updated = jdbc.update("""
                UPDATE surveys.patient_notifications
                   SET read_at = coalesce(read_at, now())
                 WHERE id = ? AND patient_id = ?
                """,
                notificationId,
                patientId
        );

        if (updated == 0) {
            throw ApiErrors.notFound(ApiErrors.NOTIFICATION_NOT_FOUND);
        }
    }

    /**
     * Отметить прочитанными все уведомления пациента. Идемпотентно и
     * безопасно при пустой ленте: 204 в любом случае.
     *
     * @return сколько строк реально изменилось (для лога и тестов)
     */
    @Transactional
    public int markAllRead(UUID accountId) {
        UUID patientId = patientResolver.resolvePatientId(accountId);

        int updated = jdbc.update("""
                UPDATE surveys.patient_notifications
                   SET read_at = now()
                 WHERE patient_id = ? AND read_at IS NULL
                """,
                patientId
        );

        if (updated > 0) {
            log.info("Пациент {} прочитал все уведомления: {} строк", patientId, updated);
        }

        return updated;
    }

    /** Размер страницы: 20 по умолчанию, 1–100 после приведения к границе. */
    static int normalizeLimit(Integer limit) {
        if (limit == null) {
            return DEFAULT_LIMIT;
        }

        if (limit < MIN_LIMIT) {
            return MIN_LIMIT;
        }

        return Math.min(limit, MAX_LIMIT);
    }
}
