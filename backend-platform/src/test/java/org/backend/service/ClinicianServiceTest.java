package org.backend.service;

import org.backend.dto.ClinicianPatientDetailDto;
import org.backend.dto.ClinicianPatientDto;
import org.backend.dto.ClinicianPatientSurveyDto;
import org.backend.dto.MedicationDto;
import org.backend.dto.ProfileDto;
import org.backend.exception.ApiException;
import org.backend.repository.SurveyCardRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Кабинет врача: источник прохождения ({@code assignedByMe}), карточка
 * пациента с профилем (v185) и последний опрос в списке пациентов (v186).
 *
 * Тест без Spring и без БД: {@link JdbcTemplate} и соседние сервисы —
 * mock-объекты, а строки собираются настоящими {@link RowMapper}'ами
 * сервиса поверх mock-{@link ResultSet}. Так проверяется именно то, что
 * нельзя увидеть в компиляторе: порядок параметров в SQL
 * ({@code assigned_by_account_id} — текущий врач), разбор
 * {@code assigned_by_me} и то, что профиль не расшифровывается повторно,
 * а берётся из {@link ProfileService}.
 */
class ClinicianServiceTest {

    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CLINICIAN = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID INSTANCE = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final UUID TEMPLATE = UUID.fromString("55555555-5555-5555-5555-555555555555");

    private static final OffsetDateTime STARTED_AT =
            OffsetDateTime.parse("2026-10-28T09:00:00+03:00");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CryptoService crypto = mock(CryptoService.class);
    private final SurveyService surveyService = mock(SurveyService.class);
    private final SurveyInstanceGenerator instanceGenerator = mock(SurveyInstanceGenerator.class);
    private final AssignmentService assignmentService = mock(AssignmentService.class);
    private final ClinicianSurveyGrants grants = mock(ClinicianSurveyGrants.class);
    private final ProfileService profileService = mock(ProfileService.class);

    private final ScheduleTime scheduleTime = new ScheduleTime(
            ScheduleTime.DEFAULT_TIMEZONE,
            Clock.fixed(Instant.parse("2026-10-29T06:00:00Z"), ZoneOffset.UTC)
    );

    private final ClinicianService service = new ClinicianService(
            jdbc,
            crypto,
            surveyService,
            instanceGenerator,
            assignmentService,
            scheduleTime,
            grants,
            profileService,
            mock(SurveyCardRepository.class),
            new NameHasher(crypto),
            mock(ClinicianPatientLinks.class),
            true
    );

    @BeforeEach
    void patientExists() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(1);
        when(crypto.decryptOrNull(anyString())).thenAnswer(call -> call.getArgument(0));
    }

    // ── Список прохождений: откуда прохождение ───────────────────────

    /**
     * {@code assignedByMe=true} приходит из EXISTS по назначениям, а
     * {@code clinicianAccountId} уходит в SQL первым параметром — именно он
     * отличает «назначил этот врач» от «выбрал пациент / назначил другой».
     */
    @Test
    void surveyIsAssignedByMeWhenAssignmentBelongsToCurrentClinician() {
        List<Object> args = new ArrayList<>();

        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<Object>>any(),
                any(),
                any()
        )).thenAnswer(invocation -> {
            args.add(invocation.getArgument(2));
            args.add(invocation.getArgument(3));
            RowMapper<?> mapper = invocation.getArgument(1);

            return List.of(mapper.mapRow(surveyRow(true), 0));
        });

        List<ClinicianPatientSurveyDto> surveys = service.patientSurveys(PATIENT, CLINICIAN);

        assertEquals(1, surveys.size());

        ClinicianPatientSurveyDto survey = surveys.get(0);
        assertEquals(INSTANCE, survey.id());
        assertEquals(TEMPLATE, survey.templateId());
        assertEquals("Дневник боли", survey.title());
        assertEquals("COMPLETED", survey.status());
        assertEquals("completed", survey.statusCode());
        assertEquals(2, survey.questionsAnswered());
        assertEquals(3, survey.questionsTotal());
        assertEquals("patient", survey.respondentCode());
        assertTrue(survey.assignedByMe());
        assertEquals("2026-10-28", survey.date());
        assertEquals(100, survey.completionPercent(),
                "завершено (2 из 3): ветвление не мешает 100%");

        // Параметры запроса: сначала врач (для EXISTS), потом пациент.
        assertEquals(List.of(CLINICIAN, PATIENT), args);
    }

    /**
     * Процент в карточке прохождения считает сервер:
     * {@code completed} — 100 даже при ветвлении, начатое — доля ответов,
     * неначатое — 0. Кабинету больше не нужно делить самому.
     */
    @Test
    void surveyCompletionPercentFollowsServerRule() {

        assertThatCompletionPercent("completed", 3, 8, 100);
        assertThatCompletionPercent("partial", 3, 8, 38);
        assertThatCompletionPercent("active", 0, 8, 0);
        assertThatCompletionPercent("abandoned", 2, 8, 25);
    }

    /**
     * Одна строка кабинета с заданным статусом и счётчиками → процент.
     *
     * <p>{@code null} в позиции {@code RowMapper} — это не данные сервиса, а
     * повторный вызов {@code when(jdbc.query(…))}: матчеры подставляют
     * {@code null}, и уже записанный ответ прошлой итерации вызвался бы с
     * пустым mapper'ом. Такой вызов пропускаем.
     */
    private void assertThatCompletionPercent(
            String status,
            int answered,
            int total,
            int expected
    ) {
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<Object>>any(),
                any(),
                any()
        )).thenAnswer(invocation -> {
            RowMapper<?> mapper = invocation.getArgument(1);

            if (mapper == null) {
                return List.of();
            }

            return List.of(mapper.mapRow(surveyRow(true, status, answered, total), 0));
        });

        List<ClinicianPatientSurveyDto> surveys = service.patientSurveys(PATIENT, CLINICIAN);

        assertEquals(expected, surveys.get(0).completionPercent(),
                "процент для status=" + status + ", answered=" + answered + " из " + total);
    }

    /** Прохождение без назначения этим врачом — раздел «Выбрано самостоятельно». */
    @Test
    void surveyWithoutAssignmentIsNotAssignedByMe() {
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<Object>>any(),
                any(),
                any()
        )).thenAnswer(invocation -> {
            RowMapper<?> mapper = invocation.getArgument(1);

            return List.of(mapper.mapRow(surveyRow(false), 0));
        });

        List<ClinicianPatientSurveyDto> surveys = service.patientSurveys(PATIENT, CLINICIAN);

        assertFalse(surveys.get(0).assignedByMe());
    }

    /** Неизвестный пациент — 404 и ни одного запроса прохождений. */
    @Test
    void surveysOfUnknownPatientAre404() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(0);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.patientSurveys(PATIENT, CLINICIAN)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
        verify(jdbc, never()).query(anyString(), ArgumentMatchers.<RowMapper<Object>>any(), any(), any());
    }

    // ── Карточка пациента ───────────────────────────────────────────

    /** Профиль берётся у ProfileService (без повторной расшифровки в кабинете). */
    @Test
    void detailReturnsProfileFromProfileService() {
        ProfileDto profile = profile();

        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Object>>any(), any(), any()))
                .thenAnswer(invocation -> {
                    RowMapper<?> mapper = invocation.getArgument(1);

                    return List.of(mapper.mapRow(detailRow(), 0));
                });
        when(profileService.getProfile(ACCOUNT)).thenReturn(profile);

        ClinicianPatientDetailDto detail = service.patientDetail(CLINICIAN, PATIENT);

        assertEquals(PATIENT, detail.patientId());
        assertEquals(ACCOUNT, detail.accountId());
        assertEquals("Анна Петрова", detail.displayName());
        assertEquals("anna@example.ru", detail.email());
        assertEquals(1, detail.completed());
        assertEquals(2, detail.total());
        assertEquals("2026-10-28", scheduleTime.dateOf(detail.lastActivityAt()).toString());
        assertSame(profile, detail.profile());
        assertEquals("34", detail.profile().getAge());
        assertEquals("Москва", detail.profile().getPlaceOfInhabit());
        assertEquals(List.of("Мигрень"), detail.profile().getChronicDiseases());
        assertEquals("Пенициллин", detail.profile().getAllergies());
        assertEquals("Магний", detail.profile().getMedications().get(0).getName());
        assertEquals("Пить воду", detail.profile().getHealthNotes());
    }

    /** Старые данные без связи account_patient_links: карточка есть, профиля нет. */
    @Test
    void detailWithoutAccountLinkHasNoProfile() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Object>>any(), any(), any()))
                .thenAnswer(invocation -> {
                    RowMapper<?> mapper = invocation.getArgument(1);

                    return List.of(mapper.mapRow(detailRowWithoutAccount(), 0));
                });

        ClinicianPatientDetailDto detail = service.patientDetail(CLINICIAN, PATIENT);

        assertNull(detail.accountId());
        assertNull(detail.email());
        assertNull(detail.profile());
        assertEquals("Анна Петрова", detail.displayName());
        verify(profileService, never()).getProfile(any());
    }

    /** Неизвестный пациент — 404. */
    @Test
    void detailOfUnknownPatientIs404() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(0);
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Object>>any(), any(), any()))
                .thenReturn(List.of());

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.patientDetail(CLINICIAN, PATIENT)
        );

        assertEquals(HttpStatus.NOT_FOUND, error.status());
    }

    // ── Список пациентов: последний опрос ───────────────────────────

    /**
     * Название и статус последнего прохождения берутся из латерала по
     * {@code coalesce(completed_at, started_at) DESC NULLS LAST} — это то же
     * прохождение, что даёт {@code lastActivityAt}, а не агрегат по пациенту.
     */
    @Test
    void listPatientsCarriesLastSurveyTitleAndStatus() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<ClinicianPatientDto>>any()))
                .thenAnswer(invocation -> {
                    RowMapper<?> mapper = invocation.getArgument(1);

                    return List.of(mapper.mapRow(patientRow(), 0));
                });

        List<ClinicianPatientDto> patients = service.listPatients(CLINICIAN, null);

        assertEquals(1, patients.size());

        ClinicianPatientDto patient = patients.get(0);
        assertEquals(PATIENT, patient.patientId());
        assertEquals(ACCOUNT, patient.accountId());
        assertEquals("Анна Петрова", patient.displayName());
        assertEquals("anna@example.ru", patient.email());
        assertEquals(3, patient.completed());
        assertEquals(4, patient.total());
        assertEquals("Дневник боли", patient.lastSurveyTitle());
        assertEquals("completed", patient.lastSurveyStatusCode());
        assertEquals("2026-10-28", scheduleTime.dateOf(patient.lastActivityAt()).toString());
    }

    /** Пациент без прохождений: счётчики нулевые, последнего опроса нет. */
    @Test
    void listPatientsToleratesPatientWithoutSurveys() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<ClinicianPatientDto>>any()))
                .thenAnswer(invocation -> {
                    RowMapper<?> mapper = invocation.getArgument(1);

                    return List.of(mapper.mapRow(patientRowWithoutSurveys(), 0));
                });

        List<ClinicianPatientDto> patients = service.listPatients(CLINICIAN, "");

        assertEquals(1, patients.size());
        assertNull(patients.get(0).lastSurveyTitle());
        assertNull(patients.get(0).lastSurveyStatusCode());
        assertNull(patients.get(0).lastActivityAt());
    }

    // ── v235: прохождения из будущего не считаются состоявшимися ────

    /*
     * Генератор создаёт экземпляры на месяц вперёд, поэтому без условия
     * «started_at <= now()» запланированное «завтра 09:00» перебивало
     * реальную активность и давало в кабинете дату из будущего. Базы в этом
     * тесте нет, поэтому проверяется сам SQL: условие должно стоять в каждом
     * подзапросе витрин (stats, last_instance, total/completed/last_activity,
     * список прохождений). RowMapper-путь уже покрыт тестами выше.
     */

    private static final String PAST_CONDITION = "i.started_at <= now()";

    @Test
    void listOfPatientsIgnoresPlannedFuturePassages() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

        when(jdbc.query(sql.capture(), ArgumentMatchers.<RowMapper<ClinicianPatientDto>>any()))
                .thenReturn(List.of());

        service.listPatients(CLINICIAN, null);

        // Счётчики (stats) и последнее прохождение (last_instance).
        assertEquals(2, occurrences(sql.getValue(), PAST_CONDITION));
    }

    @Test
    void myPatientsIgnoresPlannedFuturePassages() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

        when(jdbc.query(sql.capture(), ArgumentMatchers.<RowMapper<Object>>any(), any()))
                .thenReturn(List.of());

        service.myPatients(CLINICIAN, "");

        assertEquals(2, occurrences(sql.getValue(), PAST_CONDITION));
    }

    @Test
    void patientDetailIgnoresPlannedFuturePassages() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

        when(jdbc.query(sql.capture(), ArgumentMatchers.<RowMapper<Object>>any(), any(), any()))
                .thenAnswer(invocation -> {
                    RowMapper<?> mapper = invocation.getArgument(1);

                    return List.of(mapper.mapRow(detailRow(), 0));
                });

        service.patientDetail(CLINICIAN, PATIENT);

        // total, completed и last_activity.
        assertEquals(3, occurrences(sql.getValue(), PAST_CONDITION));
    }

    @Test
    void patientSurveysIgnoresPlannedFuturePassages() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

        when(jdbc.query(sql.capture(), ArgumentMatchers.<RowMapper<Object>>any(), any(), any()))
                .thenReturn(List.of());

        service.patientSurveys(PATIENT, CLINICIAN);

        assertEquals(1, occurrences(sql.getValue(), PAST_CONDITION));
    }

    private static int occurrences(String sql, String fragment) {
        int count = 0;
        int index = sql.indexOf(fragment);

        while (index >= 0) {
            count++;
            index = sql.indexOf(fragment, index + fragment.length());
        }

        return count;
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private static ResultSet surveyRow(boolean assignedByMe) throws Exception {
        return surveyRow(assignedByMe, "completed", 2, 3);
    }

    private static ResultSet surveyRow(
            boolean assignedByMe,
            String status,
            int questionsAnswered,
            int questionsTotal
    ) throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("id", UUID.class)).thenReturn(INSTANCE);
        when(row.getObject("template_id", UUID.class)).thenReturn(TEMPLATE);
        when(row.getString("title")).thenReturn("Дневник боли");
        when(row.getObject("started_at", OffsetDateTime.class)).thenReturn(STARTED_AT);
        when(row.getString("status")).thenReturn(status);
        when(row.getInt("questions_answered")).thenReturn(questionsAnswered);
        when(row.getInt("questions_total")).thenReturn(questionsTotal);
        when(row.getString("respondent_code")).thenReturn("patient");
        when(row.getBoolean("assigned_by_me")).thenReturn(assignedByMe);
        return row;
    }

    private static ResultSet patientRow() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("account_id", UUID.class)).thenReturn(ACCOUNT);
        when(row.getObject("patient_id", UUID.class)).thenReturn(PATIENT);
        when(row.getString("name")).thenReturn("Анна");
        when(row.getString("surname")).thenReturn("Петрова");
        when(row.getString("email")).thenReturn("anna@example.ru");
        when(row.getInt("completed")).thenReturn(3);
        when(row.getInt("total")).thenReturn(4);
        when(row.getObject("last_activity", OffsetDateTime.class)).thenReturn(STARTED_AT);
        when(row.getString("last_survey_title")).thenReturn("Дневник боли");
        when(row.getString("last_survey_status")).thenReturn("completed");
        return row;
    }

    private static ResultSet patientRowWithoutSurveys() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("account_id", UUID.class)).thenReturn(ACCOUNT);
        when(row.getObject("patient_id", UUID.class)).thenReturn(PATIENT);
        when(row.getString("name")).thenReturn("Анна");
        when(row.getString("surname")).thenReturn("Петрова");
        when(row.getString("email")).thenReturn("anna@example.ru");
        when(row.getInt("completed")).thenReturn(0);
        when(row.getInt("total")).thenReturn(0);
        return row;
    }

    private ResultSet detailRow() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("account_id", UUID.class)).thenReturn(ACCOUNT);
        when(row.getString("name")).thenReturn("Анна");
        when(row.getString("surname")).thenReturn("Петрова");
        when(row.getString("email")).thenReturn("anna@example.ru");
        when(row.getInt("completed")).thenReturn(1);
        when(row.getInt("total")).thenReturn(2);
        when(row.getObject("last_activity", OffsetDateTime.class)).thenReturn(STARTED_AT);
        return row;
    }

    private ResultSet detailRowWithoutAccount() throws Exception {
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("account_id", UUID.class)).thenReturn(null);
        when(row.getString("name")).thenReturn("Анна");
        when(row.getString("surname")).thenReturn("Петрова");
        when(row.getString("email")).thenReturn(null);
        when(row.getInt("completed")).thenReturn(0);
        when(row.getInt("total")).thenReturn(0);
        return row;
    }

    private static ProfileDto profile() {
        ProfileDto profile = new ProfileDto();
        profile.setAccountId(ACCOUNT);
        profile.setFirstName("Анна");
        profile.setSecondName("Петрова");
        profile.setAge("34");
        profile.setPlaceOfInhabit("Москва");
        profile.setChronicDiseases(List.of("Мигрень"));
        profile.setAllergies("Пенициллин");
        profile.setMedications(List.of(new MedicationDto("Магний", "1 таблетка", "вечером")));
        profile.setHealthNotes("Пить воду");
        profile.setUpdatedAt(1_730_000_000_123L);
        return profile;
    }
}
