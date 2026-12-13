package org.backend.controller;

import org.backend.dto.SurveyUsageAnalyticsDto;
import org.backend.service.SurveyUsageAnalyticsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Аналитика использования опроса в кабинете архитектора.
 *
 * <p>Отдельный контроллер, а не новый метод {@link ConstructorSurveyController}:
 * тот занимается записью (создать, сохранить, опубликовать, раздать код), а
 * здесь только чтение отчёта. Префикс путей тот же — для клиента это часть
 * того же раздела {@code /api/constructor/surveys}; существующие методы и их
 * ответы не меняются.
 *
 * <p>Доступ проверяет {@link org.backend.service.SurveyUsageAnalyticsService}
 * (владение шаблоном), код ответа и текст — те же, что у остального
 * конструктора: 404 «Опрос не найден», 403 «Чужой опрос».
 */
@RestController
@RequestMapping("api/constructor/surveys")
public class SurveyUsageController {

    private final SurveyUsageAnalyticsService analyticsService;

    public SurveyUsageController(SurveyUsageAnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    /**
     * Сколько прохождений, кто проходит и как отвечают.
     *
     * @param templateId опрос; должен принадлежать аккаунту из токена
     * @param accountId  аккаунт из токена ({@code ApiAuthFilter})
     */
    @GetMapping("{templateId}/analytics")
    public SurveyUsageAnalyticsDto analytics(
            @PathVariable UUID templateId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return analyticsService.analytics(accountId, templateId);
    }
}
