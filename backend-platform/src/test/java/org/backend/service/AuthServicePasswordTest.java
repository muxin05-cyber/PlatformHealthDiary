package org.backend.service;

import org.backend.exception.ApiException;
import org.backend.model.Credentials;
import org.backend.repository.AccountDeletionRepository;
import org.backend.repository.AccountRepository;
import org.backend.repository.CredentialsRepository;
import org.backend.repository.UserRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.backend.security.PasswordHasher;
import org.backend.security.TokenService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Пароль как обязательное подтверждение двух действий: отзыва всех
 * сессий и удаления аккаунта.
 *
 * Проверяется то, ради чего пароль добавлен: без него и с неверным
 * паролем не меняется **ничего** (сессии не отзываются, из БД не
 * удаляется ни строки), а с верным — прежнее поведение. Плюс главное
 * правило удаления: шаблон, по которому проходили другие пациенты,
 * архивируется, а не удаляется вместе с аккаунтом врача. И два правила
 * смены пароля (SEC-03, SEC-06): после успешной смены сессии отозваны,
 * а новый пароль обязан пройти политику.
 *
 * Без БД: JdbcTemplate и репозитории — моки, пароль сверяется настоящим
 * PBKDF2-хешем.
 */
class AuthServicePasswordTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PATIENT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID SHARED_TEMPLATE = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private static final String PASSWORD = "Верный пароль 12345";
    private static final String PASSWORD_HASH = PasswordHasher.hash(PASSWORD);

    private final AccountRepository accountRepository = mock(AccountRepository.class);
    private final CredentialsRepository credentialsRepository = mock(CredentialsRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final TokenService tokenService = mock(TokenService.class);
    private final PatientResolver patientResolver = mock(PatientResolver.class);
    private final CryptoService crypto = mock(CryptoService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PatientIdentityProvisioner patientIdentities =
            mock(PatientIdentityProvisioner.class);
    private final ClinicianAccess clinicianAccess = mock(ClinicianAccess.class);

    private final AuthService service = new AuthService(
            accountRepository,
            credentialsRepository,
            userRepository,
            tokenService,
            patientResolver,
            crypto,
            new NameHasher(crypto),
            jdbc,
            new AccountDeletionRepository(jdbc),
            patientIdentities,
            clinicianAccess,
            java.nio.file.Path.of("media").toAbsolutePath().toString(),
            false
    );

    private void credentialsExist() {
        Credentials credentials = new Credentials();
        credentials.setAccountId(ACCOUNT);
        credentials.setPasswordHash(PASSWORD_HASH);
        when(credentialsRepository.findById(ACCOUNT)).thenReturn(Optional.of(credentials));
    }

    /** Запись журнала удаления: {@code RETURNING id}. */
    private void auditWrites() {
        when(jdbc.queryForObject(
                ArgumentMatchers.contains("INSERT INTO users.admin_audit_log"),
                eq(Long.class),
                any(), any(), any(), any(), any()
        )).thenReturn(1L);
    }

    private ApiException assert400(Runnable call) {
        ApiException error = assertThrows(ApiException.class, call::run);
        assertEquals(HttpStatus.BAD_REQUEST, error.status());
        assertEquals(AuthService.PASSWORD_REQUIRED, error.message());
        return error;
    }

    private ApiException assert401(Runnable call) {
        ApiException error = assertThrows(ApiException.class, call::run);
        assertEquals(HttpStatus.UNAUTHORIZED, error.status());
        assertEquals(AuthService.WRONG_PASSWORD, error.message());
        return error;
    }

    // ── logout-all ──────────────────────────────────────────────────

    @Test
    void logoutAllWithoutPasswordIsRejected() {
        assert400(() -> service.logoutAll(ACCOUNT, null));
        assert400(() -> service.logoutAll(ACCOUNT, ""));

        // Пароля нет — до чтения credentials и отзыва сессий дело не дошло.
        verifyNoInteractions(credentialsRepository, tokenService);
    }

    @Test
    void logoutAllWithWrongPasswordKeepsSessions() {
        credentialsExist();

        assert401(() -> service.logoutAll(ACCOUNT, "Не тот пароль"));

        verifyNoInteractions(tokenService);
    }

    @Test
    void logoutAllWithCorrectPasswordRevokesSessions() {
        credentialsExist();

        service.logoutAll(ACCOUNT, PASSWORD);

        verify(tokenService).revokeAll(ACCOUNT);
    }

    // ── смена пароля (SEC-03) ───────────────────────────────────────

    /**
     * Новый пароль сохранён, и все сессии аккаунта отозваны: украденный
     * или потерянный токен перестаёт работать сразу, а не через 30 дней.
     */
    @Test
    void changePasswordRevokesAllSessions() {
        credentialsExist();

        service.changePassword(ACCOUNT, PASSWORD, "Новый пароль 67890");

        verify(credentialsRepository).save(any(Credentials.class));
        verify(tokenService).revokeAll(ACCOUNT);
    }

    /** Неверный текущий пароль — не меняется ничего, сессии не отзываются. */
    @Test
    void changePasswordWithWrongCurrentPasswordKeepsSessions() {
        credentialsExist();

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.changePassword(ACCOUNT, "Не тот пароль", "Новый пароль 67890")
        );

        assertEquals(HttpStatus.UNAUTHORIZED, error.status());
        assertEquals("Неверный текущий пароль", error.message());
        verify(credentialsRepository, never()).save(any(Credentials.class));
        verifyNoInteractions(tokenService);
    }

    /** Слабый новый пароль — 400, ничего не сохраняется и не отзывается. */
    @Test
    void changePasswordWithWeakNewPasswordKeepsSessions() {
        credentialsExist();

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.changePassword(ACCOUNT, PASSWORD, "12345678")
        );

        assertEquals(HttpStatus.BAD_REQUEST, error.status());
        verify(credentialsRepository, never()).save(any(Credentials.class));
        verifyNoInteractions(tokenService);
    }

    // ── политика пароля (SEC-06) ────────────────────────────────────

    /** Демо-пароли стенда политику проходят: буквы и цифры, длина >= 8. */
    @Test
    void passwordPolicyAcceptsDemoPasswords() {
        for (String password : List.of("Demo12345", "Patient12345", "HealthDiary123")) {
            // Успешная смена меняет хеш у мока, поэтому креды — свежие на каждый круг.
            credentialsExist();

            assertDoesNotThrow(
                    () -> service.changePassword(ACCOUNT, PASSWORD, password),
                    password
            );
        }
    }

    /** Пароль из одних цифр, без буквы или короче 8 символов — 400. */
    @Test
    void passwordPolicyRejectsWeakPasswords() {
        credentialsExist();

        List<String> weak = List.of(
                "12345678",   // только цифры
                "abcdefgh",   // только буквы
                "Ab1",        // короче 8
                "       1"    // нет буквы, хотя длина есть
        );

        for (String password : weak) {
            ApiException error = assertThrows(
                    ApiException.class,
                    () -> service.changePassword(ACCOUNT, PASSWORD, password),
                    password
            );

            assertEquals(HttpStatus.BAD_REQUEST, error.status(), password);
            assertEquals(
                    "Пароль должен быть не короче 8 символов и содержать хотя бы одну букву и одну цифру",
                    error.message(),
                    password
            );
        }

        verify(credentialsRepository, never()).save(any(Credentials.class));
        verifyNoInteractions(tokenService);
    }

    // ── удаление аккаунта ───────────────────────────────────────────

    /**
     * Последний супер-администратор не удаляется и через
     * {@code DELETE /api/auth/account/{id}} — тот же инвариант, что в панели:
     * иначе защиту панели можно было бы обойти обычным запросом. Отказ — до
     * любых удалений, под транзакционным замком.
     */
    @Test
    void deleteAccountOfLastSuperadminIs409BeforeAnyDelete() {
        credentialsExist();
        when(clinicianAccess.rolesOf(ACCOUNT)).thenReturn(List.of("patient", "superadmin"));
        when(clinicianAccess.countSuperadmins()).thenReturn(1);

        ApiException error = assertThrows(
                ApiException.class,
                () -> service.deleteAccount(ACCOUNT, PASSWORD)
        );

        assertEquals(HttpStatus.CONFLICT, error.status());
        assertEquals(AuthService.LAST_SUPERADMIN, error.message());
        verify(clinicianAccess).lockSuperadmins();
        verifyNoInteractions(patientResolver);
    }

    /** Второй супер-администратор есть — удаление проходит и пишет журнал. */
    @Test
    void deleteAccountOfSuperadminWithAnotherAdminWritesAudit() {
        credentialsExist();
        auditWrites();
        when(patientResolver.resolvePatientId(ACCOUNT)).thenReturn(PATIENT);
        when(clinicianAccess.rolesOf(ACCOUNT)).thenReturn(List.of("patient", "superadmin"));
        when(clinicianAccess.countSuperadmins()).thenReturn(2);

        service.deleteAccount(ACCOUNT, PASSWORD);

        verify(clinicianAccess).lockSuperadmins();
        verify(jdbc).queryForObject(
                ArgumentMatchers.contains("INSERT INTO users.admin_audit_log"),
                eq(Long.class),
                eq(ACCOUNT), eq(AuthService.ACTION_DELETE_ACCOUNT), eq(ACCOUNT),
                eq("superadmin"),
                ArgumentMatchers.contains("\"accountId\":\"" + ACCOUNT + "\"")
        );
        verify(jdbc).update("DELETE FROM users.accounts WHERE id = ?", ACCOUNT);
    }

    @Test
    void deleteAccountWithoutPasswordDeletesNothing() {
        assert400(() -> service.deleteAccount(ACCOUNT, null));

        verifyNoInteractions(patientResolver, jdbc, accountRepository, tokenService);
    }

    @Test
    void deleteAccountWithWrongPasswordDeletesNothing() {
        credentialsExist();

        assert401(() -> service.deleteAccount(ACCOUNT, "Не тот пароль"));

        // 401 — и ни одной строки не тронуто: ни шаблонов, ни пациента, ни аккаунта.
        verifyNoInteractions(patientResolver, jdbc, accountRepository, tokenService);
    }

    /**
     * Шаблон, по которому проходил другой пациент, не удаляется вместе
     * с аккаунтом врача: он архивируется, закрывается и теряет
     * владельца. Данные самого пациента и аккаунт — удаляются.
     */
    @Test
    void deleteAccountArchivesTemplateWithForeignInstances() {
        credentialsExist();
        auditWrites();
        when(patientResolver.resolvePatientId(ACCOUNT)).thenReturn(PATIENT);

        // «Есть чужие прохождения/назначения» — один шаблон.
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<UUID>>any(),
                any(), any(), any()
        )).thenReturn(List.of(SHARED_TEMPLATE));

        service.deleteAccount(ACCOUNT, PASSWORD);

        verify(jdbc).update(
                startsWith("UPDATE surveys.survey_templates"),
                eq("closed"),
                eq(SHARED_TEMPLATE)
        );

        // Данные пациента и сам аккаунт — как раньше.
        verify(jdbc).update("DELETE FROM surveys.survey_instances WHERE user_id = ?", PATIENT);
        verify(jdbc).update("DELETE FROM users.accounts WHERE id = ?", ACCOUNT);
    }

    /** Аккаунт без чужих данных: шаблоны удаляются целиком. */
    @Test
    void deleteAccountDeletesOwnTemplatesWhenNobodyElseUsedThem() {
        credentialsExist();
        auditWrites();
        when(patientResolver.resolvePatientId(ACCOUNT)).thenReturn(PATIENT);

        // jdbc не настроен: query возвращает пустые списки — чужих данных нет.
        service.deleteAccount(ACCOUNT, PASSWORD);

        verify(jdbc, org.mockito.Mockito.never()).update(
                startsWith("UPDATE surveys.survey_templates"),
                any(), any()
        );
        verify(jdbc).update("DELETE FROM surveys.survey_templates WHERE created_by_account_id = ?", ACCOUNT);
        verify(jdbc).update("DELETE FROM users.accounts WHERE id = ?", ACCOUNT);
    }
}
