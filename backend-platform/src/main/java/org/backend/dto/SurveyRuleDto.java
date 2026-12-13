package org.backend.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Правило перехода (ребро ветвления) опроса в терминах прохождения.
 *
 * <p>В {@code surveys.survey_template_versions.definition.rules} концы ребра —
 * числовые id вопросов конструктора ({@code from}/{@code to}). Клиент таких
 * id не видит: вопросы прохождения адресуются кодом
 * ({@link SurveyQuestionDto#getQuestionCode()}), поэтому сервер переводит
 * числовые id в коды вопросов ({@code Q1}, {@code Q3}, …).
 *
 * <p>Поле называется {@code isFromTop} и в JSON уходит ровно так: этого
 * имени ждут мобильный клиент и веб-предпросмотр (Lombok/Jackson для
 * boolean-геттера {@code isFromTop()} иначе отдали бы {@code fromTop}).
 *
 * @param fromQuestionCode код вопроса, из которого выходит ребро
 * @param toQuestionCode   код вопроса, в который ведёт ребро
 * @param answer           текст варианта ответа для вариантного выхода;
 *                         пустая строка — выхода по варианту нет
 * @param optionIndex      индекс варианта ответа, если ребро привязано
 *                         к варианту; {@code null} — не задан
 * @param isFromTop        {@code true} — общий выход с вопроса (а не выход
 *                         конкретного варианта ответа)
 * @param kind             {@code normal} | {@code condition}; {@code null} —
 *                         в определении поле не задано
 */
public record SurveyRuleDto(
        String fromQuestionCode,
        String toQuestionCode,
        String answer,
        Integer optionIndex,
        @JsonProperty("isFromTop") boolean isFromTop,
        String kind
) {
}
