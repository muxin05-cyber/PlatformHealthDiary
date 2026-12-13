package org.backend.dto;

import lombok.Data;

/**
 * Запрос к Советчику.
 * userMessage — вопрос (или готовый пресет с контекстом),
 * chatHistory — последние сообщения диалога, собранные клиентом.
 */
@Data
public class HelperRequestDto {
    private String userMessage;
    private String chatHistory;
}
