package org.backend.repository;

import org.backend.model.Message;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MessageRepository extends JpaRepository<Message, UUID> {

    /** Последние 30 сообщений пользователя (новые сверху) — для истории Советчика. */
    List<Message> findTop30ByUserIdOrderByTimeCreationDesc(UUID userId);

    List<Message> findByConversationIdOrderByTimeCreationAsc(UUID conversationId);
}
