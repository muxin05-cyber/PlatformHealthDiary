package org.backend.recommendation;

import org.backend.model.Question;
import org.backend.model.User;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Component
public class SimpleQuestionSelector implements QuestionSelector{


    @Override
    public List<Question> selectQuestions(List<Question> availableQuestions, User user, LocalDateTime date){
        return availableQuestions;
    }

}
