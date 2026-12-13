package org.backend.dto;

import lombok.Data;
import org.backend.model.Message;
import org.backend.model.enums.MessageSender;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Одно сообщение диалога (helper.messages).
 * Раньше DTO описывал пару «вопрос + ответ»; в БД это две строки,
 * поэтому представление стало по-сообщенческим.
 */
@Data
public class MessageDto {
    private UUID id;
    private UUID conversationId;
    private MessageSender sender;
    private String text;
    private OffsetDateTime timeCreation;

    public static MessageDto fromEntity(Message message) {
        MessageDto dto = new MessageDto();
        dto.setId(message.getId());
        if (message.getConversation() != null) {
            dto.setConversationId(message.getConversation().getId());
        }
        dto.setSender(message.getSender());
        dto.setText(message.getText());
        dto.setTimeCreation(message.getTimeCreation());
        return dto;
    }
}
