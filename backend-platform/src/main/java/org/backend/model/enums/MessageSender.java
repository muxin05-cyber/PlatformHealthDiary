package org.backend.model.enums;

/**
 * Значения колонки helper.messages.sender.
 * Должны точно совпадать с CHECK-ограничением БД: USER | ASSISTANT.
 */
public enum MessageSender {
    USER,
    ASSISTANT
}
