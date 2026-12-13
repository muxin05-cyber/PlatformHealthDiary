package org.backend.controller;

import com.fasterxml.jackson.databind.JsonNode;
import org.backend.dto.AccessCodeDto;
import org.backend.dto.AccessCodeRequestDto;
import org.backend.dto.AssignRequestDto;
import org.backend.dto.AssignmentResultDto;
import org.backend.dto.SurveyArchiveRequestDto;
import org.backend.dto.SurveyDefinitionDto;
import org.backend.dto.SurveyDraftSummaryDto;
import org.backend.dto.SurveyVersionDto;
import org.backend.service.AssignmentService;
import org.backend.service.ConstructorSurveyService;
import org.backend.service.SurveyAccessCodeService;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Опросы конструктора: сохранить в БД, открыть обратно, опубликовать.
 *
 * Отдельный префикс — чтобы не путать с пациентским рантаймом
 * (/api/surveys/today, /api/surveys/{id}/answers).
 */
@RestController
@RequestMapping("api/constructor/surveys")
public class ConstructorSurveyController {

    private final ConstructorSurveyService service;
    private final SurveyAccessCodeService accessCodeService;
    private final AssignmentService assignmentService;

    public ConstructorSurveyController(
            ConstructorSurveyService service,
            SurveyAccessCodeService accessCodeService,
            AssignmentService assignmentService
    ) {
        this.service = service;
        this.accessCodeService = accessCodeService;
        this.assignmentService = assignmentService;
    }

    /** Мои опросы: черновик важнее опубликованной версии. */
    @GetMapping
    public List<SurveyDraftSummaryDto> list(@RequestAttribute("accountId") UUID accountId) {
        return service.listMine(accountId);
    }

    /** Создать опрос из payload конструктора (или из экспортного JSON). */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public SurveyDraftSummaryDto create(
            @RequestBody JsonNode payload,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.createDraft(accountId, payload);
    }

    /** Полное определение для открытия в конструкторе. */
    @GetMapping("{templateId}")
    public SurveyDefinitionDto get(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.getDefinition(accountId, templateId);
    }

    /** Сохранить черновик (перезаписывает проекции, definition — целиком). */
    @PutMapping("{templateId}")
    public SurveyDraftSummaryDto save(
            @PathVariable UUID templateId,
            @RequestBody JsonNode payload,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.saveDraft(accountId, templateId, payload);
    }

    /** Опубликовать черновик: версия становится неизменяемой. */
    @PostMapping("{templateId}/publish")
    public SurveyDraftSummaryDto publish(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.publish(accountId, templateId);
    }

    /**
     * Черновик следующей версии для правки опубликованного опроса.
     * Идемпотентно: если черновик уже открыт, возвращается он.
     */
    @PostMapping("{templateId}/fork")
    public SurveyDraftSummaryDto fork(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.fork(accountId, templateId);
    }

    /**
     * Остановка опроса врачом (мягкое удаление) — с причиной.
     *
     * <p>Тело {@code {"reason":"..."}} обязательно по смыслу: пустое тело,
     * отсутствие поля и строка короче 3 символов после {@code trim()} дают
     * {@code 400} «Укажите причину удаления (минимум 3 символа)». Поле
     * необязательно на уровне Spring ({@code required = false}) ровно затем,
     * чтобы старый клиент без тела получил понятный {@code 400} с текстом, а
     * не {@code 500} на {@code @RequestBody} без тела и не {@code 415}.
     *
     * <p>При успехе ({@code 204}) шаблон архивируется с датой, причиной и
     * автором, активные назначения гасятся, открытые прохождения становятся
     * {@code abandoned}, а пациенты получают уведомление. Повторный вызов
     * идемпотентен.
     *
     * <p>{@code DELETE} с {@code Content-Type: application/json} проходит
     * {@code ApiAuthFilter} (метод не ограничен) и
     * {@code ConstructorBodySizeFilter} (тело причины — байты, а не опрос:
     * предел 2 МБ с большим запасом).
     */
    @DeleteMapping("{templateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @PathVariable UUID templateId,
            @RequestBody(required = false) SurveyArchiveRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        service.archive(accountId, templateId, request == null ? null : request.reason());
    }

    /** История версий опроса, новые сверху: номер, статус, даты, вопросы. */
    @GetMapping("{templateId}/versions")
    public List<SurveyVersionDto> versions(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.listVersions(accountId, templateId);
    }

    /**
     * Откат: выбранная версия становится новым черновиком следующего номера.
     * Действующая опубликованная версия до публикации не меняется.
     */
    @PostMapping("{templateId}/versions/{versionId}/restore")
    public SurveyDraftSummaryDto restore(
            @PathVariable UUID templateId,
            @PathVariable UUID versionId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.restore(accountId, templateId, versionId);
    }

    /** Копия опроса как отдельный шаблон: новая идентичность, версия v1 (draft). */
    @PostMapping("{templateId}/copy")
    @ResponseStatus(HttpStatus.CREATED)
    public SurveyDraftSummaryDto copy(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.copy(accountId, templateId);
    }

    /** Код доступа: только для опубликованного и не архивного опроса. */
    @PostMapping("{templateId}/access-code")
    @ResponseStatus(HttpStatus.CREATED)
    public AccessCodeDto createAccessCode(
            @PathVariable UUID templateId,
            @RequestBody(required = false) AccessCodeRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return accessCodeService.create(accountId, templateId, request);
    }

    /** Все коды опроса, включая отозванные: врач видит, что уже выдавал. */
    @GetMapping("{templateId}/access-codes")
    public List<AccessCodeDto> listAccessCodes(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return accessCodeService.list(accountId, templateId);
    }

    /** Отзыв кода: пациент больше не сможет его ввести. */
    @DeleteMapping("{templateId}/access-codes/{code}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeAccessCode(
            @PathVariable UUID templateId,
            @PathVariable String code,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessCodeService.revoke(accountId, templateId, code);
    }

    /** Назначение опроса пациенту. UI — этап 6; идемпотентно. */
    @PostMapping("{templateId}/assign")
    public ResponseEntity<AssignmentResultDto> assign(
            @PathVariable UUID templateId,
            @RequestBody(required = false) AssignRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        AssignmentService.AssignmentResult result = assignmentService.assign(
                accountId,
                templateId,
                request == null ? null : request.patientId()
        );

        return ResponseEntity
                .status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.toDto());
    }
}
