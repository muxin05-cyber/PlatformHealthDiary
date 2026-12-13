package org.backend.dto;

import lombok.Data;
import org.backend.model.Answer;

import java.time.OffsetDateTime;
import java.util.UUID;

@Data
public class AnswerDto {

    /**
     * Ключ идемпотентности мобильного клиента: сохраняется в
     * {@code surveys.answers.client_id} (уникальный индекс) и проверяется
     * через {@code AnswerRepository.existsByClientId} — повтор с тем же
     * ключом не создаёт второй ответ.
     */
    private String clientId;

    /** Устарело: текст вопроса теперь хранится в снапшоте survey_instance_questions. */
    private String questionText;

    /** Текстовое значение ответа (surveys.answers.value_text при answer_kind = 'text'). */
    private String answerValue;

    private UUID surveyInstanceQuestionId;

    private OffsetDateTime answeredAt;

    /** text | number | boolean | date | json | single_choice | multiple_choice */
    private String answerKind;

    /**
     * Кто сохранил ответ: {@code patient} | {@code clinician}; {@code null} —
     * неизвестно (старые строки). Аддитивное поле чтения (surveys.answers.source).
     */
    private String source;

    /**
     * users.accounts.id аккаунта, сохранившего ответ (пациент или врач);
     * {@code null} — неизвестно. Аддитивное поле чтения
     * (surveys.answers.author_account_id).
     */
    private UUID authorAccountId;

    public static AnswerDto fromEntity(Answer answer) {
        AnswerDto answerDto = new AnswerDto();
        if (answer.getInstanceQuestion() != null) {
            answerDto.setSurveyInstanceQuestionId(answer.getInstanceQuestion().getId());
        }
        answerDto.setClientId(answer.getClientId());
        answerDto.setAnswerValue(answer.getValueText());
        answerDto.setAnsweredAt(answer.getAnsweredAt());
        answerDto.setAnswerKind(answer.getAnswerKind());
        answerDto.setSource(answer.getSource());
        answerDto.setAuthorAccountId(answer.getAuthorAccountId());
        return answerDto;
    }
}
