package org.backend.service;

import org.backend.dto.CategoryStatsDto;
import org.backend.dto.DayStatsDto;
import org.backend.model.SurveyInstance;
import org.backend.model.SurveyTemplate;
import org.backend.model.User;
import org.backend.model.enums.Status;
import org.backend.repository.StatisticsHistoryRepository;
import org.backend.repository.SurveyInstanceRepository;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Статистика по категориям (DOM-ST1): {@code completedDays} и
 * {@code partialDays} считают дни, а не прохождения, и в том же окне
 * (последние 90 дней), что и {@code missedDays}.
 *
 * Тест без Spring и без БД: репозиторий и генератор — mock-объекты.
 */
class StatisticsServiceTest {

    /** 2026-10-25T09:00Z = 12:00 по Москве: «сегодня» — 25 октября. */
    private static final Instant NOW = Instant.parse("2026-10-25T09:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final SurveyInstanceRepository instances = mock(SurveyInstanceRepository.class);
    private final StatisticsHistoryRepository historyRepository =
            mock(StatisticsHistoryRepository.class);
    private final SurveyInstanceGenerator generator = mock(SurveyInstanceGenerator.class);

    private final StatisticsService service = new StatisticsService(
            instances,
            historyRepository,
            generator,
            new ScheduleTime(ScheduleTime.DEFAULT_TIMEZONE, Clock.fixed(NOW, ZoneOffset.UTC))
    );

    /** Два завершённых прохождения за один день — это один день, а не два. */
    @Test
    void completedDaysCountsDistinctDays() {
        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of(
                instance("neuro", LocalDate.of(2026, 10, 24), Status.completed, 3),
                instance("neuro", LocalDate.of(2026, 10, 24), Status.completed, 5)
        ));
        stubExpectedDays(List.of());

        CategoryStatsDto stats = singleCategory(PATIENT);

        assertEquals("neuro", stats.getCategoryCode());
        assertEquals(1, stats.getCompletedDays());
        assertEquals(0, stats.getPartialDays());
        assertEquals(1, stats.getTotalDays());
    }

    /** Дни старше окна (90 дней) не учитываются — окно как у missedDays. */
    @Test
    void completedDaysOutsideWindowAreIgnored() {
        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of(
                instance("neuro", LocalDate.of(2026, 7, 1), Status.completed, 3),
                instance("neuro", LocalDate.of(2026, 10, 24), Status.completed, 3)
        ));
        stubExpectedDays(List.of());

        assertEquals(1, singleCategory(PATIENT).getCompletedDays());
    }

    /** Завершённое прохождение важнее начатого: день считается один раз. */
    @Test
    void completedDayIsNotCountedAsPartialToo() {
        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of(
                instance("cardio", LocalDate.of(2026, 10, 23), Status.completed, 5),
                instance("cardio", LocalDate.of(2026, 10, 23), Status.active, 1)
        ));
        stubExpectedDays(List.of());

        CategoryStatsDto stats = singleCategory(PATIENT);

        assertEquals(1, stats.getCompletedDays());
        assertEquals(0, stats.getPartialDays());
        assertEquals(1, stats.getTotalDays());
    }

    /** Начатые прохождения тоже считаются днями, а не строками. */
    @Test
    void partialDaysCountDistinctDays() {
        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of(
                instance("cardio", LocalDate.of(2026, 10, 22), Status.active, 2),
                instance("cardio", LocalDate.of(2026, 10, 22), Status.partial, 1),
                instance("cardio", LocalDate.of(2026, 10, 21), Status.active, 3)
        ));
        stubExpectedDays(List.of());

        assertEquals(2, singleCategory(PATIENT).getPartialDays());
    }

    /** Пройденные и пропущенные дни считаются в одном окне. */
    @Test
    void missedAndCompletedDaysShareTheSameWindow() {
        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of(
                instance("neuro", LocalDate.of(2026, 10, 24), Status.completed, 3)
        ));
        stubExpectedDays(List.of(
                new SurveyInstanceGenerator.ExpectedDay(
                        LocalDate.of(2026, 10, 24), "neuro", "Неврология"),
                new SurveyInstanceGenerator.ExpectedDay(
                        LocalDate.of(2026, 10, 23), "neuro", "Неврология")
        ));

        CategoryStatsDto stats = singleCategory(PATIENT);

        assertEquals(1, stats.getCompletedDays());
        assertEquals(1, stats.getMissedDays());
        assertEquals(2, stats.getTotalDays());
    }

    /** Окно пропусков и подсчёта дней — последние 90 дней до вчера включительно. */
    @Test
    void windowIsLast90Days() {
        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of());
        stubExpectedDays(List.of());

        assertTrue(service.getCategoriesStats(PATIENT).isEmpty());

        ArgumentCaptor<LocalDate> from = ArgumentCaptor.forClass(LocalDate.class);
        ArgumentCaptor<LocalDate> to = ArgumentCaptor.forClass(LocalDate.class);

        verify(generator).expectedDays(eq(PATIENT), from.capture(), to.capture());

        assertEquals(LocalDate.of(2026, 7, 28), from.getValue());
        assertEquals(LocalDate.of(2026, 10, 24), to.getValue());
    }

    /**
     * Прохождения читаются датовым запросом с запасом ±1 день в зоне
     * расписания (как {@code SurveyService.getSurveys}), а не выгрузкой
     * всех прохождений пациента. Окно категорий: [windowFrom − 1, today + 2].
     */
    @Test
    void categoriesReadInstancesInWindowedQuery() {
        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of());
        stubExpectedDays(List.of());

        service.getCategoriesStats(PATIENT);

        ArgumentCaptor<OffsetDateTime> start = ArgumentCaptor.forClass(OffsetDateTime.class);
        ArgumentCaptor<OffsetDateTime> end = ArgumentCaptor.forClass(OffsetDateTime.class);

        verify(instances).findByUserIdAndStartedAtBetween(eq(PATIENT), start.capture(), end.capture());

        assertEquals(
                LocalDate.of(2026, 7, 27).atStartOfDay(ZONE).toOffsetDateTime(),
                start.getValue()
        );
        assertEquals(
                LocalDate.of(2026, 10, 27).atStartOfDay(ZONE).toOffsetDateTime(),
                end.getValue()
        );
    }

    /** Календарь читает прохождения за [from − 1, to + 2] в зоне расписания. */
    @Test
    void daysReadInstancesInWindowedQuery() {
        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of());
        when(generator.expectedDates(any(), any(), any())).thenReturn(new TreeSet<>());

        service.getDaysStats(
                PATIENT,
                LocalDate.of(2026, 10, 23),
                LocalDate.of(2026, 10, 25)
        );

        ArgumentCaptor<OffsetDateTime> start = ArgumentCaptor.forClass(OffsetDateTime.class);
        ArgumentCaptor<OffsetDateTime> end = ArgumentCaptor.forClass(OffsetDateTime.class);

        verify(instances).findByUserIdAndStartedAtBetween(eq(PATIENT), start.capture(), end.capture());

        assertEquals(
                LocalDate.of(2026, 10, 22).atStartOfDay(ZONE).toOffsetDateTime(),
                start.getValue()
        );
        assertEquals(
                LocalDate.of(2026, 10, 27).atStartOfDay(ZONE).toOffsetDateTime(),
                end.getValue()
        );
    }

    // ── Удалённые опросы ────────────────────────────────────────────

    /**
     * Прохождение удалённого опроса (назначение погашено) в категории
     * не считается: ни завершённым, ни начатым.
     */
    @Test
    void removedAssignmentIsExcludedFromCategories() {
        UUID active = UUID.randomUUID();
        UUID removed = UUID.randomUUID();

        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of(
                instance("neuro", LocalDate.of(2026, 10, 24), Status.completed, 3, active),
                instance("cardio", LocalDate.of(2026, 10, 24), Status.completed, 3, removed)
        ));
        when(instances.findActiveAssignmentIds(PATIENT)).thenReturn(List.of(active));
        stubExpectedDays(List.of());

        CategoryStatsDto stats = singleCategory(PATIENT);

        assertEquals("neuro", stats.getCategoryCode());
        assertEquals(1, stats.getCompletedDays());
        assertEquals(1, stats.getTotalDays());
    }

    /**
     * День удалённого прохождения не становится «пройденным»: если опрос
     * был ожидаем по другому (активному) назначению той же категории, день
     * честно считается пропущенным, а не закрытым удалённой записью.
     */
    @Test
    void removedAssignmentDayCountsAsMissedNotCompleted() {
        UUID removed = UUID.randomUUID();

        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of(
                instance("neuro", LocalDate.of(2026, 10, 24), Status.completed, 3, removed)
        ));
        when(instances.findActiveAssignmentIds(PATIENT)).thenReturn(List.of());
        stubExpectedDays(List.of(
                new SurveyInstanceGenerator.ExpectedDay(
                        LocalDate.of(2026, 10, 24), "neuro", "Неврология")
        ));

        CategoryStatsDto stats = singleCategory(PATIENT);

        assertEquals(0, stats.getCompletedDays());
        assertEquals(1, stats.getMissedDays());
        assertEquals(1, stats.getTotalDays());
    }

    /**
     * Прохождение без назначения ({@code assignment_id IS NULL}) — публичный
     * и «на приёме у врача» сценарий — остаётся в статистике: удалить его
     * пациент не мог.
     */
    @Test
    void instanceWithoutAssignmentStaysInCategories() {
        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of(
                instance("neuro", LocalDate.of(2026, 10, 24), Status.completed, 3, null)
        ));
        when(instances.findActiveAssignmentIds(PATIENT)).thenReturn(List.of());
        stubExpectedDays(List.of());

        assertEquals(1, singleCategory(PATIENT).getCompletedDays());
    }

    /** В календаре прохождение удалённого опроса тоже не считается. */
    @Test
    void removedAssignmentIsExcludedFromDays() {
        UUID removed = UUID.randomUUID();

        when(instances.findByUserIdAndStartedAtBetween(any(), any(), any())).thenReturn(List.of(
                instance("cardio", LocalDate.of(2026, 10, 24), Status.completed, 3, removed)
        ));
        when(instances.findActiveAssignmentIds(PATIENT)).thenReturn(List.of());
        when(generator.expectedDates(any(), any(), any())).thenReturn(new TreeSet<>());

        List<DayStatsDto> days = service.getDaysStats(
                PATIENT,
                LocalDate.of(2026, 10, 23),
                LocalDate.of(2026, 10, 25)
        );

        assertEquals(3, days.size());

        DayStatsDto day = days.get(1); // 24 октября
        assertEquals("2026-10-24", day.getDate());
        assertEquals(0, day.getCompleted());
        assertEquals(0, day.getTotal());
        assertEquals("none", day.getStatus());
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private CategoryStatsDto singleCategory(UUID patientId) {
        List<CategoryStatsDto> stats = service.getCategoriesStats(patientId);

        assertEquals(1, stats.size());
        return stats.get(0);
    }

    private void stubExpectedDays(List<SurveyInstanceGenerator.ExpectedDay> days) {
        when(generator.expectedDays(any(), any(), any())).thenReturn(days);
    }

    private static SurveyInstance instance(
            String categoryCode,
            LocalDate day,
            Status status,
            int answered
    ) {
        return instance(categoryCode, day, status, answered, null);
    }

    /**
     * Прохождение с назначением: {@code assignmentId = null} — прохождение
     * без назначения (публичный/«на приёме» сценарий).
     */
    private static SurveyInstance instance(
            String categoryCode,
            LocalDate day,
            Status status,
            int answered,
            UUID assignmentId
    ) {
        User user = new User();
        user.setId(PATIENT);

        SurveyTemplate template = new SurveyTemplate();
        template.setCategoryCode(categoryCode);

        SurveyInstance instance = new SurveyInstance();
        instance.setId(UUID.randomUUID());
        instance.setUser(user);
        instance.setSurveyTemplate(template);
        instance.setAssignmentId(assignmentId);
        instance.setStartedAt(day.atTime(10, 0).atZone(ZONE).toOffsetDateTime());
        instance.setStatus(status);
        instance.setQuestionsTotal(5);
        instance.setQuestionsAnswered(answered);
        return instance;
    }
}
