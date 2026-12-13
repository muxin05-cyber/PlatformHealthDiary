package org.backend.repository;

import org.backend.model.enums.AccessLevel;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Карточка опроса — одна строка {@code surveys.v_survey_card} (миграция 27).
 *
 * Раньше эти же поля собирал каждый сервис своим запросом:
 * «шаблон + JOIN LATERAL последней published-версии + число вопросов».
 * Теперь состав карточки один — во вьюхе и в {@link SurveyCardRepository},
 * а сервис получает готовую запись и только решает, что с ней делать
 * (доступ, поиск, порядок).
 *
 * @param templateId         {@code surveys.survey_templates.id};
 * @param publicId           публичный 6-значный ID опроса;
 * @param title              название шаблона;
 * @param description        описание шаблона;
 * @param category           {@code coalesce(category_label, category_code)} — как в копиях;
 * @param accessLevel        {@code public | closed} — код из БД;
 * @param createdByAccountId создатель шаблона (может быть {@code null} у импорта);
 * @param archived           шаблон в архиве — фильтрует потребитель;
 * @param versionId          id последней опубликованной версии; {@code null} — не опубликован;
 * @param versionNumber      номер этой версии; {@code null} — версии нет;
 * @param respondentCode     {@code patient | clinician | mixed} из версии; {@code null} — версии нет;
 * @param questionsCount     число вопросов версии (0, если версии нет);
 * @param updatedAt          {@code survey_templates.updated_at} — порядок каталога и поле DTO.
 *                           Во вьюхе его нет: репозиторий добавляет одним JOIN к шаблону.
 */
public record SurveyCard(
        UUID templateId,
        int publicId,
        String title,
        String description,
        String category,
        String accessLevel,
        UUID createdByAccountId,
        boolean archived,
        UUID versionId,
        Integer versionNumber,
        String respondentCode,
        int questionsCount,
        OffsetDateTime updatedAt
) {

    /** Есть опубликованная версия — карточку можно показывать/назначать. */
    public boolean published() {
        return versionId != null;
    }

    /** Уровень доступа разобранным значением (неизвестное — {@link AccessLevel#DEFAULT}). */
    public AccessLevel level() {
        return AccessLevel.of(accessLevel);
    }
}
