package org.backend.model;

import org.backend.model.enums.Status;

/**
 * Процент прохождения опроса — одно правило для всех выдач (кабинет врача,
 * история пациента, список прохождений).
 *
 * <h2>Почему не {@code answered / total} само по себе</h2>
 *
 * <p>В опросах с ветвлением часть вопросов пациенту не показывается: он
 * уходит по «Да» мимо целой секции и физически не может ответить на
 * пропущенные вопросы. Поэтому {@code questions_answered} у завершённого
 * прохождения законно меньше {@code questions_total}, и доля
 * {@code answered / total} показывает «меньше 100%» у полностью пройденного
 * опроса. Клиенты раньше считали процент сами
 * ({@code hdClinicianPercent} в кабинете, {@code completionPercent} в
 * мобильной статистике) и про ветвление не знали.
 *
 * <h2>Правило</h2>
 *
 * <ol>
 *   <li><b>завершено</b> ({@code status = completed}) — всегда
 *       {@value #COMPLETED_PERCENT}: при ветвлении число ответов неполное, но
 *       опрос пройден (в том числе явно завершённый пациентом);</li>
 *   <li><b>не начато</b> (нет ни одного ответа) — {@code 0}: открытый опрос не
 *       «пройден на 0%», он ещё не начат;</li>
 *   <li><b>начато, но не завершено</b> — {@code answered / total × 100},
 *       округление до целого, границы {@code 0..100}.</li>
 * </ol>
 *
 * <p>Порядок важен: завершённое прохождение с нулём ответов (пациент явно
 * завершил опрос, не ответив ни на что) даёт 100, а не 0 — «завершён» это
 * решение пациента, а не производная от счётчика ответов.
 *
 * <p>{@code total = 0} (у прохождения нет вопросов) даёт либо 100 для
 * завершённого, либо 0: делить на ноль нельзя, а «нет вопросов» — не
 * прогресс.
 *
 * <p>Правило живёт рядом с {@link SurveyAccessRules}: это такая же доменная
 * таблица решений, которую используют и DTO, и сервисы, и одна реализация на
 * все выдачи. Клиенты процент не считают.
 */
public final class SurveyProgressRules {

    /** Процент завершённого прохождения при любом числе ответов. */
    public static final int COMPLETED_PERCENT = 100;

    private SurveyProgressRules() {
    }

    /**
     * Процент по сущности/статусу прохождения.
     *
     * @param status   статус из БД ({@code null} читается как «не завершено»)
     * @param answered {@code questions_answered}
     * @param total    {@code questions_total}
     */
    public static int percent(Status status, int answered, int total) {
        return percent(status == Status.completed, answered, total);
    }

    /**
     * Процент по строковому коду статуса — для SQL-выборок кабинета и
     * истории, где статус приходит строкой {@code active | partial |
     * completed | abandoned}.
     */
    public static int percent(String statusCode, int answered, int total) {
        return percent(
                statusCode != null && "completed".equalsIgnoreCase(statusCode.trim()),
                answered,
                total
        );
    }

    /**
     * Ядро правила. {@code answered} больше {@code total} не даёт больше 100
     * (битые/устаревшие строки), отрицательные значения — меньше 0.
     */
    public static int percent(boolean completed, int answered, int total) {

        if (completed) {
            return COMPLETED_PERCENT;
        }

        if (answered <= 0 || total <= 0) {
            return 0;
        }

        int clamped = Math.min(answered, total);
        int percent = (int) Math.round(clamped * 100.0 / total);

        return Math.max(0, Math.min(COMPLETED_PERCENT, percent));
    }
}
