package org.backend.repository;

import org.backend.model.SurveyTemplateQuestion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface SurveyTemplateQuestionRepository extends JpaRepository<SurveyTemplateQuestion, UUID> {
    List<SurveyTemplateQuestion> findByTemplateVersionIdOrderByOrderNumber(UUID templateVersionId);
}
