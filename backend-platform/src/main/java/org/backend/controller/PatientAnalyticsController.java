package org.backend.controller;

import org.backend.dto.PatientAiAnalysisDto;
import org.backend.service.SurveyAiAnalysisService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Общий ИИ-разбор пациента по <b>всем</b> его опросам: кабинетная витрина
 * {@code /api/analytics/patients/**}.
 *
 * <h2>Почему отдельный префикс, а не параметр прежнего эндпоинта</h2>
 *
 * <p>Прежний разбор адресован опросу
 * ({@code POST /api/analytics/surveys/{templateId}/ai-analysis}), и в нём
 * пациент — необязательный параметр сужения. Здесь адрес — сам пациент:
 * шаблона нет вовсе, потому что разбираются все опросы сразу. Второй формы у
 * одного пути («с шаблоном и без») в контракте быть не должно — клиент не
 * понял бы, что именно он получит. Прежний путь остаётся для обратной
 * совместимости; кнопка в вебе теперь зовёт этот.
 *
 * <h2>Коды ответов</h2>
 *
 * <ul>
 *   <li>{@code 401} — нет/просрочен токен ({@code ApiAuthFilter});</li>
 *   <li>{@code 403} «Нет доступа: у аккаунта нет роли врача» — у аккаунта нет
 *       ни роли кабинета, ни {@code superadmin};</li>
 *   <li>{@code 403} «Чужой пациент» — пациент есть, но подтверждённой связи
 *       с этим врачом нет ({@code SurveyAccessGuard.requirePatientAccess});</li>
 *   <li>{@code 404} «Пациент не найден» — такого {@code users.users.id} нет;</li>
 *   <li>{@code 429} — превышен лимит платных вызовов модели;</li>
 *   <li>{@code 503} «GigaChat не настроен» — LLM недоступна.</li>
 * </ul>
 *
 * <p>Ноль ответов — не ошибка: {@code 200} с
 * {@code summary: "Пока нет ответов этого пациента"}, {@code surveysCount: 0}
 * и {@code from}/{@code to} = {@code null}, без вызова модели.
 *
 * <p>Проверки доступа живут в сервисе (defense in depth: новый вызов сервиса не
 * должен становиться доступным в обход контроллера), контроллер только
 * связывает путь и параметры.
 */
@RestController
@RequestMapping("api/analytics/patients")
public class PatientAnalyticsController {

    private final SurveyAiAnalysisService aiAnalysisService;

    public PatientAnalyticsController(SurveyAiAnalysisService aiAnalysisService) {
        this.aiAnalysisService = aiAnalysisService;
    }

    /**
     * ИИ-разбор пациента по всем опросам: данные для анализа
     * ({@code dataSufficiency} — оценка 0–100 и причины), общая картина
     * ({@code overview}), факты ({@code facts}), предположения
     * ({@code hypotheses}), ограничения ({@code caveats}), источники
     * ({@code sources}), markdown и объём разобранного ({@code surveysCount},
     * {@code from}, {@code to}).
     *
     * <p>Прежние поля ({@code summary}, {@code dynamics}, {@code patterns},
     * {@code correlations}) сохранены: {@code summary = overview},
     * {@code patterns = facts}, {@code correlations = hypotheses}. Источники
     * собирает сервер — модель их не заполняет.
     *
     * <p>Результат кэшируется на 10 минут по паре «пациент + сегодняшний
     * день»: повторное открытие экрана не тратит платный вызов модели.
     *
     * @param patientId {@code users.users.id} из пути;
     * @param accountId аккаунт из токена ({@code ApiAuthFilter})
     * @throws org.backend.exception.ApiException 403 — нет роли кабинета или
     *                                            пациент чужой,
     *                                            404 — пациента нет
     */
    @PostMapping("{patientId}/ai-analysis")
    public PatientAiAnalysisDto aiAnalysis(
            @PathVariable UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return aiAnalysisService.analysePatientAllSurveys(accountId, patientId);
    }
}
