package org.backend.repository;

import org.backend.model.SurveyTemplate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface SurveyTemplateRepository extends JpaRepository<SurveyTemplate, UUID> {
}
