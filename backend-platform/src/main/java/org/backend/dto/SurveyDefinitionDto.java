package org.backend.dto;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Полное определение опроса для конструктора.
 *
 * {@code definition} — тот же объект, который конструктор сохранял в
 * localStorage: {@code {id, meta, sections, questions, rules}}. Он хранится
 * в surveys.survey_template_versions.definition как источник истины, поэтому
 * открытие опроса в конструкторе не теряет ни одного поля.
 *
 * <p>Настройки режима повторных прохождений (миграции 35 и 38) хранятся на
 * шаблоне ({@code surveys.survey_templates.repeat_*}), а не в definition, и
 * отдаются отдельными полями: конструктор не обязан знать их, но редактору
 * нужно показать текущие значения. Сохраняются они тем же PUT определения —
 * ключами {@code meta.repeatMode}, {@code meta.repeatCycleDays},
 * {@code meta.repeatLowScorePercent}, {@code meta.repeatLowScoreAbsolute}
 * (или объектом {@code meta.repeat} с ключами {@code mode / cycleDays /
 * lowScorePercent / lowScoreAbsolute}).
 *
 * @param repeatMode             {@code standard} — каждое прохождение полное
 *                               (по умолчанию); {@code adaptive} — короткие
 *                               прохождения по «слабым» вопросам;
 * @param repeatCycleDays        через сколько дней в адаптивном режиме снова
 *                               полное прохождение;
 * @param repeatLowScorePercent  порог «низкого» балла в процентах от максимума
 *                               вопроса (1..100);
 * @param repeatLowScoreAbsolute порог «низкого» балла в абсолютных единицах
 *                               шкалы вопроса (0..1000) или {@code null} —
 *                               тогда действует процентный порог. Заданный
 *                               абсолютный порог главнее процента: вопрос
 *                               считается слабым, если его балл без деления
 *                               на максимум строго меньше порога.
 */
public record SurveyDefinitionDto(
        UUID id,
        UUID versionId,
        int versionNumber,
        String status,
        OffsetDateTime updatedAt,
        JsonNode definition,
        String repeatMode,
        int repeatCycleDays,
        int repeatLowScorePercent,
        Integer repeatLowScoreAbsolute
) {
}
