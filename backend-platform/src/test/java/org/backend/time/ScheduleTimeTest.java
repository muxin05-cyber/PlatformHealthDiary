package org.backend.time;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Единый источник времени и зоны: проверка конфигурации, «сегодня»
 * по часам приложения и разрешение зоны назначения.
 */
class ScheduleTimeTest {

    /** 2026-10-24T22:30Z: в Москве уже 25-е 01:30, в Нью-Йорке ещё 24-е 18:30. */
    private static final Instant NIGHT = Instant.parse("2026-10-24T22:30:00Z");

    private static final Clock FIXED = Clock.fixed(NIGHT, ZoneOffset.UTC);

    /** «Сегодня» этого момента по московским часам. */
    private static final LocalDate MOSCOW_TODAY = LocalDate.of(2026, 10, 25);

    private final ScheduleTime moscow = new ScheduleTime(ScheduleTime.DEFAULT_TIMEZONE, FIXED);

    @Test
    void defaultZoneIsMoscow() {
        assertEquals("Europe/Moscow", ScheduleTime.DEFAULT_TIMEZONE);
        assertEquals("Europe/Moscow", moscow.zone().getId());
    }

    @Test
    void configuredZoneIsUsed() {
        ScheduleTime kiritimati = new ScheduleTime("Pacific/Kiritimati", FIXED);

        assertEquals("Pacific/Kiritimati", kiritimati.zone().getId());
        // 22:30Z + 14 = 12:30 следующего дня: «сегодня» то же, что в Москве.
        assertEquals(MOSCOW_TODAY, kiritimati.today());
    }

    @Test
    void invalidZoneFailsFastWithReadableMessage() {
        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> new ScheduleTime("Europe/Atlantis", FIXED)
        );

        assertTrue(error.getMessage().contains("app.schedule.timezone"), error.getMessage());
        assertTrue(error.getMessage().contains("Europe/Atlantis"), error.getMessage());
        assertTrue(error.getMessage().contains("Europe/Moscow"), error.getMessage());
        assertInstanceOf(DateTimeException.class, error.getCause());
    }

    @Test
    void blankZoneFailsFast() {
        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> new ScheduleTime("   ", FIXED)
        );

        assertTrue(error.getMessage().contains("app.schedule.timezone"), error.getMessage());
    }

    /** Один и тот же момент — разные даты в разных зонах: это и был баг. */
    @Test
    void todayDependsOnZoneAndClock() {
        ScheduleTime newYork = new ScheduleTime("America/New_York", FIXED);

        assertEquals(MOSCOW_TODAY, moscow.today());
        assertEquals(LocalDate.of(2026, 10, 24), newYork.today());
    }

    @Test
    void todayForAssignmentZone() {
        assertEquals(MOSCOW_TODAY, moscow.today(ZoneId.of("Europe/Moscow")));
        assertEquals(LocalDate.of(2026, 10, 24), moscow.today(ZoneId.of("America/New_York")));
        assertEquals(MOSCOW_TODAY, moscow.today(ZoneId.of("Pacific/Kiritimati")));
    }

    @Test
    void todayWithoutZoneIsRejected() {
        assertThrows(NullPointerException.class, () -> moscow.today(null));
    }

    @Test
    void nowKeepsInstantWithZoneOffset() {
        OffsetDateTime now = moscow.now();

        assertEquals(NIGHT, now.toInstant());
        assertEquals(ZoneOffset.ofHours(3), now.getOffset());
    }

    @Test
    void dateOfUsesScheduleZone() {
        OffsetDateTime moment = OffsetDateTime.ofInstant(NIGHT, ZoneOffset.UTC);

        assertEquals(MOSCOW_TODAY, moscow.dateOf(moment));
        assertNull(moscow.dateOf(null));
    }

    @Test
    void zoneOrDefaultKeepsValidZone() {
        assertEquals(ZoneId.of("Pacific/Kiritimati"), moscow.zoneOrDefault("Pacific/Kiritimati"));
        assertEquals(ZoneId.of("Pacific/Kiritimati"), moscow.zoneOrDefault("  Pacific/Kiritimati "));
    }

    /** Пустая и битая зона назначения — зона расписания, а не молчаливый UTC. */
    @Test
    void zoneOrDefaultFallsBackToScheduleZone() {
        assertEquals(moscow.zone(), moscow.zoneOrDefault(null));
        assertEquals(moscow.zone(), moscow.zoneOrDefault(""));
        assertEquals(moscow.zone(), moscow.zoneOrDefault("  "));
        assertEquals(moscow.zone(), moscow.zoneOrDefault("Not/AZone"));
        assertEquals(moscow.zone(), moscow.zoneOrDefault("Mars/Olympus"));
    }
}
