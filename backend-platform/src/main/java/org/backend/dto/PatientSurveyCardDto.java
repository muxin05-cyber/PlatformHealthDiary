package org.backend.dto;

import java.util.UUID;

/**
 * Карточка опроса в поиске пациента (`GET /api/surveys/search`).
 *
 * Публичный опрос возвращается с вопросами (их количество для карточки) и
 * без требований доступа; закрытый — только если запрос является его точным
 * 6-значным ID, и тогда это **обезличенная заглушка** (аудит P1-1):
 * {@code title} — константа «Закрытый опрос», {@code description},
 * {@code category}, {@code authorName} — {@code null}, {@code questions = 0},
 * {@code codeRequired = true}. Название, автор и число вопросов чужого
 * закрытого опроса не раскрываются; содержимое появляется только после
 * ввода кода (`POST /api/surveys/redeem`).
 *
 * @param id           surveys.survey_templates.id (для take/redeem);
 * @param publicId     публичный 6-значный ID: его диктуют пациенту;
 * @param category     подпись категории или её код;
 * @param authorName   имя врача/пациента-создателя, «HealthDiary» если нет;
 * @param access       public | closed — тот же код, что в БД;
 * @param codeRequired нужен код доступа (закрытый и ещё не добавлен);
 * @param alreadyAdded у пациента есть активное назначение на этот опрос;
 * @param questions    число вопросов действующей опубликованной версии.
 */
public record PatientSurveyCardDto(
        UUID id,
        int publicId,
        String title,
        String description,
        String category,
        String authorName,
        String access,
        boolean codeRequired,
        boolean alreadyAdded,
        int questions
) {
}
