package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Прохождение с ответами для кабинета врача
 * (GET /api/clinician/instances/{instanceId}).
 *
 * Ответы уже расшифрованы CryptoService; options — подписи вариантов
 * из снапшота версии/шаблона, в порядке order_number.
 *
 * @param repeatType тип прохождения (миграция 35): {@code full} — полный
 *                   набор вопросов, {@code focused} — короткое прохождение по
 *                   «слабым» вопросам адаптивного режима. Поле аддитивное
 *                   (в конце записи), старые клиенты его не читают.
 */
public record ClinicianInstanceDto(
        UUID id,
        String title,
        String date,
        String status,
        String statusCode,
        List<Question> questions,
        String repeatType
) {

    /**
     * @param surveyInstanceQuestionId surveys.survey_instance_questions.id —
     *                                 по нему врач сохраняет ответ;
     * @param answer                   расшифрованный последний ответ или null;
     * @param answeredAt               когда ответ был сохранён;
     * @param source                   кто сохранил последний ответ:
     *                                 {@code "patient"} | {@code "clinician"} |
     *                                 {@code null} (неизвестно);
     * @param authorAccountId          users.accounts.id автора последнего
     *                                 ответа или null (неизвестно).
     */
    public record Question(
            UUID surveyInstanceQuestionId,
            String text,
            String type,
            List<String> options,
            String answer,
            OffsetDateTime answeredAt,
            String source,
            UUID authorAccountId
    ) {
    }
}
