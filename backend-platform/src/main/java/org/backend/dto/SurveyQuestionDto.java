package org.backend.dto;

import lombok.Data;

import java.util.List;
import java.util.UUID;

/**
 * Вопрос прохождения. Текст/тип/варианты берутся из снапшотов
 * surveys.survey_instance_questions и surveys.survey_question_options.
 */
@Data
public class SurveyQuestionDto {

    private UUID surveyInstanceQuestionId;

    /** surveys.survey_template_questions.id. */
    private UUID templateQuestionId;

    /**
     * surveys.questions.id, если вопрос версии ссылается на библиотечный
     * (source_question_id). Иначе — templateQuestionId, чтобы клиент
     * всегда получал непустой идентификатор.
     */
    private UUID questionId;

    /** Код вопроса внутри версии шаблона (q.code). */
    private String questionCode;

    private String text;

    /** Подписи вариантов ответа (survey_question_options.label) по порядку. */
    private List<String> options;

    /** Код типа вопроса: surveys.survey_instance_questions.question_type_snapshot. */
    private String type;

    private int orderNumber;

    /** shown | answered | skipped | not_reached | unknown */
    private String displayStatus;
}
