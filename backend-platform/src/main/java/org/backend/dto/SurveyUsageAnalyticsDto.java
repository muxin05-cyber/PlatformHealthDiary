package org.backend.dto;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Аналитика использования опроса для кабинета архитектора
 * (GET /api/constructor/surveys/{templateId}/analytics).
 *
 * <p>DTO аддитивный: существующие ответы конструктора не меняются, клиент
 * просто получает новый экран «Аналитика использования». Состав — ровно то,
 * что нужно экрану: шапка опроса, сводные цифры, разбивка по типам
 * респондентов, график за последние 30 дней и ответы по вопросам последней
 * опубликованной версии.
 *
 * <h2>Что означает каждая цифра</h2>
 * <ul>
 *   <li>{@code totals.assignments} — активные назначения
 *       ({@code survey_assignments.is_active = true}); назначение — это
 *       «опрос выдан пациенту», оно может быть и без прохождения;</li>
 *   <li>{@code totals.patients} — уникальные пациенты, у которых <b>есть
 *       прохождения</b> (а не только назначения): {@code count(distinct user_id)};</li>
 *   <li>{@code totals.instances} — все прохождения опроса за всё время,
 *       {@code totals.completed} — из них со статусом {@code completed};</li>
 *   <li>{@code totals.completionRate} — {@code completed / instances}
 *       в диапазоне 0..1 (0, когда прохождений нет): доля завершённых
 *       прохождений, а не доля активных назначений;</li>
 *   <li>{@code totals.averageFill} — средняя <b>по прохождениям</b> доля
 *       отвеченных вопросов: у каждого прохождения
 *       {@code questions_answered / questions_total}, затем среднее.
 *       Прохождения без вопросов ({@code questions_total = 0}) в среднее
 *       не входят; пусто — 0. Сумма «ответов делить на сумму вопросов»
 *       дала бы другое число и завышала бы вес длинных прохождений;</li>
 *   <li>{@code totals.lastActivityAt} — самая поздняя из отметок «начато»,
 *       «завершено» и «дан последний ответ»; {@code null} — активности не было.</li>
 * </ul>
 *
 * <h2>byRespondent</h2>
 *
 * Признак респондента в схеме один — {@code survey_template_versions.respondent_code}
 * (patient / clinician / mixed) у версии, по которой заполнялось прохождение.
 * Поэтому разбивка строится по версиям: если опрос публиковался с разными
 * респондентами, здесь будет несколько строк. Если прохождений нет — пустой
 * список (не {@code null}): клиенту проще, а «нет данных» — это не ноль
 * респондентов.
 *
 * <h2>timeline</h2>
 *
 * Ровно {@link org.backend.service.SurveyUsageAnalyticsService#TIMELINE_DAYS}
 * точек, включая сегодняшнюю: дни без активности присутствуют с нулями, чтобы
 * график не «схлопывался» и ось дат была одинаковой у всех опросов. Даты —
 * в зоне расписания ({@link org.backend.time.ScheduleTime}), той же, в которой
 * считаются «сегодня» и прохождения. {@code started} — прохождения,
 * начатые в этот день, {@code completed} — завершённые в этот день (это разные
 * множества: опрос, начатый вчера и закрытый сегодня, даёт вчера +1 started
 * и сегодня +1 completed).
 *
 * <h2>questions</h2>
 *
 * Вопросы последней <b>опубликованной</b> версии — той же, что видит пациент.
 * Ответы привязаны к вопросу версии ({@code answers.template_question_id}),
 * поэтому после публикации новой версии аналитика по вопросам начинается
 * заново: цифры по вопросам старой версии в новый экран не попадают
 * (сводные totals при этом считаются по всем прохождениям).
 *
 * <p>{@code answered} — число прохождений с непустым ответом на вопрос.
 * {@code distribution} — для choice / multiple_choice / yes_no / likert:
 * варианты в порядке анкеты плюс значения, которых нет среди вариантов
 * (их мог прислать клиент), {@code percent} = доля от {@code answered} в
 * процентах (0..100, один знак после запятой). Для множественного выбора
 * проценты считаются от числа ответивших, поэтому сумма может быть больше
 * 100 — это нормально, а не ошибка округления. Распределение отдаётся и при
 * нулевых счётчиках: экран сам решает, показать «Пока нет ответов» или
 * пустые полосы.
 *
 * <p>{@code stats} — для scale / number: average, median, min, max, answered
 * (answered здесь — число <b>числовых</b> ответов, нераспознанные не
 * учитываются). {@code lastValues} — для text / date (и типов без своей
 * статистики): до трёх последних непустых значений, обрезанных до
 * {@link org.backend.service.SurveyUsageAnalyticsService#LAST_VALUE_MAX_LENGTH}
 * символов; {@code null} у вариантов и чисел.
 */
public record SurveyUsageAnalyticsDto(
        Survey survey,
        Totals totals,
        List<RespondentUsage> byRespondent,
        List<TimelinePoint> timeline,
        List<QuestionUsage> questions
) {

    /**
     * Шапка экрана.
     *
     * @param templateId             surveys.survey_templates.id;
     * @param title                  название опроса;
     * @param publicId               публичный ID (его диктуют пациенту);
     * @param accessLevel            public | closed;
     * @param status                 draft | published | archived — архив
     *                               важнее публикации: архивный опрос не
     *                               показывается как действующий;
     * @param respondent             patient | clinician | mixed: из последней
     *                               опубликованной версии, иначе из шаблона,
     *                               иначе patient;
     * @param publishedVersionNumber номер действующей версии; {@code null} —
     *                               публикации ещё не было (черновик).
     */
    public record Survey(
            UUID templateId,
            String title,
            int publicId,
            String accessLevel,
            String status,
            String respondent,
            Integer publishedVersionNumber
    ) {
    }

    /**
     * Сводные цифры.
     *
     * @param assignments    активные назначения;
     * @param patients       уникальные пациенты с прохождениями;
     * @param instances      все прохождения;
     * @param completed      завершённые прохождения;
     * @param completionRate completed / instances, 0..1 (0 — прохождений нет);
     * @param averageFill    средняя доля отвеченных вопросов, 0..1;
     * @param lastActivityAt последняя активность; {@code null} — не было.
     */
    public record Totals(
            int assignments,
            int patients,
            int instances,
            int completed,
            double completionRate,
            double averageFill,
            OffsetDateTime lastActivityAt
    ) {
    }

    /**
     * Разбивка прохождений по респонденту версии.
     *
     * @param respondent patient | clinician | mixed;
     * @param instances  прохождений этой редакции;
     * @param completed  из них завершено.
     */
    public record RespondentUsage(String respondent, int instances, int completed) {
    }

    /**
     * Точка графика за день.
     *
     * @param date      YYYY-MM-DD в зоне расписания;
     * @param started   начатых в этот день;
     * @param completed завершённых в этот день.
     */
    public record TimelinePoint(String date, int started, int completed) {
    }

    /**
     * Вопрос последней опубликованной версии и его ответы.
     *
     * @param questionId  surveys.survey_template_questions.id этой версии;
     * @param orderNumber порядок в анкете;
     * @param text        текст вопроса;
     * @param type        тип вопроса ({@code question_type_code});
     * @param answered    прохождений с непустым ответом;
     * @param distribution варианты и доли; {@code null} — не для этого типа;
     * @param stats       числовая статистика; {@code null} — нет чисел;
     * @param lastValues  до трёх последних значений (текст/дата).
     */
    public record QuestionUsage(
            UUID questionId,
            int orderNumber,
            String text,
            String type,
            int answered,
            List<DistributionEntry> distribution,
            QuestionStats stats,
            List<String> lastValues
    ) {
    }

    /**
     * Один вариант в распределении.
     *
     * @param label   подпись варианта (то, что видел респондент);
     * @param count   сколько раз выбран;
     * @param percent доля от ответивших, 0..100 с одним знаком после запятой.
     */
    public record DistributionEntry(String label, int count, double percent) {
    }

    /**
     * Статистика числовых ответов.
     *
     * @param average  среднее, один знак после запятой;
     * @param median   медиана, один знак;
     * @param min      минимум;
     * @param max      максимум;
     * @param answered сколько числовых ответов легло в расчёт.
     */
    public record QuestionStats(double average, double median, double min, double max, int answered) {
    }
}
