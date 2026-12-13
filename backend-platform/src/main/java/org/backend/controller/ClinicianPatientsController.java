package org.backend.controller;

import org.backend.dto.ClinicianHistoryEventDto;
import org.backend.dto.ClinicianPatientDto;
import org.backend.dto.ClinicianPatientRequestDto;
import org.backend.dto.ClinicianRemovedPatientDto;
import org.backend.service.ClinicianHistoryService;
import org.backend.service.ClinicianPatientsService;
import org.backend.service.ClinicianService;
import org.backend.service.SurveyAccessGuard;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Состав «моих пациентов» врача и лента событий кабинета (миграция 31).
 *
 * <p>Отдельный контроллер, а не методы {@link ClinicianController}: там
 * медицинские данные пациента (карточка, прохождения, ответы, заметки), а
 * здесь — личный список врача и его лента. Префикс тот же
 * ({@code /api/clinician}), роль проверяется так же
 * ({@link SurveyAccessGuard#requireCabinetRole}) — без неё {@code 403}
 * «Нет доступа: у аккаунта нет роли врача».
 *
 * <p>Пути {@code patients/all}, {@code patients/requests} и
 * {@code patients/removed} литеральные и потому не пересекаются с
 * {@code patients/{patientId}} в {@link ClinicianController}:
 * Spring выбирает более конкретный шаблон, поэтому {@code all}, {@code requests}
 * и {@code removed} никогда не разбираются как UUID пациента (тот же приём, что
 * у {@code patients/hidden} в {@link ClinicianHiddenPatientsController}).
 *
 * <p>С миграции 44 добавление в «мои» — это <b>запрос</b> пациенту
 * ({@code status = 'pending'}), а не действующая связь: врач видит пациента в
 * «Моих пациентах» только после подтверждения. Ожидающие запросы — отдельный
 * список {@code GET patients/requests}; данные пациента до подтверждения
 * недоступны (все врачебные эндпоинты по пациенту отвечают {@code 403}).
 *
 * <p>Изменяющие эндпоинты идемпотентны: повтор — {@code 204} без изменений,
 * без второй строки в списке и без второго события в ленте.
 *
 * <p>«Скрытые пациенты» (миграция 30, {@code /patients/{id}/hide}) остаются
 * рабочими до переделки веба, но новым сценарием не используются: удаление
 * пациента у врача — {@code DELETE .../mine}, а не скрытие.
 */
@RestController
@RequestMapping("api/clinician")
public class ClinicianPatientsController {

    private final SurveyAccessGuard accessGuard;
    private final ClinicianService clinicians;
    private final ClinicianPatientsService patients;
    private final ClinicianHistoryService history;

    public ClinicianPatientsController(
            SurveyAccessGuard accessGuard,
            ClinicianService clinicians,
            ClinicianPatientsService patients,
            ClinicianHistoryService history
    ) {
        this.accessGuard = accessGuard;
        this.clinicians = clinicians;
        this.patients = patients;
        this.history = history;
    }

    /**
     * Общий список пациентов кабинета — источник для добавления в «мои».
     *
     * <p>Возвращает всех пациентов кабинета (те же поля и тот же порядок, что
     * до появления «моих»), поэтому поиск и добавление работают и тогда, когда
     * врач ещё никого не добавил. {@code q} — поиск по имени, фамилии и почте
     * (см. {@link ClinicianService#listPatients(UUID, String)}).
     */
    @GetMapping("patients/all")
    public List<ClinicianPatientDto> allPatients(
            @RequestParam(required = false) String q,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return clinicians.listPatients(accountId, q);
    }

    /**
     * Пациенты, убранные этим врачом из «моих»: недавно убранные сверху.
     * Список — источник для восстановления и экран «История удалений».
     */
    @GetMapping("patients/removed")
    public List<ClinicianRemovedPatientDto> removedPatients(
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return patients.removed(accountId);
    }

    /**
     * Добавить пациента в «мои» — то есть отправить ему <b>запрос</b>
     * (миграция 44). Повтор — {@code 204} без изменений.
     *
     * <p>До подтверждения пациентом
     * ({@code POST /api/patients/doctor-requests/{id}/approve}) врач не видит
     * данных пациента: в «Моих пациентах» он появится только после ответа, а
     * до тех пор запрос виден в {@code GET /api/clinician/patients/requests}.
     * Несуществующий пациент — {@code 404} «Пациент не найден».
     */
    @PostMapping("patients/{patientId}/mine")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addMine(
            @PathVariable UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        patients.addMine(accountId, patientId);
    }

    /**
     * Запросы, ожидающие ответа пациента: только имя и дата запроса, без
     * медицинских данных (миграция 44). Новые сверху.
     */
    @GetMapping("patients/requests")
    public List<ClinicianPatientRequestDto> pendingRequests(
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return patients.pendingRequests(accountId);
    }

    /**
     * Убрать пациента из «моих» (в «удалённые»). Данные пациента, его
     * прохождения, ответы и заметки остаются; событие попадает в ленту.
     * Повтор — {@code 204} без изменений.
     */
    @DeleteMapping("patients/{patientId}/mine")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeMine(
            @PathVariable UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        patients.removeMine(accountId, patientId);
    }

    /**
     * Вернуть пациента из «удалённых» в «мои». Повтор — {@code 204} без
     * изменений; несуществующий пациент — {@code 404}.
     */
    @PostMapping("patients/{patientId}/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restore(
            @PathVariable UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        patients.restore(accountId, patientId);
    }

    /**
     * Лента событий текущего врача: пациент добавлен / удалён / восстановлен,
     * добавлена заметка, пройден опрос, пациент отменил опрос. Новые сверху.
     *
     * @param limit сколько событий вернуть: по умолчанию 50, максимум 200
     *              ({@link ClinicianHistoryService#DEFAULT_LIMIT},
     *              {@link ClinicianHistoryService#MAX_LIMIT})
     */
    @GetMapping("history")
    public List<ClinicianHistoryEventDto> history(
            @RequestParam(required = false) Integer limit,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return history.history(accountId, limit);
    }
}
