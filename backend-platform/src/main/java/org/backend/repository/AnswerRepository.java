package org.backend.repository;

import org.backend.model.Answer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AnswerRepository extends JpaRepository<Answer, UUID> {

    /** Идемпотентность отправки: тот же clientId не создаёт второй ответ. */
    boolean existsByClientId(String clientId);
}
