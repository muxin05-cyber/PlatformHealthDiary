package org.backend.service;

import org.backend.dto.AnswerDto;
import org.backend.dto.SurveyCompletionDto;
import org.backend.dto.SurveyInstanceDto;
import org.backend.exception.ApiException;
import org.backend.model.SurveyInstance;
import org.backend.model.SurveyInstanceQuestion;
import org.backend.model.SurveyQuestionOption;
import org.backend.model.SurveyTemplateQuestion;
import org.backend.model.User;
import org.backend.model.enums.Status;
import org.backend.repository.AnswerRepository;
import org.backend.repository.SurveyInstanceQuestionRepository;
import org.backend.repository.SurveyInstanceRepository;
import org.backend.repository.SurveyQuestionOptionRepository;
import org.backend.security.CryptoService;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Коды ошибок {@code SurveyService} на клиентских данных.
 *
 * Раньше отсутствующий опрос и вопрос, а также вопрос из другого
 * прохождения бросали {@code RuntimeException}: клиент получал
 * {@code 500 «Внутренняя ошибка сервера»} вместо 404/400. Серверные
 * сбои (БД, шифрование) по-прежнему остаются 500 — здесь они не
 * проверяются: для них нужна живая БД.
 */
class SurveyServiceTest {

    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CLINICIAN = UUID.fromString("33333333-3333-3333-3333-333333333333");

    /** Фиксированное «сейчас» сервера: 2026-10-25T09:00:00Z (12:00 MSK). */
    private static final Instant NOW = Instant.parse("2026-10-25T09:00:00Z");

    private final SurveyQuestionOptionRepository options = mock(SurveyQuestionOptionRepository.class);
    private final SurveyInstanceQuestionRepository instanceQuestions =
            mock(SurveyInstanceQuestionRepository.class);
    private final SurveyInstanceRepository instances = mock(SurveyInstanceRepository.class);
    private final AnswerRepository answers = mock(AnswerRepository.class);
    private final CryptoService crypto = mock(CryptoService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SurveyInstanceGenerator generator = mock(SurveyInstanceGenerator.class);
    private final ScheduleTime scheduleTime =
            new ScheduleTime(ScheduleTime.DEFAULT_TIMEZONE, Clock.systemUTC());
    private final SurveyRoutingRules routingRules = mock(SurveyRoutingRules.class);

    /**
     * Лента кабинета (миграция 31): событие «опрос пройден» — побочное
     * действие {@code recomputeProgress}. В unit-тестах она не пишет ничего;
     * её поведение проверяется в IT.
     */
    private final ClinicianHistoryService clinicianHistory = mock(ClinicianHistoryService.class);

    private final SurveyService service = new SurveyService(
            options, instanceQuestions, instances, answers, crypto, jdbc, generator, scheduleTime,
            routingRules, clinicianHistory
    );

    /** Тот же сервис, но с остановленными часами: время ответа проверяемо. */
    private final SurveyService serviceAtFixedTime = new SurveyService(
            options, instanceQuestions, instances, answers, crypto, jdbc, generator,
            new ScheduleTime(ScheduleTime.DEFAULT_TIMEZONE, Clock.fixed(NOW, ZoneOffset.UTC)),
            routingRules, clinicianHistory
    );

    @Test
    void getMissingSurveyIs404() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId)).thenReturn(Optional.empty());

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.getSurvey(instanceId, PATIENT)
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Опрос не найден", e.message());
    }

    // ── Проекция yesno: варианты «Да»/«Нет» ─────────────────────────

    /**
     * Yesno с пустыми подписями в проекции пациент получает как «Да»/«Нет».
     *
     * <p>Опубликованные до исправления опросы хранят в
     * {@code surveys.survey_question_options} два варианта с подписью
     * {@code ''} (их ремонтирует миграция
     * {@code 42_yesno_projection_repair.sql}), но выдача не должна зависеть
     * от того, применена ли миграция: на пустых вариантах приложение
     * показывает поле ввода, а правило перехода по {@code optionIndex} не
     * срабатывает.
     */
    @Test
    void yesNoWithBlankOptionLabelsIsServedWithDefaultLabels() {
        SurveyInstanceDto dto = surveyWithQuestion("yes_no", List.of("", ""));

        assertEquals(List.of("Да", "Нет"), dto.getQuestions().get(0).getOptions());
    }

    /** Пробелы в подписях — та же пустота. */
    @Test
    void yesNoWithWhitespaceOptionLabelsIsServedWithDefaultLabels() {
        SurveyInstanceDto dto = surveyWithQuestion("yes_no", List.of(" ", ""));

        assertEquals(List.of("Да", "Нет"), dto.getQuestions().get(0).getOptions());
    }

    /** Вопрос вовсе без вариантов в проекции: у yesno всё равно два. */
    @Test
    void yesNoWithoutOptionLabelsIsServedWithDefaultLabels() {
        SurveyInstanceDto dto = surveyWithQuestion("yes_no", List.of());

        assertEquals(List.of("Да", "Нет"), dto.getQuestions().get(0).getOptions());
    }

    /**
     * Свои подписи yesno и пустые подписи других типов отдаются как есть:
     * подстановка «Да»/«Нет» — только для yes_no без подписей.
     */
    @Test
    void customYesNoAndBlankChoiceLabelsAreServedAsIs() {
        assertEquals(
                List.of("Скорее да", "Скорее нет"),
                surveyWithQuestion("yes_no", List.of("Скорее да", "Скорее нет"))
                        .getQuestions().get(0).getOptions()
        );

        assertEquals(
                List.of("", ""),
                surveyWithQuestion("choice", List.of("", ""))
                        .getQuestions().get(0).getOptions()
        );
    }

    @Test
    void saveAnswersForMissingSurveyIs404() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId)).thenReturn(Optional.empty());

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveAnswers(instanceId, List.of(answer(UUID.randomUUID())), PATIENT, ACCOUNT)
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Прохождение не найдено", e.message());
    }

    /** Пустой пакет — ошибка клиента, а не «успех без записи». */
    @Test
    void saveAnswersWithEmptyListIs400() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId)).thenReturn(Optional.of(instanceOf(instanceId, PATIENT)));

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveAnswers(instanceId, List.of(), PATIENT, ACCOUNT)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Список ответов пуст", e.message());
    }

    /** Ответ без номера вопроса раньше молча пропускался — теперь 400. */
    @Test
    void saveAnswersWithoutQuestionIdIs400() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId)).thenReturn(Optional.of(instanceOf(instanceId, PATIENT)));

        AnswerDto withoutQuestion = new AnswerDto();
        withoutQuestion.setAnswerValue("болит голова");

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveAnswers(instanceId, List.of(withoutQuestion), PATIENT, ACCOUNT)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Ответ без идентификатора вопроса", e.message());
    }

    /** Несуществующий вопрос — 404, а не 500. */
    @Test
    void saveAnswersForMissingQuestionIs404() {
        UUID instanceId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        when(instances.findById(instanceId)).thenReturn(Optional.of(instanceOf(instanceId, PATIENT)));
        when(instanceQuestions.findById(questionId)).thenReturn(Optional.empty());

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveAnswers(instanceId, List.of(answer(questionId)), PATIENT, ACCOUNT)
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Вопрос не найден", e.message());
    }

    /**
     * Вопрос существует, но из другого прохождения: 400, а не 403 —
     * права на само прохождение уже проверены, это данные запроса.
     */
    @Test
    void saveAnswersWithQuestionFromAnotherSurveyIs400() {
        UUID instanceId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();

        when(instances.findById(instanceId)).thenReturn(Optional.of(instanceOf(instanceId, PATIENT)));
        when(instanceQuestions.findById(questionId))
                .thenReturn(Optional.of(questionOf(questionId, instanceOf(UUID.randomUUID(), PATIENT))));

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveAnswers(instanceId, List.of(answer(questionId)), PATIENT, ACCOUNT)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Вопрос не принадлежит этому опросу", e.message());
    }

    /** Чужое прохождение остаётся 403: это права доступа. */
    @Test
    void saveAnswersIntoForeignSurveyIs403() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId))
                .thenReturn(Optional.of(instanceOf(instanceId, UUID.randomUUID())));

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveAnswers(instanceId, List.of(answer(UUID.randomUUID())), PATIENT, ACCOUNT)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals("Чужое прохождение опроса", e.message());
    }

    /** Кабинет врача: прохождения нет — 404 (проверка раньше содержимого пакета). */
    @Test
    void clinicianAnswersForMissingSurveyIs404() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId)).thenReturn(Optional.empty());

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveAnswersAsClinician(instanceId, List.of(), CLINICIAN)
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Прохождение не найдено", e.message());
    }

    /** Кабинет врача: пустой пакет — тот же 400, что у пациента. */
    @Test
    void clinicianAnswersWithEmptyListIs400() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId)).thenReturn(Optional.of(instanceOf(instanceId, PATIENT)));

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveAnswersAsClinician(instanceId, List.of(), CLINICIAN)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Список ответов пуст", e.message());
    }

    // ── Формат ответа и время ответа (DOM-A3, DOM-A5) ───────────────

    /**
     * answerKind из запроса больше не роняет запрос 500: сервер пишет
     * только text, любой другой формат — 400 с понятным текстом.
     */
    @Test
    void answerKindOtherThanTextIs400() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId)).thenReturn(Optional.of(instanceOf(instanceId, PATIENT)));

        AnswerDto withNumberKind = answer(UUID.randomUUID());
        withNumberKind.setAnswerKind("number");

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveAnswers(instanceId, List.of(withNumberKind), PATIENT, ACCOUNT)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Формат ответа пока поддерживается только text", e.message());

        // До записи дело не дошло: вопрос не искали, ответ не вставляли.
        verify(instanceQuestions, never()).findById(any());
        verify(jdbc, never()).query(anyString(), any(RowMapper.class), any(), any(), any(), any(), any(), any(), any(), any());
    }

    /** Ответ с answerKind='text' сохраняется как раньше. */
    @Test
    void answerKindTextIsAccepted() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(1);
        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyInstanceQuestion question = questionWithTemplate(UUID.randomUUID(), instance);
        when(instanceQuestions.findById(question.getId())).thenReturn(Optional.of(question));
        stubAnswerInserts(List.of(UUID.randomUUID()));

        AnswerDto dto = answer(question.getId());
        dto.setAnswerKind("text");

        serviceAtFixedTime.saveAnswers(instanceId, List.of(dto), PATIENT, ACCOUNT);

        assertEquals("answered", question.getDisplayStatus());
    }

    /** answeredAt из будущего не принимается: пишется серверное «сейчас». */
    @Test
    void answeredAtFromFutureIsReplacedWithServerTime() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(1);
        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyInstanceQuestion question = questionWithTemplate(UUID.randomUUID(), instance);
        when(instanceQuestions.findById(question.getId())).thenReturn(Optional.of(question));
        stubAnswerInserts(List.of(UUID.randomUUID()));

        AnswerDto dto = answer(question.getId());
        dto.setAnsweredAt(OffsetDateTime.ofInstant(NOW.plusSeconds(86400), ZoneOffset.UTC));

        serviceAtFixedTime.saveAnswers(instanceId, List.of(dto), PATIENT, ACCOUNT);

        assertEquals(NOW, capturedAnsweredAt().toInstant());
    }

    /** Ответ раньше начала прохождения тоже не принимается (без заднего числа). */
    @Test
    void answeredAtBeforeStartIsReplacedWithServerTime() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(1);
        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyInstanceQuestion question = questionWithTemplate(UUID.randomUUID(), instance);
        when(instanceQuestions.findById(question.getId())).thenReturn(Optional.of(question));
        stubAnswerInserts(List.of(UUID.randomUUID()));

        AnswerDto dto = answer(question.getId());
        dto.setAnsweredAt(OffsetDateTime.ofInstant(NOW.minusSeconds(7200), ZoneOffset.UTC));

        serviceAtFixedTime.saveAnswers(instanceId, List.of(dto), PATIENT, ACCOUNT);

        assertEquals(NOW, capturedAnsweredAt().toInstant());
    }

    /** Правдоподобное клиентское время в пределах прохождения сохраняется. */
    @Test
    void clientAnsweredAtWithinInstanceIsKept() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(1);
        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyInstanceQuestion question = questionWithTemplate(UUID.randomUUID(), instance);
        when(instanceQuestions.findById(question.getId())).thenReturn(Optional.of(question));
        stubAnswerInserts(List.of(UUID.randomUUID()));

        AnswerDto dto = answer(question.getId());
        dto.setAnsweredAt(OffsetDateTime.ofInstant(NOW.minusSeconds(60), ZoneOffset.UTC));

        serviceAtFixedTime.saveAnswers(instanceId, List.of(dto), PATIENT, ACCOUNT);

        assertEquals(NOW.minusSeconds(60), capturedAnsweredAt().toInstant());
    }

    /**
     * Гонка идемпотентности: INSERT с уже сохранённым client_id не рвёт
     * пакет — ответ пропускается, остальные сохраняются.
     */
    @Test
    void duplicateClientIdDoesNotAbortBatch() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(2);
        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyInstanceQuestion first = questionWithTemplate(UUID.randomUUID(), instance);
        SurveyInstanceQuestion second = questionWithTemplate(UUID.randomUUID(), instance);
        when(instanceQuestions.findById(first.getId())).thenReturn(Optional.of(first));
        when(instanceQuestions.findById(second.getId())).thenReturn(Optional.of(second));
        when(instanceQuestions.countByInstanceIdAndDisplayStatus(instanceId, "answered")).thenReturn(1L);

        // Первый INSERT конфликтует (пустой RETURNING), второй записывается.
        stubAnswerInserts(List.<UUID>of(), List.of(UUID.randomUUID()));

        AnswerDto duplicate = answer(first.getId());
        duplicate.setClientId("client-1");
        AnswerDto fresh = answer(second.getId());
        fresh.setClientId("client-2");

        serviceAtFixedTime.saveAnswers(instanceId, List.of(duplicate, fresh), PATIENT, ACCOUNT);

        assertEquals("unknown", first.getDisplayStatus());
        assertEquals("answered", second.getDisplayStatus());
        verify(instanceQuestions, times(1)).save(any(SurveyInstanceQuestion.class));
    }

    // ── Автор ответа (миграция 29) ──────────────────────────────────

    /**
     * Пациентский путь фиксирует автором аккаунт пациента и source='patient':
     * кабинет врача сможет отличить ответ пациента от перезаписи врачом.
     */
    @Test
    void patientAnswerIsStoredWithPatientAuthor() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(1);
        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyInstanceQuestion question = questionWithTemplate(UUID.randomUUID(), instance);
        when(instanceQuestions.findById(question.getId())).thenReturn(Optional.of(question));
        stubAnswerInserts(List.of(UUID.randomUUID()));

        serviceAtFixedTime.saveAnswers(instanceId, List.of(answer(question.getId())), PATIENT, ACCOUNT);

        List<Object> args = capturedInsertArgs();
        assertEquals(ACCOUNT, args.get(6));
        assertEquals("patient", args.get(7));
    }

    /** Врач сохраняет: автором фиксируется аккаунт врача, source='clinician'. */
    @Test
    void clinicianAnswerIsStoredWithClinicianAuthor() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(1);
        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyInstanceQuestion question = questionWithTemplate(UUID.randomUUID(), instance);
        when(instanceQuestions.findById(question.getId())).thenReturn(Optional.of(question));
        stubAnswerInserts(List.of(UUID.randomUUID()));

        serviceAtFixedTime.saveAnswersAsClinician(instanceId, List.of(answer(question.getId())), CLINICIAN);

        List<Object> args = capturedInsertArgs();
        assertEquals(CLINICIAN, args.get(6));
        assertEquals("clinician", args.get(7));
    }

    // ── Явное завершение прохождения ────────────────────────────────

    /**
     * Ветвление: пациент отвечает не на все вопросы ({@code questions_total}
     * больше числа показанных), поэтому автоматическое завершение
     * ({@code answered >= total}) не наступает никогда. Явный вызов
     * завершает прохождение, записывает фактическое число ответов и пишет
     * событие {@code survey_completed} — как при автоматическом переходе.
     */
    @Test
    void explicitCompletionFinishesBranchingSurvey() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(8);
        instance.setStatus(Status.active);

        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));
        when(instanceQuestions.countByInstanceIdAndDisplayStatus(instanceId, "answered")).thenReturn(3L);

        SurveyCompletionDto completion = serviceAtFixedTime.completeSurvey(instanceId, PATIENT);

        assertEquals("completed", completion.status());
        assertEquals(NOW, completion.completedAt().toInstant());

        assertEquals(Status.completed, instance.getStatus());
        assertEquals(3, instance.getQuestionsAnswered(), "отвечено фактически, а не questionsTotal");
        assertEquals(NOW, instance.getCompletedAt().toInstant(),
                "completed_at не раньше started_at (CHECK в БД)");

        verify(instances).save(instance);
        verify(clinicianHistory).recordSurveyCompleted(instanceId);
    }

    /**
     * Идемпотентность: повторный вызов по завершённому прохождению отвечает
     * 200 с тем же {@code completedAt}, ничего не сохраняет и не пишет второе
     * событие в ленту кабинета.
     */
    @Test
    void explicitCompletionIsIdempotent() {
        UUID instanceId = UUID.randomUUID();
        OffsetDateTime completedAt = OffsetDateTime.ofInstant(NOW.minusSeconds(60), ZoneOffset.UTC);

        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(8);
        instance.setQuestionsAnswered(3);
        instance.setStatus(Status.completed);
        instance.setCompletedAt(completedAt);

        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyCompletionDto completion = serviceAtFixedTime.completeSurvey(instanceId, PATIENT);

        assertEquals("completed", completion.status());
        assertEquals(completedAt.toInstant(), completion.completedAt().toInstant(),
                "время завершения не перезаписано (мгновение то же, зона — расписания)");

        verify(instances, never()).save(any(SurveyInstance.class));
        verify(clinicianHistory, never()).recordSurveyCompleted(any());
    }

    /** Отменённое прохождение не дозавершается: 409, статус не меняется. */
    @Test
    void explicitCompletionOfAbandonedSurveyIs409() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setQuestionsTotal(8);
        instance.setStatus(Status.abandoned);

        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.completeSurvey(instanceId, PATIENT)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals("Прохождение отменено: завершить нельзя", e.message());
        assertEquals(Status.abandoned, instance.getStatus());
        assertNull(instance.getCompletedAt());
    }

    /** Несуществующее прохождение — 404. */
    @Test
    void explicitCompletionOfMissingSurveyIs404() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId)).thenReturn(Optional.empty());

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.completeSurvey(instanceId, PATIENT)
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Прохождение не найдено", e.message());
    }

    /**
     * Чужое прохождение — 404, а не 403: существование чужой строки не
     * раскрывается (в отличие от сохранения ответов, где владение проверено
     * раньше и чужое — 403).
     */
    @Test
    void explicitCompletionOfForeignSurveyIs404() {
        UUID instanceId = UUID.randomUUID();
        when(instances.findById(instanceId))
                .thenReturn(Optional.of(instanceOf(instanceId, UUID.randomUUID())));

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.completeSurvey(instanceId, PATIENT)
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Прохождение не найдено", e.message());
        verify(clinicianHistory, never()).recordSurveyCompleted(any());
    }

    /**
     * После явного завершения сохранение ответа не откатывает статус:
     * {@code recomputeProgress} при {@code answered < questionsTotal} видит
     * {@code completed} и оставляет его — иначе ветвящийся опрос
     * «переоткрывался» бы каждым новым ответом.
     */
    @Test
    void savingAnswerDoesNotReopenCompletedSurvey() {
        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);
        instance.setStartedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(3600), ZoneOffset.UTC));
        instance.setQuestionsTotal(8);
        instance.setQuestionsAnswered(3);
        instance.setStatus(Status.completed);
        instance.setCompletedAt(OffsetDateTime.ofInstant(NOW.minusSeconds(600), ZoneOffset.UTC));

        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyInstanceQuestion question = questionWithTemplate(UUID.randomUUID(), instance);
        when(instanceQuestions.findById(question.getId())).thenReturn(Optional.of(question));
        stubAnswerInserts(List.of(UUID.randomUUID()));

        // Отвечено 3 из 8 — меньше questionsTotal (ветвление).
        when(instanceQuestions.countByInstanceIdAndDisplayStatus(instanceId, "answered")).thenReturn(3L);

        serviceAtFixedTime.saveAnswers(instanceId, List.of(answer(question.getId())), PATIENT, ACCOUNT);

        assertEquals(Status.completed, instance.getStatus(), "завершённое прохождение не откатывается");
        assertEquals(3, instance.getQuestionsAnswered());
        assertEquals(
                OffsetDateTime.ofInstant(NOW.minusSeconds(600), ZoneOffset.UTC),
                instance.getCompletedAt(),
                "время завершения не перезаписано"
        );
        verify(clinicianHistory, never()).recordSurveyCompleted(any());
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /**
     * Прохождение с одним вопросом заданного типа и набором подписей
     * вариантов в проекции — как его отдаёт пациентский API.
     */
    private SurveyInstanceDto surveyWithQuestion(String typeCode, List<String> optionLabels) {

        UUID instanceId = UUID.randomUUID();
        SurveyInstance instance = instanceOf(instanceId, PATIENT);

        when(instances.findById(instanceId)).thenReturn(Optional.of(instance));

        SurveyTemplateQuestion templateQuestion = new SurveyTemplateQuestion();
        templateQuestion.setId(UUID.randomUUID());

        SurveyInstanceQuestion question = questionOf(UUID.randomUUID(), instance);
        question.setTemplateQuestion(templateQuestion);
        question.setQuestionTypeSnapshot(typeCode);
        question.setQuestionTextSnapshot("Вопрос");
        question.setOrderNumber(1);

        when(instanceQuestions.findByInstanceIdOrderByOrderNumber(instanceId))
                .thenReturn(List.of(question));

        when(options.findAllByTemplateQuestionIds(List.of(templateQuestion.getId())))
                .thenReturn(optionRows(templateQuestion, optionLabels));

        return service.getSurvey(instanceId, PATIENT);
    }

    /** Строки survey_question_options в порядке order_number. */
    private static List<SurveyQuestionOption> optionRows(
            SurveyTemplateQuestion templateQuestion,
            List<String> labels
    ) {
        List<SurveyQuestionOption> rows = new ArrayList<>();
        int order = 1;

        for (String label : labels) {
            SurveyQuestionOption option = new SurveyQuestionOption();
            option.setTemplateQuestion(templateQuestion);
            option.setLabel(label);
            option.setOrderNumber(order++);
            rows.add(option);
        }

        return rows;
    }

    private static SurveyInstanceQuestion questionWithTemplate(UUID id, SurveyInstance instance) {
        SurveyInstanceQuestion question = questionOf(id, instance);
        question.setTemplateQuestion(new SurveyTemplateQuestion());
        return question;
    }

    /**
     * INSERT ответа «прошёл»: RETURNING отдаёт строку, и ответ считается
     * записанным. Пустой результат — «такой client_id уже сохранён».
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubAnswerInserts(List<UUID>... results) {
        OngoingStubbing<List<Object>> stubbing = when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<Object>>any(),
                any(), any(), any(), any(), any(), any(), any(), any()
        ));

        for (List<UUID> result : results) {
            stubbing = stubbing.thenReturn((List) result);
        }
    }

    /** answered_at, с которым ушёл INSERT ответа (5-й параметр). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private OffsetDateTime capturedAnsweredAt() {
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);

        verify(jdbc).query(
                anyString(),
                ArgumentMatchers.<RowMapper<Object>>any(),
                args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture()
        );

        return (OffsetDateTime) args.getAllValues().get(4);
    }

    /** Все 8 позиционных параметров INSERT ответа (последние — автор и source). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private List<Object> capturedInsertArgs() {
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);

        verify(jdbc).query(
                anyString(),
                ArgumentMatchers.<RowMapper<Object>>any(),
                args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture()
        );

        return args.getAllValues();
    }

    private static AnswerDto answer(UUID questionId) {
        AnswerDto answerDto = new AnswerDto();
        answerDto.setSurveyInstanceQuestionId(questionId);
        answerDto.setAnswerValue("болит голова");
        return answerDto;
    }

    private static SurveyInstance instanceOf(UUID id, UUID patientId) {
        User user = new User();
        user.setId(patientId);

        SurveyInstance instance = new SurveyInstance();
        instance.setId(id);
        instance.setUser(user);
        return instance;
    }

    private static SurveyInstanceQuestion questionOf(UUID id, SurveyInstance instance) {
        SurveyInstanceQuestion question = new SurveyInstanceQuestion();
        question.setId(id);
        question.setInstance(instance);
        return question;
    }
}
