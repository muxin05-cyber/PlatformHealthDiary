package org.backend.dto;

import java.util.UUID;

/**
 * Опубликованный опрос врача для кабинета (GET /api/clinician/surveys).
 *
 * Нужен двум действиям: «Назначить опрос» (любой опубликованный) и
 * «Заполнить на приёме» (respondentCode = clinician | mixed). Существующий
 * GET /api/constructor/surveys этот разрез не отдаёт, поэтому список
 * отдельный — формат старых ответов не меняется.
 *
 * @param id                     surveys.survey_templates.id;
 * @param title                  название;
 * @param respondentCode         patient | clinician | mixed;
 * @param questions              число вопросов действующей версии;
 * @param publishedVersionNumber номер опубликованной версии.
 */
public record ClinicianSurveyDto(
        UUID id,
        String title,
        String respondentCode,
        int questions,
        int publishedVersionNumber
) {
}
