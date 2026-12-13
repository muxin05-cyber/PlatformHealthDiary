package org.backend.service;

import org.backend.dto.PatientDoctorDto;
import org.backend.dto.PatientDoctorRequestDto;
import org.backend.exception.ApiErrors;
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
 * Сторона пациента в модели согласия (миграция 44): запросы врачей,
 * подтверждение, отказ и список «Мои врачи».
 *
 * <h2>Что видит пациент</h2>
 *
 * <ul>
 *   <li>{@link #requests} — {@code GET /api/patients/doctor-requests}: кто
 *       просится в его врачи, что о враче известно (имя, клиника,
 *       специальность) и какие данные откроются после подтверждения
 *       ({@link PatientDoctorRequestDto#DATA_SCOPES}). Медицинских данных
 *       врача здесь нет — только то, что нужно для решения;</li>
 *   <li>{@link #doctors} — {@code GET /api/patients/doctors}: подтверждённые
 *       связи и ещё не отвеченные запросы с датой «у врача с …»;</li>
 *   <li>{@link #approve} / {@link #decline} — ответ на запрос по его id
 *       ({@code requestId} = {@code users.clinician_patients.id});</li>
 *   <li>{@link #removeDoctor} — пациент убирает врача из своих: связь
 *       становится {@code declined}, врач теряет доступ, а в его ленте
 *       появляется событие {@code patient_unlinked}.</li>
 * </ul>
 *
 * <h2>Идемпотентность</h2>
 *
 * Повторный {@code approve} уже подтверждённой связи и повторный
 * {@code decline} уже отклонённой — {@code 204} без изменений и без второго
 * события в ленте врача: лента фиксирует решения, а не повторы запросов
 * клиента. Подтвердить отклонённый запрос можно (пациент передумал) — это его
 * данные; нового запроса от врача для этого не требуется.
 *
 * <h2>Чужие запросы</h2>
 *
 * Запрос ищется парой «id + текущий пациент», поэтому чужой {@code requestId}
 * для этого пациента неотличим от несуществующего — {@code 404 «Запрос не
 * найден»}. По коду ответа нельзя перебрать идентификаторы чужих запросов.
 *
 * <h2>Лента врача</h2>
 *
 * Решения пациента пишутся в {@code users.clinician_history} того врача, к
 * которому относятся ({@link ClinicianHistoryService#recordPatientEvent}):
 * {@code patient_accepted}, {@code patient_declined},
 * {@code patient_unlinked}. Это и есть «уведомление врача»: кабинет показывает
 * событие в ленте, отдельной почтовой рассылки в проекте нет.
 */
@Service
public class PatientDoctorsService {

    private static final Logger log = LoggerFactory.getLogger(PatientDoctorsService.class);

    /** Имя врача, когда профиль не заполнен (то же правило, что «Пациент»). */
    static final String UNKNOWN_DOCTOR = "Врач";

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final PatientResolver patients;
    private final ClinicianHistoryService history;

    public PatientDoctorsService(
            JdbcTemplate jdbc,
            CryptoService crypto,
            PatientResolver patients,
            ClinicianHistoryService history
    ) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.patients = patients;
        this.history = history;
    }

    // ── Запросы врачей ──────────────────────────────────────────────

    /**
     * Запросы врачей, ожидающие ответа пациента: новые сверху.
     *
     * <p>Только {@code status = 'pending'}: подтверждённые связи живут в
     * списке «Мои врачи», отклонённые — нигде (это решение пациента, и
     * показывать его повторно как предложение нельзя).
     */
    @Transactional(readOnly = true)
    public List<PatientDoctorRequestDto> requests(UUID accountId) {

        UUID patientId = patients.resolvePatientId(accountId);

        return jdbc.query("""
                        SELECT cp.id AS request_id,
                               cp.clinician_account_id,
                               cp.requested_at,
                               dp.first_name_encrypted,
                               dp.last_name_encrypted,
                               dp.profession_encrypted,
                               dp.workplace_encrypted
                          FROM users.clinician_patients cp
                          LEFT JOIN users.doctor_profiles dp
                            ON dp.account_id = cp.clinician_account_id
                         WHERE cp.patient_id = ?
                           AND cp.status = 'pending'
                         ORDER BY cp.requested_at DESC, cp.clinician_account_id
                        """,
                this::mapRequest,
                patientId
        );
    }

    /**
     * Подтвердить запрос: связь становится действующей, врач получает доступ
     * к данным пациента.
     *
     * <p>Повтор — {@code 204} без изменений; отклонённый ранее запрос
     * подтвердить можно (пациент передумал), событие в ленту врача пишется
     * только при реальной смене состояния.
     *
     * @throws org.backend.exception.ApiException {@code 404} — запроса с таким
     *         id у этого пациента нет
     */
    @Transactional
    public void approve(UUID accountId, UUID requestId) {

        UUID patientId = patients.resolvePatientId(accountId);
        RequestRow request = lock(patientId, requestId);

        if (ClinicianPatientLinks.ACCEPTED.equals(request.status())) {
            return;
        }

        respond(requestId, patientId, ClinicianPatientLinks.ACCEPTED);

        history.recordPatientEvent(
                request.clinicianAccountId(),
                patientId,
                ClinicianHistoryService.PATIENT_ACCEPTED,
                history.displayNameOf(patientId)
        );

        log.info("Пациент {} подтвердил запрос врача {}", patientId, request.clinicianAccountId());
    }

    /**
     * Отклонить запрос: врач остаётся без доступа, связь хранится как
     * {@code declined} (история решения).
     *
     * <p>Повтор — {@code 204} без изменений; отклонение уже подтверждённой
     * связи работает как «убрать врача» (доступ закрывается).
     *
     * @throws org.backend.exception.ApiException {@code 404} — запроса с таким
     *         id у этого пациента нет
     */
    @Transactional
    public void decline(UUID accountId, UUID requestId) {

        UUID patientId = patients.resolvePatientId(accountId);
        RequestRow request = lock(patientId, requestId);

        if (ClinicianPatientLinks.DECLINED.equals(request.status())) {
            return;
        }

        respond(requestId, patientId, ClinicianPatientLinks.DECLINED);

        history.recordPatientEvent(
                request.clinicianAccountId(),
                patientId,
                ClinicianHistoryService.PATIENT_DECLINED,
                history.displayNameOf(patientId)
        );

        log.info("Пациент {} отклонил запрос врача {}", patientId, request.clinicianAccountId());
    }

    // ── Мои врачи ───────────────────────────────────────────────────

    /**
     * Врачи пациента: подтверждённые ({@code pending = false}, заполнен
     * {@code since}) и ожидающие ответа ({@code pending = true},
     * {@code since = null}). Новые сверху внутри каждой группы.
     *
     * <p>Отклонённые связи не показываются: это уже «не мои врачи»; доступ
     * врача закрыт, а повторно предлагать отказ пациенту нельзя.
     */
    @Transactional(readOnly = true)
    public List<PatientDoctorDto> doctors(UUID accountId) {

        UUID patientId = patients.resolvePatientId(accountId);

        return jdbc.query("""
                        SELECT cp.clinician_account_id,
                               cp.status,
                               CASE WHEN cp.status = 'accepted'
                                    THEN coalesce(cp.responded_at, cp.added_at)
                               END AS since,
                               dp.first_name_encrypted,
                               dp.last_name_encrypted,
                               dp.profession_encrypted,
                               dp.workplace_encrypted
                          FROM users.clinician_patients cp
                          LEFT JOIN users.doctor_profiles dp
                            ON dp.account_id = cp.clinician_account_id
                         WHERE cp.patient_id = ?
                           AND cp.status IN ('accepted', 'pending')
                         ORDER BY (cp.status = 'accepted') DESC,
                                  since DESC NULLS LAST,
                                  cp.added_at DESC,
                                  cp.clinician_account_id
                        """,
                this::mapDoctor,
                patientId
        );
    }

    /**
     * Пациент убирает врача из своих: связь становится {@code declined},
     * доступ к данным закрывается сразу, событие {@code patient_unlinked}
     * уходит в ленту врача.
     *
     * <p>История при этом не удаляется: прохождения, ответы, заметки врача и
     * события ленты остаются в базе — врач просто больше не видит данных
     * пациента (все врачебные эндпоинты отвечают {@code 403}). Повторный
     * вызов и удаление врача, которого в списке нет, — {@code 204} без
     * изменений: для пациента это желаемое состояние.
     */
    @Transactional
    public void removeDoctor(UUID accountId, UUID doctorAccountId) {

        UUID patientId = patients.resolvePatientId(accountId);

        if (doctorAccountId == null) {
            return;
        }

        int updated = jdbc.update("""
                        UPDATE users.clinician_patients
                           SET status = 'declined',
                               responded_at = now()
                         WHERE patient_id = ?
                           AND clinician_account_id = ?
                           AND status IN ('accepted', 'pending')
                        """,
                patientId,
                doctorAccountId
        );

        if (updated == 0) {
            return;
        }

        history.recordPatientEvent(
                doctorAccountId,
                patientId,
                ClinicianHistoryService.PATIENT_UNLINKED,
                history.displayNameOf(patientId)
        );

        log.info("Пациент {} убрал врача {} из своих", patientId, doctorAccountId);
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /**
     * Строка запроса под блокировкой: два одновременных ответа на один запрос
     * не должны записать два события. {@code FOR UPDATE} держится до коммита
     * транзакции, поэтому второй ответ увидит уже изменённый статус и
     * промолчит.
     */
    private RequestRow lock(UUID patientId, UUID requestId) {

        if (requestId == null) {
            throw ApiErrors.notFound(ClinicianPatientLinks.REQUEST_NOT_FOUND);
        }

        List<RequestRow> rows = jdbc.query("""
                        SELECT id, clinician_account_id, status
                          FROM users.clinician_patients
                         WHERE id = ?
                           AND patient_id = ?
                         FOR UPDATE
                        """,
                (rs, rowNum) -> new RequestRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("clinician_account_id", UUID.class),
                        rs.getString("status")
                ),
                requestId,
                patientId
        );

        if (rows.isEmpty()) {
            throw ApiErrors.notFound(ClinicianPatientLinks.REQUEST_NOT_FOUND);
        }

        return rows.get(0);
    }

    /** Записать решение пациента: статус и время ответа. */
    private void respond(UUID requestId, UUID patientId, String status) {

        jdbc.update("""
                        UPDATE users.clinician_patients
                           SET status = ?,
                               responded_at = now()
                         WHERE id = ?
                           AND patient_id = ?
                        """,
                status,
                requestId,
                patientId
        );
    }

    private PatientDoctorRequestDto mapRequest(ResultSet rs, int rowNum) throws SQLException {

        String name = doctorName(
                rs.getString("first_name_encrypted"),
                rs.getString("last_name_encrypted")
        );

        return new PatientDoctorRequestDto(
                rs.getObject("request_id", UUID.class),
                rs.getObject("clinician_account_id", UUID.class),
                name,
                crypto.decryptOrNull(rs.getString("workplace_encrypted")),
                crypto.decryptOrNull(rs.getString("profession_encrypted")),
                rs.getObject("requested_at", OffsetDateTime.class),
                PatientDoctorRequestDto.DATA_SCOPES
        );
    }

    private PatientDoctorDto mapDoctor(ResultSet rs, int rowNum) throws SQLException {

        String status = rs.getString("status");
        String name = doctorName(
                rs.getString("first_name_encrypted"),
                rs.getString("last_name_encrypted")
        );

        return new PatientDoctorDto(
                rs.getObject("clinician_account_id", UUID.class),
                name,
                crypto.decryptOrNull(rs.getString("workplace_encrypted")),
                crypto.decryptOrNull(rs.getString("profession_encrypted")),
                rs.getObject("since", OffsetDateTime.class),
                ClinicianPatientLinks.PENDING.equals(status)
        );
    }

    /**
     * Имя врача: «Имя Фамилия» из профиля; пусто — «Врач».
     *
     * <p>Почты и телефона здесь нет намеренно: пациент решает, пускать ли
     * врача, и ему нужен человек, а не контакт; контакты врач сам покажет в
     * кабинете, если захочет.
     */
    private String doctorName(String encryptedFirstName, String encryptedLastName) {

        String firstName = crypto.decryptOrNull(encryptedFirstName);
        String lastName = crypto.decryptOrNull(encryptedLastName);

        String name = ((firstName == null ? "" : firstName) + " "
                + (lastName == null ? "" : lastName)).trim();

        return name.isEmpty() ? UNKNOWN_DOCTOR : name;
    }

    /**
     * Строка запроса: чей он и в каком состоянии (для идемпотентности).
     *
     * <p>Не {@code private}: unit-тест подменяет {@code JdbcTemplate} и
     * возвращает эту строку напрямую, чтобы проверить идемпотентность без
     * базы. За пределы пакета тип не выходит.
     */
    record RequestRow(UUID requestId, UUID clinicianAccountId, String status) {
    }
}
