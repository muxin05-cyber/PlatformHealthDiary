package org.backend.service;

import org.backend.dto.ClinicianPatientRequestDto;
import org.backend.dto.ClinicianRemovedPatientDto;
import org.backend.security.CryptoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * «Мои пациенты» врача: состав личного списка кабинета и список удалённых
 * (миграция 31, таблица {@code users.clinician_patients}; согласие —
 * миграция 44).
 *
 * <h2>Что здесь происходит</h2>
 *
 * <ul>
 *   <li>добавить пациента в «мои» — это <b>запрос</b> пациенту
 *       ({@code status = 'pending'}, событие {@code patient_requested}).
 *       В «Моих пациентах» пациент появляется только после подтверждения
 *       ({@code POST /api/patients/doctor-requests/{id}/approve}): раньше врач
 *       получал доступ к карточке, опросам, ответам и статистике сразу, а
 *       пациент узнавал об этом последним;</li>
 *   <li>убрать пациента из «моих» — это <b>не</b> удаление данных: строки
 *       пациента, его прохождения, ответы и заметки остаются, уходит только
 *       пара из {@code clinician_patients}; событие {@code patient_removed}
 *       фиксирует, кто и когда убрал;</li>
 *   <li>вернуть из «удалённых» — снова запрос пациенту
 *       ({@code patient_requested}): согласие не передаётся вместе с
 *       пациентом, вернуть себе доступ в одностороннем порядке нельзя;</li>
 *   <li>список удалённых собирается из ленты: пациенты, у которых есть
 *       {@code patient_removed} или {@code patient_unlinked} (пациент убрал
 *       врача сам) и которых сейчас нет в «моих». Дата — последнее такое
 *       событие;</li>
 *   <li>список «Запросы» ({@link #pendingRequests}) — ожидающие ответа
 *       пациенты: только имя и дата запроса, без медицинских данных.</li>
 * </ul>
 *
 * <h2>Идемпотентность</h2>
 *
 * Повторное добавление/удаление возвращает {@code 204} без изменений и без
 * второй строки в истории: лента фиксирует изменения, а не попытки клиента.
 * Несуществующий пациент — {@code 404}: молча писать в список пару с UUID,
 * которого нет, значит прятать ошибку клиента.
 *
 * <h2>Права</h2>
 *
 * Все операции ограничены аккаунтом врача из токена — он приходит аргументом
 * из контроллера, поэтому «добавить чужому врачу» через API нельзя. Доступ к
 * данным пациента проверяет {@link ClinicianPatientLinks}: без
 * {@code status = 'accepted'} врачебные эндпоинты отвечают {@code 403}.
 *
 * <h2>Отличие от «скрытых» (миграция 30)</h2>
 *
 * {@link ClinicianHiddenPatientsService} — прежняя настройка отображения,
 * оставлена ради веба до переделки (deprecated). Новый сценарий — этот:
 * «мои пациенты» и «удалённые». Данные скрытых в «удалённые» не переносятся:
 * это разные действия, и превращать одно в другое без просьбы пользователя
 * нельзя.
 */
@Service
public class ClinicianPatientsService {

    private static final Logger log = LoggerFactory.getLogger(ClinicianPatientsService.class);

    /** Экран «Удалённые» — личный список врача; больше сотни ему не показывают. */
    static final int REMOVED_LIMIT = 500;

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final ClinicianService clinicians;
    private final ClinicianHistoryService history;

    public ClinicianPatientsService(
            JdbcTemplate jdbc,
            CryptoService crypto,
            ClinicianService clinicians,
            ClinicianHistoryService history
    ) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.clinicians = clinicians;
        this.history = history;
    }

    // ── Состав списка ───────────────────────────────────────────────

    /**
     * Отправить пациенту запрос на добавление в «мои» (миграция 44).
     *
     * <p>До миграции 44 этот вызов сразу создавал действующую связь: врач
     * видел карточку, прохождения, ответы, статистику и мог назначать опросы.
     * Теперь создаётся <b>запрос</b> ({@code status = 'pending'}), а доступ
     * появляется только после {@code POST /api/patients/doctor-requests/{id}/approve}
     * — пациента спрашивают, а не ставят перед фактом.
     *
     * <p>Идемпотентно:
     * <ul>
     *   <li>связь уже подтверждена ({@code accepted}) — ничего не меняется и
     *       событие не пишется: повторный POST не «переспрашивает»
     *       пациента;</li>
     *   <li>запрос уже отправлен ({@code pending}) — тоже без изменений:
     *       дата запроса не сдвигается, второго события нет;</li>
     *   <li>связи нет или пациент отклонил ({@code declined}) — запрос
     *       создаётся заново, дата обновляется, в ленту уходит
     *       {@code patient_requested}.</li>
     * </ul>
     *
     * @throws org.backend.exception.ApiException {@code 404} — нет такого
     *         пациента или это не пациент (нет роли {@code patient})
     */
    @Transactional
    public void addMine(UUID clinicianAccountId, UUID patientId) {

        clinicians.requirePatientRole(patientId);

        sendRequest(clinicianAccountId, patientId);
    }

    /**
     * Убрать пациента из «моих». Данные пациента не удаляются.
     *
     * <p>Повтор (пациента уже нет в «моих») — {@code 204} без записи в ленту:
     * событие — это изменение, а не повторный запрос клиента.
     *
     * @throws org.backend.exception.ApiException {@code 404} — нет такого пациента
     */
    @Transactional
    public void removeMine(UUID clinicianAccountId, UUID patientId) {

        clinicians.requirePatient(patientId);

        /*
         * Имя читается до удаления строки: после DELETE оно бы всё равно
         * читалось из users.users, но так событие и ответ описывают одно и то
         * же состояние, и нет вопроса «что записали, если пациент исчез».
         */
        String displayName = history.displayNameOf(patientId);

        int deleted = jdbc.update("""
                        DELETE FROM users.clinician_patients
                         WHERE clinician_account_id = ?
                           AND patient_id = ?
                        """,
                clinicianAccountId,
                patientId
        );

        if (deleted > 0) {
            history.recordPatientEvent(
                    clinicianAccountId,
                    patientId,
                    ClinicianHistoryService.PATIENT_REMOVED,
                    displayName
            );

            log.info("Врач {} убрал пациента {} из «моих»", clinicianAccountId, patientId);
        }
    }

    /**
     * Вернуть пациента из «удалённых»: снова отправить запрос.
     *
     * <p>Восстановление — тоже запрос (миграция 44): согласие не передаётся
     * вместе с пациентом, и врач не может вернуть себе доступ в одностороннем
     * порядке. Пациент увидит запрос в «Запросах» и подтвердит его, если
     * хочет продолжать наблюдение.
     *
     * <p>Повтор (пациент уже в «моих» или запрос уже висит) — {@code 204} без
     * изменений и без записи в ленту.
     *
     * @throws org.backend.exception.ApiException {@code 404} — нет такого
     *         пациента или это не пациент (нет роли {@code patient})
     */
    @Transactional
    public void restore(UUID clinicianAccountId, UUID patientId) {

        clinicians.requirePatientRole(patientId);

        sendRequest(clinicianAccountId, patientId);
    }

    /**
     * Запрос пациенту: строка создаётся заново или переводится из
     * {@code declined} в {@code pending}.
     *
     * <p>Событие пишется только при реальном изменении: у уже подтверждённой
     * связи и у ожидающего запроса {@code POST} ничего не меняет, и лента не
     * должна наполняться повторами клиента.
     */
    private void sendRequest(UUID clinicianAccountId, UUID patientId) {

        String status = currentStatus(clinicianAccountId, patientId);

        if (ClinicianPatientLinks.ACCEPTED.equals(status)
                || ClinicianPatientLinks.PENDING.equals(status)) {
            return;
        }

        String displayName = history.displayNameOf(patientId);

        upsertRequest(clinicianAccountId, patientId);

        history.recordPatientEvent(
                clinicianAccountId,
                patientId,
                ClinicianHistoryService.PATIENT_REQUESTED,
                displayName
        );

        log.info("Врач {} отправил пациенту {} запрос на добавление в «мои»",
                clinicianAccountId, patientId);
    }

    /** Текущий статус связи; {@code null} — строки нет. */
    private String currentStatus(UUID clinicianAccountId, UUID patientId) {

        List<String> rows = jdbc.query(
                """
                        SELECT status
                          FROM users.clinician_patients
                         WHERE clinician_account_id = ?
                           AND patient_id = ?
                        """,
                (rs, rowNum) -> rs.getString(1),
                clinicianAccountId,
                patientId
        );

        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * Вставить запрос или перевести отклонённую связь обратно в
     * {@code pending}.
     *
     * <p>{@code ON CONFLICT} — не «проверить и вставить»: два быстрых POST из
     * одной вкладки не должны падать на первичном ключе пары «врач + пациент».
     * {@code requested_at} обновляется (это новый запрос), {@code responded_at}
     * сбрасывается: прежний ответ относился к прошлому запросу.
     */
    private void upsertRequest(UUID clinicianAccountId, UUID patientId) {

        jdbc.update("""
                        INSERT INTO users.clinician_patients AS cp
                            (clinician_account_id, patient_id, status,
                             requested_at, requested_by_account_id)
                        VALUES (?, ?, 'pending', now(), ?)
                        ON CONFLICT (clinician_account_id, patient_id) DO UPDATE
                           SET status = 'pending',
                               requested_at = now(),
                               responded_at = NULL,
                               requested_by_account_id = EXCLUDED.requested_by_account_id
                        """,
                clinicianAccountId,
                patientId,
                clinicianAccountId
        );
    }

    // ── Удалённые ───────────────────────────────────────────────────

    /**
     * Пациенты, убранные из «моих»: недавно убранные сверху.
     *
     * <p>Источник — лента: «удалённость» восстанавливается по последнему
     * событию {@code patient_removed} (врач убрал пациента) или
     * {@code patient_unlinked} (пациент убрал врача сам, миграция 44) для
     * пациента, которого сейчас нет в действующей связи. Восстановленный или
     * подтверждённый пациент в список не попадает: у него есть строка
     * {@code clinician_patients} со статусом {@code pending} или
     * {@code accepted} — значит, он снова в работе.
     *
     * <p>Дата — дата последнего такого события; имя берётся по общему правилу
     * кабинета, а если пациента уже удалили из базы — из
     * {@code details.displayName} события.
     */
    @Transactional(readOnly = true)
    public List<ClinicianRemovedPatientDto> removed(UUID clinicianAccountId) {

        return jdbc.query("""
                        WITH removed AS (
                            SELECT h.patient_id,
                                   max(h.created_at) AS removed_at
                              FROM users.clinician_history h
                             WHERE h.clinician_account_id = ?
                               AND h.event_type IN ('patient_removed', 'patient_unlinked')
                               AND h.patient_id IS NOT NULL
                             GROUP BY h.patient_id
                             HAVING NOT EXISTS (
                                    SELECT 1
                                      FROM users.clinician_patients cp
                                     WHERE cp.clinician_account_id = ?
                                       AND cp.patient_id = h.patient_id
                                       AND cp.status IN ('pending', 'accepted'))
                        )
                        SELECT r.patient_id,
                               r.removed_at,
                               u.name,
                               u.surname,
                               linked.account_id,
                               linked.email,
                               (SELECT h.details::text
                                  FROM users.clinician_history h
                                 WHERE h.clinician_account_id = ?
                                   AND h.patient_id = r.patient_id
                                   AND h.event_type IN ('patient_removed', 'patient_unlinked')
                                 ORDER BY h.created_at DESC
                                 LIMIT 1) AS details_text
                          FROM removed r
                          LEFT JOIN users.users u ON u.id = r.patient_id
                          LEFT JOIN LATERAL (
                               SELECT a.id AS account_id, a.email
                                 FROM users.account_patient_links l
                                 JOIN users.accounts a ON a.id = l.account_id
                                WHERE l.patient_id = u.id
                                ORDER BY (a.disabled_at IS NULL) DESC, l.created_at
                                LIMIT 1
                          ) linked ON true
                         ORDER BY r.removed_at DESC, r.patient_id
                         LIMIT ?
                        """,
                this::mapRemoved,
                clinicianAccountId,
                clinicianAccountId,
                clinicianAccountId,
                REMOVED_LIMIT
        );
    }

    // ── Запросы ─────────────────────────────────────────────────────

    /**
     * Пациенты, которые ещё не ответили на запрос врача («Запросы», миграция
     * 44): новые сверху.
     *
     * <p>Только имя и дата запроса: до подтверждения врач не видит ни почты,
     * ни профиля, ни прохождений пациента — иначе согласие превратилось бы в
     * формальность. Полный список «Мои пациенты» ({@code GET
     * /api/clinician/patients}) и аналитика кабинета считаются по
     * подтверждённым связям ({@code status = 'accepted'}).
     */
    @Transactional(readOnly = true)
    public List<ClinicianPatientRequestDto> pendingRequests(UUID clinicianAccountId) {

        return jdbc.query("""
                        SELECT cp.id AS request_id,
                               cp.patient_id,
                               cp.requested_at,
                               u.name,
                               u.surname,
                               linked.email
                          FROM users.clinician_patients cp
                          JOIN users.users u ON u.id = cp.patient_id
                          LEFT JOIN LATERAL (
                               SELECT a.email
                                 FROM users.account_patient_links l
                                 JOIN users.accounts a ON a.id = l.account_id
                                WHERE l.patient_id = u.id
                                ORDER BY (a.disabled_at IS NULL) DESC, l.created_at
                                LIMIT 1
                          ) linked ON true
                         WHERE cp.clinician_account_id = ?
                           AND cp.status = 'pending'
                         ORDER BY cp.requested_at DESC, cp.patient_id
                        """,
                (rs, rowNum) -> new ClinicianPatientRequestDto(
                        rs.getObject("request_id", UUID.class),
                        rs.getObject("patient_id", UUID.class),
                        displayName(
                                rs.getString("name"),
                                rs.getString("surname"),
                                rs.getString("email")
                        ),
                        rs.getObject("requested_at", OffsetDateTime.class)
                ),
                clinicianAccountId
        );
    }

    /**
     * Имя пациента в «Запросах»: правило то же, что в списке и ленте кабинета
     * (расшифрованные имя и фамилия, иначе почта, иначе «Пациент»), иначе один
     * и тот же человек назывался бы в двух списках по-разному.
     */
    private String displayName(String encryptedName, String encryptedSurname, String encryptedEmail) {

        String name = crypto.decryptOrNull(encryptedName);
        String surname = crypto.decryptOrNull(encryptedSurname);
        String email = crypto.decryptOrNull(encryptedEmail);

        String displayName = ((name == null ? "" : name) + " "
                + (surname == null ? "" : surname)).trim();

        if (!displayName.isEmpty()) {
            return displayName;
        }

        return email == null || email.isBlank() ? "Пациент" : email;
    }

    /**
     * Строка «удалённого» пациента.
     *
     * <p>Имя: расшифрованные имя и фамилия, иначе почта, иначе сохранённое в
     * событии {@code details.displayName} (пациента уже нет в базе), иначе
     * «Пациент» — правило то же, что в списке кабинета.
     */
    private ClinicianRemovedPatientDto mapRemoved(ResultSet rs, int rowNum) throws SQLException {

        String name = crypto.decryptOrNull(rs.getString("name"));
        String surname = crypto.decryptOrNull(rs.getString("surname"));
        String email = crypto.decryptOrNull(rs.getString("email"));

        String displayName = ((name == null ? "" : name) + " " + (surname == null ? "" : surname)).trim();

        if (displayName.isEmpty()) {
            displayName = email == null || email.isBlank() ? null : email;
        }

        if (displayName == null) {
            displayName = history.storedNameOf(rs.getString("details_text"));
        }

        return new ClinicianRemovedPatientDto(
                rs.getObject("patient_id", UUID.class),
                rs.getObject("account_id", UUID.class),
                displayName == null ? "Пациент" : displayName,
                email,
                rs.getObject("removed_at", OffsetDateTime.class)
        );
    }
}
