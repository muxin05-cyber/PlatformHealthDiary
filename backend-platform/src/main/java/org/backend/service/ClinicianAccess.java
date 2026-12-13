package org.backend.service;

import org.backend.exception.ApiErrors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Доступ к кабинету врача по ролям users.account_roles.
 *
 * Кабинет — серверная функция: без роли клинициста (или архитектора
 * опросов, или администратора) эндпоинты /api/clinician/** отдают 403.
 * Регистрация по-прежнему выдаёт только patient, поэтому демо-врачу
 * роль clinician выдаётся отдельно (SQL в отчёте этапа 7).
 *
 * Проверка намеренно не привязана к владению пациентами: по решению
 * пользователя все пациенты видны всем врачам.
 *
 * Здесь же живёт строгая проверка роли {@code admin} ({@link #requireAdmin}):
 * справочник ролей у проекта один — {@code users.account_roles}, и второй
 * список ролей в базе знаний заводить не нужно.
 */
@Component
public class ClinicianAccess {

    /** Роли, которым разрешён кабинет. */
    private static final List<String> CABINET_ROLES =
            List.of("clinician", "survey_architect", "admin");

    /**
     * Роль панели супер-администратора (миграция 34).
     *
     * <p>Отдельная роль, а не флаг «admin»: администратор базы знаний
     * подтверждает права на документы, но не видит список аккаунтов и не
     * удаляет пользователей. Панель входит своим эндпоинтом
     * ({@code POST /api/superadmin/login}), и он же проверяет эту роль.
     */
    public static final String SUPERADMIN = "superadmin";

    /**
     * Ключ advisory-lock счётчика супер-администраторов: один на процесс
     * разметки, чтобы «удалить последнего» нельзя было обойти параллельностью.
     * Произвольная константа проекта (дата миграции 34). Один и тот же ключ
     * используют панель ({@code SuperAdminService.deleteUser}) и удаление
     * своего аккаунта ({@code AuthService.deleteAccount}).
     */
    public static final long SUPERADMIN_LOCK_KEY = 34_2026_1111L;

    /** 403: «Нет доступа: у аккаунта нет роли врача». */
    private static final String NO_ACCESS = "Нет доступа: у аккаунта нет роли врача";

    /** Текст отказа для операций, которые делает только администратор. */
    private static final String NO_ADMIN_ACCESS =
            "Нет доступа: подтверждать права на документы может только администратор";

    /** Текст отказа для панели супер-администратора (403). */
    public static final String NO_SUPERADMIN_ACCESS =
            "Нет доступа: панель супер-администратора доступна только роли superadmin";

    private final JdbcTemplate jdbc;

    public ClinicianAccess(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Бросает 403, если у аккаунта нет роли кабинета. */
    public void requireClinician(UUID accountId) {
        if (accountId == null || !hasCabinetRole(accountId)) {
            throw ApiErrors.forbidden(NO_ACCESS);
        }
    }

    /** true — у аккаунта есть хотя бы одна роль кабинета. */
    public boolean hasCabinetRole(UUID accountId) {
        if (accountId == null) {
            return false;
        }

        Integer found = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM users.account_roles
                         WHERE account_id = ?
                           AND role_code IN ('clinician', 'survey_architect', 'admin')
                        """,
                Integer.class,
                accountId
        );

        return found != null && found > 0;
    }

    /**
     * Бросает 403, если у аккаунта нет доступа к витринам
     * {@code /api/analytics/**} — роль кабинета или {@code superadmin}.
     *
     * <p>Почему отдельно от {@link #requireClinician}: супер-администратор
     * (роль {@code superadmin}, миграция 34) не входит в роли кабинета и
     * получил бы 403 на общей аналитике, хотя по политике проекта видит
     * платформу целиком. Обратное неверно: роль кабинета панель не
     * открывает — там {@link #requireSuperAdmin}.
     *
     * <p>Текст отказа — прежний «нет роли врача»: для пациента причина
     * ровно та же, а новых формулировок контракт клиента не требует.
     */
    public void requireAnalyticsRole(UUID accountId) {
        if (!hasAnalyticsRole(accountId)) {
            throw ApiErrors.forbidden(NO_ACCESS);
        }
    }

    /** true — у аккаунта есть роль кабинета или роль {@code superadmin}. */
    public boolean hasAnalyticsRole(UUID accountId) {
        return hasCabinetRole(accountId) || hasRole(accountId, SUPERADMIN);
    }

    /**
     * Бросает 403, если у аккаунта нет роли {@code admin}.
     *
     * Отдельно от {@link #requireClinician}: «врач» и «администратор» — разные
     * права. Подтверждать правовой статус документа в базе знаний может только
     * администратор (правило: права подтверждает проверяющий, а не автор файла),
     * поэтому роль clinician здесь не подходит.
     */
    public void requireAdmin(UUID accountId) {
        if (accountId == null || !hasRole(accountId, "admin")) {
            throw ApiErrors.forbidden(NO_ADMIN_ACCESS);
        }
    }

    /**
     * Бросает 403, если у аккаунта нет роли {@code superadmin}
     * (миграция 34) — панель супер-администратора.
     *
     * <p>Проверку делает и {@code ApiAuthFilter} на всём префиксе
     * {@code /api/superadmin/**} (кроме входа), и контроллер/сервис —
     * defense in depth: новый вызов сервиса не должен становиться
     * доступным в обход фильтра. Текст отказа один и тот же.
     */
    public void requireSuperAdmin(UUID accountId) {
        if (accountId == null || !hasRole(accountId, SUPERADMIN)) {
            throw ApiErrors.forbidden(NO_SUPERADMIN_ACCESS);
        }
    }

    /**
     * Коды всех ролей аккаунта по алфавиту; пустой список — ролей нет.
     *
     * <p>Единственное место, где читается {@code users.account_roles} списком:
     * вход отдаёт их клиенту в ответе ({@code roles} в
     * {@code POST /api/auth/login}), чтобы мобильное приложение знало, что
     * аккаунт ещё и врач, и при этом не решало по ним, пускать ли
     * пользователя. Пускать обязано всегда: один логин и для работы, и для
     * прохождения опросов (см. {@link PatientIdentityProvisioner}).
     */
    public List<String> rolesOf(UUID accountId) {

        if (accountId == null) {
            return List.of();
        }

        return jdbc.queryForList("""
                        SELECT role_code
                          FROM users.account_roles
                         WHERE account_id = ?
                         ORDER BY role_code
                        """,
                String.class,
                accountId
        );
    }

    /** true — у аккаунта есть указанная роль (публично: читают фильтр и панель). */
    public boolean hasRole(UUID accountId, String roleCode) {
        if (accountId == null || roleCode == null) {
            return false;
        }

        Integer found = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM users.account_roles
                         WHERE account_id = ?
                           AND role_code = ?
                        """,
                Integer.class,
                accountId,
                roleCode
        );

        return found != null && found > 0;
    }

    /**
     * Транзакционный замок счётчика супер-администраторов
     * ({@link #SUPERADMIN_LOCK_KEY}): счёт и удаление идут под одним замком,
     * иначе два параллельных удаления двух последних администраторов прошли
     * бы оба.
     *
     * <p>Вызывать только внутри транзакции: {@code pg_advisory_xact_lock}
     * освобождается её завершением.
     */
    public void lockSuperadmins() {
        jdbc.queryForObject(
                "SELECT 1 FROM (SELECT pg_advisory_xact_lock(?)) AS lock",
                Integer.class,
                SUPERADMIN_LOCK_KEY
        );
    }

    /** Сколько аккаунтов имеют роль {@code superadmin}. */
    public int countSuperadmins() {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM users.account_roles WHERE role_code = ?",
                Integer.class,
                SUPERADMIN
        );

        return count == null ? 0 : count;
    }
}
