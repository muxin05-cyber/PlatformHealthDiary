package org.backend.controller;

import org.backend.dto.AssignmentResultDto;
import org.backend.dto.CatalogItemDto;
import org.backend.dto.MySurveyDto;
import org.backend.dto.PatientSurveyCardDto;
import org.backend.dto.RedeemRequestDto;
import org.backend.service.AssignmentService;
import org.backend.service.PatientSurveyService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Пациентский доступ к опросам: каталог, поиск, «мои опросы», «добавить
 * себе» и ввод кода.
 *
 * Живёт рядом с рантаймом прохождений (/api/surveys/today,
 * /api/surveys/{id}/answers), но это отдельный сценарий — выдача
 * назначения, а не прохождение. Литеральные пути catalog/search/mine/redeem
 * не пересекаются с /{id}.
 */
@RestController
@RequestMapping("api/surveys")
public class SurveyCatalogController {

    private final AssignmentService assignmentService;
    private final PatientSurveyService patientSurveys;

    public SurveyCatalogController(
            AssignmentService assignmentService,
            PatientSurveyService patientSurveys
    ) {
        this.assignmentService = assignmentService;
        this.patientSurveys = patientSurveys;
    }

    /** Каталог опубликованных публичных опросов (прежняя витрина «для всех»). */
    @GetMapping("catalog")
    public List<CatalogItemDto> catalog(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer limit,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return assignmentService.catalog(accountId, q, limit);
    }

    /**
     * Поиск опросов пациентом: публичные — по названию, автору и точному
     * 6-значному ID; закрытые — только по точному ID и только обезличенной
     * заглушкой «закрытый, нужен код» (аудит P1-1: содержимое чужого
     * закрытого опроса поиском не раскрывается).
     */
    @GetMapping("search")
    public List<PatientSurveyCardDto> search(
            @RequestParam(required = false) String q,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return patientSurveys.search(accountId, q);
    }

    /** «Мои опросы»: назначенные, добавленные и открытые кодом — активные и завершённые. */
    @GetMapping("mine")
    public List<MySurveyDto> mine(@RequestAttribute("accountId") UUID accountId) {
        return patientSurveys.mine(accountId);
    }

    /**
     * Пациент убирает опрос из «Моих опросов».
     *
     * <p>Гасится назначение и его расписание (новые прохождения больше не
     * создаются), а прохождения, ответы и статистика врача остаются —
     * подробности и почему именно так в
     * {@link AssignmentService#removeOwnAssignment(UUID, UUID)}.
     *
     * <p>Ответ всегда {@code 204}, в том числе на повторный вызов и на
     * шаблон, который пациенту не назначали (идемпотентность — пациент
     * мог нажать «удалить» дважды, а список уже обновился). {@code 404} —
     * только если шаблона нет вовсе.
     */
    @DeleteMapping("{templateId}/assignment")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeAssignment(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        assignmentService.removeOwnAssignment(accountId, templateId);
    }

    /** «Добавить себе» публичный опрос: идемпотентно, дубля не создаёт. */
    @PostMapping("{templateId}/take")
    public ResponseEntity<AssignmentResultDto> take(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        AssignmentService.AssignmentResult result = assignmentService.addPublic(accountId, templateId);
        return respond(result);
    }

    /** Ввод кода доступа: код выдаёт врач, назначение создаётся один раз. */
    @PostMapping("redeem")
    public ResponseEntity<AssignmentResultDto> redeem(
            @RequestBody(required = false) RedeemRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        String code = request == null ? null : request.code();
        AssignmentService.AssignmentResult result = assignmentService.redeem(accountId, code);
        return respond(result);
    }

    private ResponseEntity<AssignmentResultDto> respond(AssignmentService.AssignmentResult result) {
        return ResponseEntity
                .status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.toDto());
    }
}
