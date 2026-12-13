package org.backend.repository;

import org.backend.model.SurveyTemplateVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface SurveyTemplateVersionRepository extends JpaRepository<SurveyTemplateVersion, UUID> {

    /** Последняя версия шаблона в заданном статусе (для создания прохождения — 'published'). */
    Optional<SurveyTemplateVersion> findFirstBySurveyTemplateIdAndStatusOrderByVersionNumberDesc(
            UUID surveyTemplateId,
            String status
    );
}
