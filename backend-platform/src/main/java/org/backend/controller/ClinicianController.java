package org.backend.controller;

import org.backend.dto.AnswerDto;
import org.backend.dto.AssignmentResultDto;
import org.backend.dto.ClinicianAssignRequestDto;
import org.backend.dto.ClinicianInstanceDto;
import org.backend.dto.ClinicianLibrarySurveyDto;
import org.backend.dto.ClinicianNoteDto;
import org.backend.dto.ClinicianNoteRequestDto;
import org.backend.dto.ClinicianNotesDto;
import org.backend.dto.ClinicianPatientDetailDto;
import org.backend.dto.ClinicianPatientDto;
import org.backend.dto.ClinicianPatientSurveyDto;
import org.backend.dto.ClinicianSurveyDto;
import org.backend.dto.ClinicianVisitDto;
import org.backend.dto.ClinicianVisitRequestDto;
import org.backend.dto.DoctorProfileDto;
import org.backend.dto.FavoriteRequestDto;
import org.backend.dto.RedeemRequestDto;
import org.backend.service.AssignmentService;
import org.backend.service.ClinicianNotesService;
import org.backend.service.ClinicianProfileService;
import org.backend.service.ClinicianService;
import org.backend.service.ClinicianSurveyLibraryService;
import org.backend.service.SurveyAccessGuard;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Кабинет врача: пациенты, прохождения и ответы, назначение и заполнение,
 * библиотека опросов (поиск, избранное, доступ по коду), профиль врача,
 * личные заметки и дата следующего приёма.
 *
 * Каждый эндпоинт начинается с проверки роли ({@link SurveyAccessGuard}):
 * без роли clinician / survey_architect / admin — 403 «Нет доступа…».
 * Без Bearer-токена запрос отсекает ApiAuthFilter — 401.
 *
 * <p>С миграции 44 к роли добавляется <b>согласие пациента</b>: эндпоинты,
 * которые читают или меняют данные конкретного пациента (карточка,
 * прохождения, ответы, назначение, заметки), проверяют подтверждённую связь
 * ({@code users.clinician_patients.status = 'accepted'}) и до
 * {@code POST /api/patients/doctor-requests/{id}/approve} отвечают
 * {@code 403 «Нет доступа: пациент не подтвердил добавление врача»}.
 * Список «Запросы» — {@code GET /api/clinician/patients/requests}.
 *
 * Пациентские эндпоинты (/api/surveys/**, /api/patients/**) не меняются:
 * кабинет — отдельный префикс, чтобы врач не мог случайно действовать «как
 * пациент».
 */
@RestController
@RequestMapping("api/clinician")
public class ClinicianController {

    private final SurveyAccessGuard accessGuard;
    private final ClinicianService service;
    private final ClinicianSurveyLibraryService library;
    private final ClinicianProfileService profileService;
    private final ClinicianNotesService notesService;

    public ClinicianController(
            SurveyAccessGuard accessGuard,
            ClinicianService service,
            ClinicianSurveyLibraryService library,
            ClinicianProfileService profileService,
            ClinicianNotesService notesService
    ) {
        this.accessGuard = accessGuard;
        this.service = service;
        this.library = library;
        this.profileService = profileService;
        this.notesService = notesService;
    }

    /**
     * «Мои пациенты»: только те, кого этот врач сам добавил (миграция 31).
     *
     * <p>Набор строк задаёт {@code users.clinician_patients} — чужие пациенты
     * в выдачу не попадают, поэтому и статистика кабинета считается только по
     * ним. Общий список всех пациентов (источник для добавления) —
     * {@code GET /api/clinician/patients/all} в
     * {@link ClinicianPatientsController}.
     *
     * <p>Скрытые этим врачом пациенты (deprecated, пункт 10) в «мои» не
     * попадают: скрытие остаётся личным «не показывать и не считать», и список
     * не расходится с аналитикой. Аккаунт берётся из токена, поэтому «мои» —
     * всегда чьи-то конкретно.
     */
    @GetMapping("patients")
    public List<ClinicianPatientDto> patients(
            @RequestParam(required = false) String q,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return service.myPatients(accountId, q);
    }

    /**
     * Опубликованные опросы, доступные врачу (публичные, свои и полученные
     * по коду), — для назначения и заполнения на приёме.
     */
    @GetMapping("surveys")
    public List<ClinicianSurveyDto> surveys(@RequestAttribute("accountId") UUID accountId) {
        accessGuard.requireCabinetRole(accountId);
        return service.publishedSurveys(accountId);
    }

    /**
     * Поиск по библиотеке врача: название, имя автора, точный публичный ID.
     * Возвращает публичные опросы, свои и закрытые с доступом по коду.
     *
     * <p>Роль проверяется и здесь, и в
     * {@link ClinicianSurveyLibraryService#search}: ответ не меняется
     * (тот же 403 и текст), повтор — defense in depth, чтобы новый вызов
     * сервиса нельзя было сделать в обход контроллера.
     */
    @GetMapping("surveys/search")
    public List<ClinicianLibrarySurveyDto> searchSurveys(
            @RequestParam(required = false) String q,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return library.search(accountId, q);
    }

    /**
     * Ввод кода закрытого опроса врачом: постоянный доступ (grant).
     * Код не расходуется; повторный ввод возвращает {@code 200} и тот же
     * доступ, первый — {@code 201}.
     *
     * <p>Роль проверяется и в контроллере, и в сервисе (defense in depth):
     * ответ прежний — 403 и текст {@code ClinicianAccess}.
     */
    @PostMapping("surveys/redeem-code")
    public ResponseEntity<ClinicianLibrarySurveyDto> redeemCode(
            @RequestBody(required = false) RedeemRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);

        ClinicianSurveyLibraryService.RedeemResult result = library.redeemCode(
                accountId,
                request == null ? null : request.code()
        );

        return ResponseEntity
                .status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.survey());
    }

    /**
     * Избранные опросы врача: подмножество доступных опубликованных.
     *
     * <p>Роль проверяется и в контроллере, и в сервисе (defense in depth).
     */
    @GetMapping("favorites")
    public List<ClinicianLibrarySurveyDto> favorites(@RequestAttribute("accountId") UUID accountId) {
        accessGuard.requireCabinetRole(accountId);
        return library.favorites(accountId);
    }

    /**
     * Добавить опрос в избранное. Только доступный опубликованный опрос;
     * повтор — {@code 200} без дубля. Роль — в контроллере и в сервисе.
     */
    @PostMapping("favorites")
    public ResponseEntity<ClinicianLibrarySurveyDto> addFavorite(
            @RequestBody(required = false) FavoriteRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);

        UUID templateId = request == null ? null : request.templateId();
        ClinicianSurveyLibraryService.FavoriteResult result = library.addFavorite(accountId, templateId);

        return ResponseEntity
                .status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.survey());
    }

    /** Убрать из избранного: идемпотентно, ответ всегда {@code 204}. */
    @DeleteMapping("favorites/{templateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeFavorite(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        library.removeFavorite(accountId, templateId);
    }

    /**
     * Карточка пациента: данные списка плюс медицинский профиль
     * (возраст, город, хронические болезни, аллергии, лекарства, заметки) и
     * даты «добавлен» / «у пациента с …».
     *
     * <p>Открывается только при подтверждённой пациентом связи (миграция 44):
     * до {@code POST /api/patients/doctor-requests/{id}/approve} ответ —
     * {@code 403} «Нет доступа: пациент не подтвердил добавление врача».
     */
    @GetMapping("patients/{patientId}")
    public ClinicianPatientDetailDto patient(
            @PathVariable UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return service.patientDetail(accountId, patientId);
    }

    /**
     * Прохождения пациента, новые сверху. {@code assignedByMe} — назначил ли
     * это прохождение текущий врач; для остальных (самостоятельный выбор
     * пациента или другой врач) — false.
     */
    @GetMapping("patients/{patientId}/surveys")
    public List<ClinicianPatientSurveyDto> patientSurveys(
            @PathVariable UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return service.patientSurveys(patientId, accountId);
    }

    /**
     * Прохождение с расшифрованными ответами.
     *
     * <p>Доступ — по пациенту прохождения: без подтверждённой связи
     * {@code 403}, несуществующее прохождение {@code 404} (миграция 44).
     */
    @GetMapping("instances/{instanceId}")
    public ClinicianInstanceDto instance(
            @PathVariable UUID instanceId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return service.instance(accountId, instanceId);
    }

    /**
     * Начать (или получить уже существующее) прохождение на сегодня для
     * заполнения на приёме. Идемпотентно по (пациент, шаблон, 09:00 сегодня).
     */
    @PostMapping("patients/{patientId}/surveys/{templateId}/start")
    public ClinicianInstanceDto start(
            @PathVariable UUID patientId,
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return service.startForPatient(accountId, patientId, templateId);
    }

    /** Сохранить ответы врача за пациента (пакетом, как у пациента). */
    @PostMapping("instances/{instanceId}/answers")
    public void saveAnswers(
            @PathVariable UUID instanceId,
            @RequestBody List<AnswerDto> answers,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        service.saveAnswers(instanceId, answers, accountId);
    }

    /**
     * Назначить опрос пациенту. Опубликованный опрос — обязательно (409);
     * любой врач может назначить любой опубликованный опрос (проверка роли
     * в AssignmentService).
     */
    @PostMapping("patients/{patientId}/assign")
    public ResponseEntity<AssignmentResultDto> assign(
            @PathVariable UUID patientId,
            @RequestBody(required = false) ClinicianAssignRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);

        AssignmentService.AssignmentResult result = service.assign(
                accountId,
                patientId,
                request == null ? null : request.templateId()
        );

        return ResponseEntity
                .status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.toDto());
    }

    // ── Профиль врача ───────────────────────────────────────────────

    /**
     * Профиль текущего врача. Пустой профиль — {@code 200} с пустыми
     * полями и {@code updatedAt = 0}, а не {@code 404}: кабинет должен
     * открыться и на новом аккаунте, а клиент — решить, показать локальный
     * кэш и отправить его первым сохранением.
     */
    @GetMapping("profile")
    public DoctorProfileDto profile(@RequestAttribute("accountId") UUID accountId) {
        accessGuard.requireCabinetRole(accountId);
        return profileService.getProfile(accountId);
    }

    /**
     * Создать или обновить профиль врача. Частичный PUT: {@code null} —
     * «не менять», пустая строка — «очистить», поэтому фотография,
     * сохранённая отдельным запросом, не теряется при сохранении текста.
     */
    @PutMapping("profile")
    public DoctorProfileDto saveProfile(
            @RequestBody(required = false) DoctorProfileDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return profileService.putProfile(accountId, request);
    }

    // ── Заметки врача и следующий приём ─────────────────────────────

    /**
     * Личные заметки текущего врача по пациенту (новые сверху) и дата
     * следующего приёма. Заметки других врачей не возвращаются никогда:
     * выборка ограничена текущим аккаунтом.
     */
    @GetMapping("patients/{patientId}/notes")
    public ClinicianNotesDto notes(
            @PathVariable UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        return notesService.notes(accountId, patientId);
    }

    /**
     * Добавить заметку: пустой текст — {@code 400}, нет пациента — {@code 404}.
     * v197: в теле может прийти необязательная {@code nextVisitDate}
     * ({@code "YYYY-MM-DD"}); кривой формат — тоже {@code 400}.
     */
    @PostMapping("patients/{patientId}/notes")
    public ResponseEntity<ClinicianNoteDto> addNote(
            @PathVariable UUID patientId,
            @RequestBody(required = false) ClinicianNoteRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);

        ClinicianNoteDto note = notesService.addNote(
                accountId,
                patientId,
                request == null ? null : request.text(),
                request == null ? null : request.nextVisitDate()
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(note);
    }

    /**
     * Удалить свою заметку. Чужая или уже удалённая — {@code 404}:
     * существование заметок других врачей не раскрывается.
     */
    @DeleteMapping("patients/{patientId}/notes/{noteId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteNote(
            @PathVariable UUID patientId,
            @PathVariable UUID noteId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);
        notesService.deleteNote(accountId, patientId, noteId);
    }

    /**
     * Дата следующего приёма: {@code {"date":"YYYY-MM-DD"}}.
     * {@code date = null} или пустая строка убирает дату, кривой формат —
     * {@code 400}.
     */
    @PutMapping("patients/{patientId}/visit")
    public ClinicianVisitDto saveVisit(
            @PathVariable UUID patientId,
            @RequestBody(required = false) ClinicianVisitRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireCabinetRole(accountId);

        LocalDate date = notesService.putVisit(
                accountId,
                patientId,
                request == null ? null : request.date()
        );

        return new ClinicianVisitDto(date == null ? null : date.toString());
    }
}
