package org.backend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.dto.AuthResponseDto;
import org.backend.dto.LoginRequestDto;
import org.backend.dto.SuperAdminAuditEntryDto;
import org.backend.dto.SuperAdminDeleteResultDto;
import org.backend.dto.SuperAdminUserDto;
import org.backend.dto.SuperAdminUserListDto;
import org.backend.exception.ApiErrors;
import org.backend.model.Account;
import org.backend.repository.AccountDeletionRepository;
import org.backend.security.CryptoService;
import org.backend.security.NameHasher;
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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Панель супер-администратора: список пользователей, жёсткое удаление
 * пользователя, журнал действий (миграция 34, {@code users.admin_audit_log}).
 *
 * <h2>Вход</h2>
 *
 * Отдельный аккаунт с ролью {@link ClinicianAccess#SUPERADMIN}: вход идёт
 * через {@code POST /api/superadmin/login} и проверяет роль <b>после</b>
 * пароля и <b>до</b> выдачи токена ({@link AuthService#authenticate} →
 * проверка роли → {@link AuthService#startSession}). Поэтому обычный
 * пациент с верным паролем не получает даже сессии: механизм токенов
 * переиспользован, а не скопирован.
 *
 * <h2>Удаление пользователя</h2>
 *
 * Удаление <b>жёсткое и необратимое</b>: строки стираются из БД, а не
 * помечаются архивом. Порядок операторов не дублируется — он уже зафиксирован
 * в {@link AccountDeletionRepository} и покрыт {@code AccountDeletionIT}:
 * <ol>
 *   <li>прохождения пациента: ответы → баллы → вопросы прохождения →
 *       прохождения → расписания → назначения;</li>
 *   <li>история советчика, профиль, болезни, препараты, связи
 *       account_patient_links и строка {@code users.users};</li>
 *   <li>ответы/прохождения/назначения/коды/граф/история шаблонов автора
 *       (для врача — его опросы);</li>
 *   <li>балльные проекции этих шаблонов;</li>
 *   <li>варианты, вопросы, разделы, узлы, версии, шаблоны, строки медиа;</li>
 *   <li>строка {@code users.accounts} — credentials, sessions, account_roles,
 *       account_patient_links, doctor_profiles, clinician_favorites,
 *       clinician_survey_grants, clinician_patient_notes/visits,
 *       clinician_patients/hidden_patients уходят каскадом.</li>
 * </ol>
 * Всё это — одна транзакция: частичного удаления не бывает. Файлы медиа
 * стираются с диска только после коммита (как в {@code AuthService}).
 *
 * <h2>Что с опубликованными опросами врача</h2>
 *
 * Врача с опросами, по которым уже проходили <b>другие</b> люди, удалить
 * нельзя: 409 и понятное сообщение ({@link #FOREIGN_DATA}). Это осознанно
 * выбранный безопасный вариант из двух возможных:
 * <ul>
 *   <li>«удалить вместе с ответами пациентов» — уничтожило бы медицинские
 *       данные третьих лиц как побочный эффект удаления аккаунта врача,
 *       причём безвозвратно и без их согласия;</li>
 *   <li>«сообщить и не трогать» — оставляет решение человеку: опросы можно
 *       передать другому автору, ответы — выгрузить, и только потом удалить
 *       аккаунт.</li>
 * </ul>
 * Опросы автора без чужих данных (черновики, чужих прохождений нет) удаляются
 * вместе с аккаунтом целиком. Самоудаление аккаунта через
 * {@code DELETE /api/auth/account/{id}} по-прежнему архивирует «общие»
 * шаблоны — там владелец уходит сам, и стирать его данные админ не решает;
 * у супер-администратора варианта «архивировать и забыть» нет, поэтому отказ
 * вместо молчаливой архивации.
 *
 * <h2>Защиты</h2>
 *
 * <ul>
 *   <li>удалить самого себя нельзя — 409 {@link #SELF_DELETE};</li>
 *   <li>удалить последнего {@code superadmin} нельзя — 409
 *       {@link #LAST_SUPERADMIN}; счёт идёт под транзакционным advisory-lock,
 *       иначе два параллельных удаления двух последних администраторов
 *       прошли бы одновременно и панель осталась бы без входа;</li>
 *   <li>аккаунт без единой роли не удаляется — 409 {@link #NO_ROLES}:
 *       сначала проверка (роли нет — не тот аккаунт или битая запись);</li>
 *   <li>роль {@code superadmin} проверяется и фильтром
 *       ({@code ApiAuthFilter}), и здесь — defense in depth.</li>
 * </ul>
 */
@Service
public class SuperAdminService {

    private static final Logger log = LoggerFactory.getLogger(SuperAdminService.class);

    /** 404: аккаунта (или пациентской строки) с таким id нет. */
    public static final String USER_NOT_FOUND = "Пользователь не найден";

    /** 409: попытка удалить аккаунт, которым выполнен запрос. */
    public static final String SELF_DELETE =
            "Нельзя удалить самого себя: удаление выполняется из другого аккаунта супер-администратора";

    /** 409: в БД остался ровно один superadmin — удалять его нельзя. */
    public static final String LAST_SUPERADMIN = AuthService.LAST_SUPERADMIN;

    /** 409: у аккаунта нет ролей (битая запись) — удаление остановлено. */
    public static final String NO_ROLES =
            "У аккаунта нет ни одной роли: удаление не выполнено, проверьте, что это тот же аккаунт";

    /**
     * 409: у опросов цели есть данные других пациентов. Шаблон сообщения —
     * {@link String#format} с числом опросов.
     */
    public static final String FOREIGN_DATA =
            "Нельзя удалить: у пользователя %d опрос(ов), по которым проходили другие пациенты. "
                    + "Их ответы — медицинские данные других людей, и удаление аккаунта автора "
                    + "не должно их стирать. Передайте опросы другому автору или удалите "
                    + "их вместе с прохождениями, затем повторите удаление";

    /** 400: в поле {@code role} фильтра пришло неизвестное значение. */
    public static final String UNKNOWN_ROLE_FILTER = "Неизвестная роль: ";

    /** Действия журнала ({@code users.admin_audit_log.action}). */
    public static final String ACTION_LOGIN = "login";
    public static final String ACTION_DELETE_PATIENT = "delete_patient";
    public static final String ACTION_DELETE_DOCTOR = "delete_doctor";
    public static final String ACTION_DELETE_ACCOUNT = AuthService.ACTION_DELETE_ACCOUNT;

    /** Размер страницы по умолчанию и потолок: больше админ-панель не листает. */
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;

    /** Потолок выдачи журнала: 500 последних записей. */
    static final int MAX_AUDIT_LIMIT = 500;

    /**
     * Сколько аккаунтов просматривает подстрочный fallback поиска (аудит
     * P1-2). Точное совпадение email/имени/фамилии ищется blind-индексом,
     * а подстроку SQL найти не может. Для неё расшифровываются не все
     * аккаунты, а ограниченное окно самых новых, не совпавших по индексу;
     * остальные находятся точным вводом или префиксом id.
     */
    static final int MAX_SUBSTRING_SCAN = 1000;


    /**
     * Фильтр {@code role} из запроса → код роли в {@code users.account_roles}.
     * «architect» — короткое имя {@code survey_architect} для URL; длинное
     * принимается тоже, чтобы панель могла подставлять код как есть.
     */
    private static final Map<String, String> ROLE_FILTER = Map.of(
            "patient", "patient",
            "clinician", "clinician",
            "architect", "survey_architect",
            "survey_architect", "survey_architect",
            "admin", "admin",
            "analytics_viewer", "analytics_viewer",
            "superadmin", ClinicianAccess.SUPERADMIN
    );

    /** Роли, при которых аккаунт считается врачом/архитектором (журнал: delete_doctor). */
    private static final List<String> DOCTOR_ROLES = List.of("clinician", "survey_architect");

    /**
     * Список пользователей: аккаунт, его пациентская строка, роли, почта,
     * имя, дата регистрации и счётчики.
     *
     * <p><b>Обычный список (без {@code query}) не читает таблицу целиком.</b>
     * Фильтр по роли и пагинация — в SQL ({@code LIMIT}/{@code OFFSET}),
     * {@code total} — отдельный {@code COUNT(*)}, счётчики шаблонов и
     * прохождений — по два {@code GROUP BY} на страницу. Расшифровываются
     * только строки страницы (максимум 200), а не все аккаунты (аудит P1-2).
     *
     * <p><b>Поиск.</b> Почта и имя в БД зашифрованы, поэтому:
     * <ul>
     *   <li>точное совпадение почты/имени/фамилии ищется по blind-индексам
     *       {@code users.accounts.email_hash}, {@code users.users.name_hash} /
     *       {@code surname_hash} — тем же механизмом, что в
     *       {@code ClinicianService} (миграции 18 и 28);</li>
     *   <li>префикс идентификатора — диапазоном {@code uuid BETWEEN …},
     *       то есть тоже индексом (панель копирует id из журнала);</li>
     *   <li>подстрока (частичный email, «петров» вместо «Петрова») SQL не
     *       находится: расшифровываются не более {@link #MAX_SUBSTRING_SCAN}
     *       самых новых аккаунтов, не совпавших по индексу. Это осознанно
     *       ограниченный fallback: он сохраняет привычный поиск на реальном
     *       объёме панели, но не превращается в расшифровку всей таблицы.
     *       Если подходящих аккаунтов в окне не оказалось, их найдёт точный
     *       ввод (целая почта/имя/фамилия) — это документированное
     *       ограничение blind index, а не ошибка.</li>
     * </ul>
     *
     * @param actorAccountId аккаунт из токена (роль проверяется ещё раз)
     * @param query          подстрока имени/фамилии/почты, точное значение
     *                       или префикс id; {@code null}/пусто — без фильтра
     * @param role           patient | clinician | architect | survey_architect |
     *                       admin | analytics_viewer | superadmin;
     *                       {@code null}/пусто — без фильтра, иначе 400
     * @param limit          размер страницы (1…200, по умолчанию 50)
     * @param offset         смещение (≥ 0)
     * @throws org.backend.exception.ApiException 403 — нет роли superadmin;
     *         400 — неизвестная роль в фильтре
     */
    public SuperAdminUserListDto listUsers(
            UUID actorAccountId,
            String query,
            String role,
            int limit,
            int offset
    ) {
        access.requireSuperAdmin(actorAccountId);

        String roleFilter = resolveRoleFilter(role);
        int pageSize = normalizeLimit(limit);
        int pageOffset = Math.max(0, offset);

        String needle = NameHasher.normalize(query);

        List<UserRow> page;
        int total;

        if (needle.isEmpty()) {
            total = countUsers(roleFilter);
            page = loadUsersPage(roleFilter, pageSize, pageOffset);
        } else {
            List<UserRow> matched = searchUsers(roleFilter, needle);
            total = matched.size();
            int from = Math.min(pageOffset, total);
            int to = Math.min(from + pageSize, total);
            page = List.copyOf(matched.subList(from, to));
        }

        // Счётчики — два GROUP BY на страницу, а не подзапрос на строку.
        Map<UUID, Integer> templates = countTemplates(page);
        Map<UUID, Integer> instances = countInstances(page);

        List<SuperAdminUserDto> items = new ArrayList<>(page.size());

        for (UserRow row : page) {
            items.add(toDto(
                    row,
                    templates.getOrDefault(row.accountId(), 0),
                    row.userId() == null ? 0 : instances.getOrDefault(row.userId(), 0)
            ));
        }

        return new SuperAdminUserListDto(List.copyOf(items), total, pageSize, pageOffset);
    }

    /**
     * Строка без текстового фильтра: {@code COUNT(*)} и страница в SQL.
     * Расшифровка — только у строк страницы.
     */
    private List<UserRow> loadUsersPage(String roleFilter, int pageSize, int pageOffset) {

        List<Object> args = roleArgs(roleFilter);
        args.add(pageSize);
        args.add(pageOffset);

        return jdbc.query(
                USERS_SELECT + whereClause(roleFilter) + USERS_ORDER + " LIMIT ? OFFSET ?",
                this::mapUserRow,
                args.toArray()
        );
    }

    /** Сколько аккаунтов после фильтра роли — отдельный {@code COUNT(*)}. */
    private int countUsers(String roleFilter) {

        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM users.accounts a WHERE " + whereClause(roleFilter),
                Integer.class,
                roleArgs(roleFilter).toArray()
        );

        return count == null ? 0 : count;
    }

    /**
     * Поиск: сначала точное совпадение по blind-индексам (и диапазон id),
     * затем ограниченный подстрочный fallback по расшифрованным строкам.
     */
    private List<UserRow> searchUsers(String roleFilter, String needle) {

        String hash = nameHasher.hashOrNull(needle);
        List<Object> exactArgs = new ArrayList<>();
        String exact = exactCondition(hash, needle, exactArgs);

        List<Object> exactQueryArgs = roleArgs(roleFilter);
        exactQueryArgs.addAll(exactArgs);

        List<UserRow> found = new ArrayList<>(jdbc.query(
                USERS_SELECT + whereClause(roleFilter) + " AND (" + exact + ")" + USERS_ORDER,
                this::mapUserRow,
                exactQueryArgs.toArray()
        ));

        fallbackSubstring(roleFilter, needle, found);

        found.sort(USER_ORDER);

        return found;
    }

    /**
     * Подстрочный поиск по расшифрованным полям — только по окну
     * {@link #MAX_SUBSTRING_SCAN} самых новых аккаунтов. Уже найденные точным
     * совпадением не дублируются.
     */
    private void fallbackSubstring(String roleFilter, String needle, List<UserRow> found) {

        List<Object> args = roleArgs(roleFilter);
        args.add(MAX_SUBSTRING_SCAN + 1);

        List<UserRow> candidates = jdbc.query(
                USERS_SELECT + whereClause(roleFilter) + USERS_ORDER + " LIMIT ?",
                this::mapUserRow,
                args.toArray()
        );

        if (candidates.size() > MAX_SUBSTRING_SCAN) {
            log.info("Подстрочный поиск по панели ограничен {} аккаунтами: "
                            + "запрос «{}» мог не найти более старые совпадения",
                    MAX_SUBSTRING_SCAN, needle);
        }

        Map<UUID, Boolean> seen = new LinkedHashMap<>();

        for (UserRow row : found) {
            seen.put(row.accountId(), Boolean.TRUE);
        }

        int scanned = 0;

        for (UserRow candidate : candidates) {
            if (scanned++ >= MAX_SUBSTRING_SCAN) {
                break;
            }

            if (seen.putIfAbsent(candidate.accountId(), Boolean.TRUE) != null) {
                continue;
            }

            Decrypted decrypted = decrypt(candidate);

            if (matches(decrypted, candidate, needle)) {
                found.add(candidate);
            }
        }
    }

    /**
     * Точное условие поиска: blind-индексы почты/имени/фамилии плюс диапазон
     * id, если ввод — префикс идентификатора.
     */
    private static String exactCondition(String hash, String needle, List<Object> args) {

        StringBuilder sql = new StringBuilder(
                "a.email_hash = ? OR u.name_hash = ? OR u.surname_hash = ?"
        );

        if (hash != null) {
            args.add(hash);
            args.add(hash);
            args.add(hash);
        } else {
            sql.setLength(0);
            sql.append("FALSE");
        }

        String[] idRange = idPrefixRange(needle);

        if (idRange != null) {
            sql.append(" OR a.id BETWEEN ?::uuid AND ?::uuid"
                    + " OR u.id BETWEEN ?::uuid AND ?::uuid");
            args.add(idRange[0]);
            args.add(idRange[1]);
            args.add(idRange[0]);
            args.add(idRange[1]);
        }

        return sql.toString();
    }

    /**
     * Префикс UUID → диапазон значений. Сравнение по uuid идёт по байтам,
     * поэтому префикс hex-цифр — это интервал: младшая граница дополняется
     * нулями, старшая — «f». Дефисы в id на позициях фиксированы, так что
     * префикс текста «bbbbbbbb-22» соответствует префиксу hex «bbbbbbbb22».
     *
     * @return пара значений для {@code BETWEEN}, либо {@code null}, если
     *         запрос не похож на префикс идентификатора
     */
    static String[] idPrefixRange(String needle) {

        String hex = needle.replace("-", "");

        if (hex.isEmpty() || hex.length() > 32 || !hex.matches("[0-9a-f]+")) {
            return null;
        }

        StringBuilder lower = new StringBuilder(36);
        StringBuilder upper = new StringBuilder(36);

        for (int index = 0; index < 32; index++) {
            char digit = index < hex.length() ? hex.charAt(index) : '0';
            lower.append(digit);
            upper.append(index < hex.length() ? digit : 'f');
        }

        return new String[]{asUuidText(lower.toString()), asUuidText(upper.toString())};
    }

    private static String asUuidText(String hex32) {
        return hex32.substring(0, 8) + "-"
                + hex32.substring(8, 12) + "-"
                + hex32.substring(12, 16) + "-"
                + hex32.substring(16, 20) + "-"
                + hex32.substring(20);
    }

    /** Счётчики шаблонов для страницы — один {@code GROUP BY}. */
    private Map<UUID, Integer> countTemplates(List<UserRow> page) {

        List<UUID> ids = page.stream()
                .map(UserRow::accountId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        return countBy(
                "SELECT t.created_by_account_id AS id, count(*) AS value\n"
                        + "  FROM surveys.survey_templates t\n"
                        + " WHERE t.created_by_account_id IN (%s)\n"
                        + " GROUP BY 1",
                ids
        );
    }

    /** Счётчики прохождений для страницы — один {@code GROUP BY}. */
    private Map<UUID, Integer> countInstances(List<UserRow> page) {

        List<UUID> ids = page.stream()
                .map(UserRow::userId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        return countBy(
                "SELECT i.user_id AS id, count(*) AS value\n"
                        + "  FROM surveys.survey_instances i\n"
                        + " WHERE i.user_id IN (%s)\n"
                        + " GROUP BY 1",
                ids
        );
    }

    private Map<UUID, Integer> countBy(String sqlTemplate, List<UUID> ids) {

        if (ids.isEmpty()) {
            return Map.of();
        }

        String placeholders = String.join(", ", java.util.Collections.nCopies(ids.size(), "?"));
        String sql = String.format(sqlTemplate, placeholders);

        Map<UUID, Integer> counts = new LinkedHashMap<>();

        jdbc.query(sql, (ResultSet rs) -> {
            counts.put(rs.getObject("id", UUID.class), rs.getInt("value"));
        }, ids.toArray());

        return counts;
    }

    /**
     * Строка SQL → {@link UserRow} <b>без расшифровки</b>: почта и имя
     * остаются шифротекстом до тех пор, пока строка не попадёт в страницу
     * (или в окно подстрочного поиска).
     */
    private UserRow mapUserRow(ResultSet rs, int rowNum) throws SQLException {
        return new UserRow(
                rs.getObject("account_id", UUID.class),
                rs.getObject("patient_id", UUID.class),
                splitRoles(rs.getString("roles")),
                rs.getString("email"),
                rs.getString("name"),
                rs.getString("surname"),
                rs.getObject("created_at", OffsetDateTime.class)
        );
    }

    /** Расшифровка строки страницы — единственное место, где это происходит для выдачи. */
    private SuperAdminUserDto toDto(UserRow row, int templates, int completions) {

        String email = crypto.decryptOrNull(row.email());
        String displayName = displayName(
                crypto.decryptOrNull(row.name()),
                crypto.decryptOrNull(row.surname())
        );

        return new SuperAdminUserDto(
                row.accountId(),
                row.userId(),
                row.roles(),
                email == null ? "" : email,
                displayName,
                row.registeredAt(),
                templates,
                completions
        );
    }

    /** Условие {@code WHERE}: роли нет — TRUE, иначе EXISTS по роли. */
    private static String whereClause(String roleFilter) {
        return roleFilter == null
                ? " TRUE"
                : " EXISTS (SELECT 1 FROM users.account_roles wr"
                        + " WHERE wr.account_id = a.id AND wr.role_code = ?)";
    }

    /** Аргументы запроса: первой идёт роль, если фильтр задан. */
    private static List<Object> roleArgs(String roleFilter) {
        List<Object> args = new ArrayList<>(1);
        if (roleFilter != null) {
            args.add(roleFilter);
        }
        return args;
    }

    /** Расшифрованные поля строки для подстрочного поиска. */
    private Decrypted decrypt(UserRow row) {
        return new Decrypted(
                crypto.decryptOrNull(row.email()),
                displayName(crypto.decryptOrNull(row.name()), crypto.decryptOrNull(row.surname()))
        );
    }

    /**
     * Совпадение прежним правилом: подстрока отображаемого имени или почты
     * без регистра, либо префикс любого из двух идентификаторов. Применяется
     * только к расшифрованным строкам fallback'а.
     */
    private static boolean matches(Decrypted decrypted, UserRow row, String needle) {

        if (decrypted.displayName().toLowerCase(Locale.ROOT).contains(needle)) {
            return true;
        }
        if (decrypted.email() != null
                && decrypted.email().toLowerCase(Locale.ROOT).contains(needle)) {
            return true;
        }
        if (row.accountId() != null && row.accountId().toString().startsWith(needle)) {
            return true;
        }

        return row.userId() != null && row.userId().toString().startsWith(needle);
    }

    /**
     * Вход в панель: почта и пароль как у обычного входа, но токен выдаётся
     * только аккаунту с ролью {@code superadmin}.
     *
     * <p>Порядок важен: сначала пароль ({@link AuthService#authenticate}),
     * потом роль, потом сессия. Неверный пароль — 401 «Неверная почта или
     * пароль» (как обычный вход); верный пароль без роли — 403 и
     * <b>никакой</b> сессии (иначе вход в чужую панель оставлял бы живой
     * токен). Успешный вход пишется в журнал ({@code action = login}).
     *
     * <p>Rate limit входа — общий с обычным входом
     * ({@code RateLimitFilter}, ключ «адрес + email»), см. таблицу правил.
     */
    @Transactional
    public AuthResponseDto login(LoginRequestDto request) {
        if (request == null) {
            throw ApiErrors.badRequest("Укажите почту и пароль");
        }

        Account account = authService.authenticate(request.getEmail(), request.getPassword());

        if (!access.hasRole(account.getId(), ClinicianAccess.SUPERADMIN)) {
            log.warn("Вход в панель супер-администратора отклонён: у аккаунта {} нет роли superadmin",
                    account.getId());
            throw ApiErrors.forbidden(ClinicianAccess.NO_SUPERADMIN_ACCESS);
        }

        AuthResponseDto response = authService.startSession(account);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("email", nullToEmpty(response.getEmail()));

        audit(account.getId(), ACTION_LOGIN, resolveTarget(account.getId()), details(summary));

        log.info("Вход в панель супер-администратора: аккаунт {}", account.getId());

        return response;
    }

    /**
     * Жёсткое удаление пользователя (пациента или врача/архитектора).
     *
     * <p>Идентификатор в пути — {@code users.accounts.id} (он же
     * {@code accountId} в списке). Для удобства принимается и
     * {@code users.users.id}: если аккаунта с таким id нет, он ищется по
     * пациентской строке через {@code users.account_patient_links}. Это
     * спасает от путаницы двух идентификаторов у одного человека.
     *
     * <p>Проверки по порядку (все — до первой записи в БД, поэтому отказ
     * ничего не меняет):
     * <ol>
     *   <li>роль {@code superadmin} у вызывающего (403);</li>
     *   <li>цель существует (404);</li>
     *   <li>цель — не сам вызывающий (409, {@link #SELF_DELETE});</li>
     *   <li>у цели есть хотя бы одна роль (409, {@link #NO_ROLES});</li>
     *   <li>если цель — {@code superadmin}, администраторов должно быть
     *       больше одного (409, {@link #LAST_SUPERADMIN}) — под
     *       advisory-lock;</li>
     *   <li>у опросов цели нет чужих прохождений/назначений (409,
     *       {@link #FOREIGN_DATA}).</li>
     * </ol>
     *
     * <p>Дальше — удаление в одной транзакции (порядок таблиц — в
     * {@link AccountDeletionRepository}, см. javadoc класса) и запись
     * журнала: {@code delete_doctor} для аккаунта с ролью врача/архитектора,
     * {@code delete_patient} для пациента, {@code delete_account} — для
     * аккаунта без пациентской ветки (только роль администратора).
     *
     * @param userId         users.accounts.id (или users.users.id) цели
     * @param actorAccountId аккаунт супер-администратора из токена
     * @return сводка удаления и id записи журнала
     * @throws org.backend.exception.ApiException см. проверки выше
     */
    @Transactional
    public SuperAdminDeleteResultDto deleteUser(UUID userId, UUID actorAccountId) {

        access.requireSuperAdmin(actorAccountId);

        if (userId == null) {
            throw ApiErrors.badRequest("Не указан идентификатор пользователя");
        }

        Target target = resolveTarget(userId);

        if (target == null) {
            throw ApiErrors.notFound(USER_NOT_FOUND);
        }

        if (target.accountId().equals(actorAccountId)) {
            throw ApiErrors.conflict(SELF_DELETE);
        }

        if (target.roles().isEmpty()) {
            throw ApiErrors.conflict(NO_ROLES);
        }

        if (target.roles().contains(ClinicianAccess.SUPERADMIN)) {
            // Счёт и удаление — под одним транзакционным замком: иначе два
            // параллельных DELETE двух последних администраторов прошли бы
            // оба (каждый увидел 2), и панель осталась бы без входа.
            access.lockSuperadmins();

            if (access.countSuperadmins() <= 1) {
                throw ApiErrors.conflict(LAST_SUPERADMIN);
            }
        }

        int foreignTemplates = countForeignSurveyData(target.accountId());

        if (foreignTemplates > 0) {
            throw ApiErrors.conflict(String.format(FOREIGN_DATA, foreignTemplates));
        }

        // Пациентские строки аккаунта. Пустой список — легаси-аккаунт без
        // связи: тогда данные лежат по самому accountId (как в PatientResolver).
        List<UUID> patientIds = patientIdsOf(target.accountId());

        if (patientIds.isEmpty()) {
            patientIds = List.of(target.accountId());
        }

        // 1–2. Данные пациента (свои прохождения, ответы, профиль, связи, строка users).
        for (UUID patientId : patientIds) {
            accountDeletion.deleteInstances(patientId);
            accountDeletion.deletePatientRecords(patientId);
        }

        // 3. Прохождения/ответы/коды/граф/история шаблонов автора.
        accountDeletion.deleteTemplateInstances(target.accountId());

        // 4. Балльные проекции шаблонов автора.
        accountDeletion.deleteScoring(target.accountId());

        // 5. Шаблоны автора целиком (чужих данных у них нет — проверено выше).
        AccountDeletionRepository.DeletedSurveys deleted =
                accountDeletion.deleteSurveys(target.accountId());

        // 6. Учётная запись: credentials/sessions/roles/профили — каскадом.
        accountDeletion.deleteAuth(target.accountId());

        // 7. Файлы — только после коммита.
        deleteFilesAfterCommit(deleted.storageKeys());

        String action = actionFor(target.roles());

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("roles", target.roles());
        summary.put("email", target.email());
        summary.put("displayName", target.displayName());
        summary.put("templatesDeleted", deleted.templates());
        summary.put("mediaRows", deleted.mediaRows());
        summary.put("mediaFiles", deleted.storageKeys().size());
        summary.put("actorEmail", actorEmail(actorAccountId));

        long auditId = audit(actorAccountId, action, target, details(summary));

        log.info("Супер-администратор {} удалил аккаунт {} ({}): шаблонов {}, файлов {}",
                actorAccountId, target.accountId(), action,
                deleted.templates(), deleted.storageKeys().size());

        return new SuperAdminDeleteResultDto(
                target.accountId(),
                target.userId(),
                target.roles(),
                action,
                deleted.templates(),
                deleted.mediaRows(),
                deleted.storageKeys().size(),
                auditId
        );
    }

    /**
     * Последние записи журнала действий, новые сверху
     * ({@code users.admin_audit_log}).
     *
     * @param actorAccountId аккаунт супер-администратора из токена
     * @param limit          сколько записей отдать (1…500, по умолчанию 50)
     * @throws org.backend.exception.ApiException 403 — нет роли superadmin
     */
    public List<SuperAdminAuditEntryDto> recentAudit(UUID actorAccountId, int limit) {

        access.requireSuperAdmin(actorAccountId);

        return jdbc.query(AUDIT_SQL, (rs, rowNum) -> new SuperAdminAuditEntryDto(
                        rs.getLong("id"),
                        rs.getObject("actor_account_id", UUID.class),
                        rs.getString("action"),
                        rs.getObject("target_user_id", UUID.class),
                        rs.getObject("target_account_id", UUID.class),
                        rs.getString("target_role"),
                        parseDetails(rs.getString("details")),
                        rs.getObject("created_at", OffsetDateTime.class)
                ),
                normalizeAuditLimit(limit)
        );
    }

    // ── Цель удаления ────────────────────────────────────────────────

    /**
     * Аккаунт-цель со всем, что нужно проверкам и журналу.
     *
     * @param accountId   users.accounts.id
     * @param userId      users.users.id (пациентская строка); {@code null} — нет
     * @param roles       роли аккаунта, по алфавиту
     * @param email       расшифрованная почта
     * @param displayName расшифрованное имя
     */
    record Target(UUID accountId, UUID userId, List<String> roles, String email, String displayName) {
    }

    /**
     * Строка списка до расшифровки: то, что отдал SQL. Почта и имя
     * расшифровываются либо только для страницы (обычный список), либо для
     * ограниченного окна подстрочного fallback'а (аудит P1-2).
     */
    record UserRow(
            UUID accountId,
            UUID userId,
            List<String> roles,
            String email,
            String name,
            String surname,
            OffsetDateTime registeredAt
    ) {
    }

    /** Расшифрованные поля строки — то, по чему идёт подстрочный поиск. */
    private record Decrypted(String email, String displayName) {
    }

    /** Порядок выдачи: {@code created_at DESC, id} — как в SQL. */
    private static final Comparator<UserRow> USER_ORDER = Comparator
            .comparing(UserRow::registeredAt,
                    Comparator.nullsLast(Comparator.<OffsetDateTime>reverseOrder()))
            .thenComparing(UserRow::accountId);

    /**
     * Цель по идентификатору: сначала как {@code users.accounts.id}, затем —
     * как {@code users.users.id} через связь аккаунта. {@code null} — нет ни
     * того, ни другого.
     */
    private Target resolveTarget(UUID id) {

        List<Target> byAccount = jdbc.query(TARGET_SQL, (rs, rowNum) -> new Target(
                        rs.getObject("account_id", UUID.class),
                        rs.getObject("patient_id", UUID.class),
                        splitRoles(rs.getString("roles")),
                        nullToEmpty(crypto.decryptOrNull(rs.getString("email"))),
                        displayName(
                                crypto.decryptOrNull(rs.getString("name")),
                                crypto.decryptOrNull(rs.getString("surname"))
                        )
                ),
                id
        );

        if (!byAccount.isEmpty()) {
            return byAccount.get(0);
        }

        List<UUID> accounts = jdbc.query(
                "SELECT account_id FROM users.account_patient_links "
                        + "WHERE patient_id = ? ORDER BY created_at LIMIT 1",
                (rs, rowNum) -> rs.getObject("account_id", UUID.class),
                id
        );

        if (accounts.isEmpty()) {
            return null;
        }

        Target byPatient = resolveTarget(accounts.get(0));

        if (byPatient == null) {
            return null;
        }

        // В журнал и ответ идёт именно запрошенная пациентская строка: это она
        // была целью, даже если связь аккаунта указывает на другую.
        return new Target(byPatient.accountId(), id, byPatient.roles(),
                byPatient.email(), byPatient.displayName());
    }

    /** Пациентские строки аккаунта (их может быть несколько у старых данных). */
    private List<UUID> patientIdsOf(UUID accountId) {
        return jdbc.query(
                "SELECT patient_id FROM users.account_patient_links WHERE account_id = ?",
                (rs, rowNum) -> rs.getObject("patient_id", UUID.class),
                accountId
        );
    }

    /**
     * Сколько шаблонов цели имеет прохождения/назначения <b>не её</b> пациентов.
     *
     * <p>«Свои» пациенты — те, что связаны с аккаунтом через
     * {@code users.account_patient_links}: у врача это его собственная строка
     * из регистрации. Всё остальное — медицинские данные других людей:
     * удалять их как побочный эффект удаления автора опроса нельзя (см.
     * javadoc класса).
     *
     * <p>У аккаунта без связи (рукописные/легаси-данные) список «своих»
     * пуст, и чужим считается любое прохождение — отказ в этом случае
     * безопаснее, чем стирание ответов «того же» человека: регистрация
     * связь всегда создаёт, поэтому нормальные аккаунты под это не попадают.
     */
    private int countForeignSurveyData(UUID accountId) {

        Integer count = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM surveys.survey_templates t
                         WHERE t.created_by_account_id = ?
                           AND (EXISTS (SELECT 1
                                          FROM surveys.survey_instances i
                                         WHERE i.template_id = t.id
                                           AND i.user_id NOT IN (SELECT l.patient_id
                                                                   FROM users.account_patient_links l
                                                                  WHERE l.account_id = ?))
                             OR EXISTS (SELECT 1
                                          FROM surveys.survey_assignments a
                                         WHERE a.survey_template_id = t.id
                                           AND a.patient_id NOT IN (SELECT l.patient_id
                                                                      FROM users.account_patient_links l
                                                                     WHERE l.account_id = ?)))
                        """,
                Integer.class,
                accountId, accountId, accountId
        );

        return count == null ? 0 : count;
    }

    // ── Журнал ──────────────────────────────────────────────────────

    /**
     * Запись в журнал: кто, что, над кем и сводка.
     *
     * <p>{@code target} может быть {@code null} (цель исчезла между проверкой
     * и записью) — тогда сохраняются только actor и action: потерять запись
     * о действии хуже, чем сохранить её без цели.
     *
     * @return id записи
     */
    private long audit(UUID actorAccountId, String action, Target target, String detailsJson) {

        Long id = jdbc.queryForObject("""
                        INSERT INTO users.admin_audit_log
                            (actor_account_id, action, target_user_id, target_account_id,
                             target_role, details)
                        VALUES (?, ?, ?, ?, ?, ?::jsonb)
                        RETURNING id
                        """,
                Long.class,
                actorAccountId,
                action,
                target == null ? null : target.userId(),
                target == null ? null : target.accountId(),
                target == null ? null : primaryRole(target.roles()),
                detailsJson
        );

        if (id == null) {
            throw ApiErrors.internal("Не удалось записать действие в журнал");
        }

        return id;
    }

    /** Действие журнала по ролям цели (см. javadoc {@link #deleteUser}). */
    static String actionFor(List<String> roles) {
        if (roles.stream().anyMatch(DOCTOR_ROLES::contains)) {
            return ACTION_DELETE_DOCTOR;
        }
        if (roles.contains("patient")) {
            return ACTION_DELETE_PATIENT;
        }
        return ACTION_DELETE_ACCOUNT;
    }

    /**
     * Одна роль для поля {@code target_role}: врач важнее архитектора,
     * архитектор — администратора, и только потом пациент. Аккаунт врача
     * после регистрации имеет роли {@code clinician} и {@code patient} —
     * в журнале он должен быть врачом.
     */
    static String primaryRole(List<String> roles) {
        for (String candidate : List.of("clinician", "survey_architect", "admin",
                ClinicianAccess.SUPERADMIN, "analytics_viewer", "patient")) {
            if (roles.contains(candidate)) {
                return candidate;
            }
        }
        return roles.isEmpty() ? null : roles.get(0);
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private String actorEmail(UUID accountId) {
        List<String> emails = jdbc.query(
                "SELECT email FROM users.accounts WHERE id = ?",
                (rs, rowNum) -> crypto.decryptOrNull(rs.getString("email")),
                accountId
        );

        return emails.isEmpty() || emails.get(0) == null ? "" : emails.get(0);
    }

    /** Роль из фильтра запроса или 400, если значение неизвестно. */
    private static String resolveRoleFilter(String role) {
        if (role == null || role.isBlank()) {
            return null;
        }

        String key = role.trim().toLowerCase(Locale.ROOT);
        String code = ROLE_FILTER.get(key);

        if (code == null) {
            throw ApiErrors.badRequest(UNKNOWN_ROLE_FILTER + role.trim());
        }

        return code;
    }

    private static int normalizeLimit(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_LIMIT);
    }

    private static int normalizeAuditLimit(int limit) {
        if (limit <= 0) {
            return DEFAULT_LIMIT;
        }
        return Math.min(limit, MAX_AUDIT_LIMIT);
    }

    private static List<String> splitRoles(String aggregated) {
        if (aggregated == null || aggregated.isBlank()) {
            return List.of();
        }

        return List.of(aggregated.split(","));
    }

    private static String displayName(String name, String surname) {
        return ((name == null ? "" : name) + " " + (surname == null ? "" : surname)).trim();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** Сводка действия в JSON для {@code details jsonb}. */
    private static String details(Map<String, Object> details) {
        try {
            return MAPPER.writeValueAsString(details);
        } catch (JsonProcessingException e) {
            // Сводка не сериализовалась (например, положили не-сериализуемое):
            // действие всё равно должно попасть в журнал, поэтому — пустой объект.
            log.warn("Не удалось собрать details журнала: {}", e.getOriginalMessage());
            return "{}";
        }
    }

    /** {@code details::text} из БД → объект JSON (панель показывает как есть). */
    private static Map<String, Object> parseDetails(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }

        try {
            return MAPPER.readValue(json, DETAILS_TYPE);
        } catch (JsonProcessingException e) {
            // Запись журнала важнее разбора: отдаём пустой объект, а не 500.
            log.warn("Некорректный details в журнале: {}", e.getOriginalMessage());
            return Map.of();
        }
    }

    // ── Файлы медиа ─────────────────────────────────────────────────

    /**
     * Удаление файлов картинок строго после коммита транзакции — тот же
     * контракт, что в {@code AuthService.deleteAccount}: до коммита откат
     * вернул бы строки {@code media_assets}, и они ссылались бы на стёртые
     * файлы. Без активной синхронизации (вызов не через прокси) файлы
     * удаляются сразу, иначе они остались бы навсегда.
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
     * Best-effort удаление файлов: отсутствующий файл — не ошибка, ошибка
     * ввода-вывода — WARN (транзакция уже закоммичена, откатывать нечего).
     * Ключ из БД не выводит удаление за пределы {@code app.media.dir}.
     */
    private void deleteMediaFiles(List<String> storageKeys) {

        for (String storageKey : storageKeys) {

            Path file = mediaDirectory.resolve(storageKey).normalize();

            if (!file.startsWith(mediaDirectory)) {
                log.warn("Ключ медиа вне каталога app.media.dir, файл не удаляю: {}", storageKey);
                continue;
            }

            try {
                if (Files.deleteIfExists(file)) {
                    log.info("Файл медиа удалён вместе с аккаунтом: {}", storageKey);
                }
            } catch (IOException e) {
                log.warn("Не удалось удалить файл медиа {}: {}", storageKey, e.getMessage());
            }
        }
    }

    // ── SQL ─────────────────────────────────────────────────────────

    /**
     * Строки панели: аккаунт, его пациентская строка, роли, зашифрованные
     * почта и имя. Условие {@code WHERE} и {@code ORDER BY} дописываются
     * вызывающим — фильтр роли и поиск задаются в SQL, а не в Java.
     *
     * <p>LATERAL + LIMIT 1, а не прямой JOIN на {@code account_patient_links}:
     * у старых данных связей может быть несколько, и JOIN размножил бы
     * строки аккаунта в выдаче. Счётчики сюда не входят: они считаются
     * отдельными {@code GROUP BY} только для страницы (аудит P1-2).
     */
    private static final String USERS_SELECT = """
            SELECT a.id AS account_id,
                   a.created_at AS created_at,
                   a.email AS email,
                   l.patient_id AS patient_id,
                   u.name AS name,
                   u.surname AS surname,
                   COALESCE((SELECT string_agg(r.role_code, ',' ORDER BY r.role_code)
                               FROM users.account_roles r
                              WHERE r.account_id = a.id), '') AS roles
              FROM users.accounts a
              LEFT JOIN LATERAL (
                    SELECT p.patient_id
                      FROM users.account_patient_links p
                     WHERE p.account_id = a.id
                     ORDER BY p.created_at
                     LIMIT 1
              ) l ON true
              LEFT JOIN users.users u ON u.id = l.patient_id
             WHERE
            """;

    /** Порядок выдачи: новые сверху, внутри одного времени — по id. */
    private static final String USERS_ORDER = """

             ORDER BY a.created_at DESC, a.id
            """;

    /** Одна цель удаления: аккаунт, его пациентская строка, роли, почта, имя. */
    private static final String TARGET_SQL = """
            SELECT a.id AS account_id,
                   a.email AS email,
                   l.patient_id AS patient_id,
                   u.name AS name,
                   u.surname AS surname,
                   COALESCE((SELECT string_agg(r.role_code, ',' ORDER BY r.role_code)
                               FROM users.account_roles r
                              WHERE r.account_id = a.id), '') AS roles
              FROM users.accounts a
              LEFT JOIN LATERAL (
                    SELECT p.patient_id
                      FROM users.account_patient_links p
                     WHERE p.account_id = a.id
                     ORDER BY p.created_at
                     LIMIT 1
              ) l ON true
              LEFT JOIN users.users u ON u.id = l.patient_id
             WHERE a.id = ?
            """;

    /** Лента журнала: новые сверху, порядок стабилен по id. */
    private static final String AUDIT_SQL = """
            SELECT id, actor_account_id, action, target_user_id, target_account_id,
                   target_role, details::text AS details, created_at
              FROM users.admin_audit_log
             ORDER BY created_at DESC, id DESC
             LIMIT ?
            """;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final TypeReference<LinkedHashMap<String, Object>> DETAILS_TYPE =
            new TypeReference<>() {
            };

    private final JdbcTemplate jdbc;
    private final ClinicianAccess access;
    private final AuthService authService;
    private final CryptoService crypto;
    private final NameHasher nameHasher;
    private final AccountDeletionRepository accountDeletion;
    private final Path mediaDirectory;

    public SuperAdminService(
            JdbcTemplate jdbc,
            ClinicianAccess access,
            AuthService authService,
            CryptoService crypto,
            NameHasher nameHasher,
            AccountDeletionRepository accountDeletion,
            @Value("${app.media.dir:./media}") String mediaDir
    ) {
        this.jdbc = jdbc;
        this.access = access;
        this.authService = authService;
        this.crypto = crypto;
        this.nameHasher = nameHasher;
        this.accountDeletion = accountDeletion;
        this.mediaDirectory = Paths.get(mediaDir).toAbsolutePath().normalize();
    }
}
