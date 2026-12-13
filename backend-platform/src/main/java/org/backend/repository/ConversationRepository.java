package org.backend.repository;

import org.backend.model.Conversation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ConversationRepository extends JpaRepository<Conversation, UUID> {
    Optional<Conversation> findFirstByPatientIdOrderByCreatedAtDesc(UUID patientId);
}
