package org.backend.recommendation;

import org.backend.model.Question;
import org.backend.model.User;

import java.time.LocalDateTime;
import java.util.List;

public interface QuestionSelector {
    List<Question> selectQuestions(List<Question> availableQuestions, User user, LocalDateTime date);
}
