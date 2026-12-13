package org.backend.controller;

import org.backend.dto.FavoriteRequestDto;
import org.backend.dto.RedeemRequestDto;
import org.backend.exception.ApiException;
import org.backend.service.ClinicianAccess;
import org.backend.service.ClinicianNotesService;
import org.backend.service.ClinicianProfileService;
import org.backend.service.ClinicianService;
import org.backend.service.ClinicianSurveyLibraryService;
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
 * Роль кабинета проверяется контроллером у трёх эндпоинтов библиотеки врача
 * (поиск, ввод кода, избранное), а не только сервисом.
 *
 * <p>Ответ не меняется: тот же 403 «Нет доступа: у аккаунта нет роли врача»,
 * и до сервиса запрос не доходит. Повторная проверка в сервисе оставлена
 * осознанно (defense in depth) — здесь она не видна, потому что mock сервиса
 * и так не вызывается.
 */
class ClinicianControllerRoleTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TEMPLATE = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SurveyAccessGuard guard = new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc));
    private final ClinicianService clinician = mock(ClinicianService.class);
    private final ClinicianSurveyLibraryService library = mock(ClinicianSurveyLibraryService.class);
    private final ClinicianProfileService profile = mock(ClinicianProfileService.class);
    private final ClinicianNotesService notes = mock(ClinicianNotesService.class);
    private final ClinicianController controller =
            new ClinicianController(guard, clinician, library, profile, notes);

    @Test
    void searchWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.searchSurveys("пульс", ACCOUNT));

        verify(library, never()).search(any(), any());
    }

    @Test
    void redeemCodeWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.redeemCode(new RedeemRequestDto("ABCD1234"), ACCOUNT));

        verify(library, never()).redeemCode(any(), any());
    }

    @Test
    void favoritesWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.favorites(ACCOUNT));

        verify(library, never()).favorites(any());
    }

    @Test
    void addFavoriteWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.addFavorite(new FavoriteRequestDto(TEMPLATE), ACCOUNT));

        verify(library, never()).addFavorite(any(), any());
    }

    @Test
    void removeFavoriteWithoutCabinetRoleIs403AndDoesNotReachService() {
        stubRoleCount(0);

        assertRoleForbidden(() -> controller.removeFavorite(TEMPLATE, ACCOUNT));

        verify(library, never()).removeFavorite(any(), any());
    }

    /** С ролью запрос доходит до сервиса: проверка контроллера не блокирует врача. */
    @Test
    void cabinetRoleReachesLibrary() {
        stubRoleCount(1);

        when(library.search(ACCOUNT, "пульс")).thenReturn(List.of());
        when(library.favorites(ACCOUNT)).thenReturn(List.of());
        when(library.redeemCode(ACCOUNT, "ABCD1234"))
                .thenReturn(new ClinicianSurveyLibraryService.RedeemResult(false, null));
        when(library.addFavorite(ACCOUNT, TEMPLATE))
                .thenReturn(new ClinicianSurveyLibraryService.FavoriteResult(false, null));

        controller.searchSurveys("пульс", ACCOUNT);
        controller.redeemCode(new RedeemRequestDto("ABCD1234"), ACCOUNT);
        controller.favorites(ACCOUNT);
        controller.addFavorite(new FavoriteRequestDto(TEMPLATE), ACCOUNT);
        controller.removeFavorite(TEMPLATE, ACCOUNT);

        verify(library).search(ACCOUNT, "пульс");
        verify(library).redeemCode(ACCOUNT, "ABCD1234");
        verify(library).favorites(ACCOUNT);
        verify(library).addFavorite(ACCOUNT, TEMPLATE);
        verify(library).removeFavorite(ACCOUNT, TEMPLATE);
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
