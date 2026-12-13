package org.backend.model;

import jakarta.persistence.*;
import lombok.Data;
import org.backend.model.enums.MessageSender;
import org.hibernate.annotations.CreationTimestamp;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * helper.messages — одна строка на одно сообщение диалога.
 * Пара «вопрос пользователя + ответ ассистента» — это две строки
 * с одним conversation_id.
 */
@Entity
@Table(name = "messages", schema = "helper")
@Data
public class Message {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "conversation_id", nullable = false)
    private Conversation conversation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "text", nullable = false)
    private String text;

    @Enumerated(EnumType.STRING)
    @Column(name = "sender", nullable = false)
    private MessageSender sender;

    @CreationTimestamp
    @Column(name = "time_creation", nullable = false)
    private OffsetDateTime timeCreation;
}
