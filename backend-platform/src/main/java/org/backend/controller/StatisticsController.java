package org.backend.controller;

import org.backend.dto.CategoryStatsDto;
import org.backend.dto.DayStatsDto;
import org.backend.dto.StatisticsHistoryItemDto;
import org.backend.exception.ApiErrors;
import org.backend.service.PatientResolver;
import org.backend.service.StatisticsService;
import org.backend.service.SurveyAccessGuard;
import org.backend.util.DateParams;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * Статистика пациента.
 *
 * Пациент всегда определяется по токену. Параметр {@code userId}
 * в категориях оставлен для обратной совместимости со старым
 * клиентом: если он передан, он обязан совпадать с токеном,
 * иначе 403. Новый клиент его не передаёт.
 */
@RestController
@RequestMapping("api/statistics")
public class StatisticsController {

    /**
     * Максимум дней в одном запросе календаря (включительно).
     * Месяц — 31 день, с запасом на «хвост» предыдущего; больше
     * сервер считать не готов: календарь рисует месяц.
     */
    public static final int MAX_DAYS_RANGE = 62;

    private final StatisticsService statisticsService;
    private final PatientResolver patientResolver;
    private final SurveyAccessGuard accessGuard;

    public StatisticsController(
            StatisticsService statisticsService,
            PatientResolver patientResolver,
            SurveyAccessGuard accessGuard
    ) {
        this.statisticsService = statisticsService;
        this.patientResolver = patientResolver;
        this.accessGuard = accessGuard;
    }

    @GetMapping("/categories")
    public List<CategoryStatsDto> getCategoriesStats(
            @RequestParam(required = false) UUID userId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        accessGuard.requireSameAccount(accountId, userId);

        return statisticsService.getCategoriesStats(
                patientResolver.resolvePatientId(accountId)
        );
    }

    /**
     * Состояние каждого дня диапазона — для календаря месяца.
     *
     * Даты — ISO (`yyyy-MM-dd`). Битая дата и перевёрнутый диапазон —
     * 400: молча подставлять «сегодня» в медицинской статистике
     * нельзя, пациент увидел бы чужие по смыслу числа.
     */
    @GetMapping("/days")
    public List<DayStatsDto> getDaysStats(
            @RequestParam String from,
            @RequestParam String to,
            @RequestAttribute("accountId") UUID accountId
    ) {
        LocalDate fromDate = DateParams.parseRequired(from, "from");
        LocalDate toDate = DateParams.parseRequired(to, "to");

        if (fromDate.isAfter(toDate)) {
            throw ApiErrors.badRequest("Дата начала позже даты окончания");
        }

        long days = ChronoUnit.DAYS.between(fromDate, toDate) + 1;

        if (days > MAX_DAYS_RANGE) {
            throw ApiErrors.badRequest("Диапазон больше " + MAX_DAYS_RANGE + " дней");
        }

        return statisticsService.getDaysStats(
                patientResolver.resolvePatientId(accountId),
                fromDate,
                toDate
        );
    }

    /**
     * История завершённых прохождений, новые сверху.
     *
     * Здесь только неактуальные опросы: удалённые пациентом (флаг
     * {@code removed}) и с истёкшим сроком назначения (флаг
     * {@code expired}). Действующие опросы в историю не попадают — они
     * видны в «Моих опросах»; прохождения без назначения («на приёме»,
     * публичный/старый сценарий) тоже не включаются. Пациент
     * определяется только по токену: легаси-параметра {@code userId} у
     * этого эндпоинта нет, поэтому и сверять нечего — но проверка
     * аутентификации та же ({@code ApiAuthFilter}: без токена 401), как у
     * остальных путей {@code /api/statistics/**}. Отдельной роли не нужно:
     * это свои данные пациента.
     *
     * @param limit размер ленты; по умолчанию
     *              {@value StatisticsService#HISTORY_DEFAULT_LIMIT},
     *              не больше {@value StatisticsService#HISTORY_MAX_LIMIT}
     */
    @GetMapping("/history")
    public List<StatisticsHistoryItemDto> getHistory(
            @RequestParam(required = false) Integer limit,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return statisticsService.getHistory(
                patientResolver.resolvePatientId(accountId),
                limit
        );
    }
}
