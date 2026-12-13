package org.backend.service;

import org.backend.dto.ClinicianHiddenPatientDto;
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
 * «Скрытые пациенты» врача (пункт 10): личный список тех, кого врач убрал
 * из своего кабинета.
 *
 * <h2>Статус: deprecated</h2>
 *
 * <p>С миграции 31 кабинет работает с «моими пациентами»
 * ({@link ClinicianPatientsService}): пациент либо добавлен врачом
 * ({@code users.clinician_patients}), либо нет, а удаление у врача — это убрать
 * из «моих» с записью в ленту ({@link ClinicianHistoryService}). Скрытие
 * оставлено ради веба до его переделки: эндпоинты
 * {@code POST/DELETE /api/clinician/patients/{id}/hide} и
 * {@code GET /api/clinician/patients/hidden} продолжают работать, но новый
 * сценарий на них не опирается, и данные скрытых в «удалённые» не переносятся.
 *
 * <h2>Что это не делает</h2>
 *
 * Скрытие — настройка отображения, а не запрет. Прохождения, ответы, заметки
 * и дата приёма у пациента остаются; открыть карточку по прямой ссылке можно;
 * другой врач по-прежнему видит пациента в своём списке, потому что фильтр
 * всегда ограничен {@code clinician_account_id} текущего врача.
 *
 * <h2>Где применяется фильтр</h2>
 *
 * <ul>
 *   <li>{@link ClinicianService#listPatients(UUID, String)} — общий список
 *       пациентов кабинета ({@code GET /api/clinician/patients/all});</li>
 *   <li>{@link ClinicianService#myPatients(UUID, String)} — «мои пациенты»
 *       ({@code GET /api/clinician/patients}): скрытый пациент не остаётся в
 *       «моих», иначе экран расходился бы с аналитикой;</li>
 *   <li>аналитика использования опроса ({@code SurveyUsageRepository}) —
 *       сводка, разбивка по респондентам, график и распределения ответов
 *       перечисляют пациентов, поэтому скрытые из них исключены.</li>
 * </ul>
 *
 * <h2>Идемпотентность</h2>
 *
 * {@code hide} повторно — 204 и та же единственная строка
 * ({@code ON CONFLICT DO NOTHING} по первичному ключу «врач + пациент»),
 * {@code unhide} отсутствующей строки — тоже 204. Несуществующий пациент —
 * 404: молча создавать скрытие на UUID, которого нет, значит прятать ошибку
 * клиента.
 */
@Service
public class ClinicianHiddenPatientsService {

    private static final Logger log = LoggerFactory.getLogger(ClinicianHiddenPatientsService.class);

    /** Экран скрытых — личный список врача; больше сотни ему не показывают. */
    static final int LIST_LIMIT = 500;

    private final JdbcTemplate jdbc;
    private final CryptoService crypto;
    private final ClinicianService clinicians;

    public ClinicianHiddenPatientsService(
            JdbcTemplate jdbc,
            CryptoService crypto,
            ClinicianService clinicians
    ) {
        this.jdbc = jdbc;
        this.crypto = crypto;
        this.clinicians = clinicians;
    }

    /**
     * Скрыть пациента у текущего врача. Повтор — без изменений (204).
     *
     * @throws org.backend.exception.ApiException 404 «Пациент не найден»
     */
    @Transactional
    public void hide(UUID clinicianAccountId, UUID patientId) {

        clinicians.requirePatient(patientId);

        int inserted = jdbc.update("""
                        INSERT INTO users.clinician_hidden_patients
                            (clinician_account_id, patient_id)
                        VALUES (?, ?)
                        ON CONFLICT DO NOTHING
                        """,
                clinicianAccountId,
                patientId
        );

        if (inserted > 0) {
            log.info("Врач {} скрыл пациента {} из списка кабинета", clinicianAccountId, patientId);
        }
    }

    /**
     * Вернуть пациента в список. Отсутствующее скрытие — успех без изменений:
     * клиент мог повторить запрос после обновления списка.
     *
     * @throws org.backend.exception.ApiException 404 «Пациент не найден»
     */
    @Transactional
    public void unhide(UUID clinicianAccountId, UUID patientId) {

        clinicians.requirePatient(patientId);

        int deleted = jdbc.update("""
                        DELETE FROM users.clinician_hidden_patients
                         WHERE clinician_account_id = ?
                           AND patient_id = ?
                        """,
                clinicianAccountId,
                patientId
        );

        if (deleted > 0) {
            log.info("Врач {} вернул пациента {} в список кабинета", clinicianAccountId, patientId);
        }
    }

    /**
     * Скрытые этим врачом пациенты, недавно скрытые — сверху.
     *
     * Имя и почта расшифровываются здесь же: в БД они лежат шифротекстом
     * ({@link CryptoService}), поэтому SQL их не сортирует и не фильтрует.
     */
    @Transactional(readOnly = true)
    public List<ClinicianHiddenPatientDto> hidden(UUID clinicianAccountId) {

        return jdbc.query("""
                        SELECT h.patient_id,
                               h.hidden_at,
                               u.name,
                               u.surname,
                               linked.account_id,
                               linked.email
                          FROM users.clinician_hidden_patients h
                          JOIN users.users u ON u.id = h.patient_id
                          LEFT JOIN LATERAL (
                               SELECT a.id AS account_id, a.email
                                 FROM users.account_patient_links l
                                 JOIN users.accounts a ON a.id = l.account_id
                                WHERE l.patient_id = u.id
                                ORDER BY (a.disabled_at IS NULL) DESC, l.created_at
                                LIMIT 1
                          ) linked ON true
                         WHERE h.clinician_account_id = ?
                         ORDER BY h.hidden_at DESC, h.patient_id
                         LIMIT ?
                        """,
                this::mapHidden,
                clinicianAccountId,
                LIST_LIMIT
        );
    }

    /** Сколько пациентов скрыто: используется аналитикой и тестами. */
    @Transactional(readOnly = true)
    public int hiddenCount(UUID clinicianAccountId) {

        Integer found = jdbc.queryForObject(
                "SELECT count(*) FROM users.clinician_hidden_patients WHERE clinician_account_id = ?",
                Integer.class,
                clinicianAccountId
        );

        return found == null ? 0 : found;
    }

    /** Строка скрытого пациента: то же правило имени, что в списке кабинета. */
    private ClinicianHiddenPatientDto mapHidden(ResultSet rs, int rowNum) throws SQLException {

        String name = crypto.decryptOrNull(rs.getString("name"));
        String surname = crypto.decryptOrNull(rs.getString("surname"));
        String email = crypto.decryptOrNull(rs.getString("email"));

        return new ClinicianHiddenPatientDto(
                rs.getObject("patient_id", UUID.class),
                rs.getObject("account_id", UUID.class),
                displayName(name, surname, email),
                email,
                rs.getObject("hidden_at", OffsetDateTime.class)
        );
    }

    /**
     * Отображаемое имя: расшифрованные имя и фамилия; пусто — почта; пусто и
     * там — «Пациент». Правило дословно то же, что в
     * {@link ClinicianService} (часть контракта ответа списка пациентов).
     */
    private static String displayName(String name, String surname, String email) {

        String displayName = ((name == null ? "" : name) + " "
                + (surname == null ? "" : surname)).trim();

        if (displayName.isEmpty()) {
            displayName = email == null || email.isBlank() ? "Пациент" : email;
        }

        return displayName;
    }
}
