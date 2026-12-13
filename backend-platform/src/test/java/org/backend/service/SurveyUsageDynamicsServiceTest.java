package org.backend.service;

import org.backend.dto.QuestionDynamicsDto;
import org.backend.exception.ApiException;
import org.backend.repository.SurveyAnalyticsRepository;
import org.backend.repository.SurveyUsageRepository;
import org.backend.repository.SurveyUsageRepository.AnswerRow;
import org.backend.repository.SurveyUsageRepository.SurveyRow;
import org.backend.security.CryptoService;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Динамика ответов на вопрос (задача B).
 *
 * <p>Проверяется расчёт: пустые дни без пропусков, варианты в сериях,
 * средние для шкал, границы {@code days}, поиск вопроса по коду, по UUID
 * вопроса версии и по UUID вопроса прохождения,
 * коды ответов (403 без роли, 404 без опроса/вопроса, 400 на окно вне 7…90)
 * и зона расписания (ответ в 00:30 по Москве — это сегодняшний день).
 *
 * <p>SQL и БД подменяются моками репозиториев: логика окна и агрегации —
 * чистая функция в сервисе, поэтому проверять её в интеграционном тесте не
 * нужно. Роль проверяется настоящим {@link SurveyAccessGuard} с моком
 * {@code JdbcTemplate}, как в {@code ClinicianControllerRoleTest}.
 */
class SurveyUsageDynamicsServiceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TEMPLATE = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID VERSION = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID QUESTION = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID INSTANCE = UUID.fromString("55555555-5555-5555-5555-555555555555");

    /** {@code surveys.survey_instance_questions.id} — третий способ адресации. */
    private static final UUID INSTANCE_QUESTION = UUID.fromString("77777777-7777-7777-7777-777777777777");

    /** 15.01.2026 15:00 MSK — «сегодня» в тестах, не зависит от запуска. */
    private static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 1, 15);

    private JdbcTemplate jdbc;
    private SurveyUsageRepository usageRepository;
    private SurveyAnalyticsRepository analyticsRepository;
    private SurveyUsageDynamicsService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        usageRepository = mock(SurveyUsageRepository.class);
        analyticsRepository = mock(SurveyAnalyticsRepository.class);

        ScheduleTime scheduleTime = new ScheduleTime(
                "Europe/Moscow",
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        service = new SurveyUsageDynamicsService(
                usageRepository,
                analyticsRepository,
                new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc)),
                scheduleTime,
                mock(CryptoService.class)
        );
    }

    // ── Доступ ──────────────────────────────────────────────────────

    @Test
    void withoutAnalyticsRoleIs403AndDoesNotTouchData() {
        stubRoleCount(0);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.dynamics(ACCOUNT, TEMPLATE, "Q3", 30)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.status());
        assertEquals("Нет доступа: у аккаунта нет роли врача", error.message());
        verify(usageRepository, never()).findSurvey(any());
    }

    /** superadmin входит в роль аналитики: одна роль панели, без роли кабинета. */
    @Test
    void superAdminHasAccess() {
        stubAnalyticsRoleCounts(0, 1);
        stubSurvey();
        stubQuestionByCode("choice");
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of());
        when(usageRepository.findOptionLabels(any())).thenReturn(Map.of());

        QuestionDynamicsDto dynamics = service.dynamics(ACCOUNT, TEMPLATE, "Q3", 7);

        assertEquals("Q3", dynamics.questionCode());
    }

    // ── Границы days ────────────────────────────────────────────────

    @Test
    void daysIsThirtyByDefault() {
        stubAllowed();
        stubChoiceData();

        assertEquals(30, service.dynamics(ACCOUNT, TEMPLATE, "Q3", null).days());
    }

    @Test
    void daysBoundsAreInclusive() {
        stubAllowed();
        stubChoiceData();

        assertEquals(7, service.dynamics(ACCOUNT, TEMPLATE, "Q3", 7).days());
        assertEquals(90, service.dynamics(ACCOUNT, TEMPLATE, "Q3", 90).days());
    }

    @Test
    void daysOutsideRangeIs400() {
        stubAllowed();
        stubSurvey();

        for (int days : new int[]{6, 91, 0, -1, 365}) {
            ApiException error = assertThrows(
                    ApiException.class,
                    () -> service.dynamics(ACCOUNT, TEMPLATE, "Q3", days),
                    "days=" + days
            );

            assertEquals(HttpStatus.BAD_REQUEST, error.status(), "days=" + days);
            assertEquals("Параметр days должен быть от 7 до 90", error.message());
        }

        verify(usageRepository, never()).findSurvey(any());
    }

    // ── Поиск вопроса ───────────────────────────────────────────────

    @Test
    void missingSurveyIs404() {
        stubRoleCount(1);
        when(usageRepository.findSurvey(TEMPLATE)).thenReturn(Optional.empty());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.dynamics(ACCOUNT, TEMPLATE, "Q3", 30)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        assertEquals("Опрос не найден", error.message());
    }

    @Test
    void missingQuestionIs404() {
        stubRoleCount(1);
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, "Q9")).thenReturn(Optional.empty());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.dynamics(ACCOUNT, TEMPLATE, "Q9", 30)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        assertEquals("Вопрос не найден", error.message());
    }

    @Test
    void draftWithoutPublishedVersionHasNoQuestion() {
        stubRoleCount(1);
        when(usageRepository.findSurvey(TEMPLATE)).thenReturn(Optional.of(surveyRow("choice", null)));
        when(analyticsRepository.findQuestionByCode(null, "Q3")).thenReturn(Optional.empty());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.dynamics(ACCOUNT, TEMPLATE, "Q3", 30)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
    }

    /** Второй способ адресации: UUID вопроса, если по коду не нашлось. */
    @Test
    void questionIsFoundByUuid() {
        stubRoleCount(1);
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, QUESTION.toString()))
                .thenReturn(Optional.empty());
        when(analyticsRepository.findQuestionById(VERSION, QUESTION))
                .thenReturn(Optional.of(questionRow("choice")));
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of());
        when(usageRepository.findOptionLabels(any())).thenReturn(Map.of());

        QuestionDynamicsDto dynamics = service.dynamics(ACCOUNT, TEMPLATE, QUESTION.toString(), 7);

        assertEquals("Q3", dynamics.questionCode());
        verify(analyticsRepository).findQuestionById(VERSION, QUESTION);
    }

    @Test
    void uuidOfUnknownQuestionIs404() {
        stubRoleCount(1);
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(any(), anyString())).thenReturn(Optional.empty());
        when(analyticsRepository.findQuestionById(any(), any())).thenReturn(Optional.empty());
        when(analyticsRepository.findQuestionByInstanceQuestionId(any(), any()))
                .thenReturn(Optional.empty());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.dynamics(ACCOUNT, TEMPLATE, QUESTION.toString(), 30)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        assertEquals("Вопрос не найден", error.message());
    }

    /**
     * Третий способ адресации: кабинет прислал
     * {@code survey_instance_questions.id} — вопрос прохождения. По коду и по
     * {@code template_question_id} такого идентификатора нет, поэтому
     * находится он только третьим запросом, а дальше график строится по
     * вопросу версии.
     */
    @Test
    void questionIsFoundByInstanceQuestionId() {
        stubRoleCount(1);
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, INSTANCE_QUESTION.toString()))
                .thenReturn(Optional.empty());
        when(analyticsRepository.findQuestionById(VERSION, INSTANCE_QUESTION))
                .thenReturn(Optional.empty());
        when(analyticsRepository.findQuestionByInstanceQuestionId(TEMPLATE, INSTANCE_QUESTION))
                .thenReturn(Optional.of(questionRow("choice")));
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of(
                answer("Да", at("2026-01-15T09:00:00Z"))
        ));
        when(usageRepository.findOptionLabels(any())).thenReturn(Map.of(QUESTION, List.of("Да", "Нет")));

        QuestionDynamicsDto dynamics = service.dynamics(
                ACCOUNT, TEMPLATE, INSTANCE_QUESTION.toString(), 7);

        assertEquals("Q3", dynamics.questionCode(), "ряд строится по вопросу версии");
        assertEquals(1, dynamics.buckets().get(6).answers(), "ответы нашлись");
        verify(analyticsRepository)
                .findQuestionByInstanceQuestionId(TEMPLATE, INSTANCE_QUESTION);
    }

    /**
     * Вопрос прохождения чужого шаблона ответов не открывает: репозиторий
     * ограничивает выборку шаблоном из пути, сервис отдаёт 404.
     */
    @Test
    void instanceQuestionOfAnotherTemplateIs404() {
        stubRoleCount(1);
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(any(), anyString())).thenReturn(Optional.empty());
        when(analyticsRepository.findQuestionById(any(), any())).thenReturn(Optional.empty());
        when(analyticsRepository.findQuestionByInstanceQuestionId(any(), any()))
                .thenReturn(Optional.empty());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.dynamics(ACCOUNT, TEMPLATE, INSTANCE_QUESTION.toString(), 30)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        assertEquals("Вопрос не найден", error.message());
    }

    /** Мусор вместо кода и UUID: UUID не разбирается, лишних запросов нет, 404. */
    @Test
    void garbageQuestionKeyIs404WithoutUuidQueries() {
        stubRoleCount(1);
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(any(), anyString())).thenReturn(Optional.empty());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.dynamics(ACCOUNT, TEMPLATE, "не-код-и-не-uuid", 30)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        assertEquals("Вопрос не найден", error.message());
        verify(analyticsRepository, never()).findQuestionById(any(), any());
        verify(analyticsRepository, never()).findQuestionByInstanceQuestionId(any(), any());
    }

    // ── choice: серии по вариантам и пустые дни ─────────────────────

    @Test
    void choiceBuildsSeriesForEveryDayIncludingEmptyOnes() {
        stubAllowed();
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, "Q3"))
                .thenReturn(Optional.of(questionRow("choice")));
        when(usageRepository.findOptionLabels(any())).thenReturn(
                Map.of(QUESTION, List.of("Да", "Нет"))
        );

        // 7 дней: 09.01…15.01. Ответы: 09.01 «Да», 09.01 «Нет», 15.01 «Да».
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of(
                answer("Да", at("2026-01-09T10:00:00Z")),
                answer("Нет", at("2026-01-09T11:00:00Z")),
                answer("Да", at("2026-01-15T09:00:00Z"))
        ));

        QuestionDynamicsDto dynamics = service.dynamics(ACCOUNT, TEMPLATE, "Q3", 7);

        assertEquals("choice", dynamics.kind());
        assertEquals("Q3", dynamics.questionCode());
        assertEquals(7, dynamics.days());
        assertEquals(7, dynamics.buckets().size(), "на каждый день окна своя точка");
        assertEquals("2026-01-09", dynamics.buckets().get(0).date());
        assertEquals("2026-01-15", dynamics.buckets().get(6).date());

        assertEquals(2, dynamics.buckets().get(0).answers());
        assertEquals(1, dynamics.buckets().get(6).answers());
        assertEquals(0, dynamics.buckets().get(1).answers(), "пустой день — ноль, а не пропуск");
        assertNull(dynamics.buckets().get(6).average(), "для вариантов среднего нет");

        assertEquals(List.of("Да", "Нет"),
                dynamics.series().stream().map(QuestionDynamicsDto.Series::label).toList(),
                "серии в порядке вариантов анкеты");

        QuestionDynamicsDto.Series yes = dynamics.series().get(0);
        QuestionDynamicsDto.Series no = dynamics.series().get(1);

        assertEquals(7, yes.points().size(), "у серии тоже все дни окна");
        assertEquals(1, yes.points().get(0).count());
        assertEquals(0, yes.points().get(1).count());
        assertEquals(1, yes.points().get(6).count());
        assertEquals(1, no.points().get(0).count());
        assertEquals(0, no.points().get(6).count());
    }

    @Test
    void multipleChoiceCountsEveryChosenOption() {
        stubAllowed();
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, "Q3"))
                .thenReturn(Optional.of(questionRow("multiple_choice")));
        when(usageRepository.findOptionLabels(any())).thenReturn(
                Map.of(QUESTION, List.of("Головная боль", "Слабость"))
        );
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of(
                answer("Головная боль;Слабость", at("2026-01-15T09:00:00Z"))
        ));

        QuestionDynamicsDto dynamics = service.dynamics(ACCOUNT, TEMPLATE, "Q3", 7);

        assertEquals("multiple", dynamics.kind());
        assertEquals(1, dynamics.series().get(0).points().get(6).count());
        assertEquals(1, dynamics.series().get(1).points().get(6).count());
    }

    @Test
    void yesNoWithoutOptionsUsesDefaultLabels() {
        stubAllowed();
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, "Q3"))
                .thenReturn(Optional.of(questionRow("yes_no")));
        when(usageRepository.findOptionLabels(any())).thenReturn(Map.of());
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of());

        QuestionDynamicsDto dynamics = service.dynamics(ACCOUNT, TEMPLATE, "Q3", 7);

        assertEquals("yesno", dynamics.kind());
        assertEquals(List.of("Да", "Нет"),
                dynamics.series().stream().map(QuestionDynamicsDto.Series::label).toList());
    }

    // ── scale / number: средние ─────────────────────────────────────

    @Test
    void scaleAveragesPerDayAndNullsEmptyDays() {
        stubAllowed();
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, "Q3"))
                .thenReturn(Optional.of(questionRow("scale")));
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of(
                numeric(3, "2026-01-13T09:00:00Z"),
                numeric(4, "2026-01-13T10:00:00Z"),
                numeric(5, "2026-01-15T09:00:00Z")
        ));

        QuestionDynamicsDto dynamics = service.dynamics(ACCOUNT, TEMPLATE, "Q3", 7);

        assertEquals("scale", dynamics.kind());
        assertTrue(dynamics.series().isEmpty(), "для шкал серий нет");

        QuestionDynamicsDto.Bucket fourthDay = dynamics.buckets().get(4); // 13.01
        assertEquals("2026-01-13", fourthDay.date());
        assertEquals(2, fourthDay.answers());
        assertEquals(3.5, fourthDay.average(), 0.0001);

        QuestionDynamicsDto.Bucket emptyDay = dynamics.buckets().get(3);
        assertEquals(0, emptyDay.answers());
        assertNull(emptyDay.average(), "пустой день — average = null");

        assertEquals(5.0, dynamics.buckets().get(6).average(), 0.0001);
    }

    @Test
    void numberIgnoresNonNumericValues() {
        stubAllowed();
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, "Q3"))
                .thenReturn(Optional.of(questionRow("number")));
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of(
                numeric(7, "2026-01-15T09:00:00Z"),
                text("не число", "2026-01-15T10:00:00Z")
        ));

        QuestionDynamicsDto dynamics = service.dynamics(ACCOUNT, TEMPLATE, "Q3", 7);

        assertEquals("number", dynamics.kind());
        assertEquals(1, dynamics.buckets().get(6).answers(), "нераспознанное значение не считается");
        assertEquals(7.0, dynamics.buckets().get(6).average(), 0.0001);
    }

    // ── text и окно ─────────────────────────────────────────────────

    @Test
    void textHasOnlyAnswersCount() {
        stubAllowed();
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, "Q3"))
                .thenReturn(Optional.of(questionRow("text")));
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of(
                text("всё хорошо", "2026-01-15T09:00:00Z")
        ));

        QuestionDynamicsDto dynamics = service.dynamics(ACCOUNT, TEMPLATE, "Q3", 7);

        assertEquals("text", dynamics.kind());
        assertTrue(dynamics.series().isEmpty());
        assertEquals(1, dynamics.buckets().get(6).answers());
        assertNull(dynamics.buckets().get(6).average());
    }

    /** Ответ в 00:30 по Москве — это сегодняшний день, а не вчерашний. */
    @Test
    void dayIsComputedInScheduleZone() {
        stubAllowed();
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, "Q3"))
                .thenReturn(Optional.of(questionRow("choice")));
        when(usageRepository.findOptionLabels(any())).thenReturn(Map.of(QUESTION, List.of("Да")));
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of(
                answer("Да", at("2026-01-14T21:30:00Z"))
        ));

        QuestionDynamicsDto dynamics = service.dynamics(ACCOUNT, TEMPLATE, "Q3", 7);

        assertEquals("2026-01-15", dynamics.buckets().get(6).date());
        assertEquals(1, dynamics.buckets().get(6).answers());
        assertEquals(0, dynamics.buckets().get(5).answers());
    }

    // ── Служебное ───────────────────────────────────────────────────

    private void stubAllowed() {
        stubRoleCount(1);
    }

    private void stubSurvey() {
        when(usageRepository.findSurvey(TEMPLATE)).thenReturn(Optional.of(surveyRow("choice", VERSION)));
    }

    private void stubQuestionByCode(String type) {
        when(analyticsRepository.findQuestionByCode(VERSION, "Q3"))
                .thenReturn(Optional.of(questionRow(type)));
    }

    private void stubChoiceData() {
        stubSurvey();
        when(analyticsRepository.findQuestionByCode(VERSION, "Q3"))
                .thenReturn(Optional.of(questionRow("choice")));
        when(analyticsRepository.findQuestionAnswers(any(), any(), any())).thenReturn(List.of());
        when(usageRepository.findOptionLabels(any())).thenReturn(Map.of());
    }

    private void stubRoleCount(int count) {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(count);
    }

    /**
     * Роли из двух разных запросов: «есть ли роль кабинета» (IN …) и «есть ли
     * роль superadmin» (= ?). Различаем их по тексту SQL, а не порядком
     * вызовов: порядок — деталь реализации guard'а.
     */
    private void stubAnalyticsRoleCounts(int cabinet, int superadmin) {
        when(jdbc.queryForObject(org.mockito.ArgumentMatchers.contains("IN ("), eq(Integer.class), any()))
                .thenReturn(cabinet);
        when(jdbc.queryForObject(org.mockito.ArgumentMatchers.contains("= ?"), eq(Integer.class), any()))
                .thenReturn(superadmin);
    }

    private static SurveyRow surveyRow(String respondent, UUID versionId) {
        return new SurveyRow(
                TEMPLATE,
                "Тестовый опрос",
                123456,
                "closed",
                false,
                versionId,
                versionId == null ? null : 1,
                respondent,
                "Описание",
                "Инструкция"
        );
    }

    private static SurveyAnalyticsRepository.QuestionRow questionRow(String type) {
        return new SurveyAnalyticsRepository.QuestionRow(
                QUESTION,
                "Q3",
                3,
                "Как вы себя чувствуете?",
                type
        );
    }

    private static AnswerRow answer(String value, OffsetDateTime answeredAt) {
        return new AnswerRow(QUESTION, INSTANCE, "choice", value, null, null, answeredAt);
    }

    private static AnswerRow numeric(double value, String answeredAt) {
        return new AnswerRow(QUESTION, INSTANCE, "number", null, value, null, at(answeredAt));
    }

    private static AnswerRow text(String value, String answeredAt) {
        return new AnswerRow(QUESTION, INSTANCE, "text", value, null, null, at(answeredAt));
    }

    private static OffsetDateTime at(String iso) {
        return OffsetDateTime.parse(iso).atZoneSameInstant(ZoneOffset.UTC).toOffsetDateTime();
    }
}
