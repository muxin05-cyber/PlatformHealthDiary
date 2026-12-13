package org.backend.controller;

import org.backend.dto.KbAdminRejectRequestDto;
import org.backend.exception.ApiException;
import org.backend.service.ClinicianAccess;
import org.backend.service.KbAdminService;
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
 * Роль {@code admin} проверяется контроллером у всех эндпоинтов
 * {@code /api/admin/kb} до обращения к сервису.
 *
 * Текст отказа прежний — «Нет доступа: подтверждать права на документы может
 * только администратор» (общий с {@code KbDocumentService#updateRights}): это
 * осознанное переиспользование существующего текста, а не новый.
 */
class KbAdminControllerTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID DOCUMENT = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SurveyAccessGuard guard = new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc));
    private final KbAdminService admin = mock(KbAdminService.class);
    private final KbAdminController controller = new KbAdminController(guard, admin);

    @Test
    void documentsWithoutAdminIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertAdminForbidden(() -> controller.documents(ACCOUNT));

        verify(admin, never()).list();
    }

    @Test
    void documentWithoutAdminIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertAdminForbidden(() -> controller.document(ACCOUNT, DOCUMENT));

        verify(admin, never()).find(any());
    }

    @Test
    void approveWithoutAdminIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertAdminForbidden(() -> controller.approve(ACCOUNT, DOCUMENT));

        verify(admin, never()).approve(any());
    }

    @Test
    void rejectWithoutAdminIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertAdminForbidden(() -> controller.reject(ACCOUNT, DOCUMENT, new KbAdminRejectRequestDto("причина")));

        verify(admin, never()).reject(any(), any());
    }

    @Test
    void statsWithoutAdminIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertAdminForbidden(() -> controller.stats(ACCOUNT));

        verify(admin, never()).stats();
    }

    /** С ролью запрос доходит до сервиса: проверка контроллера не блокирует администратора. */
    @Test
    void adminRoleReachesService() {
        stubRoleCount(1);

        when(admin.list()).thenReturn(List.of());

        controller.documents(ACCOUNT);
        controller.document(ACCOUNT, DOCUMENT);
        controller.approve(ACCOUNT, DOCUMENT);
        controller.reject(ACCOUNT, DOCUMENT, new KbAdminRejectRequestDto("причина"));
        controller.stats(ACCOUNT);

        verify(admin).list();
        verify(admin).find(DOCUMENT);
        verify(admin).approve(DOCUMENT);
        verify(admin).reject(DOCUMENT, "причина");
        verify(admin).stats();
    }

    /** {@code reason} может отсутствовать: тело reject необязательно. */
    @Test
    void rejectWithoutBodyPassesNullReason() {
        stubRoleCount(1);

        controller.reject(ACCOUNT, DOCUMENT, null);

        verify(admin).reject(DOCUMENT, null);
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** 403 «Нет доступа: подтверждать права на документы может только администратор». */
    private static void assertAdminForbidden(Runnable call) {
        ApiException e = assertThrows(ApiException.class, call::run);

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals("Нет доступа: подтверждать права на документы может только администратор", e.message());
    }

    private void stubRoleCount(int count) {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any()))
                .thenReturn(count);
    }
}
