package org.backend.controller;

import org.backend.exception.ApiException;
import org.backend.service.ClinicianAccess;
import org.backend.service.ClinicianHistoryService;
import org.backend.service.ClinicianPatientsService;
import org.backend.service.ClinicianService;
import org.backend.service.SurveyAccessGuard;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Роль кабинета проверяется контроллером на новых эндпоинтах «моих пациентов»
 * и ленты (миграция 31), а не только в сервисах.
 *
 * <p>Ответ прежний — {@code 403} «Нет доступа: у аккаунта нет роли врача», и
 * до сервиса запрос не доходит. Роль определяется по
 * {@code users.account_roles} через {@link SurveyAccessGuard}, поэтому
 * подменяется только счётчик ролей в {@link JdbcTemplate}.
 */
class ClinicianPatientsControllerRoleTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SurveyAccessGuard guard = new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc));
    private final ClinicianService clinicians = mock(ClinicianService.class);
    private final ClinicianPatientsService patients = mock(ClinicianPatientsService.class);
    private final ClinicianHistoryService history = mock(ClinicianHistoryService.class);

    private final ClinicianPatientsController controller =
            new ClinicianPatientsController(guard, clinicians, patients, history);

    @Test
    void allPatientsWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.allPatients("анна", ACCOUNT));

        verify(clinicians, never()).listPatients(any(), any());
    }

    @Test
    void removedPatientsWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.removedPatients(ACCOUNT));

        verify(patients, never()).removed(any());
    }

    @Test
    void addMineWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.addMine(PATIENT, ACCOUNT));

        verify(patients, never()).addMine(any(), any());
    }

    @Test
    void removeMineWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.removeMine(PATIENT, ACCOUNT));

        verify(patients, never()).removeMine(any(), any());
    }

    @Test
    void restoreWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.restore(PATIENT, ACCOUNT));

        verify(patients, never()).restore(any(), any());
    }

    @Test
    void historyWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.history(50, ACCOUNT));

        verify(history, never()).history(any(), any());
    }

    /** С ролью врач достаёт до сервисов: проверка роли не блокирует кабинет. */
    @Test
    void cabinetRoleReachesServices() {
        stubRoleCount(1);

        when(clinicians.listPatients(ACCOUNT, "анна")).thenReturn(List.of());
        when(patients.removed(ACCOUNT)).thenReturn(List.of());
        when(history.history(ACCOUNT, 50)).thenReturn(List.of());

        controller.allPatients("анна", ACCOUNT);
        controller.removedPatients(ACCOUNT);
        controller.addMine(PATIENT, ACCOUNT);
        controller.removeMine(PATIENT, ACCOUNT);
        controller.restore(PATIENT, ACCOUNT);
        controller.history(50, ACCOUNT);

        verify(clinicians).listPatients(ACCOUNT, "анна");
        verify(patients).removed(ACCOUNT);
        verify(patients).addMine(ACCOUNT, PATIENT);
        verify(patients).removeMine(ACCOUNT, PATIENT);
        verify(patients).restore(ACCOUNT, PATIENT);
        verify(history).history(ACCOUNT, 50);
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** 403 «Нет доступа: у аккаунта нет роли врача» — текст и код прежние. */
    private static void assertRoleForbidden(Runnable call) {
        ApiException e = assertThrows(ApiException.class, call::run);

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals("Нет доступа: у аккаунта нет роли врача", e.message());
    }

    private void stubRoleCount(int count) {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any()))
                .thenReturn(count);
    }
}
