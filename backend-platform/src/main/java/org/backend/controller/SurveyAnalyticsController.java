package org.backend.controller;

import org.backend.dto.QuestionDynamicsDto;
import org.backend.dto.SurveyAiAnalysisDto;
import org.backend.service.SurveyAiAnalysisService;
import org.backend.service.SurveyUsageDynamicsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Витрины аналитики опроса для веб-кабинета: динамика ответов по вопросу и
 * ИИ-разбор опроса.
 *
 * <h2>Почему отдельный префикс {@code /api/analytics}</h2>
 *
 * «Аналитика использования» ({@code /api/constructor/surveys/{id}/analytics})
 * закрыта владением шаблона — это экран автора опроса. Новые витрины —
 * кабинетные: доступ даёт роль (clinician / survey_architect / admin или
 * superadmin), а данные агрегированные. Смешивать две политики в одном
 * префиксе значило бы, что клиент не понимает, какой код ответа ждать.
 *
 * <h2>Доступ и коды ответов</h2>
 *
 * <ul>
 *   <li>{@code 401} — нет/просрочен токен ({@code ApiAuthFilter}), как у
 *       всего API;</li>
 *   <li>{@code 403} «Нет доступа: у аккаунта нет роли врача» — у аккаунта
 *       нет ни роли кабинета, ни {@code superadmin};</li>
 *   <li>{@code 403} «Чужой пациент» / {@code 404} «Пациент не найден» —
 *       ИИ-разбор по пациенту, которого нет ни в «моих пациентах», ни в
 *       назначениях/прохождениях этого врача;</li>
 *   <li>{@code 404} «Опрос не найден» / «Вопрос не найден»;</li>
 *   <li>{@code 400} — {@code days} вне 7…90;</li>
 *   <li>{@code 503} — LLM не настроена (нет {@code GIGACHAT_AUTH_KEY}) или
 *       недоступна.</li>
 * </ul>
 *
 * <p>Проверки живут в сервисах (defense in depth: новый вызов сервиса не
 * должен становиться доступным в обход контроллера), контроллер только
 * связывает путь и параметры.
 *
 * <p><b>Общий разбор пациента по всем опросам</b> живёт в другом префиксе —
 * {@code /api/analytics/patients/{patientId}/ai-analysis}
 * ({@link PatientAnalyticsController}): там адрес — пациент, шаблона нет вовсе,
 * и смешивать это с путём опроса значило бы отвечать на два разных вопроса
 * одним адресом.
 */
@RestController
@RequestMapping("api/analytics/surveys")
public class SurveyAnalyticsController {

    private final SurveyUsageDynamicsService dynamicsService;
    private final SurveyAiAnalysisService aiAnalysisService;

    public SurveyAnalyticsController(
            SurveyUsageDynamicsService dynamicsService,
            SurveyAiAnalysisService aiAnalysisService
    ) {
        this.dynamicsService = dynamicsService;
        this.aiAnalysisService = aiAnalysisService;
    }

    /**
     * Динамика ответов на вопрос — данные для графика.
     *
     * <p>{@code questionCode} принимает и код вопроса из конструктора
     * ({@code Q3}), и UUID вопроса из последней опубликованной версии
     * ({@code template_question_id}), и UUID вопроса прохождения
     * ({@code surveys.survey_instance_questions.id}): часть экранов
     * веб-аналитики знает только идентификаторы. Порядок поиска — код →
     * вопрос версии → вопрос прохождения; {@code 404} «Вопрос не найден»
     * только если не нашлось ни одного варианта.
     *
     * @param templateId   опрос;
     * @param questionCode код вопроса, UUID вопроса версии или UUID вопроса
     *                     прохождения;
     * @param days         окно 7…90; по умолчанию 30;
     * @param accountId    аккаунт из токена ({@code ApiAuthFilter})
     */
    @GetMapping("{templateId}/questions/{questionCode}/dynamics")
    public QuestionDynamicsDto dynamics(
            @PathVariable UUID templateId,
            @PathVariable String questionCode,
            @RequestParam(required = false) Integer days,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return dynamicsService.dynamics(accountId, templateId, questionCode, days);
    }

    /**
     * ИИ-разбор опроса: сводка, динамика, закономерности, ограничения.
     *
     * <h2>Два режима</h2>
     *
     * <ul>
     *   <li><b>без {@code patientId}</b> — прежний общий разбор по всем
     *       респондентам опроса (обезличенные агрегаты);</li>
     *   <li><b>с {@code patientId}</b> — разбор <b>одного пациента</b>: его
     *       прохождения этого шаблона, его ответы, его динамика по дням,
     *       совпадения между его вопросами и связь с его заболеваниями. Плюс
     *       профиль пациента (возраст, заболевания, факт аллергий, город) —
     *       врач смотрит своего пациента; ФИО, почты и телефона в промпте нет.
     *       Пациент обязан быть доступен врачу, иначе {@code 403}
     *       «Чужой пациент» ({@code 404}, если такого пациента нет).</li>
     * </ul>
     *
     * <p>Ответ кэшируется на 10 минут по тройке «опрос + пациент + день»,
     * поэтому повторное открытие экрана не тратит платный вызов модели.
     *
     * @param templateId опрос;
     * @param patientId  {@code users.users.id} — разбор по пациенту; не передан
     *                   — разбор по всем пациентам;
     * @param accountId  аккаунт из токена ({@code ApiAuthFilter})
     */
    @PostMapping("{templateId}/ai-analysis")
    public SurveyAiAnalysisDto aiAnalysis(
            @PathVariable UUID templateId,
            @RequestParam(required = false) UUID patientId,
            @RequestAttribute("accountId") UUID accountId
    ) {
        return aiAnalysisService.analyse(accountId, templateId, patientId);
    }
}
