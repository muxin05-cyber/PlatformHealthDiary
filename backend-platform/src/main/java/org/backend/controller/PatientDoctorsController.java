package org.backend.controller;

import org.backend.dto.PatientDoctorDto;
import org.backend.dto.PatientDoctorRequestDto;
import org.backend.service.PatientDoctorsService;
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
 * Сторона пациента в модели согласия (миграция 44): запросы врачей на
 * добавление и список «Мои врачи».
 *
 * <p>Отдельный префикс {@code /api/patients}, а не {@code /api/clinician}:
 * здесь действует пациент, а не врач. Аккаунт берётся из токена
 * ({@link RequestAttribute} {@code "accountId"}, кладёт {@code ApiAuthFilter}),
 * а пациент — из связи {@code users.account_patient_links} через
 * {@code PatientResolver}: в пути и в теле никакого «чужого» пациента
 * передать нельзя, поэтому подстановка чужого {@code patientId} невозможна
 * по построению.
 *
 * <p>Контракт:
 * <ul>
 *   <li>{@code GET /api/patients/doctor-requests} — кто просится в врачи и
 *       какие данные откроются после подтверждения;</li>
 *   <li>{@code POST /api/patients/doctor-requests/{requestId}/approve} —
 *       подтвердить: связь активна, врач видит данные;</li>
 *   <li>{@code POST /api/patients/doctor-requests/{requestId}/decline} —
 *       отклонить: врач доступа не получает;</li>
 *   <li>{@code GET /api/patients/doctors} — «Мои врачи» с датой «у врача с …»;</li>
 *   <li>{@code DELETE /api/patients/doctors/{doctorAccountId}} — убрать врача:
 *       доступ закрывается, событие уходит в ленту врача.</li>
 * </ul>
 *
 * <p>Изменяющие эндпоинты идемпотентны: повтор возвращает {@code 204} без
 * изменений и без второго события. Чужой {@code requestId} — {@code 404},
 * несуществующий врач при удалении — тоже {@code 204} (для пациента это
 * желаемое состояние).
 */
@RestController
@RequestMapping("api/patients")
public class PatientDoctorsController {

    private final PatientDoctorsService doctors;

    public PatientDoctorsController(PatientDoctorsService doctors) {
        this.doctors = doctors;
    }

    /** Запросы врачей, ожидающие ответа: новые сверху. */
    @GetMapping("doctor-requests")
    public List<PatientDoctorRequestDto> requests(@RequestAttribute("accountId") UUID accountId) {
        return doctors.requests(accountId);
    }

    /**
     * Подтвердить запрос: врач получает доступ к данным пациента.
     * Повтор — {@code 204} без изменений.
     */
    @PostMapping("doctor-requests/{requestId}/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void approve(
            @PathVariable UUID requestId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        doctors.approve(accountId, requestId);
    }

    /**
     * Отклонить запрос: врач доступа не получает. Повтор — {@code 204} без
     * изменений.
     */
    @PostMapping("doctor-requests/{requestId}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void decline(
            @PathVariable UUID requestId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        doctors.decline(accountId, requestId);
    }

    /**
     * «Мои врачи»: подтверждённые связи ({@code pending = false}, заполнен
     * {@code since}) и ожидающие ответа запросы ({@code pending = true}).
     */
    @GetMapping("doctors")
    public List<PatientDoctorDto> doctors(@RequestAttribute("accountId") UUID accountId) {
        return doctors.doctors(accountId);
    }

    /**
     * Убрать врача из своих: связь становится {@code declined}, врач теряет
     * доступ, в его ленту уходит событие {@code patient_unlinked}. История
     * врача при этом не удаляется — закрывается только доступ к данным.
     */
    @DeleteMapping("doctors/{doctorAccountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeDoctor(
            @PathVariable UUID doctorAccountId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        doctors.removeDoctor(accountId, doctorAccountId);
    }
}
