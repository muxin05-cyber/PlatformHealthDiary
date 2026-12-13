package org.backend.dto;

import lombok.Data;

/**
 * Статистика по категории опросов.
 *
 * {@code categoryCode} — код категории из {@code survey_templates}
 * (`neuro`, `cardio`, …), {@code category} — человекочитаемая подпись
 * ({@code survey_templates.category_label}, иначе сам код).
 */
@Data
public class CategoryStatsDto {

    /** Подпись для показа пациенту. */
    private String category;

    /** Код категории: `neuro`, `cardio`, … Никогда не null. */
    private String categoryCode;

    /** Дни с завершённым прохождением. */
    private int completedDays;

    /** Дни с начатым, но не завершённым прохождением. */
    private int partialDays;

    /** Дни, ожидавшиеся по расписанию назначения, но пропущенные. */
    private int missedDays;

    /** completedDays + partialDays + missedDays. */
    private int totalDays;
}
