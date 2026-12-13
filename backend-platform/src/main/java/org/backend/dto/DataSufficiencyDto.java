package org.backend.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/**
 * «Данные для анализа»: насколько ответов и профиля хватает ИИ-разбору
 * пациента ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
 *
 * <h2>Зачем отдельный блок</h2>
 *
 * <p>Врач должен видеть не только текст разбора, но и на чём он построен:
 * три ответа за один день и сорок ответов за месяц дают разбор одинаковой
 * формы, но разной ценности. Поэтому рядом с разбором едет оценка
 * достаточности: число {@code score} от 0 до 100, уровень {@code level},
 * из чего сложилась оценка ({@code answers}, {@code passages}, {@code surveys},
 * {@code daysWithData}, {@code periodDays}) и перечень причин
 * {@code reasons} — «чего именно не хватает».
 *
 * <h2>Как считается</h2>
 *
 * <p>Формулу, веса и пороги держит {@code org.backend.service.AiDataSufficiency}:
 * сервис — единственное место, где эти числа меняются. Кольцо достаточности
 * на клиенте рисуется по {@code score}; {@code level} — то же самое словами
 * для текста и для доступности.
 *
 * <h2>Пороги уровня</h2>
 *
 * <ul>
 *   <li>{@code low} — {@code score < 40}: разбор предварительный;</li>
 *   <li>{@code medium} — {@code 40 ≤ score < 70}: данных хватает для
 *       наблюдений, но не для уверенных выводов;</li>
 *   <li>{@code high} — {@code score ≥ 70}: объёма и профиля достаточно.</li>
 * </ul>
 *
 * @param score        оценка достаточности 0–100 (значения вне диапазона
 *                     приводятся к нему);
 * @param level        {@code low|medium|high}; нераспознанное значение
 *                     выводится из {@code score};
 * @param answers      сколько ответов пациента вошло в разбор;
 * @param passages     сколько прохождений (визитов/заполнений) у пациента;
 * @param surveys      по скольким опросам есть ответы;
 * @param daysWithData сколько разных дней с ответами;
 * @param periodDays   длина периода от первого до последнего дня с ответами
 *                     включительно; {@code 0} — ответов нет;
 * @param reasons      чего не хватает (или «данных достаточно»); пустой
 *                     список — оценка без замечаний.
 */
@JsonPropertyOrder({
        "score", "level", "answers", "passages", "surveys",
        "daysWithData", "periodDays", "reasons"
})
public record DataSufficiencyDto(
        int score,
        String level,
        int answers,
        int passages,
        int surveys,
        int daysWithData,
        int periodDays,
        List<String> reasons
) {

    /** Нижняя граница {@code medium}: ниже — {@code low}. */
    public static final int SCORE_MEDIUM = 40;

    /** Нижняя граница {@code high}. */
    public static final int SCORE_HIGH = 70;

    /** Максимум шкалы. */
    public static final int MAX_SCORE = 100;

    /** Уровень «данных мало». */
    public static final String LEVEL_LOW = "low";

    /** Уровень «данных средне». */
    public static final String LEVEL_MEDIUM = "medium";

    /** Уровень «данных достаточно». */
    public static final String LEVEL_HIGH = "high";

    public DataSufficiencyDto {
        score = Math.max(0, Math.min(MAX_SCORE, score));
        answers = Math.max(0, answers);
        passages = Math.max(0, passages);
        surveys = Math.max(0, surveys);
        daysWithData = Math.max(0, daysWithData);
        periodDays = Math.max(0, periodDays);
        reasons = reasons == null ? List.of() : List.copyOf(reasons);
        level = levelFor(score, level);
    }

    /**
     * Уровень по оценке. Отдельный метод, чтобы сервис и DTO не разошлись в
     * порогах: {@code AiDataSufficiency} берёт уровень отсюда.
     *
     * @param score оценка 0–100;
     * @param level уровень, пришедший снаружи (может быть {@code null} или
     *              неизвестным)
     * @return {@code low|medium|high}
     */
    public static String levelFor(int score, String level) {

        if (LEVEL_LOW.equals(level) || LEVEL_MEDIUM.equals(level) || LEVEL_HIGH.equals(level)) {
            return level;
        }

        if (score >= SCORE_HIGH) {
            return LEVEL_HIGH;
        }

        return score >= SCORE_MEDIUM ? LEVEL_MEDIUM : LEVEL_LOW;
    }

    /**
     * Оценка «разбирать нечего»: ноль ответов. Используется и для ответа без
     * данных, и как значение по умолчанию, если блок не заполнен.
     */
    public static DataSufficiencyDto empty() {
        return new DataSufficiencyDto(
                0,
                LEVEL_LOW,
                0,
                0,
                0,
                0,
                0,
                List.of("ответов нет: разбор появится после первого прохождения")
        );
    }
}
