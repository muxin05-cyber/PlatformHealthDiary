package org.backend.controller;

import org.backend.dto.NotificationsDto;
import org.backend.service.PatientNotificationService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Лента уведомлений пациента.
 *
 * <p>Только «свой пациент»: аккаунт берётся из токена
 * ({@code ApiAuthFilter} → атрибут {@code accountId}), а строки
 * {@code users.users} находятся через {@link PatientNotificationService} и
 * {@code PatientResolver}. Параметра {@code patientId} в контракте нет
 * намеренно — подставить чужого пациента нечем. Чужое уведомление по
 * идентификатору путь не отдаёт: {@code POST /api/notifications/{id}/read}
 * отвечает {@code 404}, тем же кодом, что и несуществующее, — перечислять
 * чужие идентификаторы по коду ответа нельзя.
 *
 * <p>Маршрут лежит вне {@code /api/constructor/**} и вне кабинетных префиксов:
 * он одинаков для web и mobile и не требует роли (пациент её не имеет).
 * {@code DELETE} с телом конструктора ({@code ConstructorBodySizeFilter})
 * эти запросы не касается.
 */
@RestController
@RequestMapping("api/notifications")
public class NotificationController {

    private final PatientNotificationService notifications;

    public NotificationController(PatientNotificationService notifications) {
        this.notifications = notifications;
    }

    /**
     * Лента пациента, новые сверху.
     *
     * @param limit      размер страницы, 1–100 (по умолчанию 20; вне границ
     *                   приводится к ближайшей);
     * @param unreadOnly только непрочитанные ({@code true|false}, по
     *                   умолчанию {@code false});
     * @param accountId  аккаунт из токена
     */
    @GetMapping
    public NotificationsDto list(
            @RequestParam(required = false) Integer limit,
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return notifications.list(accountId, limit, unreadOnly);
    }

    /** Отметить уведомление прочитанным; идемпотентно, чужое — 404. */
    @PostMapping("{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markRead(
            @PathVariable long id,
            @RequestAttribute("accountId") UUID accountId
    ) {
        notifications.markRead(accountId, id);
    }

    /** Отметить прочитанными все уведомления пациента; идемпотентно. */
    @PostMapping("read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllRead(@RequestAttribute("accountId") UUID accountId) {
        notifications.markAllRead(accountId);
    }
}
