package org.backend.service;

import org.backend.dto.RegisterRequestDto;
import org.backend.dto.RegistrationOptionsDto;
import org.backend.exception.ApiException;
import org.backend.model.Account;
import org.backend.model.Credentials;
import org.backend.model.User;
import org.backend.repository.AccountDeletionRepository;
import org.backend.repository.AccountRepository;
import org.backend.repository.CredentialsRepository;
import org.backend.repository.UserRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.backend.security.TokenService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Веб-регистрация специалиста: необязательное поле {@code role} в
 * {@code POST /api/auth/register}.
 *
 * Правила, которые держит тест:
 * <ul>
 *   <li>флаг выключен — роль {@code clinician}/{@code survey_architect} даёт
 *       403, и аккаунт <b>не создаётся</b> (ни одной записи в БД);</li>
 *   <li>флаг включён — аккаунт получает запрошенную роль плюс прежнюю
 *       {@code patient}, вставка роли идемпотентна
 *       ({@code ON CONFLICT DO NOTHING});</li>
 *   <li>{@code admin} и любой мусор — 400 «Недопустимая роль»;</li>
 *   <li>без роли / {@code null} / {@code "patient"} — прежний путь
 *       мобильного приложения: только {@code patient}.</li>
 * </ul>
 *
 * Без БД: репозитории и JdbcTemplate — моки, пароль хешируется настоящим
 * PBKDF2 (как в {@link AuthServicePasswordTest}).
 */
class AuthServiceRegistrationRoleTest {

    private static final UUID ACCOUNT = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final String EMAIL = "doctor@test.ru";
    private static final String PASSWORD = "Test12345";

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

    private AuthService service(boolean roleRegistrationEnabled) {
        return new AuthService(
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
                roleRegistrationEnabled
        );
    }

    /** Свежий email и незанятый клиентский id: регистрация пойдёт «новым» путём. */
    private void freshAccount() {
        when(accountRepository.existsById(any(UUID.class))).thenReturn(false);
        when(accountRepository.existsByEmailHash(anyString())).thenReturn(false);
        when(crypto.encrypt(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        when(crypto.emailHash(anyString())).thenReturn("email-hash");
        when(accountRepository.saveAndFlush(any(Account.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(credentialsRepository.save(any(Credentials.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(userRepository.saveAndFlush(any(User.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    private RegisterRequestDto request(String role) {
        RegisterRequestDto request = new RegisterRequestDto();
        request.setId(ACCOUNT.toString());
        request.setEmail(EMAIL);
        request.setPassword(PASSWORD);
        request.setDisplayName("Ирина Волкова");
        request.setRole(role);
        return request;
    }

    /** Роль специалиста при выключенном флаге: 403, аккаунта нет. */
    @Test
    void specialistRoleIsForbiddenWhenFlagIsOff() {
        for (String role : List.of("clinician", "survey_architect")) {
            ApiException error = assertThrows(
                    ApiException.class,
                    () -> service(false).register(request(role)),
                    role
            );

            assertEquals(HttpStatus.FORBIDDEN, error.status(), role);
            assertEquals(AuthService.SPECIALIST_REGISTRATION_DISABLED, error.message(), role);
        }

        // Отказ произошёл до обращения к БД: аккаунт не создан и не проверен.
        verifyNoInteractions(accountRepository, credentialsRepository, userRepository, jdbc);
    }

    /** Включённый флаг: аккаунт создаётся, роль clinician дополняет patient. */
    @Test
    void clinicianRoleIsGrantedWhenFlagIsOn() {
        freshAccount();

        service(true).register(request("clinician"));

        verify(jdbc).update(
                "INSERT INTO users.account_roles(account_id, role_code) VALUES (?, 'patient')",
                ACCOUNT
        );
        verify(jdbc).update(
                "INSERT INTO users.account_roles(account_id, role_code) VALUES (?, ?) "
                        + "ON CONFLICT DO NOTHING",
                ACCOUNT, "clinician"
        );
    }

    /** Архитектор опросов — та же идемпотентная выдача роли. */
    @Test
    void surveyArchitectRoleIsGrantedWhenFlagIsOn() {
        freshAccount();

        service(true).register(request("survey_architect"));

        verify(jdbc).update(
                "INSERT INTO users.account_roles(account_id, role_code) VALUES (?, ?) "
                        + "ON CONFLICT DO NOTHING",
                ACCOUNT, "survey_architect"
        );
    }

    /** Регистр и пробелы в коде роли не мешают распознаванию. */
    @Test
    void roleCodeIsNormalized() {
        freshAccount();

        service(true).register(request("  CLINICIAN "));

        verify(jdbc).update(
                "INSERT INTO users.account_roles(account_id, role_code) VALUES (?, ?) "
                        + "ON CONFLICT DO NOTHING",
                ACCOUNT, "clinician"
        );
    }

    /** Без поля роли — прежнее поведение: аккаунт пациента, без второй роли. */
    @Test
    void absentRoleCreatesPatientOnly() {
        for (String role : new String[]{null, "", "   ", "patient", "PATIENT"}) {
            freshAccount();

            service(true).register(request(role));

            verify(jdbc, atLeastOnce()).update(
                    "INSERT INTO users.account_roles(account_id, role_code) VALUES (?, 'patient')",
                    ACCOUNT
            );
            verify(jdbc, never()).update(
                    startsWith("INSERT INTO users.account_roles(account_id, role_code) VALUES (?, ?)"),
                    any(), any()
            );
        }
    }

    /** admin и любой мусор — 400 «Недопустимая роль», аккаунт не создаётся. */
    @Test
    void invalidRoleIsRejectedWith400() {
        for (String role : List.of("admin", "analytics_viewer", "doctor", "1", "пациент")) {
            ApiException error = assertThrows(
                    ApiException.class,
                    () -> service(true).register(request(role)),
                    role
            );

            assertEquals(HttpStatus.BAD_REQUEST, error.status(), role);
            assertEquals(AuthService.INVALID_ROLE, error.message(), role);
        }

        verifyNoInteractions(accountRepository, credentialsRepository, userRepository, jdbc);
    }

    /**
     * Неверная роль — 400 даже при выключенном флаге: это ошибка запроса,
     * а не «закрытый стенд», и текст должен говорить, что именно не так.
     */
    @Test
    void invalidRoleIs400EvenWhenFlagIsOff() {
        ApiException error = assertThrows(
                ApiException.class,
                () -> service(false).register(request("admin"))
        );

        assertEquals(HttpStatus.BAD_REQUEST, error.status());
        assertEquals(AuthService.INVALID_ROLE, error.message());
    }

    /** Нейтральный ответ для новой почты не изменился и токена не содержит. */
    @Test
    void neutralRegisterResponseIsUnchanged() {
        freshAccount();

        RegisterOutcome outcome = service(true).register(request("clinician"));

        assertTrue(outcome instanceof RegisterOutcome.Accepted);
        assertEquals(AuthService.REGISTER_COMPLETED, ((RegisterOutcome.Accepted) outcome).message());
        verify(tokenService, never()).issue(any());
    }

    /** /registration-options: роли отдаются в обоих режимах, флаг — по настройке. */
    @Test
    void registrationOptionsReflectFlag() {
        RegistrationOptionsDto off = service(false).registrationOptions();
        assertFalse(off.enabled());
        assertEquals(
                List.of(
                        new RegistrationOptionsDto.RoleOption("clinician", "Врач"),
                        new RegistrationOptionsDto.RoleOption("survey_architect", "Архитектор опросов")
                ),
                off.roles()
        );

        RegistrationOptionsDto on = service(true).registrationOptions();
        assertTrue(on.enabled());
        assertEquals(off.roles(), on.roles());
    }

    /** Подписи ролей в ответе — те же, что в интерфейсе. */
    @Test
    void registrationOptionsLabelsAreHumanReadable() {
        RegistrationOptionsDto options = service(true).registrationOptions();

        assertEquals(2, options.roles().size());
        assertEquals("Врач", options.roles().get(0).label());
        assertEquals("Архитектор опросов", options.roles().get(1).label());
    }
}
