package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.exception.ApiException;
import org.backend.repository.SurveyCardRepository;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * «Сегодняшнее прохождение» по назначению — без БД.
 *
 * Проверяется главное, что было сломано: зона берётся из расписания
 * назначения (а не из константы Europe/Moscow и не из UTC), пустая/битая
 * зона заменяется зоной расписания по умолчанию, а повторная проверка
 * при уже существующем прохождении генератор не вызывает — дубля нет.
 */
class AssignmentServiceTest {

    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TEMPLATE = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID ASSIGNMENT = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID CODE = UUID.fromString("66666666-6666-6666-6666-666666666666");

    /** 2026-10-24T22:30Z: в Москве уже 25-е, в Нью-Йорке ещё 24-е. */
    private static final Instant NIGHT = Instant.parse("2026-10-24T22:30:00Z");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SurveyInstanceGenerator generator = mock(SurveyInstanceGenerator.class);

    private final AssignmentService service = new AssignmentService(
            jdbc,
            new ObjectMapper(),
            mock(PatientResolver.class),
            mock(SurveyAccessGuard.class),
            generator,
            new ScheduleTime(ScheduleTime.DEFAULT_TIMEZONE, Clock.fixed(NIGHT, ZoneOffset.UTC)),
            mock(ClinicianSurveyGrants.class),
            mock(SurveyCardRepository.class),
            mock(ClinicianHistoryService.class),
            mock(ClinicianPatientLinks.class)
    );

    /** Прохождение на сегодня уже есть — генератор не трогаем (нет дубля). */
    @Test
    void existingInstanceForTodayDoesNotGenerate() {
        count().thenReturn(1);

        service.ensureTodayInstance(PATIENT, TEMPLATE, ZoneId.of("Europe/Moscow"));

        verifyNoInteractions(generator);
        verify(jdbc).queryForObject(
                anyString(),
                eq(Integer.class),
                eq(PATIENT),
                eq(TEMPLATE),
                eq("Europe/Moscow"),
                eq(LocalDate.of(2026, 10, 25))
        );
    }

    /** Прохождения нет — генератор создаёт его на «сегодня» этой зоны. */
    @Test
    void missingInstanceGeneratesTodayInZone() {
        count().thenReturn(0);

        service.ensureTodayInstance(PATIENT, TEMPLATE, ZoneId.of("America/New_York"));

        verify(generator).generate(
                PATIENT,
                LocalDate.of(2026, 10, 24),
                LocalDate.of(2026, 10, 24)
        );
    }

    @Test
    void nullCountIsTreatedAsMissing() {
        count().thenReturn((Integer) null);

        service.ensureTodayInstance(PATIENT, TEMPLATE, ZoneId.of("Europe/Moscow"));

        verify(generator).generate(
                PATIENT,
                LocalDate.of(2026, 10, 25),
                LocalDate.of(2026, 10, 25)
        );
    }

    /** Повторный вызов после создания: второй раз генератор не вызывается. */
    @Test
    void repeatedCheckAfterGenerationDoesNotGenerateTwice() {
        count().thenReturn(0, 1);

        service.ensureTodayInstance(PATIENT, TEMPLATE, ZoneId.of("Europe/Moscow"));
        service.ensureTodayInstance(PATIENT, TEMPLATE, ZoneId.of("Europe/Moscow"));

        verify(generator, times(1)).generate(any(), any(), any());
    }

    /** Зона «сегодня» берётся из timezone_name назначения, а не из константы. */
    @Test
    void zoneComesFromAssignmentSchedule() {
        timezone().thenReturn(List.of("America/New_York"));
        count().thenReturn(0);

        service.ensureTodayInstance(PATIENT, TEMPLATE, ASSIGNMENT);

        verify(generator).generate(
                PATIENT,
                LocalDate.of(2026, 10, 24),
                LocalDate.of(2026, 10, 24)
        );
        verify(jdbc).queryForObject(
                anyString(),
                eq(Integer.class),
                eq(PATIENT),
                eq(TEMPLATE),
                eq("America/New_York"),
                eq(LocalDate.of(2026, 10, 24))
        );
    }

    /** У назначения нет расписания — зона по умолчанию, не UTC. */
    @Test
    void missingScheduleUsesDefaultZone() {
        timezone().thenReturn(List.of());
        count().thenReturn(0);

        service.ensureTodayInstance(PATIENT, TEMPLATE, ASSIGNMENT);

        verify(jdbc).queryForObject(
                anyString(),
                eq(Integer.class),
                eq(PATIENT),
                eq(TEMPLATE),
                eq("Europe/Moscow"),
                eq(LocalDate.of(2026, 10, 25))
        );
    }

    /** Битая зона назначения — зона по умолчанию с WARN (без молчаливого UTC). */
    @Test
    void brokenScheduleZoneUsesDefaultZone() {
        timezone().thenReturn(List.of("Not/AZone"));
        count().thenReturn(0);

        service.ensureTodayInstance(PATIENT, TEMPLATE, ASSIGNMENT);

        verify(jdbc).queryForObject(
                anyString(),
                eq(Integer.class),
                eq(PATIENT),
                eq(TEMPLATE),
                eq("Europe/Moscow"),
                eq(LocalDate.of(2026, 10, 25))
        );
    }

    // ── Единый 404 по коду доступа (аудит P2-1) ─────────────────────

    /**
     * Неизвестный код — 404 «Код доступа недействителен», а не отдельный
     * текст «не найден»: по различию текстов и статусов перебором
     * узнавалось, какие коды существуют.
     */
    @Test
    void unknownCodeIs404WithSingleMessage() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Object>>any(), any()))
                .thenReturn(List.of());

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.redeem(PATIENT, "abcd-1234")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals(AssignmentService.INVALID_ACCESS_CODE, e.message());
    }

    /** Просроченный код — тот же 404 (был 409 «срок действия истёк»). */
    @Test
    void expiredCodeIs404WithSameMessage() {
        stubCode(true, java.time.OffsetDateTime.ofInstant(NIGHT.minusSeconds(3600), ZoneOffset.UTC),
                1, 0);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.redeem(PATIENT, "ABCD1234")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals(AssignmentService.INVALID_ACCESS_CODE, e.message());
    }

    /** Исчерпанный код — тот же 404 (был 409 «использован максимум раз»). */
    @Test
    void exhaustedCodeIs404WithSameMessage() {
        stubCode(true, null, 1, 1);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.redeem(PATIENT, "ABCD1234")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals(AssignmentService.INVALID_ACCESS_CODE, e.message());
    }

    /** Отозванный код — тот же 404, хотя текст раньше был отдельный. */
    @Test
    void revokedCodeIs404WithSameMessage() {
        stubCode(false, null, 1, 0);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.redeem(PATIENT, "ABCD1234")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals(AssignmentService.INVALID_ACCESS_CODE, e.message());
    }

    /** Пустой код остаётся 400: это ошибка ввода, а не проверка кода. */
    @Test
    void emptyCodeIs400() {
        ApiException e = assertThrows(
                ApiException.class,
                () -> service.redeem(PATIENT, "  -  ")
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
    }

    /** Строка кода доступа в БД: маппится RowMapper'ом сервиса поверх mock-ResultSet. */
    @SuppressWarnings("unchecked")
    private void stubCode(boolean active, java.time.OffsetDateTime expiresAt,
                          Integer maxUses, int usedCount) {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Object>>any(), any()))
                .thenAnswer(invocation -> {
                    RowMapper<Object> mapper = invocation.getArgument(1);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getObject("id", UUID.class)).thenReturn(CODE);
                    when(rs.getObject("survey_template_id", UUID.class)).thenReturn(TEMPLATE);
                    when(rs.getBoolean("is_active")).thenReturn(active);
                    when(rs.getObject("expires_at", java.time.OffsetDateTime.class))
                            .thenReturn(expiresAt);
                    when(rs.getObject("max_uses", Integer.class)).thenReturn(maxUses);
                    when(rs.getInt("used_count")).thenReturn(usedCount);
                    return List.of(mapper.mapRow(rs, 0));
                });
    }

    // ── meta.schedule → строка расписания ──────────────────────────

    /** daily — известный режим, а не «неизвестный»: время и зона сохраняются. */
    @Test
    void dailyScheduleKeepsTimeAndZone() throws Exception {
        AssignmentService.Schedule schedule = service.scheduleFrom(schedule("""
                {"mode":"daily","time":"08:30","timezone":"Pacific/Kiritimati"}
                """));

        assertEquals("daily", schedule.frequencyType());
        assertEquals("08:30", schedule.time());
        assertEquals("Pacific/Kiritimati", schedule.timezone());
        assertNull(schedule.weekdays());
    }

    /** Дни конструктора 0–6 (Пн=0) → ISO 1–7 (Пн=1). */
    @Test
    void weeklyDaysAreMappedToIso() throws Exception {
        AssignmentService.Schedule schedule = service.scheduleFrom(schedule("""
                {"mode":"weekly","days":[0,2,6],"time":"07:05"}
                """));

        assertEquals("weekly", schedule.frequencyType());
        assertEquals(List.of(1, 3, 7), schedule.weekdays());
    }

    /** Исторический weekdays маппится так же; пустые дни остаются null (Пн–Пт у генератора). */
    @Test
    void weekdaysModeIsKeptAndDaysAreMapped() throws Exception {
        AssignmentService.Schedule withDays = service.scheduleFrom(schedule("""
                {"mode":"weekdays","days":[0,4]}
                """));
        AssignmentService.Schedule withoutDays = service.scheduleFrom(schedule("""
                {"mode":"weekdays"}
                """));

        assertEquals("weekdays", withDays.frequencyType());
        assertEquals(List.of(1, 5), withDays.weekdays());

        assertEquals("weekdays", withoutDays.frequencyType());
        assertNull(withoutDays.weekdays());
    }

    @Test
    void timesAreNormalizedAndSorted() throws Exception {
        AssignmentService.Schedule schedule = service.scheduleFrom(schedule("""
                {"mode":"times","times":["20:00","09:00","09:00","bad"],"time":"09:00"}
                """));

        assertEquals("times", schedule.frequencyType());
        assertEquals(List.of("09:00", "20:00"), schedule.times());
        assertEquals("09:00", schedule.time());
    }

    @Test
    void monthlyDayIsClamped() throws Exception {
        assertEquals(31, service.scheduleFrom(schedule("""
                {"mode":"monthly","monthDay":45}
                """)).monthDay().intValue());

        assertEquals(1, service.scheduleFrom(schedule("""
                {"mode":"monthly"}
                """)).monthDay().intValue());
    }

    /**
     * «Свой вариант» больше не записывается молча: генератор по нему
     * прохождений не создаёт, поэтому назначение отвечает 409 с понятным
     * текстом, а не выдаёт пациенту опрос, который никогда не сработает.
     */
    @Test
    void customModeIsRejected() throws Exception {
        ApiException e = assertThrows(
                ApiException.class,
                () -> service.scheduleFrom(schedule("""
                        {"mode":"custom","custom":"как сказал врач"}
                        """))
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals(AssignmentService.UNSUPPORTED_MODE_MESSAGE, e.message());
        assertTrue(e.message().contains("не поддерживается"));
    }

    /** Неизвестный режим — тот же 409; отсутствие mode — по-прежнему daily. */
    @Test
    void unknownModeIsRejected() throws Exception {
        ApiException e = assertThrows(
                ApiException.class,
                () -> service.scheduleFrom(schedule("""
                        {"mode":"quarterly","time":"09:00"}
                        """))
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals(AssignmentService.UNSUPPORTED_MODE_MESSAGE, e.message());

        assertEquals("daily", service.scheduleFrom(schedule("""
                {"time":"09:00"}
                """)).frequencyType());
    }

    // ── Сравнение расписания опубликованной версии с БД ────────────

    /** Битая зона в определении шаблона — зона расписания по умолчанию. */
    @Test
    void brokenTemplateZoneUsesDefaultZone() throws Exception {
        assertEquals("Europe/Moscow", service.scheduleFrom(schedule("""
                {"mode":"daily","time":"09:00","timezone":"Not/AZone"}
                """)).timezone());
    }

    /** Совпадающее расписание не переписывается (лишних UPDATE нет). */
    @Test
    void identicalScheduleIsNotRewritten() {
        AssignmentService.Schedule schedule = scheduleOf("daily", "09:00", List.of(), null);

        assertFalse(AssignmentService.scheduleDiffers(schedule, Map.of(
                "mode", "daily",
                "time", "09:00",
                "timezone", "Europe/Moscow"
        )));
    }

    /** Перепубликация с другим временем, зоной или режимом — расписание меняется. */
    @Test
    void changedTimeZoneOrModeIsDetected() {
        AssignmentService.Schedule schedule = scheduleOf("daily", "08:30", List.of(), null);

        assertTrue(AssignmentService.scheduleDiffers(schedule, Map.of(
                "mode", "daily",
                "time", "09:00",
                "timezone", "Europe/Moscow"
        )));

        assertTrue(AssignmentService.scheduleDiffers(
                scheduleOf("daily", "09:00", List.of(), null),
                Map.of("mode", "daily", "time", "09:00", "timezone", "Pacific/Kiritimati")
        ));

        assertTrue(AssignmentService.scheduleDiffers(
                scheduleOf("weekly", "09:00", List.of(), null),
                Map.of("mode", "daily", "time", "09:00", "timezone", "Europe/Moscow")
        ));
    }

    /** Дни недели (ISO в БД / 0–6 в модели) и времена режима times. */
    @Test
    void changedDaysAndTimesAreDetected() {
        AssignmentService.Schedule weekly = new AssignmentService.Schedule(
                "weekly", "09:00", "Europe/Moscow", List.of(), List.of(1, 3), null, "{}"
        );

        assertFalse(AssignmentService.scheduleDiffers(weekly, Map.of(
                "mode", "weekly", "time", "09:00", "timezone", "Europe/Moscow",
                "days", List.of(0, 2)
        )));

        assertTrue(AssignmentService.scheduleDiffers(weekly, Map.of(
                "mode", "weekly", "time", "09:00", "timezone", "Europe/Moscow",
                "days", List.of(0)
        )));

        AssignmentService.Schedule times = new AssignmentService.Schedule(
                "times", "09:00", "Europe/Moscow", List.of("09:00", "20:00"), null, null, "{}"
        );

        assertFalse(AssignmentService.scheduleDiffers(times, Map.of(
                "mode", "times", "time", "09:00", "timezone", "Europe/Moscow",
                "times", List.of("09:00", "20:00")
        )));

        assertTrue(AssignmentService.scheduleDiffers(times, Map.of(
                "mode", "times", "time", "09:00", "timezone", "Europe/Moscow",
                "times", List.of("09:00")
        )));
    }

    private static AssignmentService.Schedule scheduleOf(
            String mode,
            String time,
            List<Integer> weekdays,
            Integer monthDay
    ) {
        return new AssignmentService.Schedule(
                mode, time, "Europe/Moscow", List.of(), weekdays, monthDay, "{}"
        );
    }

    private static JsonNode schedule(String json) throws Exception {
        return new ObjectMapper().readTree(json);
    }

    /** Сколько прохождений уже есть на «сегодня» этой зоны. */
    private OngoingStubbing<Integer> count() {
        return when(jdbc.queryForObject(
                anyString(), eq(Integer.class), any(), any(), any(), any()
        ));
    }

    /** timezone_name активного расписания назначения. */
    private OngoingStubbing<List<String>> timezone() {
        return when(jdbc.query(
                anyString(), ArgumentMatchers.<RowMapper<String>>any(), any()
        ));
    }
}
