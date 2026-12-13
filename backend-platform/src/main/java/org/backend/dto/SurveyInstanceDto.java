package org.backend.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import org.backend.model.SurveyInstance;
import org.backend.model.SurveyProgressRules;
import org.backend.model.SurveyTemplate;
import org.backend.model.SurveyTemplateVersion;
import org.backend.model.enums.Status;
import org.backend.model.enums.SurveyType;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Data
public class SurveyInstanceDto {

    private UUID id;

    /**
     * surveys.survey_instances.template_id: шаблон, по которому создано
     * прохождение. Нужен клиенту, чтобы связать прохождение с опросом из
     * «Моих опросов» точно, а не по совпадению категории и числа вопросов
     * (у опроса одна и та же категория бывает у нескольких шаблонов).
     * {@code null} — у прохождения нет шаблона (старые/битые строки):
     * дополнительное поле, поэтому старые клиенты не ломаются.
     */
    private UUID templateId;

    /**
     * Дата прохождения в формате yyyy-MM-dd.
     * Мобильный клиент ждёт именно строку-дату: DateFormats.normalizeToIso
     * строг по длине и не разбирает полный ISO-таймстамп.
     *
     * Дата считается в зоне расписания ({@code app.schedule.timezone},
     * по умолчанию Europe/Moscow), а не в UTC и не в системной зоне
     * сервера: иначе опрос в 00:30 по Москве получал бы «вчерашнюю»
     * дату и попадал не в тот день Главной.
     */
    private String date;

    /** Полное время начала (surveys.survey_instances.started_at). */
    private OffsetDateTime startedAt;

    private OffsetDateTime completedAt;

    /**
     * Статус в словаре клиента: COMPLETED | PENDING
     * (клиент умеет различать только эти два значения).
     */
    private String status;

    /**
     * Реальный статус из БД: active | partial | completed | abandoned.
     * Даёт клиенту полную картину, не ломая его двухзначный vocabulary.
     */
    private String statusCode;

    private int questionsTotal;

    private int questionsAnswered;

    /**
     * Процент прохождения, 0..100, посчитанный сервером
     * ({@link org.backend.model.SurveyProgressRules}): завершённый опрос — 100
     * независимо от числа ответов (при ветвлении часть вопросов пациенту не
     * показывается), не начатый — 0, иначе {@code questionsAnswered /
     * questionsTotal × 100}.
     *
     * <p>Поле аддитивное: старые клиенты его игнорируют и, как раньше, считают
     * долю сами. Нужно, чтобы веб и мобильное не выводили «меньше 100%» у
     * завершённого опроса с ветвлением.
     */
    private int completionPercent;

    /**
     * Тип прохождения (миграция 35): {@code full} — полный набор вопросов,
     * {@code focused} — короткий набор «слабых» вопросов адаптивного режима.
     * Поле дополнительное: старые клиенты его игнорируют, {@code null} —
     * строка без значения (читается как {@code full}).
     */
    private String repeatType;

    /** {@code true}, если прохождение короткое ({@code repeatType = focused}). */
    @JsonProperty("isFocused")
    public boolean isFocused() {
        return "focused".equalsIgnoreCase(repeatType);
    }

    private List<SurveyQuestionDto> questions;

    /**
     * Правила переходов (ветвления) опроса в терминах кодов вопросов
     * (v224). Снимок прохождения секций и рёбер не хранит, поэтому
     * правила читаются из {@code definition} версии шаблона при сборке
     * DTO; аддитивное поле — старые клиенты его игнорируют, а
     * прохождение без definition отдаёт пустой список, не 500.
     */
    private List<SurveyRuleDto> rules = List.of();

    /** Человекочитаемая категория: category_label или category_code. */
    private String category;

    /**
     * Название опроса (v192): заголовок снимка версии шаблона, иначе —
     * заголовок шаблона. Нужно мобильной «Статистике»: карточка одного
     * опроса, у которого несколько прохождений, должна называться
     * названием опроса, а не категорией — в одной категории бывает
     * несколько шаблонов. Поле дополнительное: старые клиенты его
     * игнорируют, {@code null} — у прохождения нет шаблона.
     */
    private String title;

    /**
     * TODO(api-v2): в БД нет разреза daily/weekly/monthly; реальную
     * периодичность даст слой назначений (survey_assignments/schedules).
     */
    private SurveyType surveyType = SurveyType.daily;

    /**
     * @param zone зона расписания: дата прохождения считается в ней.
     *             {@code null} запрещён — зону разрешает сервис
     *             ({@link org.backend.time.ScheduleTime#zoneOrDefault}),
     *             а не DTO: системная зона сервера на проде обычно UTC,
     *             и ночное прохождение получало бы вчерашнюю дату.
     */
    public static SurveyInstanceDto fromEntity(
            SurveyInstance surveyInstance,
            List<SurveyQuestionDto> questions,
            ZoneId zone
    ) {
        if (zone == null) {
            throw new IllegalArgumentException(
                    "Зона расписания не задана: дата прохождения считается в зоне назначения"
            );
        }

        SurveyInstanceDto dto = new SurveyInstanceDto();
        dto.setId(surveyInstance.getId());
        dto.setTemplateId(surveyInstance.getSurveyTemplate() != null
                ? surveyInstance.getSurveyTemplate().getId()
                : null);

        OffsetDateTime startedAt = surveyInstance.getStartedAt();
        if (startedAt != null) {
            dto.setDate(startedAt.atZoneSameInstant(zone).toLocalDate().toString());
        }

        dto.setStartedAt(startedAt);
        dto.setCompletedAt(surveyInstance.getCompletedAt());
        dto.setStatus(toClientStatus(surveyInstance.getStatus()));
        dto.setStatusCode(surveyInstance.getStatus() != null
                ? surveyInstance.getStatus().name()
                : null);
        dto.setQuestionsTotal(surveyInstance.getQuestionsTotal());
        dto.setQuestionsAnswered(surveyInstance.getQuestionsAnswered());
        dto.setCompletionPercent(SurveyProgressRules.percent(
                surveyInstance.getStatus(),
                surveyInstance.getQuestionsAnswered(),
                surveyInstance.getQuestionsTotal()
        ));
        dto.setRepeatType(surveyInstance.getRepeatType() == null
                ? "full"
                : surveyInstance.getRepeatType());
        dto.setQuestions(questions);
        dto.setCategory(resolveCategory(surveyInstance));
        dto.setTitle(resolveTitle(surveyInstance));
        return dto;
    }

    private static String toClientStatus(Status status) {
        return status == Status.completed ? "COMPLETED" : "PENDING";
    }

    /**
     * Категория прохождения — из снимка версии шаблона
     * ({@code survey_template_versions.category_label/category_code}), а не
     * из изменяемого {@code survey_templates}: правка черновика (новое
     * название или категория) не должна переписывать историю уже
     * пройденных опросов. Строки без версии (до снапшотов) читаются из
     * шаблона, как раньше.
     */
    private static String resolveCategory(SurveyInstance surveyInstance) {
        SurveyTemplateVersion version = surveyInstance.getTemplateVersion();

        if (version != null) {
            return categoryOf(version.getCategoryLabel(), version.getCategoryCode());
        }

        SurveyTemplate template = surveyInstance.getSurveyTemplate();

        if (template == null) {
            return "other";
        }

        return categoryOf(template.getCategoryLabel(), template.getCategoryCode());
    }

    private static String categoryOf(String label, String code) {
        if (label != null && !label.isBlank()) {
            return label;
        }

        return code != null && !code.isBlank() ? code : "other";
    }

    /**
     * Название прохождения — как и категория, из снимка версии шаблона:
     * переименование черновика не должно переписывать историю уже
     * пройденных опросов. Прохождения без версии (до снапшотов) читаются
     * из шаблона; если названия нет нигде — {@code null}, и клиент
     * покажет категорию (дополнительное поле, обязательным не стало).
     */
    private static String resolveTitle(SurveyInstance surveyInstance) {
        SurveyTemplateVersion version = surveyInstance.getTemplateVersion();

        if (version != null && version.getTitle() != null
                && !version.getTitle().isBlank()) {
            return version.getTitle();
        }

        SurveyTemplate template = surveyInstance.getSurveyTemplate();

        if (template != null && template.getTitle() != null
                && !template.getTitle().isBlank()) {
            return template.getTitle();
        }

        return null;
    }
}
