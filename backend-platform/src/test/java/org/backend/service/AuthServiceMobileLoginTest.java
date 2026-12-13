package org.backend.service;

import org.backend.dto.AuthResponseDto;
import org.backend.dto.LoginRequestDto;
import org.backend.model.Account;
import org.backend.model.Credentials;
import org.backend.model.User;
import org.backend.repository.AccountDeletionRepository;
import org.backend.repository.AccountRepository;
import org.backend.repository.CredentialsRepository;
import org.backend.repository.UserRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.backend.security.PasswordHasher;
import org.backend.security.TokenService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Вход в общий API аккаунтом врача ({@code POST /api/auth/login}).
 *
 * Требование владельца: один логин и для работы на сайте, и для прохождения
 * опросов в мобильном приложении. Роль кабинета
 * ({@code clinician}/{@code survey_architect}) — не запрет на вход и не
 * повод не выдать сессию: пациентский интерфейс показывает мобильный клиент,
 * а сайт показывает врачу только кабинет специалиста.
 *
 * Правила, которые держит тест:
 * <ul>
 *   <li>вход аккаунта с ролью {@code clinician} проходит и выдаёт токен —
 *       кабинетная роль при входе не проверяется как условие доступа;</li>
 *   <li>до ответа гарантируется пациентский профиль аккаунта
 *       ({@link PatientIdentityProvisioner}) — без него прохождения и
 *       профиль пациента в мобильном приложении не работают;</li>
 *   <li>в ответе есть {@code roles}: клиент знает про кабинет, но не решает
 *       по ним, пускать ли пользователя.</li>
 * </ul>
 *
 * Без БД: репозитории, {@link JdbcTemplate} и провайдер профиля — моки,
 * пароль сверяется настоящим PBKDF2-хешем.
 */
class AuthServiceMobileLoginTest {

    private static final UUID ACCOUNT = UUID.fromString("77777777-7777-7777-7777-777777777777");
    private static final UUID PATIENT = UUID.fromString("88888888-8888-8888-8888-888888888888");

    private static final String EMAIL = "constructor.doctor@healthdiary.local";
    private static final String PASSWORD = "Constructor2026!";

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

    /** Аккаунт с паролем и пациентским профилем («Ирина Волкова»). */
    private void existingDoctorAccount() {
        Account account = new Account();
        account.setId(ACCOUNT);
        account.setEmail("enc:" + EMAIL);
        when(crypto.emailHash(anyString())).thenReturn("email-hash");
        when(accountRepository.findByEmailHash(anyString())).thenReturn(Optional.of(account));

        Credentials credentials = new Credentials();
        credentials.setAccountId(ACCOUNT);
        credentials.setPasswordHash(PasswordHasher.hash(PASSWORD));
        when(credentialsRepository.findById(ACCOUNT)).thenReturn(Optional.of(credentials));

        User user = new User();
        user.setId(PATIENT);
        user.setName("enc:Ирина");
        user.setSurname("enc:Волкова");
        when(userRepository.findById(PATIENT)).thenReturn(Optional.of(user));

        when(patientResolver.resolvePatientId(ACCOUNT)).thenReturn(PATIENT);
        when(crypto.decrypt("enc:" + EMAIL)).thenReturn(EMAIL);
        when(crypto.decryptOrNull("enc:Ирина")).thenReturn("Ирина");
        when(crypto.decryptOrNull("enc:Волкова")).thenReturn("Волкова");
        when(tokenService.issue(ACCOUNT)).thenReturn("server-token");
    }

    private LoginRequestDto request() {
        LoginRequestDto request = new LoginRequestDto();
        request.setEmail(EMAIL);
        request.setPassword(PASSWORD);
        return request;
    }

    /**
     * Врач входит тем же логином: сессия выдана, в ответе его роли, а
     * пациентский профиль гарантирован до выдачи токена.
     */
    @Test
    void clinicianLoginSucceedsAndProvisionsPatientProfile() {
        existingDoctorAccount();
        when(clinicianAccess.rolesOf(ACCOUNT)).thenReturn(List.of("clinician", "patient"));

        AuthResponseDto response = service.login(request());

        assertEquals("server-token", response.getToken());
        assertEquals(ACCOUNT, response.getAccountId());
        assertEquals(EMAIL, response.getEmail());
        assertEquals("Ирина Волкова", response.getDisplayName());
        assertEquals(List.of("clinician", "patient"), response.getRoles());

        /*
         * Профиль обеспечивается до выдачи токена: иначе первый же запрос
         * пациента из мобильного приложения мог обогнать создание строки
         * users.users и ответить ошибкой.
         */
        InOrder order = inOrder(patientIdentities, tokenService);
        order.verify(patientIdentities).ensureSelfPatientProfile(ACCOUNT);
        order.verify(tokenService).issue(ACCOUNT);
    }

    /**
     * Вход не спрашивает «есть ли роль кабинета»: проверяется только пароль.
     * Роли читаются исключительно для ответа — то есть аккаунт специалиста
     * не блокируется и не требует отдельного «пациентского» логина.
     */
    @Test
    void cabinetRoleIsReportedButNeverBlocksSignIn() {
        existingDoctorAccount();
        when(clinicianAccess.rolesOf(ACCOUNT)).thenReturn(List.of("clinician"));

        AuthResponseDto response = service.login(request());

        assertEquals(List.of("clinician"), response.getRoles());
        verify(clinicianAccess, never()).hasCabinetRole(any());
        verify(clinicianAccess, never()).requireClinician(any());
        verify(patientIdentities).ensureSelfPatientProfile(ACCOUNT);
    }

    /** Пациент без кабинетных ролей — прежний путь, роли просто пустые/patient. */
    @Test
    void patientLoginKeepsEmptyRoleList() {
        existingDoctorAccount();
        when(clinicianAccess.rolesOf(ACCOUNT)).thenReturn(List.of("patient"));

        AuthResponseDto response = service.login(request());

        assertTrue(response.getRoles().contains("patient"));
        assertEquals("server-token", response.getToken());
    }
}
