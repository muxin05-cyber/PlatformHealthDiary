package org.backend.dto;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;

import java.util.List;

/**
 * Динамика ответов на один вопрос опроса — данные для графика в веб-аналитике
 * ({@code GET /api/analytics/surveys/{templateId}/questions/{questionCode}/dynamics}).
 *
 * <h2>Что внутри</h2>
 *
 * <ul>
 *   <li>{@code buckets} — по точке на каждый день окна, <b>без пропусков</b>:
 *       день без ответов приходит с {@code answers = 0} и {@code average = null}.
 *       Ось дат у всех опросов одинаковая (последние {@code days} дней,
 *       включая сегодняшний), иначе два графика нельзя было бы сравнить
 *       глазами;</li>
 *   <li>{@code series} — количество по вариантам для choice / multiple / yesno:
 *       по серии на вариант, в каждой тоже полный набор дней (нулевые дни не
 *       выбрасываются). Для scale / number / text — пустой список: там
 *       смотрят на {@code average}, а не на доли;</li>
 *   <li>{@code kind} — нормализованный тип: {@code choice}, {@code multiple},
 *       {@code scale}, {@code number}, {@code text}, {@code yesno}. Реестр
 *       типов в БД шире ({@code single_choice}, {@code likert},
 *       {@code multiple_choice}, {@code yes_no}…), клиенту отдаётся один из
 *       шести — чтобы график не переключался по синонимам.</li>
 * </ul>
 *
 * <h2>Что считается ответом</h2>
 *
 * <p>Ответ на вопрос в прохождении — последний по времени
 * ({@code DISTINCT ON (instance_question_id)}), как в
 * {@link SurveyUsageAnalyticsDto}. День — дата ответа в зоне расписания
 * ({@link org.backend.time.ScheduleTime}), поэтому ответ в 00:30 по Москве
 * не уезжает во «вчера».
 *
 * <p><b>Какие прохождения.</b> Те же правила, что у аналитики использования
 * ({@link org.backend.service.SurveyUsageAnalyticsService}): учитываются только
 * состоявшиеся прохождения — {@code started_at <= now()}; запланированные на
 * будущее экземпляры невидимы. Статус {@code completed} при этом
 * <b>не</b> требуется: аналитика использования считает и ответы из
 * незавершённых прохождений, а вопрос в незавершённом прохождении уже имеет
 * ответ, и скрывать его в графике значило бы расходиться с блоком
 * распределений на том же экране. Ответы за пределами окна в сумму не
 * входят: окно считается по времени ответа.
 *
 * @param questionCode код вопроса в шаблоне ({@code Q3});
 * @param days         длина окна (7…90), по умолчанию 30;
 * @param buckets      дни окна по порядку;
 * @param kind         choice | multiple | scale | number | text | yesno;
 * @param series       серии по вариантам; пустой список — не для этого типа.
 */
@JsonPropertyOrder({"questionCode", "days", "buckets", "kind", "series"})
public record QuestionDynamicsDto(
        String questionCode,
        int days,
        List<Bucket> buckets,
        String kind,
        List<Series> series
) {

    /**
     * Один день окна.
     *
     * @param date    YYYY-MM-DD в зоне расписания;
     * @param answers сколько ответов на вопрос дано в этот день;
     * @param average среднее значение (scale / number), один знак после
     *                запятой; {@code null} — день без ответов или вопрос не
     *                числовой.
     */
    public record Bucket(String date, int answers, Double average) {
    }

    /**
     * Серия одного варианта ответа.
     *
     * @param label  подпись варианта (то, что видел респондент);
     * @param points по точке на каждый день окна.
     */
    public record Series(String label, List<Point> points) {
    }

    /**
     * Точка серии.
     *
     * @param date  YYYY-MM-DD в зоне расписания;
     * @param count сколько раз вариант выбран в этот день.
     */
    public record Point(String date, int count) {
    }
}
