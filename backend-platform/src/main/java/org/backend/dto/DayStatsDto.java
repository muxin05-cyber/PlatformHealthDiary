package org.backend.dto;

import lombok.Data;

/**
 * Состояние одного дня для календаря статистики.
 *
 * <ul>
 *   <li>{@code completed} — в этот день есть завершённое прохождение;</li>
 *   <li>{@code partial} — есть начатое, но не завершённое (есть ответы);</li>
 *   <li>{@code missed} — день уже прошёл, он ожидался по расписанию
 *       назначения, но ни завершённого, ни начатого прохождения нет;</li>
 *   <li>{@code total} — сколько прохождений приходится на день
 *       (0 у пропущенного дня: прохождения просто не создавались).</li>
 * </ul>
 */
@Data
public class DayStatsDto {

    /** Дата в ISO (`yyyy-MM-dd`) — её и прислал клиент. */
    private String date;

    /** completed | partial | missed | none */
    private String status;

    private int completed;
    private int partial;
    private int missed;
    private int total;
}
