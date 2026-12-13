package org.backend.service;

import org.backend.service.SurveyInstanceGenerator.AssignmentSchedule;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Правило «срабатывает ли расписание в дату» — чистая функция, общая для
 * генератора и статистики ({@code expectedDays}).
 *
 * Отдельно проверяется исторический режим {@code weekdays} из реестра
 * {@code surveys.schedule_modes}: раньше он попадал в {@code default -> false}
 * и назначение молча не срабатывало никогда.
 *
 * <p>Вторая половина файла — правило {@link SurveyInstanceGenerator#dueStarts}:
 * на какие дни и слоты генератор вообще имеет право создать прохождение.
 * Именно здесь закреплено исправление «прохождения из будущего»: окно запроса
 * клиента {@code from..to+3} даёт ровно один — сегодняшний — слот, а
 * {@code started_at} никогда не бывает позже {@code now}. База для этих
 * проверок не нужна: правило чистое, вставка проверяется интеграционными
 * тестами.
 */
class SurveyInstanceGeneratorTest {

    /** Понедельник выбранных суток — дальше считаем от него. */
    private static final LocalDate MONDAY = LocalDate.of(2026, 10, 1)
            .with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));

    private static final LocalDate SATURDAY = MONDAY.plusDays(5);
    private static final LocalDate SUNDAY = MONDAY.plusDays(6);

    /** Зона расписания тестов: у назначений в них разные «сегодня». */
    private static final ZoneId MSK = ZoneId.of("Europe/Moscow");
    private static final ZoneId KIRITIMATI = ZoneId.of("Pacific/Kiritimati");

    @Test
    void dailyAndTimesAlwaysFire() {
        assertTrue(SurveyInstanceGenerator.firesOn("daily", List.of(), null, MONDAY));
        assertTrue(SurveyInstanceGenerator.firesOn("daily", List.of(), null, SUNDAY));
        assertTrue(SurveyInstanceGenerator.firesOn("times", List.of(), null, SATURDAY));
    }

    @Test
    void weeklyUsesIsoDays() {
        List<Integer> monday = List.of(1);

        assertTrue(SurveyInstanceGenerator.firesOn("weekly", monday, null, MONDAY));
        assertFalse(SurveyInstanceGenerator.firesOn("weekly", monday, null, MONDAY.plusDays(1)));
        assertFalse(SurveyInstanceGenerator.firesOn("weekly", List.of(), null, MONDAY));
    }

    /** Исторический weekdays без массива дней — будни Пн–Пт. */
    @Test
    void weekdaysWithoutDaysMeansBusinessDays() {
        assertTrue(SurveyInstanceGenerator.firesOn("weekdays", List.of(), null, MONDAY));
        assertTrue(SurveyInstanceGenerator.firesOn("weekdays", List.of(), null, MONDAY.plusDays(4)));
        assertFalse(SurveyInstanceGenerator.firesOn("weekdays", List.of(), null, SATURDAY));
        assertFalse(SurveyInstanceGenerator.firesOn("weekdays", List.of(), null, SUNDAY));
    }

    /** Если у weekdays есть дни — они главнее «по будням». */
    @Test
    void weekdaysWithDaysUsesThem() {
        List<Integer> weekend = List.of(6, 7);

        assertTrue(SurveyInstanceGenerator.firesOn("weekdays", weekend, null, SATURDAY));
        assertTrue(SurveyInstanceGenerator.firesOn("weekdays", weekend, null, SUNDAY));
        assertFalse(SurveyInstanceGenerator.firesOn("weekdays", weekend, null, MONDAY));
    }

    @Test
    void monthlyUsesDayOfMonth() {
        LocalDate fifteenth = LocalDate.of(2026, 10, 15);

        assertTrue(SurveyInstanceGenerator.firesOn("monthly", List.of(), 15, fifteenth));
        assertFalse(SurveyInstanceGenerator.firesOn("monthly", List.of(), 15, fifteenth.plusDays(1)));
        assertFalse(SurveyInstanceGenerator.firesOn("monthly", List.of(), null, fifteenth));
    }

    /** custom и неизвестные режимы не срабатывают (о неизвестных пишется WARN). */
    @Test
    void customAndUnknownModesDoNotFire() {
        assertFalse(SurveyInstanceGenerator.firesOn("custom", List.of(), null, MONDAY));
        assertFalse(SurveyInstanceGenerator.firesOn("quarterly", List.of(), null, MONDAY));
        assertFalse(SurveyInstanceGenerator.firesOn(null, List.of(), null, MONDAY));
        assertFalse(SurveyInstanceGenerator.firesOn("  ", List.of(), null, MONDAY));
    }

    /** Регистр и пробелы в frequency_type не ломают расписание. */
    @Test
    void modeIsNormalized() {
        assertTrue(SurveyInstanceGenerator.firesOn(" WEEKDAYS ", List.of(), null, MONDAY));
        assertTrue(SurveyInstanceGenerator.firesOn("Weekly", List.of(1), null, MONDAY));
    }

    // ── План создания: только сегодня и только наступившие слоты ────

    /**
     * Главный случай бага: клиент просит окно «сегодня … +3», а генератор
     * создаёт ровно одно прохождение — на сегодняшнюю дату. Раньше на каждую
     * дату окна появлялась карточка, и первое прохождение пациента было
     * датировано будущим днём.
     */
    @Test
    void windowTodayPlusThreeGivesOnlyTodaysSlot() {

        LocalDate today = LocalDate.of(2026, 11, 22);
        OffsetDateTime now = at(today, LocalTime.of(21, 48), MSK);

        List<OffsetDateTime> starts = SurveyInstanceGenerator.dueStarts(
                daily(LocalTime.of(9, 0), MSK),
                today,
                today.plusDays(3),
                now
        );

        assertEquals(List.of(at(today, LocalTime.of(9, 0), MSK)), starts);
        assertNotInFuture(starts, now);
    }

    /** Будущие даты не создаются, даже если расписание в них срабатывает. */
    @Test
    void futureDatesAreNeverMaterialised() {

        LocalDate today = LocalDate.of(2026, 11, 22);
        OffsetDateTime now = at(today, LocalTime.of(21, 48), MSK);

        List<OffsetDateTime> starts = SurveyInstanceGenerator.dueStarts(
                daily(LocalTime.of(9, 0), MSK),
                today.plusDays(1),
                today.plusDays(5),
                now
        );

        assertTrue(starts.isEmpty(), "прохождений на будущие даты нет: " + starts);
    }

    /** Прошедшие даты тоже не создаются — история не переписывается. */
    @Test
    void pastDatesAreNotGenerated() {

        LocalDate today = LocalDate.of(2026, 11, 22);
        OffsetDateTime now = at(today, LocalTime.of(21, 48), MSK);

        List<OffsetDateTime> starts = SurveyInstanceGenerator.dueStarts(
                daily(LocalTime.of(9, 0), MSK),
                today.minusDays(5),
                today,
                now
        );

        assertEquals(List.of(at(today, LocalTime.of(9, 0), MSK)), starts);
    }

    /**
     * Слот сегодняшнего дня, время которого ещё не наступило, не создаётся:
     * иначе {@code started_at} (и завершение) были бы в будущем. Карточка
     * появится, когда время слота наступит.
     */
    @Test
    void slotLaterTodayWaitsForItsTime() {

        LocalDate today = LocalDate.of(2026, 11, 22);
        LocalTime evening = LocalTime.of(20, 0);

        AssignmentSchedule assignment = daily(evening, MSK);

        assertTrue(
                SurveyInstanceGenerator.dueStarts(
                        assignment, today, today, at(today, LocalTime.of(11, 0), MSK)
                ).isEmpty(),
                "в 11:00 слот на 20:00 ещё не наступил"
        );

        assertEquals(
                List.of(at(today, evening, MSK)),
                SurveyInstanceGenerator.dueStarts(
                        assignment, today, today, at(today, LocalTime.of(20, 0), MSK)
                ),
                "в 20:00 ровно слот 20:00 и создаётся"
        );

        assertEquals(
                List.of(at(today, evening, MSK)),
                SurveyInstanceGenerator.dueStarts(
                        assignment, today, today.plusDays(3), at(today, LocalTime.of(23, 0), MSK)
                ),
                "после наступления слота он же остаётся единственным"
        );
    }

    /**
     * Режим times: прохождение на каждое наступившее время, будущие времена
     * ждут своего часа — до трёх карточек в день, как и раньше, но без
     * будущих {@code started_at}.
     */
    @Test
    void timesModeCreatesOnlyArrivedSlots() {

        LocalDate today = LocalDate.of(2026, 11, 22);
        LocalTime morning = LocalTime.of(9, 0);
        LocalTime noon = LocalTime.of(14, 0);
        LocalTime evening = LocalTime.of(20, 0);

        AssignmentSchedule assignment = times(
                List.of(morning, noon, evening), MSK);

        assertEquals(
                List.of(at(today, morning, MSK), at(today, noon, MSK)),
                SurveyInstanceGenerator.dueStarts(
                        assignment, today, today.plusDays(3), at(today, LocalTime.of(15, 0), MSK)
                )
        );

        assertEquals(
                List.of(at(today, morning, MSK), at(today, noon, MSK), at(today, evening, MSK)),
                SurveyInstanceGenerator.dueStarts(
                        assignment, today, today, at(today, LocalTime.of(23, 30), MSK)
                )
        );

        // Повторный вызов в тот же момент даёт тот же план: строки не двоятся
        // (уникальный индекс по started_at получает тот же ключ).
        assertEquals(
                SurveyInstanceGenerator.dueStarts(
                        assignment, today, today, at(today, LocalTime.of(23, 30), MSK)
                ),
                SurveyInstanceGenerator.dueStarts(
                        assignment, today, today, at(today, LocalTime.of(23, 45), MSK)
                )
        );
    }

    /**
     * «Сегодня» считается в зоне назначения: у назначения с зоной UTC+14
     * сутки уже следующие, и его слот 09:00 принадлежит 23 ноября, хотя в
     * Москве ещё 22-е 22:30.
     */
    @Test
    void todayDependsOnAssignmentZone() {

        OffsetDateTime now = OffsetDateTime.parse("2026-11-22T22:30:00+03:00"); // 19:30Z

        List<OffsetDateTime> kiritimati = SurveyInstanceGenerator.dueStarts(
                daily(LocalTime.of(9, 0), KIRITIMATI),
                LocalDate.of(2026, 11, 22),
                LocalDate.of(2026, 11, 25),
                now
        );

        assertEquals(
                List.of(at(LocalDate.of(2026, 11, 23), LocalTime.of(9, 0), KIRITIMATI)),
                kiritimati,
                "в зоне UTC+14 уже 23-е, слот 09:00 этого дня наступил"
        );

        List<OffsetDateTime> moscow = SurveyInstanceGenerator.dueStarts(
                daily(LocalTime.of(9, 0), MSK),
                LocalDate.of(2026, 11, 22),
                LocalDate.of(2026, 11, 25),
                now
        );

        assertEquals(
                List.of(at(LocalDate.of(2026, 11, 22), LocalTime.of(9, 0), MSK)),
                moscow,
                "в Москве сегодня 22-е, и его слот 09:00 уже прошёл"
        );
    }

    /** Назначение, которое кончается вчера или начнётся завтра, не создаёт строк. */
    @Test
    void assignmentsOutsideTheirWindowDoNotFire() {

        LocalDate today = LocalDate.of(2026, 11, 22);
        OffsetDateTime now = at(today, LocalTime.of(21, 48), MSK);

        AssignmentSchedule endedYesterday = new AssignmentSchedule(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "other", null, null,
                "daily", LocalTime.of(9, 0), MSK, List.of(), List.of(), null,
                at(today.minusDays(10), LocalTime.of(9, 0), MSK),
                at(today.minusDays(1), LocalTime.of(9, 0), MSK)
        );

        assertTrue(SurveyInstanceGenerator.dueStarts(
                endedYesterday, today, today.plusDays(3), now).isEmpty());

        AssignmentSchedule startsTomorrow = new AssignmentSchedule(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "other", null, null,
                "daily", LocalTime.of(9, 0), MSK, List.of(), List.of(), null,
                at(today.plusDays(1), LocalTime.of(0, 0), MSK),
                null
        );

        assertTrue(SurveyInstanceGenerator.dueStarts(
                startsTomorrow, today, today.plusDays(3), now).isEmpty());
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private static OffsetDateTime at(LocalDate date, LocalTime time, ZoneId zone) {
        return ZonedDateTime.of(date, time, zone).toOffsetDateTime();
    }

    private static void assertNotInFuture(List<OffsetDateTime> starts, OffsetDateTime now) {
        for (OffsetDateTime start : starts) {
            assertFalse(start.isAfter(now), "started_at в будущем: " + start);
        }
    }

    /** Ежедневное назначение с одним временем суток. */
    private static AssignmentSchedule daily(
            LocalTime time,
            ZoneId zone
    ) {
        return new AssignmentSchedule(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "other", null, null,
                "daily", time, zone, List.of(), List.of(), null,
                null, null
        );
    }

    /** Назначение режима times: прохождение на каждое время из списка. */
    private static AssignmentSchedule times(
            List<LocalTime> times,
            ZoneId zone
    ) {
        return new AssignmentSchedule(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "other", null, null,
                "times", times.get(0), zone, times, List.of(), null,
                null, null
        );
    }
}
