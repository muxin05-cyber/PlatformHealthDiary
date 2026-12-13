package org.backend.model;

import org.backend.model.enums.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Правило процента прохождения ({@link SurveyProgressRules}) — то самое,
 * которое сервер отдаёт клиентам полем {@code completionPercent}.
 *
 * <h2>Что фиксируется</h2>
 *
 * <ul>
 *   <li>опрос не начат (нет ни одного ответа) — {@code 0%};</li>
 *   <li>начат, но не завершён — {@code answered / total × 100} с округлением;</li>
 *   <li>завершён — {@code 100%} при любом числе ответов: при ветвлении часть
 *       вопросов пациенту не показывается, и отвечено меньше
 *       {@code questions_total} (главный случай задачи — «завершён, отвечено
 *       3 из 8 → 100»);</li>
 *   <li>битые края: {@code total = 0}, {@code answered > total},
 *       отрицательные значения — без деления на ноль и без выхода за
 *       {@code 0..100}.</li>
 * </ul>
 */
class SurveyProgressRulesTest {

    // ── Не начат: 0% ────────────────────────────────────────────────

    /** Открытый опрос без ответов — не «0% пройдено», а «не начат»: 0. */
    @Test
    void notStartedSurveyIsZero() {
        assertEquals(0, SurveyProgressRules.percent(Status.active, 0, 8));
        assertEquals(0, SurveyProgressRules.percent(Status.partial, 0, 8));
        assertEquals(0, SurveyProgressRules.percent("active", 0, 8));
    }

    // ── Частично: answered / total ───────────────────────────────────

    /** Начатое прохождение — доля ответов, как считали клиенты до сервера. */
    @Test
    void partiallyAnsweredSurveyShowsShareOfQuestions() {
        assertEquals(25, SurveyProgressRules.percent(Status.active, 2, 8));
        assertEquals(50, SurveyProgressRules.percent(Status.partial, 4, 8));
        assertEquals(100, SurveyProgressRules.percent(Status.active, 8, 8));
    }

    /** Округление до целого: 3/8 = 37,5 → 38, 1/3 = 33,3 → 33. */
    @Test
    void shareIsRoundedToWholePercent() {
        assertEquals(38, SurveyProgressRules.percent(Status.partial, 3, 8));
        assertEquals(33, SurveyProgressRules.percent(Status.partial, 1, 3));
        assertEquals(67, SurveyProgressRules.percent(Status.partial, 2, 3));
    }

    // ── Завершён: 100% независимо от ответов ────────────────────────

    /**
     * Ветвление: завершённое прохождение с 3 ответами из 8 — это 100%, а не
     * 38%. Иначе кабинет и статистика показывали «меньше 100%» у полностью
     * пройденного опроса.
     */
    @Test
    void completedBranchingSurveyIsHundred() {
        assertEquals(100, SurveyProgressRules.percent(Status.completed, 3, 8));
        assertEquals(100, SurveyProgressRules.percent("completed", 3, 8));
        assertEquals(100, SurveyProgressRules.percent("COMPLETED", 3, 8));
    }

    /** Даже завершённый опрос без вопросов — 100: завершённость важнее счётчика. */
    @Test
    void completedSurveyWithoutQuestionsIsHundred() {
        assertEquals(100, SurveyProgressRules.percent(Status.completed, 0, 0));
    }

    /**
     * Завершённое прохождение, где пациент не ответил ни на что (явное
     * завершение): 100, а не 0 — «завершён» это решение пациента.
     */
    @Test
    void completedWithoutAnswersIsHundred() {
        assertEquals(100, SurveyProgressRules.percent(Status.completed, 0, 8));
    }

    // ── Края ────────────────────────────────────────────────────────

    /** Нет вопросов у незавершённого прохождения — 0, деления на ноль нет. */
    @Test
    void noQuestionsAndNotCompletedIsZero() {
        assertEquals(0, SurveyProgressRules.percent(Status.active, 0, 0));
        assertEquals(0, SurveyProgressRules.percent(Status.active, 3, 0));
    }

    /** Счётчик ответов больше общего (битые данные) не даёт больше 100. */
    @Test
    void answersAboveTotalAreClampedToHundred() {
        assertEquals(100, SurveyProgressRules.percent(Status.partial, 9, 8));
    }

    /** Отрицательные значения — 0. */
    @Test
    void negativeValuesAreZero() {
        assertEquals(0, SurveyProgressRules.percent(Status.active, -1, 8));
        assertEquals(0, SurveyProgressRules.percent(Status.active, 3, -8));
    }

    /** {@code null}-статус (старая строка) читается как «не завершено». */
    @Test
    void nullStatusIsNotCompleted() {
        assertEquals(0, SurveyProgressRules.percent((Status) null, 0, 8));
        assertEquals(50, SurveyProgressRules.percent((Status) null, 4, 8));
        assertEquals(50, SurveyProgressRules.percent((String) null, 4, 8));
    }
}
