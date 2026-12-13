package org.backend.service;

import org.backend.dto.AuthResponseDto;
import org.backend.dto.LoginRequestDto;
import org.backend.dto.RegisterRequestDto;
import org.backend.dto.RegistrationOptionsDto;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.backend.model.Account;
import org.backend.model.Credentials;
import org.backend.model.User;
import org.backend.model.enums.SpecialistRole;
import org.backend.repository.AccountDeletionRepository;
import org.backend.repository.AccountRepository;
import org.backend.repository.CredentialsRepository;
import org.backend.repository.UserRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
import org.backend.security.PasswordHasher;
import org.backend.security.TokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Регистрация, вход, смена пароля, выход и удаление аккаунта.
 *
 * Модель идентификаторов: accountId (users.accounts.id) — то, что
 * мобильный клиент передаёт везде как userId; patientId (users.users.id)
 * — куда привязаны прохождения/ответы/чат. Связь — account_patient_links,
 * резолвится через PatientResolver.
 *
 * Удаление аккаунта уносит данные пациента и то, что аккаунт создал
 * в конструкторе, — но только если по этим шаблонам не проходили
 * другие пациенты: такие шаблоны архивируются и остаются вместе с
 * чужими прохождениями (см. {@link #deleteAccount(UUID, String)}).
 *
 * Два действия требуют пароля аккаунта, а не только токена: отзыв всех
 * сессий ({@link #logoutAll(UUID, String)}) и удаление аккаунта. Токен
 * подтверждает «кто-то вошёл на этом устройстве», а пароль — «это
 * владелец»; разблокированный чужой телефон не должен ни выкинуть
 * владельца из аккаунта везде, ни стереть его данные.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** Текст 401 при неверном пароле: его же разбирает мобильный клиент. */
    public static final String WRONG_PASSWORD = "Неверный пароль";

    /** Текст 400, когда пароля в теле нет вовсе. */
    public static final String PASSWORD_REQUIRED = "Введите пароль";

    /** Нейтральный ответ регистрации: одинаков для новой и занятой почты. */
    public static final String REGISTER_COMPLETED = "Готово. Войдите под созданной учётной записью.";

    /**
     * 403: веб-регистрация специалиста выключена на этом стенде
     * ({@code app.auth.role-registration-enabled=false}).
     *
     * <p>Аккаунт при этом не создаётся вовсе: иначе «закрытый» стенд
     * выдавал бы роли после ручного SQL, а форма обещала бы врачу вход.
     */
    public static final String SPECIALIST_REGISTRATION_DISABLED =
            "Регистрация специалиста на этом стенде отключена. Обратитесь к администратору.";

    /** 400: в поле {@code role} пришло что-то, кроме patient/clinician/survey_architect. */
    public static final String INVALID_ROLE = "Недопустимая роль";

    /**
     * 409: удаляется последний аккаунт с ролью {@code superadmin}
     * (миграция 34). Инвариант общий для панели
     * ({@code SuperAdminService.deleteUser}) и удаления своего аккаунта
     * ({@link #deleteAccount(UUID, String)}): без единого администратора
     * панель осталась бы без входа.
     */
    public static final String LAST_SUPERADMIN =
            "Нельзя удалить последнего супер-администратора: "
                    + "сначала выдайте роль superadmin второму аккаунту";

    /**
     * Действие журнала {@code users.admin_audit_log} при удалении аккаунта
     * самим владельцем: пишется в той же транзакции, без PII (id и роли).
     */
    public static final String ACTION_DELETE_ACCOUNT = "delete_account";

    private final AccountRepository accountRepository;
    private final CredentialsRepository credentialsRepository;
    private final UserRepository userRepository;
    private final TokenService tokenService;
    private final PatientResolver patientResolver;
    private final CryptoService crypto;
    private final NameHasher nameHasher;
    private final JdbcTemplate jdbc;

    /** Пациентский профиль аккаунта для прохождения опросов (см. класс). */
    private final PatientIdentityProvisioner patientIdentities;

    /**
     * Роли аккаунта для ответа входа ({@code roles}): единственное место,
     * где читается {@code users.account_roles} списком.
     */
    private final ClinicianAccess clinicianAccess;

    /** SQL удаления аккаунта: порядок и выборки живут в репозитории (§2.5 плана). */
    private final AccountDeletionRepository accountDeletion;

    /** Каталог файлов медиа: там же, где их пишет конструктор. */
    private final Path mediaDirectory;

    /**
     * Разрешена ли веб-регистрация врача/архитектора
     * ({@code app.auth.role-registration-enabled}, по умолчанию false).
     *
     * <p>Флаг стенда, а не роли: на боевом стенде регистрация специалиста
     * закрыта, роли выдаёт администратор через {@code users.account_roles}.
     */
    private final boolean roleRegistrationEnabled;

    public AuthService(
            AccountRepository accountRepository,
            CredentialsRepository credentialsRepository,
            UserRepository userRepository,
            TokenService tokenService,
            PatientResolver patientResolver,
            CryptoService crypto,
            NameHasher nameHasher,
            JdbcTemplate jdbc,
            AccountDeletionRepository accountDeletion,
            PatientIdentityProvisioner patientIdentities,
            ClinicianAccess clinicianAccess,
            @Value("${app.media.dir:./media}") String mediaDir,
            @Value("${app.auth.role-registration-enabled:false}") boolean roleRegistrationEnabled
    ) {
        this.accountRepository = accountRepository;
        this.credentialsRepository = credentialsRepository;
        this.userRepository = userRepository;
        this.tokenService = tokenService;
        this.patientResolver = patientResolver;
        this.crypto = crypto;
        this.nameHasher = nameHasher;
        this.jdbc = jdbc;
        this.accountDeletion = accountDeletion;
        this.patientIdentities = patientIdentities;
        this.clinicianAccess = clinicianAccess;
        this.mediaDirectory = Paths.get(mediaDir).toAbsolutePath().normalize();
        this.roleRegistrationEnabled = roleRegistrationEnabled;
    }

    /**
     * Регистрация аккаунта: пациент — всегда, специалист — только при
     * включённом флаге стенда.
     *
     * <p>Поле {@code role} необязательное. Без него (и с {@code null},
     * пустой строкой или {@code "patient"}) создаётся аккаунт с ролью
     * {@code patient} — это путь мобильного приложения, он не менялся.
     * {@code "clinician"} / {@code "survey_architect"} дают роль кабинета,
     * но только когда {@code app.auth.role-registration-enabled=true}:
     * иначе 403 и <b>никакого</b> аккаунта (проверка идёт до любых вставок).
     * Остальные значения — 400 «Недопустимая роль».
     *
     * <p>Нейтральный ответ для новой и занятой почты сохранён, resume
     * того же клиентского id по-прежнему возвращает сессию с токеном.
     * Роль выдаётся идемпотентно ({@code ON CONFLICT DO NOTHING}) и только
     * после успешного создания аккаунта: повтор регистрации ничего не
     * ломает, а роль пациенту при повторном (resume) запросе не выдаётся —
     * это идемпотентность, а не повышение прав.
     */
    @Transactional
    public RegisterOutcome register(RegisterRequestDto request) {
        SpecialistRole specialistRole = resolveSpecialistRole(request.getRole());

        String email = normalizeEmail(request.getEmail());
        validateEmail(email);
        validatePassword(request.getPassword());

        String displayName = request.getDisplayName() != null
                ? request.getDisplayName().trim()
                : "";
        if (displayName.isBlank()) {
            throw ApiErrors.badRequest("Укажите, как к вам обращаться");
        }

        UUID accountId = parseUuidOrRandom(request.getId());

        // Идемпотентность: повторная регистрация того же клиентского id.
        if (accountRepository.existsById(accountId)) {
            Account existing = accountRepository.findById(accountId)
                    .orElseThrow(() -> ApiErrors.conflict("Аккаунт уже существует"));

            String existingEmail = crypto.decrypt(existing.getEmail());
            if (existingEmail == null || !existingEmail.equalsIgnoreCase(email)) {
                throw ApiErrors.conflict("Конфликт идентификатора аккаунта");
            }

            /*
             * Повторная регистрация того же клиентского id — идемпотентность,
             * а не вход: пароль обязан совпасть с сохранённым. Без этой
             * проверки любой, кто знал accountId и e-mail, получал рабочий
             * Bearer-токен повторным register (обход пароля).
             */
            Credentials existingCredentials = credentialsRepository.findById(accountId).orElse(null);

            if (existingCredentials == null
                    || !PasswordHasher.verify(request.getPassword(), existingCredentials.getPasswordHash())) {
                throw ApiErrors.conflict("Аккаунт уже существует");
            }

            // Возобновление сессии — тот же вход: пациентский профиль нужен
            // и здесь (аккаунт мог быть заведён без него, см. класс провайдера).
            patientIdentities.ensureSelfPatientProfile(existing.getId());

            return new RegisterOutcome.Session(
                    buildResponse(existing, resolveDisplayName(existing.getId()))
            );
        }

        /*
         * Хеш пароля и хеш email считаются до проверки занятости — и для
         * новой, и для занятой почты выполняется одна и та же дорогая
         * работа (PBKDF2), поэтому время ответа не выдаёт, был ли адрес
         * зарегистрирован ранее.
         */
        String passwordHash = PasswordHasher.hash(request.getPassword());
        String emailHash = crypto.emailHash(email);

        if (accountRepository.existsByEmailHash(emailHash)) {
            // Занятая почта: тот же нейтральный ответ, что и у новой.
            return new RegisterOutcome.Accepted(REGISTER_COMPLETED);
        }

        Account account = new Account();
        account.setId(accountId);
        account.setIdentityProvider("local");
        account.setExternalSubject(accountId.toString());
        account.setEmail(crypto.encrypt(email));
        account.setEmailHash(emailHash);
        // saveAndFlush: ниже идут raw-SQL INSERT в account_patient_links,
        // которым уже нужна строка accounts в БД.
        accountRepository.saveAndFlush(account);

        Credentials credentials = new Credentials();
        credentials.setAccountId(accountId);
        credentials.setPasswordHash(passwordHash);
        credentials.setUpdatedAt(OffsetDateTime.now());
        credentialsRepository.save(credentials);

        User patient = new User();
        patient.setName(crypto.encrypt(displayName));
        patient.setSurname(crypto.encrypt(""));
        /*
         * Blind index имени (§2.6, миграция 28): регистрация собирает только
         * displayName, поэтому name_hash считается сразу, а surname_hash
         * остаётся NULL — фамилия ещё не известна (пустая строка = нет
         * значения). Дальше хэши обновляет сохранение профиля.
         */
        patient.setNameHash(nameHasher.hashOrNull(displayName));
        patient.setSurnameHash(null);
        userRepository.saveAndFlush(patient);

        jdbc.update(
                "INSERT INTO users.account_patient_links(account_id, patient_id, relationship_code) " +
                        "VALUES (?, ?, 'self')",
                accountId, patient.getId()
        );
        jdbc.update(
                "INSERT INTO users.account_roles(account_id, role_code) VALUES (?, 'patient')",
                accountId
        );

        /*
         * Роль специалиста — только после успешного создания аккаунта и
         * идемпотентно: PK account_roles — (account_id, role_code), поэтому
         * ON CONFLICT DO NOTHING делает вставку безопасной для повторов.
         * Пациентская роль остаётся: кабинетные роли её не заменяют, а
         * дополняют (мобильный клиент работает с пациентской стороной).
         */
        if (specialistRole != null) {
            jdbc.update(
                    "INSERT INTO users.account_roles(account_id, role_code) VALUES (?, ?) "
                            + "ON CONFLICT DO NOTHING",
                    accountId, specialistRole.code()
            );
        }

        return new RegisterOutcome.Accepted(REGISTER_COMPLETED);
    }

    /**
     * Параметры веб-регистрации: включён ли выбор роли и какие роли есть.
     *
     * <p>Публично (см. {@code ApiAuthFilter.isPublic}), потому что страница
     * входа запрашивает это до аутентификации — токена у пользователя ещё
     * нет. Данные не секретные: флаг стенда и два названия ролей; почту,
     * идентификаторы и количество аккаунтов ответ не раскрывает.
     */
    public RegistrationOptionsDto registrationOptions() {
        List<RegistrationOptionsDto.RoleOption> roles = SpecialistRole.selectable().stream()
                .map(role -> new RegistrationOptionsDto.RoleOption(role.code(), role.label()))
                .toList();

        return new RegistrationOptionsDto(roleRegistrationEnabled, roles);
    }

    /**
     * Вход по почте и паролю — один и тот же для сайта и мобильного
     * приложения.
     *
     * <p>Роль аккаунта не ограничивает вход: владелец просил один логин и для
     * работы в кабинете, и для прохождения опросов. Сайт сам показывает врачу
     * только кабинет специалиста, а мобильное приложение показывает
     * пациентский интерфейс — поэтому вход обязан работать для всех ролей
     * ({@code patient}, {@code clinician}, {@code survey_architect},
     * {@code admin}, {@code superadmin}).
     *
     * <p>Перед выдачей сессии гарантируется пациентский профиль аккаунта
     * ({@link PatientIdentityProvisioner}): без строки {@code users.users} и
     * связи «аккаунт → пациент» прохождения, статистика, профиль и Советчик
     * отвечали ошибкой или пустотой. Профиль создаётся по правилам обычной
     * регистрации пациента, кабинетный профиль врача не затрагивается, а
     * доступ к чужим пациентам этим не появляется: все пациентские выборки
     * и так ограничены собственным patientId из токена.
     */
    @Transactional
    public AuthResponseDto login(LoginRequestDto request) {

        Account account = authenticate(request.getEmail(), request.getPassword());

        patientIdentities.ensureSelfPatientProfile(account.getId());

        return startSession(account);
    }

    /**
     * Проверка почты и пароля без выдачи сессии — общая часть входа
     * пациента и входа в панель супер-администратора
     * ({@code SuperAdminService#login}).
     *
     * <p>Порядок и ответы — те же, что были у {@link #login(LoginRequestDto)}
     * (401 «Неверная почта или пароль» на любой из шагов: нет аккаунта,
     * аккаунт заблокирован, нет строки credentials, пароль не совпал).
     * Разные причины намеренно неразличимы, иначе вход превращался бы
     * в проверку существования аккаунта.
     *
     * <p>Сессия здесь не создаётся: панель сначала проверяет роль, а уже
     * потом выдаёт токен. Иначе обычный пациент с верным паролем получал
     * бы живую серверную сессию на запросе к чужой панели.
     *
     * @return аккаунт, прошедший проверку пароля
     * @throws ApiException 401 — причина в тексте «Неверная почта или пароль»
     */
    public Account authenticate(String email, String password) {
        String normalized = normalizeEmail(email);

        Account account = accountRepository.findByEmailHash(crypto.emailHash(normalized))
                .orElseThrow(() -> unauthorized());

        if (account.getDisabledAt() != null) {
            throw unauthorized();
        }

        Credentials credentials = credentialsRepository.findById(account.getId())
                .orElseThrow(() -> unauthorized());

        if (!PasswordHasher.verify(password, credentials.getPasswordHash())) {
            throw unauthorized();
        }

        return account;
    }

    /**
     * Новая серверная сессия для уже проверенного аккаунта: токен, почта
     * и отображаемое имя — тот же ответ, что у обычного входа.
     *
     * <p>Вынесено из {@link #login(LoginRequestDto)}, чтобы панель
     * супер-администратора выдавала ровно такой же {@link AuthResponseDto}
     * (тот же формат токена и TTL, см. {@code TokenService}), а не свою
     * копию контракта.
     */
    public AuthResponseDto startSession(Account account) {
        return buildResponse(account, resolveDisplayName(account.getId()));
    }

    /**
     * Смена пароля текущим паролем.
     *
     * После сохранения нового хеша отзываются <b>все</b> сессии аккаунта,
     * включая текущую (аудит SEC-03): украденный или потерянный токен
     * перестаёт работать сразу, а не доживает до истечения TTL (30 дней).
     * Поэтому после успешной смены пароля клиент обязан войти заново —
     * это осознанная цена, как и у {@link #logoutAll(UUID, String)}.
     *
     * @throws ApiException 401 — аккаунт не найден или текущий
     *         пароль неверный (в БД ничего не меняется, сессии не
     *         отзываются); 400 — новый пароль не проходит политику
     *         ({@link #validatePassword(String)})
     */
    @Transactional
    public void changePassword(UUID accountId, String currentPassword, String newPassword) {
        Credentials credentials = credentialsRepository.findById(accountId)
                .orElseThrow(() -> ApiErrors.unauthorized("Аккаунт не найден"));

        if (!PasswordHasher.verify(currentPassword, credentials.getPasswordHash())) {
            throw ApiErrors.unauthorized("Неверный текущий пароль");
        }

        validatePassword(newPassword);

        credentials.setPasswordHash(PasswordHasher.hash(newPassword));
        credentials.setUpdatedAt(OffsetDateTime.now());
        credentialsRepository.save(credentials);

        // Пароль сменился — старые токены больше не должны работать:
        // иначе украденная сессия оставалась бы живой после реакции
        // владельца на утечку. Клиент входит заново.
        tokenService.revokeAll(accountId);
    }

    /**
     * Выход: отзыв текущей серверной сессии.
     *
     * До этого токен жил до истечения TTL (30 дней) даже после выхода
     * из приложения — потерянный телефон оставался авторизованным.
     * Отзывается только предъявленный токен; остальные сессии аккаунта
     * (другие устройства) не затрагиваются.
     */
    public void logout(String token) {
        tokenService.revoke(token);
    }

    /**
     * Выход на всех устройствах: отзываются все сессии аккаунта.
     *
     * Отдельно от {@link #logout(String)}: там удаляется ровно
     * предъявленный токен. «Выйти на этом устройстве» и «выйти везде» —
     * разные намерения пользователя, поэтому и эндпоинты разные.
     *
     * Пароль обязателен (см. {@link #requirePassword(UUID, String)}):
     * одного токена мало — иначе любой, кто взял разблокированный
     * телефон, выкинул бы владельца из аккаунта на всех устройствах.
     *
     * @throws ApiException 400 — пароль не передан;
     *         401 — пароль неверный (сессии не отзываются)
     */
    public void logoutAll(UUID accountId, String password) {
        requirePassword(accountId, password);

        tokenService.revokeAll(accountId);
    }

    /**
     * Полное удаление аккаунта и связанных данных.
     *
     * Пароль сверяется первым делом: при неверном пароле в БД не
     * меняется ничего (см. {@link #requirePassword(UUID, String)}).
     *
     * Три группы данных:
     *  1. данные пациента (прохождения, ответы, баллы, назначения,
     *     сообщения, профиль, болезни, препараты, связи, строка users);
     *  2. созданные аккаунтом шаблоны опросов — но по-разному, в
     *     зависимости от того, проходил ли их кто-то ещё:
     *     • **без чужих данных** — удаляются целиком со всем деревом
     *       (версии, разделы, вопросы, варианты, переходы, узлы,
     *       видимость, история, коды доступа, назначения, медиа);
     *     • **с чужими прохождениями или назначениями** — только
     *       архивируются ({@code is_archived = true},
     *       {@code access_level = 'closed'}) и теряют владельца.
     *       Чужое прохождение — медицинские данные другого человека,
     *       и удалять их как побочный эффект удаления аккаунта врача
     *       нельзя; архивный закрытый шаблон при этом не торчит
     *       в каталоге и не выдаётся по кодам доступа;
     *  3. строки media_assets удалённых шаблонов и файлы картинок
     *     в app.media.dir. Медиа архивных шаблонов остаются: картинка
     *     вопроса нужна открытому прохождению пациента.
     *
     * Почему владельца обнуляем сразу, а не ждём FK: подзапросы
     * удаления строятся по {@code created_by_account_id}, и после
     * {@code created_by_account_id = NULL} архивный шаблон для них
     * невидим. FK `ON DELETE SET NULL` сделал бы то же самое строкой
     * позже — при удалении строки accounts.
     *
     * Файлы удаляются только после успешного коммита (см.
     * {@link #deleteFilesAfterCommit(List)}): если транзакция
     * откатится, строки media_assets останутся, и файлы обязаны
     * остаться тоже.
     *
     * <p><b>Последний супер-администратор.</b> Тот же инвариант, что в
     * панели ({@code SuperAdminService.deleteUser}), проверяется и здесь:
     * обычный запрос {@code DELETE /api/auth/account/{id}} не должен обойти
     * защиту панели. Счёт идёт под транзакционным advisory-lock, иначе два
     * параллельных удаления двух последних администраторов прошли бы оба.
     *
     * <p><b>Журнал.</b> Удаление пишется в {@code users.admin_audit_log}
     * как {@value #ACTION_DELETE_ACCOUNT}: actor — сама цель (человек
     * удаляет свой аккаунт), в {@code details} только id и роли, без почты
     * и имени. После удаления строки аккаунта FK {@code actor_account_id}
     * обнуляется ({@code ON DELETE SET NULL}), а {@code target_account_id}
     * (без FK) сохраняет, чей это был аккаунт.
     */
    @Transactional
    public void deleteAccount(UUID accountId, String password) {

        requirePassword(accountId, password);

        List<String> roles = clinicianAccess.rolesOf(accountId);

        requireNotLastSuperAdmin(roles);

        UUID patientId = patientResolver.resolvePatientId(accountId);

        // 1. Шаблоны с чужими данными — архивируем и отвязываем от
        //    аккаунта, чтобы шаги 3–5 их уже не видели.
        List<UUID> archived = accountDeletion.archiveSharedTemplates(accountId, patientId);

        // 2. Данные пациента: свои прохождения, ответы, назначения,
        //    сообщения, профиль. Чужие не затрагиваются.
        accountDeletion.deleteInstances(patientId);
        accountDeletion.deletePatientRecords(patientId);

        // 3. Прохождения, ответы, коды, граф и история своих шаблонов.
        accountDeletion.deleteTemplateInstances(accountId);

        // 4. Балльные проекции своих шаблонов.
        accountDeletion.deleteScoring(accountId);

        // 5. Свои шаблоны без чужих данных — целиком, с медиа.
        AccountDeletionRepository.DeletedSurveys deleted =
                accountDeletion.deleteSurveys(accountId);

        log.info("Удалены опросы аккаунта {}: шаблонов {}, медиа-строк {}, файлов к удалению {}",
                accountId, deleted.templates(), deleted.mediaRows(), deleted.storageKeys().size());

        // 6. Журнал — до удаления строки accounts: actor_account_id ссылается
        //    на неё, после удаления FK обнулит actor, а target_account_id
        //    останется.
        auditSelfDeletion(accountId, roles);

        // 7. Учётки: credentials/sessions/roles каскадно удалятся по account_id.
        accountDeletion.deleteAuth(accountId);

        // 8. Файлы — после коммита, не раньше.
        deleteFilesAfterCommit(deleted.storageKeys());

        log.info("Удалён аккаунт {}: шаблонов архивировано (чужие данные) — {}, "
                        + "удалено с медиа — {}, файлов к удалению — {}",
                accountId,
                archived.size(),
                deleted.templates(),
                deleted.storageKeys().size());
    }

    // ── Пароль для чувствительных действий ──────────────────────────

    /**
     * 409, если у аккаунта есть роль {@code superadmin} и он последний.
     *
     * <p>Проверка выполняется до первой записи в БД, а счёт — под
     * транзакционным замком (см. {@link ClinicianAccess#lockSuperadmins()}).
     */
    private void requireNotLastSuperAdmin(List<String> roles) {

        if (!roles.contains(ClinicianAccess.SUPERADMIN)) {
            return;
        }

        clinicianAccess.lockSuperadmins();

        if (clinicianAccess.countSuperadmins() <= 1) {
            throw ApiErrors.conflict(LAST_SUPERADMIN);
        }
    }

    /**
     * Запись журнала об удалении своего аккаунта: actor — сама цель,
     * {@code details} без PII (id и роли).
     */
    private void auditSelfDeletion(UUID accountId, List<String> roles) {

        String details = "{\"accountId\":\"" + accountId + "\",\"roles\":" + jsonArray(roles) + "}";

        Long id = jdbc.queryForObject("""
                        INSERT INTO users.admin_audit_log
                            (actor_account_id, action, target_account_id, target_role, details)
                        VALUES (?, ?, ?, ?, ?::jsonb)
                        RETURNING id
                        """,
                Long.class,
                accountId,
                ACTION_DELETE_ACCOUNT,
                accountId,
                primaryRole(roles),
                details
        );

        if (id == null) {
            throw ApiErrors.internal("Не удалось записать удаление аккаунта в журнал");
        }
    }

    /**
     * Главная роль для {@code target_role}: администратор важнее кабинета,
     * кабинет — пациента (в журнале аккаунт врача-администратора должен
     * выглядеть администратором).
     */
    private static String primaryRole(List<String> roles) {

        for (String candidate : List.of(ClinicianAccess.SUPERADMIN, "clinician",
                "survey_architect", "admin", "analytics_viewer", "patient")) {
            if (roles.contains(candidate)) {
                return candidate;
            }
        }

        return roles.isEmpty() ? null : roles.get(0);
    }

    /** JSON-массив строк: роли приходят из CHECK-ограниченного справочника. */
    private static String jsonArray(List<String> values) {

        StringBuilder json = new StringBuilder("[");

        for (int index = 0; index < values.size(); index++) {
            if (index > 0) {
                json.append(',');
            }
            json.append('"')
                    .append(values.get(index).replace("\\", "\\\\").replace("\"", "\\\""))
                    .append('"');
        }

        return json.append(']').toString();
    }

    /**
     * Сверка пароля аккаунта с {@code users.credentials.password_hash}.
     *
     * Ошибки различаются намеренно:
     *  • **400 «Введите пароль»** — пароля в теле нет или он пустой;
     *    это ошибка запроса, и повторять его бессмысленно;
     *  • **401 «Неверный пароль»** — пароль есть, но не совпал; клиент
     *    показывает текст и оставляет пользователя в аккаунте.
     *
     * Пароль нигде не логируется и не сохраняется. Отсутствие строки
     * credentials (битый аккаунт) тоже 401: проверять нечего, а
     * сообщать наружу «аккаунт без пароля» нельзя.
     */
    private void requirePassword(UUID accountId, String password) {

        if (password == null || password.isEmpty()) {
            throw ApiErrors.badRequest(PASSWORD_REQUIRED);
        }

        Credentials credentials = credentialsRepository.findById(accountId)
                .orElseThrow(() -> ApiErrors.unauthorized(WRONG_PASSWORD));

        if (!PasswordHasher.verify(password, credentials.getPasswordHash())) {
            throw ApiErrors.unauthorized(WRONG_PASSWORD);
        }
    }

    // ── Файлы медиа ─────────────────────────────────────────────────

    /**
     * Удаление файлов картинок — строго после коммита транзакции.
     *
     * До коммита удалять нельзя: откат вернул бы строки media_assets,
     * и они ссылались бы на уже стёртые файлы. Если синхронизация
     * транзакции недоступна (вызов без прокси), удаляем сразу —
     * иначе файлы остались бы навсегда.
     */
    private void deleteFilesAfterCommit(List<String> storageKeys) {

        if (storageKeys.isEmpty()) {
            return;
        }

        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            deleteMediaFiles(storageKeys);
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                deleteMediaFiles(storageKeys);
            }
        });
    }

    /**
     * Best-effort удаление файлов: отсутствующий файл — не ошибка,
     * ошибка ввода-вывода — WARN, но не исключение (транзакция уже
     * закоммичена, откатывать нечего; осиротевший файл допустим,
     * его подберёт обслуживание).
     */
    private void deleteMediaFiles(List<String> storageKeys) {

        for (String storageKey : storageKeys) {

            Path file = mediaDirectory.resolve(storageKey).normalize();

            // Тот же предохранитель, что и в MediaController: ключ из БД
            // не должен вывести удаление за пределы каталога медиа.
            if (!file.startsWith(mediaDirectory)) {
                log.warn("Ключ медиа вне каталога app.media.dir, файл не удаляю: {}", storageKey);
                continue;
            }

            try {
                if (Files.deleteIfExists(file)) {
                    log.info("Файл медиа удалён вместе с аккаунтом: {}", storageKey);
                } else {
                    log.info("Файл медиа уже отсутствовал: {}", storageKey);
                }
            } catch (IOException e) {
                log.warn("Не удалось удалить файл медиа {}: {}", storageKey, e.getMessage());
            }
        }
    }

    private AuthResponseDto buildResponse(Account account, String displayName) {
        AuthResponseDto response = new AuthResponseDto();
        response.setAccountId(account.getId());
        response.setEmail(crypto.decrypt(account.getEmail()));
        response.setDisplayName(displayName);
        response.setToken(tokenService.issue(account.getId()));
        /*
         * Роли — справочная информация для клиента, а не пропуск: мобильное
         * приложение по ним ничего не запрещает (см. Javadoc login). Список
         * берётся из единственного места чтения ролей — ClinicianAccess.
         */
        response.setRoles(clinicianAccess.rolesOf(account.getId()));
        return response;
    }

    private String resolveDisplayName(UUID accountId) {
        UUID patientId = patientResolver.resolvePatientId(accountId);

        return userRepository.findById(patientId)
                .map(user -> {
                    String name = crypto.decryptOrNull(user.getName());
                    String surname = crypto.decryptOrNull(user.getSurname());
                    return ((name == null ? "" : name) + " " + (surname == null ? "" : surname)).trim();
                })
                .orElse("");
    }

    private ApiException unauthorized() {
        return ApiErrors.unauthorized("Неверная почта или пароль");
    }

    /**
     * Роль из необязательного поля {@code role}: {@code null} — обычный
     * пациент, иначе проверка флага и значения.
     *
     * <p>Порядок отказов важен: сначала 400 «Недопустимая роль» (это ошибка
     * запроса при любом стенде), потом 403 по флагу. Оба отказа происходят
     * до любой записи в БД — «закрытый» стенд не создаёт аккаунт вовсе.
     * Пустая строка и регистр не важны: пустая = поле не передано.
     */
    private SpecialistRole resolveSpecialistRole(String rawRole) {
        if (rawRole == null || rawRole.isBlank()) {
            return null;
        }

        String normalized = rawRole.trim().toLowerCase(Locale.ROOT);

        // Явный «пациент» — тот же путь, что и отсутствие поля (мобильный клиент).
        if ("patient".equals(normalized)) {
            return null;
        }

        SpecialistRole role = SpecialistRole.parse(normalized)
                .orElseThrow(() -> ApiErrors.badRequest(INVALID_ROLE));

        if (!roleRegistrationEnabled) {
            log.warn("Регистрация специалиста ({}) отключена флагом стенда: 403", role.code());
            throw ApiErrors.forbidden(SPECIALIST_REGISTRATION_DISABLED);
        }

        return role;
    }

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }

    private void validateEmail(String email) {
        if (email.isBlank() || !email.contains("@") || email.length() > 320) {
            throw ApiErrors.badRequest("Почта указана неверно");
        }
    }

    /**
     * Политика пароля (аудит SEC-06): не короче 8 символов, хотя бы одна
     * буква (латиница или кириллица) и хотя бы одна цифра.
     *
     * Проверка не мешает демо-паролям {@code Demo12345},
     * {@code Patient12345} и {@code HealthDiary123}; {@code 12345678}
     * отклоняется. Верхней границы длины нет: хеш всё равно фиксированной
     * длины, а длинный пароль — это плюс.
     */
    private void validatePassword(String password) {
        boolean longEnough = password != null && password.length() >= 8;
        boolean hasLetter = password != null && password.chars().anyMatch(Character::isLetter);
        boolean hasDigit = password != null && password.chars().anyMatch(Character::isDigit);

        if (!longEnough || !hasLetter || !hasDigit) {
            throw ApiErrors.badRequest("Пароль должен быть не короче 8 символов и содержать хотя бы одну букву и одну цифру");
        }
    }

    private UUID parseUuidOrRandom(String value) {
        if (value != null && !value.isBlank()) {
            try {
                return UUID.fromString(value.trim());
            } catch (IllegalArgumentException ignored) {
                // Клиент прислал не UUID — генерируем свой.
            }
        }
        return UUID.randomUUID();
    }
}
