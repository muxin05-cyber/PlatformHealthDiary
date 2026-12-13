package org.backend.controller;

import org.backend.dto.ClinicianHiddenPatientDto;
import org.backend.service.ClinicianHiddenPatientsService;
import org.backend.service.SurveyAccessGuard;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Скрытые пациенты кабинета врача (пункт 10).
 *
 * <p>Отдельный контроллер, а не методы {@link ClinicianController}: тот
 * отвечает за медицинские данные пациента, а здесь — личная настройка
 * отображения списка. Префикс тот же ({@code /api/clinician/patients}), для
 * клиента это часть того же раздела; роль проверяется здесь так же, как во
 * всём кабинете ({@link SurveyAccessGuard#requireCabinetRole}).
 *
 * <p>Путь {@code patients/hidden} литеральный и потому не пересекается с
 * {@code patients/{patientId}} в {@link ClinicianController}: Spring выбирает
 * более конкретный шаблон, поэтому {@code hidden} никогда не разбирается как
 * UUID пациента.
 *
 * <p>Эндпоинты идемпотентны (повтор — 204), скрытие действует только на
 * аккаунт из токена: {@code clinician_account_id} в таблице — часть
 * первичного ключа.
 */
@RestController
@RequestMapping("api/clinician/patients")
public class ClinicianHiddenPatientsController {

    private final SurveyAccessGuard accessGuard;
    private final ClinicianHiddenPatientsService hiddenPatients;

    public ClinicianHiddenPatientsController(
            SurveyAccessGuard accessGuard,
            ClinicianHiddenPatientsService hiddenPatients
    ) {
        this.accessGuard = accessGuard;
        this.hiddenPatients = hiddenPatients;
    }

    /**
     * Скрыть пациента у себя. Повторный вызов — 204 без изменений.
     * Несуществующий пациент — 404 «Пациент не найден».
     */
    @PostMapping("{patientId}/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hide(
            @PathVariable UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        hiddenPatients.hide(accountId, patientId);
    }

    /**
     * Вернуть пациента в список. Скрытия может уже не быть — это не ошибка:
     * клиент мог повторить запрос после обновления списка (204).
     */
    @DeleteMapping("{patientId}/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unhide(
            @PathVariable UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        hiddenPatients.unhide(accountId, patientId);
    }

    /** Скрытые этим врачом пациенты: недавно скрытые сверху. */
    @GetMapping("hidden")
    public List<ClinicianHiddenPatientDto> hidden(@RequestAttribute("accountId") UUID accountId) {
        accessGuard.requireCabinetRole(accountId);
        return hiddenPatients.hidden(accountId);
    }
}
