package org.backend.service;

import org.backend.dto.MessageDto;
import org.backend.model.Conversation;
import org.backend.model.Message;
import org.backend.model.User;
import org.backend.model.enums.MessageSender;
import org.backend.repository.ConversationRepository;
import org.backend.repository.MessageRepository;
import org.backend.repository.UserRepository;
import org.backend.security.CryptoService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class MessageService {

    private final MessageRepository messageRepository;
    private final ConversationRepository conversationRepository;
    private final UserRepository userRepository;
    private final CryptoService crypto;

    public MessageService(
            MessageRepository messageRepository,
            ConversationRepository conversationRepository,
            UserRepository userRepository,
            CryptoService crypto
    ) {
        this.messageRepository = messageRepository;
        this.conversationRepository = conversationRepository;
        this.userRepository = userRepository;
        this.crypto = crypto;
    }

    /**
     * Пишет пару «вопрос пользователя + ответ ассистента».
     * В helper.messages одна строка = одно сообщение, поэтому это
     * два INSERT в один и тот же диалог (создаём, если его нет).
     * Текст шифруется перед записью.
     */
    @Transactional
    public void savePairMessage(UUID userId, String userMessage, String response) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new RuntimeException("Пользователь не найден"));

        Conversation conversation = getOrCreateConversation(user);

        saveMessage(conversation, user, userMessage, MessageSender.USER);
        saveMessage(conversation, user, response, MessageSender.ASSISTANT);
    }

    /**
     * Последние сообщения пользователя, новые сверху.
     * Текст расшифровывается при чтении.
     */
    @Transactional
    public List<MessageDto> loadNearHistory(UUID userId) {
        List<Message> messages = messageRepository.findTop30ByUserIdOrderByTimeCreationDesc(userId);

        return messages.stream()
                .map(this::toDto)
                .toList();
    }

    private MessageDto toDto(Message message) {
        MessageDto dto = new MessageDto();
        dto.setId(message.getId());
        if (message.getConversation() != null) {
            dto.setConversationId(message.getConversation().getId());
        }
        dto.setSender(message.getSender());
        dto.setText(crypto.decrypt(message.getText()));
        dto.setTimeCreation(message.getTimeCreation());
        return dto;
    }

    private void saveMessage(Conversation conversation, User user, String text, MessageSender sender) {
        Message message = new Message();
        message.setConversation(conversation);
        message.setUser(user);
        message.setText(crypto.encrypt(text));
        message.setSender(sender);
        messageRepository.save(message);
    }

    /** Последний незакрытый диалог пользователя или новый. */
    private Conversation getOrCreateConversation(User user) {
        return conversationRepository.findFirstByPatientIdOrderByCreatedAtDesc(user.getId())
                .filter(conversation -> conversation.getClosedAt() == null)
                .orElseGet(() -> {
                    Conversation conversation = new Conversation();
                    conversation.setPatient(user);
                    return conversationRepository.save(conversation);
                });
    }
}
