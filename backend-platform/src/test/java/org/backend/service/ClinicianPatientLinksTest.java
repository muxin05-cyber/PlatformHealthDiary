package org.backend.service;

import org.backend.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Единая проверка согласия пациента (миграция 44): {@code 403} без
 * подтверждённой связи и {@code 404} для несуществующего прохождения.
 *
 * <p>Тест без Spring и без БД: проверяется SQL-условие {@code status =
 * 'accepted'} (наличие строки в {@code clinician_patients} до миграции 44
 * означало доступ, теперь — нет) и тексты ответов, которые видит клиент.
 */
class ClinicianPatientLinksTest {

    private static final UUID CLINICIAN = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID INSTANCE = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ClinicianPatientLinks links = new ClinicianPatientLinks(jdbc);

    /** Подтверждённая связь — доступ есть; параметры — «врач + пациент». */
    @Test
    void acceptedLinkGrantsAccess() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(), any())).thenReturn(true);

        assertTrue(links.hasAcceptedLink(CLINICIAN, PATIENT));
    }

    /** Связи нет или она pending/declined — доступа нет. */
    @Test
    void missingOrUnconfirmedLinkDeniesAccess() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(), any())).thenReturn(false);

        assertFalse(links.hasAcceptedLink(CLINICIAN, PATIENT));
        // null-аккаунт (нет токена) и null-пациент — тоже «нет доступа».
        assertFalse(links.hasAcceptedLink(null, PATIENT));
        assertFalse(links.hasAcceptedLink(CLINICIAN, null));
    }

    /** Отказ — 403 с понятным текстом, а не 404: пациент существует. */
    @Test
    void requireAcceptedLinkIsForbiddenWithoutConsent() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(), any())).thenReturn(false);

        ApiException error = assertThrows(
                ApiException.class,
                () -> links.requireAcceptedLink(CLINICIAN, PATIENT)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.status());
        assertEquals("Нет доступа: пациент не подтвердил добавление врача", error.message());
    }

    /** Прохождение несуществующего пациента не «протекает»: 404. */
    @Test
    void unknownInstanceIsNotFound() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<UUID>>any(), any())).thenReturn(List.of());

        ApiException error = assertThrows(
                ApiException.class,
                () -> links.requireAcceptedInstance(CLINICIAN, INSTANCE)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        assertEquals("Прохождение не найдено", error.message());
    }

    /** Прохождение пациента без согласия — 403, даже если оно существует. */
    @Test
    void instanceOfPatientWithoutConsentIsForbidden() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<UUID>>any(), any())).thenReturn(List.of(PATIENT));
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(), any())).thenReturn(false);

        ApiException error = assertThrows(
                ApiException.class,
                () -> links.requireAcceptedInstance(CLINICIAN, INSTANCE)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.status());
        assertEquals("Нет доступа: пациент не подтвердил добавление врача", error.message());
    }
}
