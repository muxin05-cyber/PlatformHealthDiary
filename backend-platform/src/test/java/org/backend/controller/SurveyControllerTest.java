package org.backend.controller;

import org.backend.dto.SurveyInstanceDto;
import org.backend.exception.ApiException;
import org.backend.service.ClinicianAccess;
import org.backend.service.PatientResolver;
import org.backend.service.SurveyAccessGuard;
import org.backend.service.SurveyService;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

/**
 * {@code userId} в {@code GET /api/surveys/today} не обязателен.
 *
 * Правило то же, что у {@code GET /api/surveys}: пациент берётся из токена,
 * поэтому запрос без параметра отвечает 200. Переданный параметр сверяется
 * (чужой аккаунт — 403) — старые сборки мобильного клиента продолжают
 * работать без изменений.
 */
class SurveyControllerTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID FOREIGN = UUID.fromString("44444444-4444-4444-4444-444444444444");

    @Test
    void todayWithoutUserIdUsesAccountFromToken() {
        StubSurveyService surveys = new StubSurveyService();
        SurveyController controller = controller(surveys);

        List<SurveyInstanceDto> today = controller.getTodaySurveys(null, ACCOUNT);

        assertEquals(List.of(), today);
        assertEquals(PATIENT, surveys.askedFor);
    }

    @Test
    void todayWithOwnUserIdStillWorks() {
        StubSurveyService surveys = new StubSurveyService();
        SurveyController controller = controller(surveys);

        controller.getTodaySurveys(ACCOUNT, ACCOUNT);

        assertEquals(PATIENT, surveys.askedFor);
    }

    @Test
    void todayWithForeignUserIdIsForbidden() {
        StubSurveyService surveys = new StubSurveyService();
        SurveyController controller = controller(surveys);

        ApiException e = assertThrows(
                ApiException.class,
                () -> controller.getTodaySurveys(FOREIGN, ACCOUNT)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals("Чужой аккаунт", e.message());
        assertNull(surveys.askedFor);
    }

    private static SurveyController controller(SurveyService surveys) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);

        return new SurveyController(
                surveys,
                new StubPatientResolver(PATIENT),
                new ScheduleTime(ScheduleTime.DEFAULT_TIMEZONE, Clock.systemUTC()),
                new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc))
        );
    }

    /** Подменяет выдачу прохождений: важно, по какому пациенту её спросили. */
    private static final class StubSurveyService extends SurveyService {

        private UUID askedFor;

        private StubSurveyService() {
            // Последний аргумент — лента кабинета (миграция 31): в заглушке не нужна.
            super(null, null, null, null, null, null, null, null, null, null);
        }

        @Override
        public List<SurveyInstanceDto> getTodaySurveys(UUID userId) {
            askedFor = userId;
            return List.of();
        }
    }

    /** accountId → patientId без БД. */
    private static final class StubPatientResolver extends PatientResolver {

        private final UUID patientId;

        private StubPatientResolver(UUID patientId) {
            super(null);
            this.patientId = patientId;
        }

        @Override
        public UUID resolvePatientId(UUID accountId) {
            return patientId;
        }
    }
}
