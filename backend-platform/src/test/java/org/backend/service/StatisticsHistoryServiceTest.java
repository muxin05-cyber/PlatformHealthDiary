package org.backend.service;

import org.backend.dto.StatisticsHistoryItemDto;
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
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * История пройденных опросов ({@code GET /api/statistics/history}):
 * формат DTO, флаги {@code removed}/{@code expired}, лимит и пустая лента.
 *
 * <p>Тест без Spring и без БД: репозиторий и генератор — mock-объекты.
 * Отбор «только неактуальные», сортировка и {@code LIMIT} живут в SQL
 * ({@link StatisticsHistoryRepository#findHistory}), поэтому их проверяет
 * {@code StatisticsHistoryIT}; здесь — маппинг строки в DTO и нормализация
 * {@code limit} до вызова репозитория.
 */
class StatisticsHistoryServiceTest {

    /** 2026-10-25T09:00Z = 12:00 по Москве. */
    private static final Instant NOW = Instant.parse("2026-10-25T09:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("Europe/Moscow");

    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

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

    /**
     * Удалённый опрос (назначение погашено) попадает в ленту с
     * {@code removed = true}; остальные поля — из строки истории.
     */
    @Test
    void historyMapsRemovedInstance() {

        StatisticsHistoryRepository.HistoryRow row = row(
                LocalDate.of(2026, 10, 24),
                "neuro",
                "Неврология",
                "Опрос неврологии",
                4,
                true,
                false
        );

        stubHistory(List.of(row));

        List<StatisticsHistoryItemDto> history = service.getHistory(PATIENT, null);

        assertEquals(1, history.size());

        StatisticsHistoryItemDto item = history.get(0);
        assertEquals(row.templateId(), item.templateId());
        assertEquals("Опрос неврологии", item.title());
        assertEquals("Неврология", item.category());
        assertEquals(ISO.format(row.completedAt()), item.completedAt());
        assertEquals(4, item.answers());
        assertEquals(5, item.total());
        assertEquals("completed", item.status());
        assertTrue(item.removed(), "назначение погашено — опрос удалён");
        assertFalse(item.expired(), "срок не задан — не истёк");
        assertEquals(100, item.completionPercent(),
                "лента отдаёт только completed: 4 ответа из 5 — всё равно 100");
    }

    /** Истёкший по сроку опрос: {@code expired = true}, {@code removed = false}. */
    @Test
    void historyMapsExpiredInstance() {

        StatisticsHistoryRepository.HistoryRow row = row(
                LocalDate.of(2026, 10, 20),
                "cardio",
                null,
                "Опрос сердца",
                2,
                false,
                true
        );

        stubHistory(List.of(row));

        StatisticsHistoryItemDto item = service.getHistory(PATIENT, null).get(0);

        assertEquals("Опрос сердца", item.title());
        assertEquals("cardio", item.category(), "без подписи отдаётся код категории");
        assertFalse(item.removed(), "назначение ещё не погашено");
        assertTrue(item.expired(), "ends_at в прошлом — срок истёк");
    }

    /** Погашенное и просроченное назначение: оба флага независимы и оба true. */
    @Test
    void removedAndExpiredFlagsAreIndependent() {

        StatisticsHistoryRepository.HistoryRow row = row(
                LocalDate.of(2026, 10, 21),
                "neuro",
                null,
                "Удалённый и истёкший",
                1,
                true,
                true
        );

        stubHistory(List.of(row));

        StatisticsHistoryItemDto item = service.getHistory(PATIENT, null).get(0);

        assertTrue(item.removed());
        assertTrue(item.expired());
    }

    /** Название — из версии, а при пустой версии — из шаблона. */
    @Test
    void titleFallsBackToTemplate() {

        StatisticsHistoryRepository.HistoryRow row = fullRow(
                UUID.randomUUID(),
                LocalDate.of(2026, 10, 23),
                "neuro",
                null,
                " ",
                "Название шаблона",
                3,
                5,
                false,
                true
        );

        stubHistory(List.of(row));

        assertEquals("Название шаблона", service.getHistory(PATIENT, null).get(0).title());
    }

    /** Категория: подпись, иначе код, иначе {@code other}. */
    @Test
    void categoryFallsBackToCodeAndOther() {

        StatisticsHistoryRepository.HistoryRow withoutLabel = fullRow(
                UUID.randomUUID(),
                LocalDate.of(2026, 10, 23),
                "cardio",
                " ",
                "Опрос",
                "Шаблон",
                1,
                1,
                false,
                true
        );
        StatisticsHistoryRepository.HistoryRow withoutCategory = fullRow(
                UUID.randomUUID(),
                LocalDate.of(2026, 10, 22),
                null,
                null,
                "Опрос",
                "Шаблон",
                1,
                1,
                false,
                true
        );

        stubHistory(List.of(withoutLabel, withoutCategory));

        List<StatisticsHistoryItemDto> history = service.getHistory(PATIENT, null);

        assertEquals("cardio", history.get(0).category());
        assertEquals("other", history.get(1).category());
    }

    /**
     * «completed» без completed_at — битые данные: в историю не попадает
     * (поле completedAt — ISO-время, часть контракта).
     */
    @Test
    void completedWithoutCompletedAtIsSkipped() {

        StatisticsHistoryRepository.HistoryRow broken = fullRow(
                UUID.randomUUID(),
                null,
                "neuro",
                null,
                "Битое",
                null,
                3,
                5,
                false,
                true
        );

        stubHistory(List.of(broken));

        assertTrue(service.getHistory(PATIENT, null).isEmpty());
    }

    /** Лимит: null и меньше 1 — 50, больше 200 — 200, иначе как просили. */
    @Test
    void limitDefaultsAndCaps() {

        stubHistory(List.of());

        assertEquals(StatisticsService.HISTORY_DEFAULT_LIMIT, requestedLimit(null));
        assertEquals(StatisticsService.HISTORY_DEFAULT_LIMIT, requestedLimit(0));
        assertEquals(StatisticsService.HISTORY_DEFAULT_LIMIT, requestedLimit(-5));
        assertEquals(7, requestedLimit(7));
        assertEquals(StatisticsService.HISTORY_MAX_LIMIT, requestedLimit(500));
    }

    /** Нет неактуальных прохождений — пустая лента, а не null. */
    @Test
    void emptyHistory() {

        stubHistory(List.of());

        assertTrue(service.getHistory(PATIENT, null).isEmpty());
    }

    /** Неизвестный пациент (null) — пустая лента без обращения к БД. */
    @Test
    void nullPatientGivesEmptyHistory() {

        assertTrue(service.getHistory(null, null).isEmpty());

        verifyNoInteractions(historyRepository);
        verifyNoInteractions(instances);
        verifyNoInteractions(generator);
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Сколько строк запросили у репозитория при вызове с указанным {@code limit}. */
    private int requestedLimit(Integer limit) {

        service.getHistory(PATIENT, limit);

        ArgumentCaptor<Integer> size = ArgumentCaptor.forClass(Integer.class);
        verify(historyRepository, atLeastOnce()).findHistory(eq(PATIENT), size.capture());

        // Тест вызывает сервис несколько раз — берём последний запрос.
        List<Integer> captured = size.getAllValues();
        return captured.get(captured.size() - 1);
    }

    private void stubHistory(List<StatisticsHistoryRepository.HistoryRow> rows) {
        when(historyRepository.findHistory(eq(PATIENT), anyInt())).thenReturn(rows);
    }

    /** Строка истории с заполненными названием шаблона и категорией по умолчанию. */
    private static StatisticsHistoryRepository.HistoryRow row(
            LocalDate day,
            String categoryCode,
            String categoryLabel,
            String versionTitle,
            int answered,
            boolean removed,
            boolean expired
    ) {
        return fullRow(
                UUID.randomUUID(),
                day,
                categoryCode,
                categoryLabel,
                versionTitle,
                "Шаблон " + categoryCode,
                answered,
                5,
                removed,
                expired
        );
    }

    private static StatisticsHistoryRepository.HistoryRow fullRow(
            UUID templateId,
            LocalDate day,
            String categoryCode,
            String categoryLabel,
            String versionTitle,
            String templateTitle,
            int answered,
            int total,
            boolean removed,
            boolean expired
    ) {
        OffsetDateTime completedAt = day == null
                ? null
                : day.atTime(10, 10).atZone(ZONE).toOffsetDateTime();

        return new StatisticsHistoryRepository.HistoryRow(
                UUID.randomUUID(),
                templateId,
                templateTitle,
                versionTitle,
                categoryCode,
                categoryLabel,
                completedAt,
                "completed",
                "full",
                answered,
                total,
                removed,
                expired
        );
    }
}
