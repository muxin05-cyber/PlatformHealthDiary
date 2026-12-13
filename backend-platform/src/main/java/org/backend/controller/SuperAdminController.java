package org.backend.controller;

import org.backend.dto.AuthResponseDto;
import org.backend.dto.LoginRequestDto;
import org.backend.dto.SuperAdminAuditEntryDto;
import org.backend.dto.SuperAdminDeleteResultDto;
import org.backend.dto.SuperAdminUserListDto;
import org.backend.service.SuperAdminService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Панель супер-администратора: вход отдельным аккаунтом, список пациентов и
 * врачей, жёсткое удаление пользователя, журнал действий.
 *
 * <h2>Доступ</h2>
 *
 * Все методы, кроме {@code POST /api/superadmin/login}, требуют роль
 * {@code superadmin} (миграция 34). Проверок две, обе дают один и тот же
 * 403 {@code "Нет доступа: панель супер-администратора доступна только роли superadmin"}:
 * <ul>
 *   <li>{@code ApiAuthFilter} — на всём префиксе {@code /api/superadmin/**}:
 *       до контроллера запрос с чужим токеном не доходит. Остальной API
 *       фильтр не трогает;</li>
 *   <li>{@link SuperAdminService} — в каждом методе (defense in depth:
 *       новый вызов сервиса не должен становиться доступным в обход
 *       фильтра).</li>
 * </ul>
 * Без Bearer-токена — 401 от фильтра, как у остального API.
 *
 * <p>Вход намеренно отдельный ({@code /api/superadmin/login}, а не
 * {@code /api/auth/login}): панель — отдельный аккаунт и отдельный
 * контракт, а обычный вход остаётся нетронутым. Внутри используется тот же
 * механизм, что у {@code AuthService}: проверка PBKDF2-хеша, opaque-токен в
 * {@code users.sessions}, тот же TTL сессии (см. {@code TokenService}).
 *
 * <h2>Необратимость</h2>
 *
 * {@code DELETE /api/superadmin/users/{userId}} стирает строки из БД, а не
 * помечает их архивом. Восстановления нет: журнал
 * ({@code GET /api/superadmin/audit}) сохраняет факт и краткую сводку, но не
 * данные. Поэтому панель обязана спрашивать подтверждение до вызова, а
 * ответ содержит числа удалённого.
 */
@RestController
@RequestMapping("api/superadmin")
public class SuperAdminController {

    private final SuperAdminService service;

    public SuperAdminController(SuperAdminService service) {
        this.service = service;
    }

    /**
     * Вход в панель: {@code {"email":"…","password":"…"}} → та же сессия,
     * что у обычного входа.
     *
     * <p>Ответ: {@code {"accountId":"…","email":"…","displayName":"…",
     * "token":"…"}} — {@code AuthResponseDto}, поэтому клиент панели
     * разбирает его тем же кодом, что и мобильный/веб-клиент, и дальше
     * передаёт токен в {@code Authorization: Bearer …}.
     *
     * <p>Коды: 200 — сессия выдана и вход записан в журнал; 401 — почта или
     * пароль неверны (текст «Неверная почта или пароль»); 403 — пароль верен,
     * но у аккаунта нет роли {@code superadmin} (сессия при этом не
     * создаётся); 429 — сработал rate limit входа (общий с обычным входом).
     */
    @PostMapping("login")
    public AuthResponseDto login(@RequestBody LoginRequestDto request) {
        return service.login(request);
    }

    /**
     * Список пациентов и врачей (аккаунтов) с ролями, почтой, именем, датой
     * регистрации и счётчиками.
     *
     * <p>Параметры: {@code query} — подстрока имени/фамилии/почты без регистра
     * или префикс идентификатора; {@code role} — {@code patient},
     * {@code clinician}, {@code architect} (он же {@code survey_architect}),
     * {@code admin}, {@code analytics_viewer}, {@code superadmin};
     * {@code limit} — 1…200 (по умолчанию 50); {@code offset} — смещение.
     *
     * <p>Ответ: {@code {"items":[{"accountId":"…","userId":"…",
     * "roles":["clinician","patient"],"email":"…","displayName":"…",
     * "registeredAt":"…","surveys":0,"completions":0}],"total":N,
     * "limit":50,"offset":0}}.
     *
     * <p>Коды: 200 — страница (пустой {@code items} — ничего не найдено);
     * 400 — неизвестная роль в фильтре; 403 — нет роли {@code superadmin}.
     */
    @GetMapping("users")
    public SuperAdminUserListDto users(
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String role,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.listUsers(accountId, query, role, limit, offset);
    }

    /**
     * Жёсткое удаление пользователя. Идентификатор — {@code accountId} из
     * списка ({@code users.accounts.id}); принимается и
     * {@code users.users.id} пациента (сервис найдёт аккаунт по связи).
     *
     * <p>Удаляются все зависимые строки в одной транзакции: пациент — вместе
     * с прохождениями, ответами, баллами, назначениями, расписаниями,
     * сообщениями советчика, профилем, болезнями, препаратами, заметками и
     * визитами врачей; врач/архитектор — вместе со своими шаблонами опросов
     * (версии, вопросы, варианты, переходы, проекции, медиа), назначениями,
     * заметками, профилем, ролями, сессиями и аккаунтом.
     *
     * <p>Ответ 200: {@code {"accountId":"…","userId":"…","roles":[…],
     * "action":"delete_doctor","templatesDeleted":2,"mediaRows":0,
     * "mediaFiles":0,"auditId":17}}.
     *
     * <p>Коды: 200 — удалено (дальше необратимо); 400 — неверный формат
     * идентификатора; 403 — нет роли {@code superadmin}; 404 — пользователя
     * нет; 409 — удаление запрещено, текст объясняет причину:
     * <ul>
     *   <li>это ваш собственный аккаунт;</li>
     *   <li>это последний {@code superadmin};</li>
     *   <li>у аккаунта нет ролей (сначала проверка);</li>
     *   <li>у опросов пользователя есть прохождения/назначения других
     *       пациентов: их ответы — медицинские данные других людей, поэтому
     *       сначала передайте опросы или удалите прохождения.</li>
     * </ul>
     */
    @DeleteMapping("users/{userId}")
    public SuperAdminDeleteResultDto deleteUser(
            @PathVariable UUID userId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.deleteUser(userId, accountId);
    }

    /**
     * Последние записи журнала действий, новые сверху.
     *
     * <p>Параметр {@code limit} — 1…500 (по умолчанию 50). Ответ — массив
     * {@code [{"id":17,"actorAccountId":"…","action":"delete_doctor",
     * "targetUserId":"…","targetAccountId":"…","targetRole":"clinician",
     * "details":{…},"createdAt":"…"}]}.
     *
     * <p>Коды: 200 — лента (пустой массив — действий ещё не было); 403 — нет
     * роли {@code superadmin}.
     */
    @GetMapping("audit")
    public List<SuperAdminAuditEntryDto> audit(
            @RequestParam(defaultValue = "50") int limit,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return service.recentAudit(accountId, limit);
    }
}
