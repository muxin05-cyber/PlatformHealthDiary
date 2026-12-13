package org.backend.service;

import org.backend.dto.AuthResponseDto;
import org.backend.dto.LoginRequestDto;
import org.backend.dto.SuperAdminDeleteResultDto;
import org.backend.dto.SuperAdminUserListDto;
import org.backend.exception.ApiException;
import org.backend.model.Account;
import org.backend.repository.AccountDeletionRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Панель супер-администратора без Spring и без БД: {@link JdbcTemplate},
 * {@link ClinicianAccess}, {@link AuthService} и
 * {@link AccountDeletionRepository} — mock-объекты, строки собираются
 * настоящими {@link RowMapper}'ами сервиса поверх mock-{@link ResultSet}.
 *
 * <p>Проверяется то, чего не видно в компиляторе и что дороже всего
 * ошибить: фильтрация списка (роль и текстовый поиск), защиты удаления
 * (себя, последний {@code superadmin}, аккаунт без ролей, чужие
 * прохождения) и то, что отказ <b>не</b> доходит до удаления, а успешное
 * удаление идёт в порядке {@link AccountDeletionRepository} и оставляет
 * запись журнала.
 */
class SuperAdminServiceTest {

    private static final UUID ACTOR = UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111");
    private static final UUID PATIENT_ACCOUNT = UUID.fromString("bbbbbbbb-2222-2222-2222-222222222222");
    private static final UUID PATIENT_ROW = UUID.fromString("cccccccc-3333-3333-3333-333333333333");
    private static final UUID DOCTOR_ACCOUNT = UUID.fromString("dddddddd-4444-4444-4444-444444444444");
    private static final UUID DOCTOR_ROW = UUID.fromString("eeeeeeee-5555-5555-5555-555555555555");

    private static final OffsetDateTime REGISTERED_AT =
            OffsetDateTime.parse("2026-11-01T10:00:00+03:00");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ClinicianAccess access = mock(ClinicianAccess.class);
    private final AuthService authService = mock(AuthService.class);
    private final CryptoService crypto = mock(CryptoService.class);
    private final NameHasher nameHasher = mock(NameHasher.class);
    private final AccountDeletionRepository deletion = mock(AccountDeletionRepository.class);

    private final SuperAdminService service = new SuperAdminService(
            jdbc, access, authService, crypto, nameHasher, deletion, "./media"
    );

    /** Ответ {@code COUNT(*) users.accounts} — задаётся тестом списка. */
    private int totalUsers;

    /** Строки страницы (SQL уже применил LIMIT/OFFSET). */
    private List<Map<String, Object>> pageRows = List.of();

    /** Строки точного поиска по blind-индексам/id. */
    private List<Map<String, Object>> exactRows = List.of();

    /** Строки подстрочного fallback'а. */
    private List<Map<String, Object>> fallbackRows = List.of();

    @BeforeEach
    void defaults() {
        when(access.hasRole(any(), anyString())).thenReturn(true);
        // По умолчанию администраторов больше одного: проверка «последний»
        // не мешает тестам, которые её не проверяют.
        when(access.countSuperadmins()).thenReturn(2);
        when(crypto.decryptOrNull(any())).thenAnswer(call -> call.getArgument(0));
        when(nameHasher.hashOrNull(anyString())).thenAnswer(call -> {
            String value = call.getArgument(0);
            return value == null || value.isEmpty() ? null : "hash:" + value;
        });
        when(deletion.deleteSurveys(any())).thenReturn(
                new AccountDeletionRepository.DeletedSurveys(List.of(), 0, 0));
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(), any(), any(), any(), any(), any()))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("count(*) FROM users.accounts"),
                eq(Integer.class), any(Object[].class)))
                .thenAnswer(call -> totalUsers);

        /*
         * Один ответ на все запросы списка: какой именно запрос пришёл, видно
         * по SQL. Страница отличается от fallback'а наличием OFFSET, точный
         * поиск — сравнением email_hash.
         */
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Object>>any(),
                any(Object[].class)))
                .thenAnswer(invocation -> {
                    String sql = invocation.getArgument(0);
                    RowMapper<?> mapper = invocation.getArgument(1);

                    if (sql.contains("email_hash = ?")) {
                        return mapRows(mapper, exactRows);
                    }
                    if (sql.contains("LIMIT ? OFFSET ?")) {
                        return mapRows(mapper, pageRows);
                    }
                    if (sql.contains("surveys.survey_templates")) {
                        return mapRows(mapper, counterRows(pageRows, "account_id", "templates"));
                    }
                    if (sql.contains("surveys.survey_instances")) {
                        return mapRows(mapper, counterRows(pageRows, "patient_id", "instances"));
                    }
                    return mapRows(mapper, fallbackRows);
                });
    }

    // ── Список пользователей ────────────────────────────────────────

    /** Фильтр {@code role=clinician} — условие в SQL, а не перебор в Java. */
    @Test
    void listFiltersByRoleInSql() throws Exception {
        stubList(1, userRow(DOCTOR_ACCOUNT, DOCTOR_ROW, "clinician,patient",
                "doc@example.ru", "Иван", "Врач"));

        SuperAdminUserListDto page = service.listUsers(ACTOR, null, "clinician", 50, 0);

        assertEquals(1, page.total());
        assertEquals(1, page.items().size());
        assertEquals(DOCTOR_ACCOUNT, page.items().get(0).accountId());
        assertEquals(List.of("clinician", "patient"), page.items().get(0).roles());

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(contains("role_code = ?"), anyRowMapper(), args.capture());
        assertTrue(java.util.Arrays.asList(args.getValue()).contains("clinician"));
    }

    /** Короткое имя {@code architect} фильтрует по коду {@code survey_architect}. */
    @Test
    void listAcceptsArchitectAlias() throws Exception {
        stubList(1, userRow(DOCTOR_ACCOUNT, DOCTOR_ROW, "patient,survey_architect",
                "arch@example.ru", "Ольга", "Архитектор"));

        SuperAdminUserListDto page = service.listUsers(ACTOR, null, "architect", 50, 0);

        assertEquals(1, page.total());
        assertEquals(DOCTOR_ACCOUNT, page.items().get(0).accountId());

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(contains("role_code = ?"), anyRowMapper(), args.capture());
        assertTrue(java.util.Arrays.asList(args.getValue()).contains("survey_architect"));
    }

    /**
     * Текстовый поиск: точное совпадение — blind-индекс, подстрока —
     * ограниченный fallback по расшифрованным строкам. Поведение для
     * пользователя прежнее: имя, почта и префикс id находятся.
     */
    @Test
    void listFiltersByDecryptedFields() throws Exception {
        Map<String, Object> patient =
                userRow(PATIENT_ACCOUNT, PATIENT_ROW, "patient", "anna@example.ru", "Анна", "Петрова");
        Map<String, Object> doctor =
                userRow(DOCTOR_ACCOUNT, DOCTOR_ROW, "clinician,patient", "doc@example.ru", "Иван", "Врач");

        totalUsers = 2;
        pageRows = List.of(patient, doctor);
        exactRows = List.of();
        fallbackRows = List.of(patient, doctor);

        assertEquals(1, service.listUsers(ACTOR, "петров", null, 50, 0).total());
        assertEquals(1, service.listUsers(ACTOR, "DOC@", null, 50, 0).total());

        // Префикс идентификатора — точный диапазон uuid, fallback не нужен.
        exactRows = List.of(patient);
        fallbackRows = List.of();
        assertEquals(1, service.listUsers(ACTOR, PATIENT_ACCOUNT.toString().substring(0, 8),
                null, 50, 0).total());

        // Пустой запрос — обычный список: COUNT(*) и страница в SQL.
        exactRows = List.of();
        fallbackRows = List.of();
        assertEquals(2, service.listUsers(ACTOR, "   ", null, 50, 0).total());
    }

    /**
     * Обычный список не тянет таблицу в Java: {@code COUNT(*)} отдельно, а
     * страница — с {@code LIMIT}/{@code OFFSET}, которые задаёт SQL. Смещение
     * за пределами списка — пустая страница, а не ошибка.
     */
    @Test
    void listPagesWithHonestTotal() throws Exception {

        totalUsers = 2;
        pageRows = List.of(userRow(DOCTOR_ACCOUNT, DOCTOR_ROW, "clinician,patient",
                "d@example.ru", "Иван", "Врач"));

        SuperAdminUserListDto page = service.listUsers(ACTOR, null, null, 1, 1);

        assertEquals(2, page.total());
        assertEquals(1, page.items().size());
        assertEquals(1, page.limit());
        assertEquals(1, page.offset());

        pageRows = List.of();
        assertEquals(0, service.listUsers(ACTOR, null, null, 1, 99).items().size());

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, org.mockito.Mockito.times(2))
                .query(contains("LIMIT ? OFFSET ?"), anyRowMapper(), args.capture());

        assertEquals(List.of(1, 1), java.util.Arrays.asList(args.getAllValues().get(0)));
        assertEquals(List.of(1, 99), java.util.Arrays.asList(args.getAllValues().get(1)));
    }

    /**
     * Подстрочный поиск не расшифровывает всю таблицу: fallback-запрос
     * ограничен {@link SuperAdminService#MAX_SUBSTRING_SCAN} + 1 строкой
     * (лишняя нужна, чтобы понять, что окно обрезано).
     */
    @Test
    void listSubstringSearchIsBounded() throws Exception {
        Map<String, Object> patient =
                userRow(PATIENT_ACCOUNT, PATIENT_ROW, "patient", "anna@example.ru", "Анна", "Петрова");

        totalUsers = 2;
        exactRows = List.of();
        fallbackRows = List.of(patient);
        pageRows = List.of(patient);

        assertEquals(1, service.listUsers(ACTOR, "анн", null, 50, 0).total());

        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc).query(
                ArgumentMatchers.argThat(sql -> sql != null
                        && sql.contains("ORDER BY a.created_at DESC")
                        && !sql.contains("OFFSET")
                        && !sql.contains("email_hash = ?")),
                anyRowMapper(),
                args.capture()
        );

        assertEquals(
                List.of(SuperAdminService.MAX_SUBSTRING_SCAN + 1),
                java.util.Arrays.asList(args.getValue())
        );
    }

    /** Неизвестная роль в фильтре — 400, а не «нет результатов». */
    @Test
    void listRejectsUnknownRole() {
        ApiException e = assertThrows(ApiException.class,
                () -> service.listUsers(ACTOR, null, "doctor", 50, 0));

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertTrue(e.message().startsWith(SuperAdminService.UNKNOWN_ROLE_FILTER), e.message());
    }

    /** Без роли superadmin список не отдаётся вообще (403, до SQL). */
    @Test
    void listWithoutSuperadminRoleIs403() {
        when(access.hasRole(any(), anyString())).thenReturn(false);
        doThrow(org.backend.exception.ApiErrors.forbidden(ClinicianAccess.NO_SUPERADMIN_ACCESS))
                .when(access).requireSuperAdmin(any());

        ApiException e = assertThrows(ApiException.class,
                () -> service.listUsers(ACTOR, null, null, 50, 0));

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals(ClinicianAccess.NO_SUPERADMIN_ACCESS, e.message());
        verify(jdbc, never()).query(anyString(), anyRowMapper(), any(Object[].class));
    }

    // ── Вход в панель ───────────────────────────────────────────────

    /** Верный пароль без роли superadmin — 403 и никакой сессии. */
    @Test
    void loginWithoutSuperadminRoleIs403AndIssuesNoSession() {
        Account account = account(DOCTOR_ACCOUNT);
        when(authService.authenticate("doc@example.ru", "Secret12345")).thenReturn(account);
        when(access.hasRole(DOCTOR_ACCOUNT, ClinicianAccess.SUPERADMIN)).thenReturn(false);

        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("doc@example.ru");
        request.setPassword("Secret12345");

        ApiException e = assertThrows(ApiException.class, () -> service.login(request));

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals(ClinicianAccess.NO_SUPERADMIN_ACCESS, e.message());
        verify(authService, never()).startSession(any());
    }

    /** Роль есть — сессия та же, что у обычного входа, и вход попадает в журнал. */
    @Test
    void loginWithSuperadminRoleIssuesSessionAndAudits() throws Exception {
        Account account = account(ACTOR);
        when(authService.authenticate("root@example.ru", "Secret12345")).thenReturn(account);

        AuthResponseDto session = new AuthResponseDto();
        session.setAccountId(ACTOR);
        session.setEmail("root@example.ru");
        session.setToken("token-1");
        when(authService.startSession(account)).thenReturn(session);

        stubTarget(targetRow(ACTOR, null, "patient,superadmin", "root@example.ru", "Root", "Admin"));

        LoginRequestDto request = new LoginRequestDto();
        request.setEmail("root@example.ru");
        request.setPassword("Secret12345");

        AuthResponseDto response = service.login(request);

        assertEquals("token-1", response.getToken());
        verify(jdbc).queryForObject(
                ArgumentMatchers.contains("INSERT INTO users.admin_audit_log"),
                eq(Long.class),
                eq(ACTOR), eq(SuperAdminService.ACTION_LOGIN), any(), eq(ACTOR),
                eq("superadmin"), any()
        );
    }

    // ── Защиты удаления ─────────────────────────────────────────────

    /** Своё удаление запрещено: 409 и ни одного DELETE. */
    @Test
    void deleteSelfIs409() throws Exception {
        stubTarget(targetRow(ACTOR, null, "patient,superadmin", "root@example.ru", "Root", "Admin"));

        ApiException e = assertThrows(ApiException.class,
                () -> service.deleteUser(ACTOR, ACTOR));

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals(SuperAdminService.SELF_DELETE, e.message());
        verify(deletion, never()).deleteAuth(any());
    }

    /** Последний superadmin не удаляется (счёт под замком), даже если это не себя. */
    @Test
    void deleteLastSuperadminIs409() throws Exception {
        stubTarget(targetRow(DOCTOR_ACCOUNT, DOCTOR_ROW, "patient,superadmin", "x@example.ru", "X", "Y"));
        // Счётчик вернул 1: роль у вызывающего уже отозвана (гонка/правка руками).
        when(access.countSuperadmins()).thenReturn(1);

        ApiException e = assertThrows(ApiException.class,
                () -> service.deleteUser(DOCTOR_ACCOUNT, ACTOR));

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals(SuperAdminService.LAST_SUPERADMIN, e.message());
        verify(access).lockSuperadmins();
        verify(deletion, never()).deleteAuth(any());
    }

    /** Аккаунт без ролей — 409 «сначала проверка», без удаления. */
    @Test
    void deleteAccountWithoutRolesIs409() throws Exception {
        stubTarget(targetRow(PATIENT_ACCOUNT, PATIENT_ROW, "", "no@example.ru", "", ""));

        ApiException e = assertThrows(ApiException.class,
                () -> service.deleteUser(PATIENT_ACCOUNT, ACTOR));

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals(SuperAdminService.NO_ROLES, e.message());
        verify(deletion, never()).deleteAuth(any());
    }

    /** Неизвестный идентификатор — 404. */
    @Test
    void deleteUnknownUserIs404() throws Exception {
        stubEmptyTarget();

        ApiException e = assertThrows(ApiException.class,
                () -> service.deleteUser(UUID.randomUUID(), ACTOR));

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals(SuperAdminService.USER_NOT_FOUND, e.message());
    }

    /**
     * Опросы врача с чужими прохождениями: 409 и <b>ни одного</b> DELETE —
     * ответы других пациентов не стираются побочным эффектом.
     */
    @Test
    void deleteDoctorWithForeignPatientDataIs409() throws Exception {
        stubTarget(targetRow(DOCTOR_ACCOUNT, DOCTOR_ROW, "clinician,patient", "doc@example.ru", "Иван", "Врач"));
        // countForeignSurveyData (3 параметра) вернул 2.
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any(), any())).thenReturn(2);

        ApiException e = assertThrows(ApiException.class,
                () -> service.deleteUser(DOCTOR_ACCOUNT, ACTOR));

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertTrue(e.message().startsWith("Нельзя удалить: у пользователя 2 опрос"), e.message());
        verify(deletion, never()).deleteAuth(any());
        verify(deletion, never()).deleteSurveys(any());
    }

    // ── Удаление ────────────────────────────────────────────────────

    /**
     * Пациент: удаление идёт в порядке {@link AccountDeletionRepository}
     * (данные пациента → шаблоны → аккаунт) и пишет {@code delete_patient}
     * с целью и сводкой.
     */
    @Test
    void deletePatientRunsDeletionInOrderAndAudits() throws Exception {
        stubTarget(targetRow(PATIENT_ACCOUNT, PATIENT_ROW, "patient", "anna@example.ru", "Анна", "Петрова"));
        stubPatientIds(PATIENT_ROW);
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(), any(), any(), any(), any(), any()))
                .thenReturn(7L);
        when(deletion.deleteSurveys(PATIENT_ACCOUNT)).thenReturn(
                new AccountDeletionRepository.DeletedSurveys(List.of("key.png"), 3, 4));

        SuperAdminDeleteResultDto result = service.deleteUser(PATIENT_ACCOUNT, ACTOR);

        assertEquals(SuperAdminService.ACTION_DELETE_PATIENT, result.action());
        assertEquals(PATIENT_ACCOUNT, result.accountId());
        assertEquals(PATIENT_ROW, result.userId());
        assertEquals(3, result.templatesDeleted());
        assertEquals(1, result.mediaFiles());
        assertEquals(7L, result.auditId());

        var inOrder = org.mockito.Mockito.inOrder(deletion);
        inOrder.verify(deletion).deleteInstances(PATIENT_ROW);
        inOrder.verify(deletion).deletePatientRecords(PATIENT_ROW);
        inOrder.verify(deletion).deleteTemplateInstances(PATIENT_ACCOUNT);
        inOrder.verify(deletion).deleteScoring(PATIENT_ACCOUNT);
        inOrder.verify(deletion).deleteSurveys(PATIENT_ACCOUNT);
        inOrder.verify(deletion).deleteAuth(PATIENT_ACCOUNT);
    }

    /** Врач: журнал пишет {@code delete_doctor}, роль цели — clinician. */
    @Test
    void deleteDoctorAuditsDeleteDoctor() throws Exception {
        stubTarget(targetRow(DOCTOR_ACCOUNT, DOCTOR_ROW, "clinician,patient", "doc@example.ru", "Иван", "Врач"));
        stubPatientIds(DOCTOR_ROW);

        SuperAdminDeleteResultDto result = service.deleteUser(DOCTOR_ACCOUNT, ACTOR);

        assertEquals(SuperAdminService.ACTION_DELETE_DOCTOR, result.action());
        assertEquals("clinician", SuperAdminService.primaryRole(result.roles()));

        // Запись журнала: actor, действие, цель, роль цели.
        verify(jdbc).queryForObject(
                ArgumentMatchers.contains("INSERT INTO users.admin_audit_log"),
                eq(Long.class),
                eq(ACTOR), eq(SuperAdminService.ACTION_DELETE_DOCTOR),
                eq(DOCTOR_ROW), eq(DOCTOR_ACCOUNT), eq("clinician"), any()
        );
    }

    /** Аккаунт без пациентской строки: удаление по самому accountId (легаси). */
    @Test
    void deleteLegacyAccountWithoutLinkUsesAccountId() throws Exception {
        stubTarget(targetRow(DOCTOR_ACCOUNT, null, "admin", "admin@example.ru", "", ""));
        stubPatientIds();

        SuperAdminDeleteResultDto result = service.deleteUser(DOCTOR_ACCOUNT, ACTOR);

        assertEquals(SuperAdminService.ACTION_DELETE_ACCOUNT, result.action());
        assertNull(result.userId());
        verify(deletion).deleteInstances(DOCTOR_ACCOUNT);
        verify(deletion).deletePatientRecords(DOCTOR_ACCOUNT);
    }

    /** {@code DELETE /api/superadmin/users/{users.users.id}} находит аккаунт по связи. */
    @Test
    void deleteByPatientRowIdResolvesAccount() throws Exception {
        stubEmptyTarget();
        when(jdbc.query(ArgumentMatchers.contains("WHERE patient_id = ?"),
                ArgumentMatchers.<RowMapper<Object>>any(), any()))
                .thenAnswer(invocation -> {
                    RowMapper<?> mapper = invocation.getArgument(1);
                    return List.of(mapper.mapRow(resultSet(
                            Map.of("account_id", PATIENT_ACCOUNT)), 0));
                });
        stubTarget(targetRow(PATIENT_ACCOUNT, PATIENT_ROW, "patient", "anna@example.ru", "Анна", "Петрова"));
        stubPatientIds(PATIENT_ROW);

        SuperAdminDeleteResultDto result = service.deleteUser(PATIENT_ROW, ACTOR);

        assertEquals(PATIENT_ACCOUNT, result.accountId());
        assertEquals(PATIENT_ROW, result.userId());
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Обычный список: {@code COUNT(*)} и строки страницы. */
    @SafeVarargs
    private final void stubList(int total, Map<String, Object>... page) {
        totalUsers = total;
        pageRows = List.of(page);
        exactRows = List.of();
        fallbackRows = List.of();
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> mapRows(RowMapper<?> mapper, List<Map<String, Object>> rows)
            throws SQLException {

        List<T> mapped = new ArrayList<>(rows.size());

        for (int index = 0; index < rows.size(); index++) {
            mapped.add((T) mapper.mapRow(resultSet(rows.get(index)), index));
        }

        return mapped;
    }

    /** Строки {@code GROUP BY} для счётчиков: id + count. */
    private static List<Map<String, Object>> counterRows(
            List<Map<String, Object>> rows,
            String idColumn,
            String valueColumn
    ) {

        List<Map<String, Object>> counters = new ArrayList<>();

        for (Map<String, Object> row : rows) {
            Object id = row.get(idColumn);
            Object value = row.get(valueColumn);

            if (id != null && value != null) {
                counters.add(Map.of("id", id, "value", value));
            }
        }

        return counters;
    }

    private static RowMapper<Object> anyRowMapper() {
        return ArgumentMatchers.<RowMapper<Object>>any();
    }

    private void stubTarget(Map<String, Object> targetRow) throws SQLException {
        when(jdbc.query(ArgumentMatchers.contains("WHERE a.id = ?"),
                ArgumentMatchers.<RowMapper<Object>>any(), any()))
                .thenAnswer(invocation -> {
                    RowMapper<?> mapper = invocation.getArgument(1);
                    return List.of(mapper.mapRow(resultSet(targetRow), 0));
                });
    }

    private void stubEmptyTarget() {
        when(jdbc.query(ArgumentMatchers.contains("WHERE a.id = ?"),
                ArgumentMatchers.<RowMapper<Object>>any(), any()))
                .thenReturn(List.of());
        when(jdbc.query(ArgumentMatchers.contains("WHERE patient_id = ?"),
                ArgumentMatchers.<RowMapper<Object>>any(), any()))
                .thenReturn(List.of());
    }

    /** Пациентские строки аккаунта: {@code SELECT patient_id FROM account_patient_links}. */
    private void stubPatientIds(UUID... patientIds) throws SQLException {
        when(jdbc.query(ArgumentMatchers.contains("SELECT patient_id FROM users.account_patient_links"),
                ArgumentMatchers.<RowMapper<Object>>any(), any()))
                .thenAnswer(invocation -> {
                    RowMapper<?> mapper = invocation.getArgument(1);
                    List<Object> mapped = new ArrayList<>();

                    for (int i = 0; i < patientIds.length; i++) {
                        mapped.add(mapper.mapRow(resultSet(Map.of("patient_id", patientIds[i])), i));
                    }

                    return mapped;
                });
    }

    private Map<String, Object> userRow(
            UUID accountId,
            UUID patientId,
            String roles,
            String email,
            String name,
            String surname
    ) {
        Map<String, Object> row = new HashMap<>();
        row.put("account_id", accountId);
        row.put("patient_id", patientId);
        row.put("roles", roles);
        row.put("email", email);
        row.put("name", name);
        row.put("surname", surname);
        row.put("created_at", REGISTERED_AT);
        row.put("templates", 0);
        row.put("instances", 0);
        return row;
    }

    private Map<String, Object> targetRow(
            UUID accountId,
            UUID patientId,
            String roles,
            String email,
            String name,
            String surname
    ) {
        Map<String, Object> row = new HashMap<>();
        row.put("account_id", accountId);
        row.put("patient_id", patientId);
        row.put("roles", roles);
        row.put("email", email);
        row.put("name", name);
        row.put("surname", surname);
        return row;
    }

    private static Account account(UUID id) {
        Account account = new Account();
        account.setId(id);
        account.setIdentityProvider("local");
        account.setExternalSubject(id.toString());
        account.setEmail("enc");
        return account;
    }

    /** ResultSet с колонками по имени: так RowMapper сервиса видит «настоящую» строку. */
    @SuppressWarnings("unchecked")
    private static ResultSet resultSet(Map<String, Object> values) throws SQLException {
        ResultSet rs = mock(ResultSet.class);

        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String column = entry.getKey();
            Object value = entry.getValue();

            if (value instanceof UUID uuid) {
                when(rs.getObject(column, UUID.class)).thenReturn(uuid);
            } else if (value instanceof OffsetDateTime timestamp) {
                when(rs.getObject(column, OffsetDateTime.class)).thenReturn(timestamp);
            } else if (value instanceof Integer number) {
                when(rs.getInt(column)).thenReturn(number);
            } else if (value instanceof Long number) {
                when(rs.getLong(column)).thenReturn(number);
            } else if (value instanceof String text) {
                when(rs.getString(column)).thenReturn(text);
            }
        }

        return rs;
    }

    /** Проверка, что аккаунт-цель действительно был вычитан из БД. */
    @Test
    void targetIsReadFromDatabaseBeforeChecks() throws Exception {
        stubTarget(targetRow(PATIENT_ACCOUNT, PATIENT_ROW, "patient", "anna@example.ru", "Анна", "Петрова"));
        stubPatientIds(PATIENT_ROW);

        SuperAdminDeleteResultDto result = service.deleteUser(PATIENT_ACCOUNT, ACTOR);

        assertNotNull(result);
        assertEquals(List.of("patient"), result.roles());
    }
}
