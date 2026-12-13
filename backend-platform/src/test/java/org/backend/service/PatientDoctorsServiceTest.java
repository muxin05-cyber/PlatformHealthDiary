package org.backend.service;

import org.backend.dto.PatientDoctorDto;
import org.backend.dto.PatientDoctorRequestDto;
import org.backend.exception.ApiException;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Сторона пациента в модели согласия (миграция 44): ответы на запрос врача,
 * «Мои врачи» и уведомление врача — без Spring и без БД.
 *
 * <p>Проверяется то, что нельзя увидеть в компиляторе: повторный ответ не
 * пишет второе событие и не двигает дату, чужой {@code requestId} даёт
 * {@code 404}, а не «пустой успех», а список врачей показывает
 * {@code pending} и {@code since} по данным строки, а не по догадке.
 */
class PatientDoctorsServiceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID DOCTOR = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID OTHER_DOCTOR = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID REQUEST = UUID.fromString("55555555-5555-5555-5555-555555555555");

    private static final OffsetDateTime REQUESTED_AT =
            OffsetDateTime.parse("2026-11-20T09:00:00+03:00");

    private static final OffsetDateTime ACCEPTED_AT =
            OffsetDateTime.parse("2026-11-21T10:30:00+03:00");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CryptoService crypto = mock(CryptoService.class);
    private final PatientResolver patients = mock(PatientResolver.class);
    private final ClinicianHistoryService history = mock(ClinicianHistoryService.class);

    private final PatientDoctorsService service =
            new PatientDoctorsService(jdbc, crypto, patients, history);

    @BeforeEach
    void resolve() {
        when(patients.resolvePatientId(ACCOUNT)).thenReturn(PATIENT);
        when(history.displayNameOf(PATIENT)).thenReturn("Анна Петрова");
        when(crypto.decryptOrNull(anyString())).thenAnswer(call -> call.getArgument(0));
    }

    // ── Подтверждение и отказ ───────────────────────────────────────

    /** Подтверждение: статус accepted, дата ответа, одно событие в ленту врача. */
    @Test
    void approveActivatesLinkAndNotifiesDoctor() {
        stubRequest("pending");

        service.approve(ACCOUNT, REQUEST);

        verify(jdbc).update(
                argThat(sql -> sql.contains("UPDATE users.clinician_patients")),
                eq("accepted"), eq(REQUEST), eq(PATIENT));
        verify(history).recordPatientEvent(
                DOCTOR, PATIENT, ClinicianHistoryService.PATIENT_ACCEPTED, "Анна Петрова");
    }

    /**
     * Повторное подтверждение — ничего не меняется и второго события нет:
     * лента фиксирует решение, а не повторы клиента.
     */
    @Test
    void approveAcceptedLinkIsIdempotent() {
        stubRequest("accepted");

        service.approve(ACCOUNT, REQUEST);

        verify(jdbc, never()).update(
                argThat(sql -> sql.contains("UPDATE users.clinician_patients")),
                any(), any(), any());
        verify(history, never()).recordPatientEvent(any(), any(), any(), any());
    }

    /** Отклонение: статус declined и событие patient_declined. */
    @Test
    void declineMarksLinkDeclinedAndNotifiesDoctor() {
        stubRequest("pending");

        service.decline(ACCOUNT, REQUEST);

        verify(jdbc).update(
                argThat(sql -> sql.contains("UPDATE users.clinician_patients")),
                eq("declined"), eq(REQUEST), eq(PATIENT));
        verify(history).recordPatientEvent(
                DOCTOR, PATIENT, ClinicianHistoryService.PATIENT_DECLINED, "Анна Петрова");
    }

    /** Повторное отклонение — 204 без изменений и без второго события. */
    @Test
    void declineDeclinedLinkIsIdempotent() {
        stubRequest("declined");

        service.decline(ACCOUNT, REQUEST);

        verify(jdbc, never()).update(
                argThat(sql -> sql.contains("UPDATE users.clinician_patients")),
                any(), any(), any());
        verify(history, never()).recordPatientEvent(any(), any(), any(), any());
    }

    /**
     * Чужой (или несуществующий) requestId — 404 «Запрос не найден»: запрос
     * ищется парой «id + текущий пациент», поэтому по коду ответа нельзя
     * перебрать чужие идентификаторы.
     */
    @Test
    void foreignRequestIsNotFound() {
        when(jdbc.query(
                argThat(sql -> sql.contains("FOR UPDATE")),
                ArgumentMatchers.<RowMapper<PatientDoctorsService.RequestRow>>any(),
                any(), any()
        )).thenReturn(List.of());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.approve(ACCOUNT, REQUEST)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        assertEquals("Запрос не найден", error.message());
        verify(history, never()).recordPatientEvent(any(), any(), any(), any());
    }

    /** Неизвестный id (null) — тоже 404, а не 500 на пустом запросе. */
    @Test
    void nullRequestIsNotFound() {
        ApiException error = assertThrows(
                ApiException.class,
                () -> service.approve(ACCOUNT, null)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
    }

    // ── Мои врачи: удаление ─────────────────────────────────────────

    /** Пациент убрал врача: связь declined и событие patient_unlinked. */
    @Test
    void removeDoctorClosesAccessAndNotifiesDoctor() {
        when(jdbc.update(
                anyString(),
                ArgumentMatchers.<Object>any(),
                ArgumentMatchers.<Object>any()
        )).thenReturn(1);

        service.removeDoctor(ACCOUNT, DOCTOR);

        verify(jdbc).update(
                argThat(sql -> sql.contains("UPDATE users.clinician_patients")),
                eq(PATIENT), eq(DOCTOR));
        verify(history).recordPatientEvent(
                DOCTOR, PATIENT, ClinicianHistoryService.PATIENT_UNLINKED, "Анна Петрова");
    }

    /**
     * Повторное удаление и врач, которого в списке нет, — {@code 204} без
     * события: для пациента это уже желаемое состояние.
     */
    @Test
    void removeUnknownDoctorChangesNothing() {
        when(jdbc.update(
                anyString(),
                ArgumentMatchers.<Object>any(),
                ArgumentMatchers.<Object>any()
        )).thenReturn(0);

        service.removeDoctor(ACCOUNT, OTHER_DOCTOR);

        verify(history, never()).recordPatientEvent(any(), any(), any(), any());
    }

    // ── Списки ──────────────────────────────────────────────────────

    /**
     * Запрос врача: имя, клиника и специальность из профиля, области данных —
     * из константы контракта (пациент видит, что именно откроется).
     */
    @Test
    void requestsCarryDoctorProfileAndDataScopes() throws Exception {
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<PatientDoctorRequestDto>>any(),
                any()
        )).thenAnswer(call -> {
            RowMapper<?> mapper = call.getArgument(1);
            return List.of(mapper.mapRow(requestRow(), 0));
        });

        List<PatientDoctorRequestDto> requests = service.requests(ACCOUNT);

        assertEquals(1, requests.size());

        PatientDoctorRequestDto request = requests.get(0);
        assertEquals(REQUEST, request.requestId());
        assertEquals(DOCTOR, request.doctorAccountId());
        assertEquals("Ирина Волкова", request.doctorName());
        assertEquals("Клиника «Здоровье»", request.clinic());
        assertEquals("Кардиолог", request.specialty());
        assertEquals(REQUESTED_AT, request.requestedAt());
        assertEquals(List.of("profile", "surveys", "answers", "dynamics"), request.dataScopes());
    }

    /** Профиль врача не заполнен — честное «Врач», а не пустая строка. */
    @Test
    void requestWithoutDoctorProfileFallsBackToDoctor() throws Exception {
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<PatientDoctorRequestDto>>any(),
                any()
        )).thenAnswer(call -> {
            RowMapper<?> mapper = call.getArgument(1);
            return List.of(mapper.mapRow(requestRowWithoutProfile(), 0));
        });

        assertEquals("Врач", service.requests(ACCOUNT).get(0).doctorName());
        assertNull(service.requests(ACCOUNT).get(0).clinic());
    }

    /**
     * «Мои врачи»: подтверждённая связь отдаёт {@code since} и
     * {@code pending = false}, ожидающая — {@code pending = true} и
     * {@code since = null}.
     */
    @Test
    void doctorsDistinguishAcceptedAndPending() throws Exception {
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<PatientDoctorDto>>any(),
                any()
        )).thenAnswer(call -> {
            RowMapper<?> mapper = call.getArgument(1);
            return List.of(
                    mapper.mapRow(doctorRow("accepted", ACCEPTED_AT), 0),
                    mapper.mapRow(doctorRow("pending", null), 1)
            );
        });

        List<PatientDoctorDto> doctors = service.doctors(ACCOUNT);

        assertEquals(2, doctors.size());

        PatientDoctorDto accepted = doctors.get(0);
        assertEquals(DOCTOR, accepted.doctorAccountId());
        assertEquals("Ирина Волкова", accepted.name());
        assertEquals(ACCEPTED_AT, accepted.since());
        assertFalse(accepted.pending());

        PatientDoctorDto pending = doctors.get(1);
        assertNull(pending.since());
        assertTrue(pending.pending(), "запрос ещё ждёт ответа пациента");
    }

    // ── Строки результата ───────────────────────────────────────────

    private void stubRequest(String status) {
        when(jdbc.query(
                argThat(sql -> sql.contains("FOR UPDATE")),
                ArgumentMatchers.<RowMapper<PatientDoctorsService.RequestRow>>any(),
                any(), any()
        )).thenReturn(List.of(new PatientDoctorsService.RequestRow(REQUEST, DOCTOR, status)));
    }

    private static ResultSet requestRow() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("request_id", UUID.class)).thenReturn(REQUEST);
        when(rs.getObject("clinician_account_id", UUID.class)).thenReturn(DOCTOR);
        when(rs.getObject("requested_at", OffsetDateTime.class)).thenReturn(REQUESTED_AT);
        when(rs.getString("first_name_encrypted")).thenReturn("Ирина");
        when(rs.getString("last_name_encrypted")).thenReturn("Волкова");
        when(rs.getString("profession_encrypted")).thenReturn("Кардиолог");
        when(rs.getString("workplace_encrypted")).thenReturn("Клиника «Здоровье»");
        return rs;
    }

    private static ResultSet requestRowWithoutProfile() throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("request_id", UUID.class)).thenReturn(REQUEST);
        when(rs.getObject("clinician_account_id", UUID.class)).thenReturn(DOCTOR);
        when(rs.getObject("requested_at", OffsetDateTime.class)).thenReturn(REQUESTED_AT);
        return rs;
    }

    private static ResultSet doctorRow(String status, OffsetDateTime since) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("clinician_account_id", UUID.class)).thenReturn(DOCTOR);
        when(rs.getString("status")).thenReturn(status);
        when(rs.getObject("since", OffsetDateTime.class)).thenReturn(since);
        when(rs.getString("first_name_encrypted")).thenReturn("Ирина");
        when(rs.getString("last_name_encrypted")).thenReturn("Волкова");
        when(rs.getString("profession_encrypted")).thenReturn("Кардиолог");
        when(rs.getString("workplace_encrypted")).thenReturn("Клиника «Здоровье»");
        return rs;
    }
}
