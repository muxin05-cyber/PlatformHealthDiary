package org.backend.service;

import org.backend.exception.ApiErrors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Связь «врач + пациент» и её состояние (миграция 44,
 * {@code users.clinician_patients.status}).
 *
 * <h2>Зачем отдельный компонент</h2>
 *
 * До миграции 44 наличие строки в {@code users.clinician_patients} само по
 * себе означало доступ: врач добавил пациента — и сразу видел карточку,
 * прохождения, ответы, статистику, мог назначать опросы и писать заметки.
 * Теперь строка — это <b>запрос</b>, а доступ даёт только состояние
 * {@code accepted}: его выставляет пациент
 * ({@code POST /api/patients/doctor-requests/{id}/approve}). Проверок,
 * которые должны знать это правило, шесть (карточка, прохождения, ответы,
 * назначение, заметки, аналитика по пациенту), поэтому правило живёт здесь, а
 * не копируется SQL-ом по сервисам.
 *
 * <h2>Коды ответов</h2>
 *
 * <ul>
 *   <li>{@link #requireAcceptedLink} — {@code 403} «Нет доступа: пациент не
 *       подтвердил добавление врача». Именно 403, а не 404: пациент
 *       существует (<code>ClinicianService.requirePatient</code> уже проверил
 *       это и ответил 404, если его нет) и врачу он известен — не хватает
 *       только согласия;</li>
 *   <li>{@link #requireAcceptedInstance} — {@code 404} «Прохождение не
 *       найдено», если строки нет, и тот же {@code 403}, если прохождение
 *       принадлежит пациенту без подтверждённой связи. Чужое прохождение и
 *       несуществующее неразличимы, поэтому идентификатор не перебрать.</li>
 * </ul>
 *
 * <h2>Что НЕ считается доступом</h2>
 *
 * Назначение опроса и прохождение по нему до миграции 44 тоже открывали
 * пациента ({@code SurveyAccessGuard.requirePatientAccess}): врач, назначивший
 * опрос, видел и результат. С согласием это правило больше не действует —
 * иначе consent обходился бы одним назначением. Аналитика по пациенту и
 * данные кабинета требуют {@code accepted}.
 */
@Component
public class ClinicianPatientLinks {

    private static final Logger log = LoggerFactory.getLogger(ClinicianPatientLinks.class);

    /** Врач отправил запрос, пациент ещё не ответил. */
    public static final String PENDING = "pending";

    /** Пациент подтвердил: связь действует, врач видит данные. */
    public static final String ACCEPTED = "accepted";

    /** Пациент отклонил запрос или убрал врача из своих: доступа нет. */
    public static final String DECLINED = "declined";

    /** 403: связь есть, но пациент ещё не подтвердил её (или уже отклонил). */
    public static final String NOT_ACCEPTED =
            "Нет доступа: пациент не подтвердил добавление врача";

    /** 404: запроса с таким id у этого пациента нет. */
    public static final String REQUEST_NOT_FOUND = "Запрос не найден";

    private final JdbcTemplate jdbc;

    public ClinicianPatientLinks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * true — у врача есть подтверждённая пациентом связь с этим пациентом.
     *
     * @param clinicianAccountId {@code users.accounts.id} врача; {@code null} —
     *                           доступа нет (нет токена — нет и связи)
     * @param patientId          {@code users.users.id} пациента
     */
    public boolean hasAcceptedLink(UUID clinicianAccountId, UUID patientId) {

        if (clinicianAccountId == null || patientId == null) {
            return false;
        }

        Boolean found = jdbc.queryForObject("""
                        SELECT EXISTS (
                            SELECT 1
                              FROM users.clinician_patients cp
                             WHERE cp.clinician_account_id = ?
                               AND cp.patient_id = ?
                               AND cp.status = 'accepted'
                        )
                        """,
                Boolean.class,
                clinicianAccountId,
                patientId
        );

        return Boolean.TRUE.equals(found);
    }

    /**
     * Пропустить врача к данным пациента только при подтверждённой связи,
     * иначе {@code 403}.
     *
     * <p>Проверку существования пациента делает вызывающий
     * ({@link ClinicianService#requirePatient}): здесь только согласие, иначе
     * порядок ответов «404 несуществующий / 403 неподтверждённый» зависел бы
     * от того, кто вызвал первым.
     */
    public void requireAcceptedLink(UUID clinicianAccountId, UUID patientId) {

        if (!hasAcceptedLink(clinicianAccountId, patientId)) {
            log.info("Аккаунт {} запросил данные пациента {} без подтверждённой связи: 403",
                    clinicianAccountId, patientId);
            throw ApiErrors.forbidden(NOT_ACCEPTED);
        }
    }

    /**
     * Пропустить врача к прохождению только если оно принадлежит пациенту с
     * подтверждённой связью.
     *
     * @throws org.backend.exception.ApiException 404 — прохождения нет;
     *                                            403 — пациент связь не подтвердил
     */
    public void requireAcceptedInstance(UUID clinicianAccountId, UUID instanceId) {

        requireAcceptedLink(clinicianAccountId, patientOfInstance(instanceId));
    }

    /**
     * Пациент прохождения; {@code 404} «Прохождение не найдено», если строки
     * нет.
     *
     * <p>Публичный: этим же правилом пользуется проверка доступа к ответам
     * прохождения, чтобы не заводить второй запрос за тем же {@code user_id}.
     */
    public UUID patientOfInstance(UUID instanceId) {

        if (instanceId == null) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_INSTANCE_NOT_FOUND);
        }

        List<UUID> owners = jdbc.query(
                "SELECT user_id FROM surveys.survey_instances WHERE id = ?",
                (rs, rowNum) -> rs.getObject("user_id", UUID.class),
                instanceId
        );

        if (owners.isEmpty() || owners.get(0) == null) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_INSTANCE_NOT_FOUND);
        }

        return owners.get(0);
    }
}
