package org.backend.dto;

import java.util.UUID;

/**
 * Карточка опроса в библиотеке врача: поиск
 * (`GET /api/clinician/surveys/search`), избранное
 * (`GET /api/clinician/favorites`) и ответ на ввод кода
 * (`POST /api/clinician/surveys/redeem-code`).
 *
 * Врачу доступны опубликованные опросы: публичные — любые, закрытые — свои
 * и те, к которым он получил доступ кодом (grant). Поэтому
 * {@code codeRequired} здесь всегда {@code false} — поле осталось, чтобы
 * карточка пациента и карточка врача описывались одинаково, и чтобы UI не
 * заводил два разных типа.
 *
 * @param id                     surveys.survey_templates.id;
 * @param publicId               публичный 6-значный ID (продиктовать пациенту);
 * @param category               подпись категории или её код;
 * @param authorName             имя создателя, «HealthDiary» если владельца нет;
 * @param accessLevel            public | closed;
 * @param codeRequired           нужен код доступа (для доступной библиотеки — нет);
 * @param favorite               опрос в избранном этого врача;
 * @param respondentCode         patient | clinician | mixed — кто заполняет;
 * @param questions              число вопросов действующей версии;
 * @param publishedVersionNumber номер действующей опубликованной версии.
 */
public record ClinicianLibrarySurveyDto(
        UUID id,
        int publicId,
        String title,
        String description,
        String category,
        String authorName,
        String accessLevel,
        boolean codeRequired,
        boolean favorite,
        String respondentCode,
        int questions,
        int publishedVersionNumber
) {
}
