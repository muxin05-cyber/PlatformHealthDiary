package org.backend.controller;

import org.backend.dto.AnswerDto;
import org.backend.dto.SurveyCompletionDto;
import org.backend.dto.SurveyInstanceDto;
import org.backend.exception.ApiErrors;
import org.backend.service.PatientResolver;
import org.backend.service.SurveyAccessGuard;
import org.backend.service.SurveyService;
import org.backend.time.ScheduleTime;
import org.backend.util.DateParams;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("api/surveys")
public class SurveyController {

    private final SurveyService surveyService;
    private final PatientResolver patientResolver;
    private final ScheduleTime scheduleTime;
    private final SurveyAccessGuard accessGuard;

    public SurveyController(
            SurveyService surveyService,
            PatientResolver patientResolver,
            ScheduleTime scheduleTime,
            SurveyAccessGuard accessGuard
    ) {
        this.surveyService = surveyService;
        this.patientResolver = patientResolver;
        this.scheduleTime = scheduleTime;
        this.accessGuard = accessGuard;
    }

    /**
     * Прохождения на диапазон дат.
     *
     * Оба параметра необязательны: без них — сегодня и +3 дня,
     * с одним {@code from} — от него и +3 дня, с одним {@code to} —
     * от сегодня. Диапазон ограничен 31 днём (лишние дни отрезает
     * генератор), {@code from > to} — 400.
     *
     * Пациент берётся из токена: {@code userId} не нужен, чужой
     * аккаунт запросить нельзя.
     *
     * «Сегодня» — в зоне расписания ({@link ScheduleTime}), а не по UTC:
     * иначе в окне 00:00–03:00 MSK список начинался бы со вчерашнего дня,
     * а календарь и кабинет показывали сегодняшний.
     */
    @GetMapping
    public List<SurveyInstanceDto> getSurveys(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestAttribute("accountId") UUID accountId
    ) {
        LocalDate today = scheduleTime.today();

        LocalDate fromDate = DateParams.parseOptional(from, "from");
        LocalDate toDate = DateParams.parseOptional(to, "to");

        if (fromDate == null) {
            fromDate = today;
        }

        if (toDate == null) {
            toDate = fromDate.plusDays(SurveyService.DEFAULT_RANGE_DAYS);
        }

        if (fromDate.isAfter(toDate)) {
            throw ApiErrors.badRequest("Начало диапазона позже его конца");
        }

        return surveyService.getSurveys(
                patientResolver.resolvePatientId(accountId),
                fromDate,
                toDate
        );
    }

    /**
     * Совместимость со старыми сборками мобильного клиента: те же
     * прохождения, что и {@code GET /api/surveys}, но только за сегодня.
     *
     * {@code userId} не обязателен: пациент выводится из токена, поэтому
     * {@code GET /api/surveys/today} без параметра отвечает {@code 200},
     * как и {@code GET /api/surveys}. Переданный параметр только сверяется:
     * чужой аккаунт — {@code 403}. Новый клиент передаёт даты в
     * {@code GET /api/surveys} и этот эндпоинт не использует.
     */
    @GetMapping("/today")
    public List<SurveyInstanceDto> getTodaySurveys(
            @RequestParam(required = false) UUID userId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        // Чужой аккаунт запрещён, отсутствие параметра — норма: пациент уже
        // известен по токену, userId нужен только для сверки.
        accessGuard.requireSameAccount(accountId, userId);
        return surveyService.getTodaySurveys(patientResolver.resolvePatientId(accountId));
    }

    /**
     * Устаревший способ создать прохождение самому: клиент передавал
     * templateId и получал новое прохождение на {@code now()}.
     *
     * Прохождения строит только серверный генератор по расписанию
     * назначения (09:00/20:00), а этот путь не проверял ни дублей, ни
     * назначения: при смешении на один день появлялись две карточки.
     * Ни мобильный клиент, ни конструктор его не вызывают, поэтому
     * эндпоинт оставлен как явный отказ 410 — старые сборки получают
     * объяснение, а не 404/405 и не «вторую карточку».
     */
    @PostMapping("/create")
    public void createSurveyGone() {
        throw ApiErrors.gone(
                "Создание прохождения по templateId устарело: прохождения создаёт расписание "
                        + "назначения. Используйте назначение опроса (POST /api/surveys/{id}/take, "
                        + "POST /api/surveys/redeem, назначение врачом) или готовые прохождения "
                        + "из GET /api/surveys"
        );
    }

    @GetMapping("/{id}")
    public SurveyInstanceDto getSurvey(
            @PathVariable UUID id,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return surveyService.getSurvey(id, patientResolver.resolvePatientId(accountId));
    }

    /**
     * Пакетная отправка ответов одного прохождения. Мобильный клиент
     * присылает массив с clientId — повтор с тем же clientId безопасен.
     */
    @PostMapping("/{id}/answers")
    public void saveAnswers(
            @PathVariable UUID id,
            @RequestBody List<AnswerDto> answers,
            @RequestAttribute("accountId") UUID accountId
    ) {
        surveyService.saveAnswers(id, answers, patientResolver.resolvePatientId(accountId), accountId);
    }

    /**
     * Явное завершение прохождения: пациент закончил опрос, не отвечая на
     * вопросы, которых нет в его ветке.
     *
     * <p>Ставит {@code completed} и {@code completed_at}, пишет событие
     * {@code survey_completed} в ленту кабинета и отдаёт
     * {@code {"status":"completed","completedAt":"…"}}. Завершать можно, даже
     * если отвечено меньше {@code questionsTotal}: при ветвлении пропущенные
     * вопросы пациенту не показывались.
     *
     * <p>Коды: {@code 404} — прохождения нет или оно чужое (Bearer-токен
     * пациента, только своё прохождение), {@code 409} — прохождение отменено
     * ({@code abandoned}). Повторный вызов идемпотентен: {@code 200} с прежним
     * {@code completedAt}, без нового события.
     */
    @PostMapping("/{id}/complete")
    public SurveyCompletionDto complete(
            @PathVariable UUID id,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return surveyService.completeSurvey(id, patientResolver.resolvePatientId(accountId));
    }
}
