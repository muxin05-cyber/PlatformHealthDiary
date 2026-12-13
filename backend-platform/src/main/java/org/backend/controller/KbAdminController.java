package org.backend.controller;

import org.backend.dto.KbAdminDocumentDetailDto;
import org.backend.dto.KbAdminDocumentDto;
import org.backend.dto.KbAdminRejectRequestDto;
import org.backend.dto.KbAdminStatsDto;
import org.backend.service.KbAdminService;
import org.backend.service.SurveyAccessGuard;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Административная очередь проверки документов базы знаний.
 *
 * Эндпоинты аддитивны к {@code /api/kb/**} и живут под {@code /api/admin/kb}:
 * владелец опроса видит только свои документы, администратору нужен полный
 * список для проверки прав на источник. Каждый вызов начинается с проверки
 * роли {@code admin} ({@code users.account_roles}) через
 * {@link SurveyAccessGuard#requireAdmin} — без неё 403 «Нет доступа: …только
 * администратор», тот же текст и метод, что у подтверждения прав в
 * {@code KbDocumentService}.
 */
@RestController
@RequestMapping("api/admin/kb")
public class KbAdminController {

    private final SurveyAccessGuard accessGuard;
    private final KbAdminService admin;

    public KbAdminController(SurveyAccessGuard accessGuard, KbAdminService admin) {
        this.accessGuard = accessGuard;
        this.admin = admin;
    }

    /** Все документы по всем опросам для проверки. */
    @GetMapping("documents")
    public List<KbAdminDocumentDto> documents(@RequestAttribute("accountId") UUID accountId) {
        accessGuard.requireAdmin(accountId);
        return admin.list();
    }

    /** Документ с чанками и метаданными; несуществующий — 404. */
    @GetMapping("documents/{documentId}")
    public KbAdminDocumentDetailDto document(
            @RequestAttribute("accountId") UUID accountId,
            @PathVariable UUID documentId
    ) {
        accessGuard.requireAdmin(accountId);
        return admin.find(documentId);
    }

    /** Одобрить: {@code rights_status = permitted} — документ попадает в выдачу. */
    @PostMapping("documents/{documentId}/approve")
    public KbAdminDocumentDto approve(
            @RequestAttribute("accountId") UUID accountId,
            @PathVariable UUID documentId
    ) {
        accessGuard.requireAdmin(accountId);
        return admin.approve(documentId);
    }

    /**
     * Вернуть: {@code rights_status = restricted} — документ выпадает из выдачи.
     * {@code reason} не обязателен и только логируется (таблицы для причины нет).
     */
    @PostMapping("documents/{documentId}/reject")
    public KbAdminDocumentDto reject(
            @RequestAttribute("accountId") UUID accountId,
            @PathVariable UUID documentId,
            @RequestBody(required = false) KbAdminRejectRequestDto request
    ) {
        accessGuard.requireAdmin(accountId);
        return admin.reject(documentId, request == null ? null : request.reason());
    }

    /** Счётчики для дашборда: всего, по правам, по статусу разбора. */
    @GetMapping("stats")
    public KbAdminStatsDto stats(@RequestAttribute("accountId") UUID accountId) {
        accessGuard.requireAdmin(accountId);
        return admin.stats();
    }
}
