package org.backend.controller;

import org.backend.dto.AuthResponseDto;
import org.backend.dto.ChangePasswordRequestDto;
import org.backend.dto.ConfirmPasswordRequestDto;
import org.backend.dto.LoginRequestDto;
import org.backend.dto.RegisterRequestDto;
import org.backend.dto.RegisterResponseDto;
import org.backend.dto.RegistrationOptionsDto;
import org.backend.service.AuthService;
import org.backend.service.RegisterOutcome;
import org.backend.service.SurveyAccessGuard;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("api/auth")
public class AuthController {

    private final AuthService authService;
    private final SurveyAccessGuard accessGuard;

    public AuthController(AuthService authService, SurveyAccessGuard accessGuard) {
        this.authService = authService;
        this.accessGuard = accessGuard;
    }

    /**
     * Регистрация аккаунта. Тело — {@link RegisterRequestDto}; поле
     * {@code role} необязательное (см. {@code AuthService#register}).
     *
     * <p>Коды: 200 — нейтральный ответ без токена (новая и занятая почта
     * неразличимы) либо сессия при resume того же клиентского id;
     * 400 — недопустимая роль или невалидные поля; 403 — роль специалиста
     * при выключенном флаге стенда {@code app.auth.role-registration-enabled}.
     */
    @PostMapping("register")
    public ResponseEntity<?> register(@RequestBody RegisterRequestDto request) {
        RegisterOutcome outcome = authService.register(request);
        return switch (outcome) {
            case RegisterOutcome.Session session -> ResponseEntity.ok(session.response());
            case RegisterOutcome.Accepted accepted ->
                    ResponseEntity.ok(new RegisterResponseDto(accepted.message()));
        };
    }

    /**
     * Параметры веб-регистрации специалиста: включён ли выбор роли
     * на этом стенде и какие роли предлагать.
     *
     * <p>Ответ: {@code {"enabled":true|false,"roles":[{"code":"clinician",
     * "label":"Врач"},{"code":"survey_architect","label":"Архитектор опросов"}]}}.
     * Без токена (путь публичный, см. {@code ApiAuthFilter.isPublic}):
     * страница входа спрашивает это до входа, а данных о пользователях
     * ответ не содержит.
     *
     * <p>{@code enabled=false} — форма прячет выбор роли, и регистрация
     * идёт как раньше: без поля {@code role}, то есть пациентом. Попытка
     * прислать роль специалиста при выключенном флаге — 403.
     */
    @GetMapping("registration-options")
    public RegistrationOptionsDto registrationOptions() {
        return authService.registrationOptions();
    }

    @PostMapping("login")
    public AuthResponseDto login(@RequestBody LoginRequestDto request) {
        return authService.login(request);
    }

    @PutMapping("password")
    public void changePassword(
            @RequestBody ChangePasswordRequestDto request,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireSameAccount(accountId, request.getAccountId());
        authService.changePassword(accountId, request.getCurrentPassword(), request.getNewPassword());
    }

    /**
     * Выход из приложения: удаляет текущую запись users.sessions.
     *
     * Коды: 204 — сессия отозвана; 401 — заголовка Authorization нет
     * или токен уже недействителен/просрочен (фильтр не пускает запрос
     * с недействительным токеном к защищённым путям). Повторный logout
     * тем же токеном тоже даёт 401 — сессии уже нет.
     *
     * Клиент считает logout best-effort и ошибки игнорирует: локальный
     * выход происходит в любом случае.
     */
    @PostMapping("logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@RequestAttribute("token") String token) {
        authService.logout(token);
    }

    /**
     * Выход на всех устройствах: удаляются все записи users.sessions
     * аккаунта, включая сессию, которой предъявлен запрос.
     *
     * Тело: {@code {"password":"…"}} — пароль аккаунта обязателен.
     *
     * Коды: 204 — сессии отозваны (в том числе когда отзывать было уже
     * нечего: у аккаунта ноль сессий — это не ошибка); 400 — пароля
     * в теле нет или он пустой; 401 — заголовка Authorization нет,
     * токен недействителен (фильтр не пускает запрос) **или** пароль
     * неверный — в последнем случае не меняется ничего. Повторный
     * logout-all тем же токеном после успеха даёт 401: самого токена
     * после первого вызова уже нет.
     *
     * Пароль нужен, потому что одного токена мало: разблокированный
     * чужой телефон с живой сессией не должен уметь выкинуть владельца
     * из аккаунта на всех устройствах.
     */
    @PostMapping("logout-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logoutAll(
            @RequestAttribute("accountId") UUID accountId,
            @RequestBody(required = false) ConfirmPasswordRequestDto request
    ) {
        authService.logoutAll(accountId, passwordOf(request));
    }

    /**
     * Удаление аккаунта: тело {@code {"password":"…"}}, пароль
     * обязателен — 400 без него и 401 при неверном, и тогда в БД не
     * меняется ничего. 403 — попытка удалить чужой аккаунт
     * (accountId из пути не совпал с владельцем токена); 204 — удалено.
     */
    @DeleteMapping("account/{accountId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAccount(
            @PathVariable UUID accountId,
            @RequestAttribute("accountId") UUID tokenAccountId,
            @RequestBody(required = false) ConfirmPasswordRequestDto request
    ) {
        accessGuard.requireSameAccount(tokenAccountId, accountId);
        authService.deleteAccount(accountId, passwordOf(request));
    }

    /**
     * Пароль из необязательного тела: без тела — {@code null}, и сервис
     * отвечает 400. Отсутствие тела не должно превращаться в 415/500.
     */
    private static String passwordOf(ConfirmPasswordRequestDto request) {
        return request == null ? null : request.getPassword();
    }
}
