package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Выбор набора вопросов для повторного прохождения (миграция 35) — чистое
 * правило {@link SurveyRepeatSelector#decide}, без БД и без часов.
 *
 * <p>Сценарии: первый раз, короткое прохождение, истёкший цикл, «ни один
 * вопрос не прошёл порог», вопрос без балла, совпадение короткого набора
 * с полным, стандартный режим. Баллы считает {@link SurveyQuestionScore} по
 * настройкам definition конструктора — здесь же фиксируются краевые случаи
 * расчёта.
 *
 * <p>Два правила отбора (v250): порог у каждого вопроса
 * ({@code question.repeatThreshold}, вопрос повторяется при балле
 * <b>не ниже</b> порога) и legacy-правило шаблона для опросов, опубликованных
 * до v249 (поля нет — вопрос повторяется, если он <b>строго ниже</b>
 * {@code repeat_low_score_percent}).
 */
class SurveyRepeatSelectorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final OffsetDateTime START = OffsetDateTime.parse("2026-10-25T09:00:00+03:00");

    private static final SurveyRepeatSettings ADAPTIVE =
            new SurveyRepeatSettings(SurveyRepeatSettings.MODE_ADAPTIVE, 7, 50);

    /**
     * Адаптивный режим с абсолютным порогом «меньше 3» (миграция 38).
     * Процент 50 остаётся в настройках, но при отборе игнорируется.
     */
    private static final SurveyRepeatSettings ABSOLUTE_3 =
            new SurveyRepeatSettings(SurveyRepeatSettings.MODE_ADAPTIVE, 7, 50, 3);

    // ── Режим и цикл ────────────────────────────────────────────────

    /** Стандартный режим: поведение до миграции — всегда полный набор. */
    @Test
    void standardModeIsAlwaysFull() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                SurveyRepeatSettings.DEFAULT,
                START.minusDays(1),
                START,
                List.of(question(1, single("[0,1,2]"), "Нет"))
        );

        assertTrue(selection.full());
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, selection.repeatType());
    }

    /** Первое прохождение: полного ещё не было — полный набор. */
    @Test
    void firstPassIsFull() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                null,
                START,
                List.of(question(1, single("[0,1,2]"), "Нет"))
        );

        assertTrue(selection.full());
    }

    /** Цикл истёк (>= repeat_cycle_days) — снова полное прохождение. */
    @Test
    void elapsedCycleGivesFullPass() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(7),
                START,
                List.of(question(1, single("[0,1,2]"), "Нет"))
        );

        assertTrue(selection.full());
    }

    /** За день до конца цикла — ещё короткое прохождение. */
    @Test
    void cycleNotElapsedKeepsFocusedPass() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(7).plusHours(1),
                START,
                List.of(
                        question(1, single("[0,1,2]"), "Нет"),
                        question(2, single("[0,1,2]"), "Часто")
                )
        );

        assertFalse(selection.full());
        assertEquals(List.of(id(1)), selection.questionIds());
    }

    // ── Период полного прохождения (v253) ───────────────────────────

    /**
     * Недельный период: последнее полное в понедельник 19 октября, weekday=1
     * → следующий понедельник 26 октября, а не тот же день. Плановый старт
     * 25 октября — короткое прохождение, ровно 26-го в 09:00 и позже — полное.
     */
    @Test
    void weeklyNextFullIsStrictlyAfterTheSameWeekday() {

        OffsetDateTime lastFull = OffsetDateTime.parse("2026-10-19T09:00:00+03:00");

        assertEquals(
                OffsetDateTime.parse("2026-10-26T09:00:00+03:00"),
                SurveyRepeatSelector.nextFullAt(weekly(1), lastFull, START)
        );

        SurveyRepeatSelector.Selection before = decideOn(
                weekly(1), lastFull, OffsetDateTime.parse("2026-10-25T09:00:00+03:00")
        );
        assertFalse(before.full());
        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, before.repeatType());
        assertEquals(List.of(id(1)), before.questionIds());

        // Минута до планового момента — ещё короткое прохождение.
        assertFalse(decideOn(
                weekly(1), lastFull, OffsetDateTime.parse("2026-10-26T08:59:00+03:00")
        ).full());

        // Ровно в момент и после него — полное.
        assertTrue(decideOn(
                weekly(1), lastFull, OffsetDateTime.parse("2026-10-26T09:00:00+03:00")
        ).full());
        assertTrue(decideOn(
                weekly(1), lastFull, OffsetDateTime.parse("2026-10-27T09:00:00+03:00")
        ).full());
    }

    /**
     * Воскресенье — седьмой день по ISO. Последнее полное в среду 21 октября
     * → ближайшее воскресенье 25 октября; ровно в плановый момент — полное.
     */
    @Test
    void weeklySundayIsSeventhIsoDay() {

        OffsetDateTime lastFull = OffsetDateTime.parse("2026-10-21T09:00:00+03:00");

        assertEquals(
                OffsetDateTime.parse("2026-10-25T09:00:00+03:00"),
                SurveyRepeatSelector.nextFullAt(weekly(7), lastFull, START)
        );

        assertFalse(decideOn(weekly(7), lastFull, START.minusHours(1)).full());
        assertTrue(decideOn(weekly(7), lastFull, START).full());

        // Понедельник той же недели уже позади: ближайший — через неделю.
        assertEquals(
                LocalDate.parse("2026-10-26"),
                SurveyRepeatSelector.nextWeeklyDate(LocalDate.parse("2026-10-21"), 1)
        );
    }

    /**
     * Время суток — локальное время последнего полного, смещение — у
     * планового старта (зона расписания, а не системная). Здесь старт в
     * +05:00: результат тоже в +05:00, и сравнение с ним корректно.
     */
    @Test
    void weeklyAndMonthlyKeepTimeOfLastFullWithInstanceOffset() {

        OffsetDateTime lastFull = OffsetDateTime.parse("2026-10-19T09:00:00+03:00");
        OffsetDateTime instanceStart = OffsetDateTime.parse("2026-10-25T09:00:00+05:00");

        assertEquals(
                OffsetDateTime.parse("2026-10-26T09:00:00+05:00"),
                SurveyRepeatSelector.nextFullAt(weekly(1), lastFull, instanceStart)
        );
        assertEquals(
                OffsetDateTime.parse("2026-10-25T09:00:00+05:00"),
                SurveyRepeatSelector.nextFullAt(monthly(25), lastFull, instanceStart)
        );
    }

    /**
     * Месячный период: число 15-е. 5 октября оно ещё впереди — полное 15-го
     * того же месяца; 20 октября — уже нет, значит 15-е следующего.
     */
    @Test
    void monthlyNextFullStaysInMonthWhileDayIsAhead() {

        OffsetDateTime lastFull = OffsetDateTime.parse("2026-10-05T09:00:00+03:00");

        assertEquals(
                OffsetDateTime.parse("2026-10-15T09:00:00+03:00"),
                SurveyRepeatSelector.nextFullAt(monthly(15), lastFull, START)
        );

        assertFalse(decideOn(
                monthly(15), lastFull, OffsetDateTime.parse("2026-10-14T09:00:00+03:00")
        ).full());

        // Ровно в плановый момент — полное.
        assertTrue(decideOn(
                monthly(15), lastFull, OffsetDateTime.parse("2026-10-15T09:00:00+03:00")
        ).full());
    }

    /**
     * Число уже прошло — полное в следующем месяце. То же, если последнее
     * полное пришлось само на выбранное число: «строго после» не даёт двух
     * полных подряд в один день.
     */
    @Test
    void monthlyPassedDayMovesToNextMonth() {

        OffsetDateTime lastFull = OffsetDateTime.parse("2026-10-20T09:00:00+03:00");

        assertEquals(
                OffsetDateTime.parse("2026-11-15T09:00:00+03:00"),
                SurveyRepeatSelector.nextFullAt(monthly(15), lastFull, START)
        );

        assertFalse(decideOn(
                monthly(15), lastFull, OffsetDateTime.parse("2026-11-14T09:00:00+03:00")
        ).full());
        assertTrue(decideOn(
                monthly(15), lastFull, OffsetDateTime.parse("2026-11-15T09:00:00+03:00")
        ).full());

        // Последнее полное — 15 октября, месяц тот же: следующее 15 ноября.
        assertEquals(
                OffsetDateTime.parse("2026-11-15T09:00:00+03:00"),
                SurveyRepeatSelector.nextFullAt(
                        monthly(15),
                        OffsetDateTime.parse("2026-10-15T09:00:00+03:00"),
                        START
                )
        );
    }

    /**
     * 31-е в феврале — не ошибка: берётся последний день месяца (28 или 29
     * по году). Если 31-е в текущем месяце ещё впереди, clamp применяется к
     * текущему месяцу; если уже прошло — к следующему.
     */
    @Test
    void monthlyClampsToLastDayOfShortMonth() {

        assertEquals(
                LocalDate.parse("2027-02-28"),
                SurveyRepeatSelector.nextMonthlyDate(LocalDate.parse("2027-02-01"), 31)
        );
        assertEquals(
                LocalDate.parse("2028-02-29"),
                SurveyRepeatSelector.nextMonthlyDate(LocalDate.parse("2028-02-01"), 31)
        );

        // 31 января: в феврале 31-го нет — 28-е; в марте число есть — 31-е.
        assertEquals(
                LocalDate.parse("2027-02-28"),
                SurveyRepeatSelector.nextMonthlyDate(LocalDate.parse("2027-01-31"), 31)
        );
        assertEquals(
                LocalDate.parse("2027-03-31"),
                SurveyRepeatSelector.nextMonthlyDate(LocalDate.parse("2027-03-05"), 31)
        );

        OffsetDateTime lastFull = OffsetDateTime.parse("2027-02-01T09:00:00+03:00");

        assertEquals(
                OffsetDateTime.parse("2027-02-28T09:00:00+03:00"),
                SurveyRepeatSelector.nextFullAt(monthly(31), lastFull, START)
        );
        assertTrue(decideOn(
                monthly(31), lastFull, OffsetDateTime.parse("2027-02-28T09:00:00+03:00")
        ).full());
        assertFalse(decideOn(
                monthly(31), lastFull, OffsetDateTime.parse("2027-02-27T09:00:00+03:00")
        ).full());
    }

    /**
     * Период читается из {@code meta} определения: плоские ключи главнее
     * объекта {@code meta.repeat}. Цикл в днях берётся из настроек шаблона,
     * а не из {@code meta.repeatCycleDays} (там может быть что угодно).
     */
    @Test
    void periodIsReadFromDefinitionMeta() {

        RepeatPeriod weekly = RepeatPeriod.of(
                node("{\"repeatPeriod\":\"weekly\",\"repeatWeekday\":7}"),
                ADAPTIVE
        );

        assertEquals(RepeatPeriod.WEEKLY, weekly.mode());
        assertEquals(7, weekly.weekday());
        assertEquals(ADAPTIVE.cycleDays(), weekly.cycleDays());

        RepeatPeriod monthly = RepeatPeriod.of(
                node("{\"repeatPeriod\":\"monthly\",\"repeatMonthDay\":15}"),
                ADAPTIVE
        );

        assertEquals(RepeatPeriod.MONTHLY, monthly.mode());
        assertEquals(15, monthly.monthDay());

        // Плоский ключ главнее объекта meta.repeat, как в SurveyRepeatSettings.
        RepeatPeriod flat = RepeatPeriod.of(
                node("""
                        {"repeat":{"period":"monthly","monthDay":3},
                         "repeatPeriod":"weekly","repeatWeekday":2}
                        """),
                ADAPTIVE
        );

        assertEquals(RepeatPeriod.WEEKLY, flat.mode());
        assertEquals(2, flat.weekday());

        RepeatPeriod nested = RepeatPeriod.of(
                node("{\"repeat\":{\"period\":\"monthly\",\"monthDay\":3}}"),
                ADAPTIVE
        );

        assertEquals(RepeatPeriod.MONTHLY, nested.mode());
        assertEquals(3, nested.monthDay());
    }

    /**
     * Старые определения (и все определения без {@code repeatPeriod}) знают
     * только цикл в днях: период — {@code days}, поведение v250 не меняется.
     * Нерелевантные периоду ключи не используются: {@code days} ходит по
     * циклу шаблона, даже если в meta есть weekday и monthDay.
     */
    @Test
    void periodAbsentOrIrrelevantKeysKeepDaysCycle() {

        RepeatPeriod absent = RepeatPeriod.of(
                node("{\"repeatMode\":\"adaptive\",\"repeatCycleDays\":14}"),
                ADAPTIVE
        );

        assertEquals(RepeatPeriod.DAYS, absent.mode());
        assertEquals(ADAPTIVE.cycleDays(), absent.cycleDays());
        assertEquals(RepeatPeriod.DEFAULT_WEEKDAY, absent.weekday());
        assertEquals(RepeatPeriod.DEFAULT_MONTH_DAY, absent.monthDay());

        RepeatPeriod days = RepeatPeriod.of(
                node("""
                        {"repeatPeriod":"days","repeatCycleDays":30,
                         "repeatWeekday":5,"repeatMonthDay":20}
                        """),
                ADAPTIVE
        );

        assertEquals(RepeatPeriod.DAYS, days.mode());
        // Цикл — из настроек шаблона, meta.repeatCycleDays не читается.
        assertEquals(ADAPTIVE.cycleDays(), days.cycleDays());

        OffsetDateTime lastFull = OffsetDateTime.parse("2026-10-05T09:00:00+03:00");

        assertEquals(
                lastFull.plusDays(ADAPTIVE.cycleDays()),
                SurveyRepeatSelector.nextFullAt(days, lastFull, START)
        );
    }

    /** Неизвестный период читается как {@code days} — как отсутствие ключа. */
    @Test
    void unknownPeriodFallsBackToDays() {

        assertEquals(
                RepeatPeriod.DAYS,
                RepeatPeriod.of(node("{\"repeatPeriod\":\"yearly\"}"), ADAPTIVE).mode()
        );
        assertEquals(
                RepeatPeriod.DAYS,
                RepeatPeriod.of(node("{\"repeatPeriod\":42}"), ADAPTIVE).mode()
        );
        assertEquals(
                RepeatPeriod.DAYS,
                RepeatPeriod.of(node("{\"repeatPeriod\":\"\"}"), ADAPTIVE).mode()
        );
    }

    /**
     * Битый день недели — не 400 и не «дни»: он читается как отсутствие
     * ключа, то есть понедельник (значение по умолчанию и на клиенте —
     * {@code hdRepeatNormalizeWeekday}). Так определение, сохранённое
     * конструктором с мусором в weekday, показывает врач и ходит пациент
     * одинаково.
     */
    @Test
    void invalidWeekdayFallsBackToMonday() {

        assertEquals(1, RepeatPeriod.of(
                node("{\"repeatPeriod\":\"weekly\",\"repeatWeekday\":9}"), ADAPTIVE).weekday());
        assertEquals(1, RepeatPeriod.of(
                node("{\"repeatPeriod\":\"weekly\",\"repeatWeekday\":0}"), ADAPTIVE).weekday());
        assertEquals(1, RepeatPeriod.of(
                node("{\"repeatPeriod\":\"weekly\",\"repeatWeekday\":\"abc\"}"), ADAPTIVE).weekday());
        assertEquals(1, RepeatPeriod.of(
                node("{\"repeatPeriod\":\"weekly\",\"repeatWeekday\":2.5}"), ADAPTIVE).weekday());

        // Строка с числом и валидное значение читаются как обычно.
        assertEquals(5, RepeatPeriod.of(
                node("{\"repeatPeriod\":\"weekly\",\"repeatWeekday\":\"5\"}"), ADAPTIVE).weekday());

        // Поведение: битый weekday — это понедельник, а не «каждые N дней».
        OffsetDateTime lastFull = OffsetDateTime.parse("2026-10-21T09:00:00+03:00");
        RepeatPeriod invalid = RepeatPeriod.of(
                node("{\"repeatPeriod\":\"weekly\",\"repeatWeekday\":9}"), ADAPTIVE
        );

        assertEquals(
                OffsetDateTime.parse("2026-10-26T09:00:00+03:00"),
                SurveyRepeatSelector.nextFullAt(invalid, lastFull, START)
        );
    }

    /** Битое число месяца — тоже не 400: читается как 1-е число. */
    @Test
    void invalidMonthDayFallsBackToFirst() {

        assertEquals(1, RepeatPeriod.of(
                node("{\"repeatPeriod\":\"monthly\",\"repeatMonthDay\":32}"), ADAPTIVE).monthDay());
        assertEquals(1, RepeatPeriod.of(
                node("{\"repeatPeriod\":\"monthly\",\"repeatMonthDay\":-5}"), ADAPTIVE).monthDay());
        assertEquals(1, RepeatPeriod.of(
                node("{\"repeatPeriod\":\"monthly\",\"repeatMonthDay\":\"abc\"}"), ADAPTIVE).monthDay());
        assertEquals(15, RepeatPeriod.of(
                node("{\"repeatPeriod\":\"monthly\",\"repeatMonthDay\":\"15\"}"), ADAPTIVE).monthDay());
    }

    /**
     * Стандартный режим остаётся полным при любом периоде: период влияет
     * только на адаптивный отбор.
     */
    @Test
    void standardModeIsFullForAnyPeriod() {

        OffsetDateTime lastFull = OffsetDateTime.parse("2026-10-19T09:00:00+03:00");

        assertTrue(SurveyRepeatSelector.decide(
                SurveyRepeatSettings.DEFAULT, weekly(1), lastFull, START, mixed()
        ).full());
        assertTrue(SurveyRepeatSelector.decide(
                SurveyRepeatSettings.DEFAULT, monthly(15), lastFull, START, mixed()
        ).full());
    }

    // ── Набор «слабых» вопросов ─────────────────────────────────────

    /**
     * Legacy-определение (поля {@code repeatThreshold} нет — опрос до v249):
     * в короткое прохождение попадают только вопросы со баллом строго ниже
     * порога шаблона; вопрос без балла (text) и вопрос без настроенных
     * весов — нет.
     */
    @Test
    void focusedKeepsOnlyWeakQuestions() {

        UUID weak = UUID.randomUUID();
        UUID strong = UUID.randomUUID();
        UUID text = UUID.randomUUID();
        UUID noWeights = UUID.randomUUID();

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        new SurveyRepeatSelector.Candidate(weak, 1, single("[0,1,2]"), "Нет"),
                        new SurveyRepeatSelector.Candidate(strong, 2, single("[0,1,2]"), "Часто"),
                        new SurveyRepeatSelector.Candidate(text, 3, node("{\"type\":\"text\"}"), "запись"),
                        new SurveyRepeatSelector.Candidate(noWeights, 4, single("[]"), "Вариант")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(weak), selection.questionIds());
    }

    /** «Слабых нет»: короткое прохождение — до трёх вопросов с наименьшим баллом. */
    @Test
    void noWeakQuestionsTakesThreeLowestScores() {

        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID third = UUID.randomUUID();
        UUID fourth = UUID.randomUUID();

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        new SurveyRepeatSelector.Candidate(first, 1, scale(0, 10), "9"),
                        new SurveyRepeatSelector.Candidate(second, 2, scale(0, 10), "8"),
                        new SurveyRepeatSelector.Candidate(third, 3, scale(0, 10), "7"),
                        new SurveyRepeatSelector.Candidate(fourth, 4, scale(0, 10), "10")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        // Три наименьших: 7, 8, 9 — в порядке вопросов, а не по баллу.
        assertEquals(List.of(first, second, third), selection.questionIds());
    }

    /** Если оцениваемых вопросов нет вовсе, короткий набор не имеет смысла — полный. */
    @Test
    void withoutAnyScoreableQuestionTheSetIsFull() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, node("{\"type\":\"text\"}"), "запись"),
                        question(2, node("{\"type\":\"number\"}"), "12")
                )
        );

        assertTrue(selection.full());
    }

    /**
     * Слабыми оказались все вопросы — набор совпадает с полным. Это не
     * «короткое» прохождение: помечаем full, чтобы цикл полного сбросился.
     */
    @Test
    void allQuestionsWeakCountsAsFullPass() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, single("[0,1,2]"), "Нет"),
                        question(2, single("[0,1,2]"), "Нет")
                )
        );

        assertTrue(selection.full());
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, selection.repeatType());
    }

    /** Пропущенный ответ слабым не считается: вопрос просто отсутствует в наборе. */
    @Test
    void skippedAnswerIsNotWeak() {

        UUID answered = UUID.randomUUID();
        UUID skipped = UUID.randomUUID();

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        new SurveyRepeatSelector.Candidate(answered, 1, single("[0,1,2]"), "Нет"),
                        new SurveyRepeatSelector.Candidate(skipped, 2, single("[0,1,2]"), null)
                )
        );

        assertEquals(List.of(answered), selection.questionIds());
    }

    /** Множественный выбор: максимум — сумма весов, балл — сумма отмеченных. */
    @Test
    void multipleChoiceScoresSelectedOptions() {

        JsonNode question = node("""
                {"type":"multiple","options":["A","B","C"],"optionWeights":[1,1,1]}
                """);

        assertEquals(
                1.0 / 3,
                SurveyQuestionScore.of(question, "A").orElseThrow().fraction(),
                1e-9
        );
        assertEquals(
                1.0,
                SurveyQuestionScore.of(question, "A; B; C").orElseThrow().fraction(),
                1e-9
        );
    }

    /** Обратное кодирование: вариант с optionReverse даёт «мин+макс−балл». */
    @Test
    void optionReverseIsApplied() {

        JsonNode question = node("""
                {"type":"single","options":["A","B"],"optionWeights":[0,3],"optionReverse":[true,false]}
                """);

        // A: 0 → 0+3−0 = 3 (максимум), B: 3 → 3.
        assertEquals(1.0, SurveyQuestionScore.of(question, "A").orElseThrow().fraction(), 1e-9);
    }

    /** Ответ вне шкалы — балла нет: вопрос не слабый. */
    @Test
    void answerOutsideScaleIsNotScorable() {

        assertTrue(SurveyQuestionScore.of(scale(1, 5), "7").isEmpty());
        assertTrue(SurveyQuestionScore.of(scale(1, 5), "").isEmpty());
        assertTrue(SurveyQuestionScore.of(node("{\"type\":\"text\"}"), "что-то").isEmpty());
    }

    /** Числовой вопрос без верхней границы не оценивается: доли максимума нет. */
    @Test
    void numberWithoutMaxIsNotScorable() {

        assertTrue(SurveyQuestionScore.of(
                node("{\"type\":\"number\",\"numberMin\":0}"), "12"
        ).isEmpty());

        assertEquals(
                0.6,
                SurveyQuestionScore.of(
                        node("{\"type\":\"number\",\"numberMin\":0,\"numberMax\":10}"), "6"
                ).orElseThrow().fraction(),
                1e-9
        );
    }

    /** Шкала 1..5: ответ 1 — низкий, ответ 4 — высокий. */
    @Test
    void scaleUsesConfiguredBounds() {

        assertEquals(0.2, SurveyQuestionScore.of(scale(1, 5), "1").orElseThrow().fraction(), 1e-9);
        assertEquals(0.8, SurveyQuestionScore.of(scale(1, 5), "4").orElseThrow().fraction(), 1e-9);
    }

    // ── Порог у каждого вопроса (v250) ──────────────────────────────

    /**
     * Порог 0 % у всех вопросов — повторяются все: набор совпадает с полным,
     * значит это полное прохождение, и цикл полного прохождения сбрасывается.
     * Именно этот случай получается при сохранении опроса конструктором
     * v249: {@code hdNormalizeRepeatThresholds()} пишет 0 по умолчанию.
     */
    @Test
    void zeroThresholdRepeatsEveryQuestion() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, threshold(scale(0, 10), 0), "2"),
                        question(2, threshold(scale(0, 10), 0), "9"),
                        question(3, threshold(single("[0,1,2]"), 0), "Нет")
                )
        );

        assertTrue(selection.full());
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, selection.repeatType());
    }

    /**
     * Порог 50 %: повторяются вопросы с баллом <b>не ниже</b> половины
     * максимума, слабые — нет. Правило v250 обратное legacy-правилу v246.
     */
    @Test
    void thresholdFiftyKeepsQuestionsAtOrAboveHalf() {

        UUID low = id(1);
        UUID half = id(2);
        UUID high = id(3);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, threshold(scale(0, 10), 50), "4"),
                        question(2, threshold(scale(0, 10), 50), "5"),
                        question(3, threshold(scale(0, 10), 50), "10")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        // Ровно 50 % — граница включительно; порядок — как в опросе.
        assertEquals(List.of(half, high), selection.questionIds());
        assertFalse(selection.questionIds().contains(low));
    }

    /** Порог 100 %: повторяются только вопросы с максимальным баллом. */
    @Test
    void thresholdHundredKeepsOnlyMaximumScore() {

        UUID max = id(2);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, threshold(scale(0, 10), 100), "9"),
                        question(2, threshold(scale(0, 10), 100), "10"),
                        question(3, threshold(single("[0,1,2]"), 100), "Иногда")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(max), selection.questionIds());
    }

    /**
     * Смешанные пороги: у каждого вопроса своё правило. 30 % (9/30),
     * 60 % (6/10) и 0 % — проходят; 80 % при балле 20 % — нет.
     */
    @Test
    void mixedThresholdsAreAppliedPerQuestion() {

        UUID first = id(1);
        UUID second = id(2);
        UUID third = id(3);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, threshold(scale(0, 30), 30), "9"),
                        question(2, threshold(scale(0, 10), 60), "6"),
                        question(3, threshold(scale(0, 10), 80), "2"),
                        question(4, threshold(scale(0, 10), 0), "0")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(first, second, id(4)), selection.questionIds());
        assertFalse(selection.questionIds().contains(third));
    }

    /**
     * Смешанное определение: вопрос с полем живёт по правилу v250, вопрос
     * без поля — по legacy-правилу шаблона (строго ниже 50 %). Один и тот же
     * балл 60 % даёт разный ответ: по порогу 50 % вопрос повторяется, а
     * legacy-правилом — нет.
     */
    @Test
    void mixedDefinitionUsesNewAndLegacyRulesPerQuestion() {

        // 40 %, поля нет: legacy (40 < 50) — повторяется.
        UUID legacyWeak = id(1);
        // 60 %, порог 50 %: новое правило (60 >= 50) — повторяется.
        UUID newAbove = id(2);
        // 60 %, поля нет: legacy (60 < 50 — ложно) — не повторяется.
        UUID legacyStrong = id(3);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, scale(0, 10), "4"),
                        question(2, threshold(scale(0, 10), 50), "6"),
                        question(3, scale(0, 10), "6")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(legacyWeak, newAbove), selection.questionIds());
        assertFalse(selection.questionIds().contains(legacyStrong));
    }

    /**
     * Legacy без поля: прежнее правило v246 — повторяются вопросы
     * <b>строго ниже</b> 50 %. Ровно 50 % — уже не «слабый»: граница
     * не включается, поэтому поведение опубликованных до v249 опросов не
     * меняется.
     */
    @Test
    void legacyDefinitionKeepsStrictlyLowerRule() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, scale(0, 10), "4"),
                        question(2, scale(0, 10), "5"),
                        question(3, scale(0, 10), "6")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /** Порог 0 % на одном вопросе и legacy без поля: оба правила в одном наборе. */
    @Test
    void zeroThresholdWithLegacyMixIsStillPerQuestion() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, threshold(scale(0, 10), 0), "3"),
                        question(2, scale(0, 10), "9"),
                        question(3, scale(0, 10), "2")
                )
        );

        // Порог 0 % — вопрос 1; legacy — вопрос 3 (2 < 50); вопрос 2 (90 %) — нет.
        assertEquals(List.of(id(1), id(3)), selection.questionIds());
    }

    /**
     * Невалидный порог читается как отсутствие поля, то есть legacy-правило:
     * мусор в definition не должен молча переворачивать поведение уже
     * опубликованного опроса. 150 и -3 вне диапазона, "abc" — не число,
     * 50,5 — не целое.
     */
    @Test
    void invalidThresholdFallsBackToLegacyRule() {

        assertEquals(OptionalInt.empty(), SurveyRepeatSelector.repeatThreshold(
                node("{\"type\":\"scale\",\"repeatThreshold\":150}")));
        assertEquals(OptionalInt.empty(), SurveyRepeatSelector.repeatThreshold(
                node("{\"type\":\"scale\",\"repeatThreshold\":-3}")));
        assertEquals(OptionalInt.empty(), SurveyRepeatSelector.repeatThreshold(
                node("{\"type\":\"scale\",\"repeatThreshold\":\"abc\"}")));
        assertEquals(OptionalInt.empty(), SurveyRepeatSelector.repeatThreshold(
                node("{\"type\":\"scale\",\"repeatThreshold\":50.5}")));
        assertEquals(OptionalInt.empty(), SurveyRepeatSelector.repeatThreshold(
                node("{\"type\":\"scale\"}")));

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, node("""
                                {"type":"scale","scaleMin":0,"scaleMax":10,"repeatThreshold":150}
                                """), "2"),
                        question(2, node("""
                                {"type":"scale","scaleMin":0,"scaleMax":10,"repeatThreshold":"abc"}
                                """), "8")
                )
        );

        // Оба вопроса битые по порогу — legacy: 20 % < 50 % повторяется.
        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /**
     * Порог принимается числом и строкой; границы 0 и 100 включительно.
     */
    @Test
    void thresholdAcceptsNumberAndStringWithinRange() {

        assertEquals(OptionalInt.of(0), SurveyRepeatSelector.repeatThreshold(
                node("{\"repeatThreshold\":0}")));
        assertEquals(OptionalInt.of(50), SurveyRepeatSelector.repeatThreshold(
                node("{\"repeatThreshold\":\"50\"}")));
        assertEquals(OptionalInt.of(100), SurveyRepeatSelector.repeatThreshold(
                node("{\"repeatThreshold\":100}")));
        assertEquals(OptionalInt.of(75), SurveyRepeatSelector.repeatThreshold(
                node("{\"repeatThreshold\":\" 75 \"}")));
    }

    /** Вопрос без балла не проходит ни одно правило, даже с порогом 0 %. */
    @Test
    void questionWithoutScoreNeverRepeats() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, threshold(scale(0, 10), 0), "3"),
                        question(2, threshold(node("{\"type\":\"text\"}"), 0), "запись")
                )
        );

        assertEquals(List.of(id(1)), selection.questionIds());
    }

    // ── Абсолютный порог шаблона (миграция 38) ──────────────────────

    /**
     * Порог «меньше 3»: слабым считается вопрос, чей абсолютный балл
     * <b>строго меньше</b> порога. Балл 2 — слабый, ровно 3 — уже нет
     * (граница не включается), 0 — слабый.
     */
    @Test
    void absoluteThresholdKeepsStrictlyLowerScores() {

        UUID two = id(1);
        UUID three = id(2);
        UUID zero = id(3);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ABSOLUTE_3,
                START.minusDays(1),
                START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "3"),
                        question(3, scale(0, 10), "0")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(two, zero), selection.questionIds());
        assertFalse(selection.questionIds().contains(three));
    }

    /**
     * Абсолютный порог главнее процента: при пороге «меньше 3» вопрос с
     * баллом 4 слабым не считается, хотя при 50 % от максимума 10 (0,4 < 0,5)
     * он был бы слабым. Процент в настройках остаётся, но не читается.
     */
    @Test
    void absoluteThresholdWinsOverPercent() {

        UUID two = id(1);
        UUID four = id(2);
        UUID nine = id(3);

        SurveyRepeatSelector.Selection absolute = SurveyRepeatSelector.decide(
                ABSOLUTE_3,
                START.minusDays(1),
                START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "4"),
                        question(3, scale(0, 10), "9")
                )
        );

        assertEquals(List.of(two), absolute.questionIds());

        // Тот же набор ответов без абсолютного порога — процентное правило.
        SurveyRepeatSelector.Selection percent = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "4"),
                        question(3, scale(0, 10), "9")
                )
        );

        assertEquals(List.of(two, four), percent.questionIds());
        assertFalse(percent.questionIds().contains(nine));
    }

    /**
     * v255: порог вопроса <b>главнее</b> абсолютного порога шаблона. Раньше
     * (v254) шаблонный абсолютный порог перекрывал {@code question.repeatThreshold};
     * теперь приоритет обратный: вопрос-абсолют → вопрос-процент →
     * шаблон-абсолют → шаблон-процент.
     */
    @Test
    void questionThresholdWinsOverAbsoluteTemplate() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ABSOLUTE_3,
                START.minusDays(1),
                START,
                List.of(
                        question(1, threshold(scale(0, 10), 50), "2"),
                        question(2, threshold(scale(0, 10), 50), "9")
                )
        );

        /* 2/10 = 20 % < 50 % — вопрос 1 не проходит; 9/10 = 90 % — проходит.
           По шаблонному абсолютному порогу «меньше 3» повторялся бы вопрос 1,
           а вопрос 2 — нет: это и есть смена приоритета. */
        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(2)), selection.questionIds());
    }

    /**
     * v255: абсолютный порог <b>у вопроса</b> главнее шаблонного абсолютного
     * порога. Порог «меньше 5» при балле 4: шаблон «меньше 3» его бы не
     * отобрал, а собственный порог вопроса — отбирает.
     */
    @Test
    void questionAbsoluteWinsOverAbsoluteTemplate() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ABSOLUTE_3,
                START.minusDays(1),
                START,
                List.of(
                        question(1, absolute(scale(0, 10), 5), "2"),
                        question(2, absolute(scale(0, 10), 5), "4"),
                        question(3, absolute(scale(0, 10), 5), "9")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(1), id(2)), selection.questionIds());
    }

    /**
     * Абсолютный режим вопроса сравнивает балл, а не долю: при пороге 3 вопрос
     * с баллом 4 не повторяется, хотя по процентному правилу 50 % от шкалы
     * 0..10 (40 % < 50 %) он был бы «слабым» и попал бы в короткое
     * прохождение.
     */
    @Test
    void questionAbsoluteModeIgnoresPercentRule() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, absolute(scale(0, 10), 3), "2"),
                        question(2, absolute(scale(0, 10), 3), "4")
                )
        );

        /* Вопрос 1: 2 < 3 — повторяется. Вопрос 2: 4 >= 3 — нет, хотя 40 %
           от максимума ниже шаблонных 50 %. */
        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /**
     * Режим {@code "absolute"} без корректного числа не роняет отбор: вопрос
     * переходит к общему правилу шаблона. При шаблонном пороге «меньше 3»
     * (ABSOLUTE_3) повторяется только слабый вопрос 1.
     */
    @Test
    void absoluteModeWithoutValueFallsBackToTemplate() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ABSOLUTE_3,
                START.minusDays(1),
                START,
                List.of(
                        question(1, mode(scale(0, 10), "absolute"), "2"),
                        question(2, mode(scale(0, 10), "absolute"), "9")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /**
     * Битое значение в абсолютном режиме ({@code -3}, {@code 1001},
     * {@code "abc"}, дробь) — тоже «порога нет», а не исключение: общее
     * правило шаблона (по умолчанию 50 %) отбирает только слабый вопрос.
     * {@code 150} битым для абсолютного режима не считается: 150 — законный
     * балл из диапазона 0…1000.
     */
    @Test
    void brokenAbsoluteModeValueFallsBackToTemplate() {

        for (String raw : new String[]{"-3", "1001", "\"abc\"", "2.5"}) {

            JsonNode question = node("""
                    {"type":"scale","scaleMin":0,"scaleMax":10,
                     "repeatThresholdMode":"absolute","repeatThreshold":%s}
                    """.formatted(raw));

            SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                    ADAPTIVE,
                    START.minusDays(1),
                    START,
                    List.of(
                            question(1, question, "2"),
                            question(2, question, "9")
                    )
            );

            assertEquals(List.of(id(1)), selection.questionIds(), raw);
        }
    }

    /**
     * Порог вопроса в абсолютном режиме читается как балл, а не как процент:
     * 100 при шкале 0..100 — «слабее 100 баллов», и оба вопроса (2 и 99)
     * повторяются. Процентное правило с порогом 100 % отобрало бы только
     * вопрос со 100 баллами.
     */
    @Test
    void absoluteModeReadsAbsoluteValueNotPercent() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, absolute(scale(0, 100), 100), "2"),
                        question(2, absolute(scale(0, 100), 100), "99")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FULL, selection.repeatType());
        assertTrue(selection.full());
    }

    /** Абсолютный порог вопроса 0: «слабым» считается любой балл ниже нуля. */
    @Test
    void questionAbsoluteZeroThresholdRepeatsNothing() {

        assertEquals(OptionalInt.of(0), SurveyRepeatSelector.repeatThresholdAbsolute(
                node("{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":0}")));

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                START.minusDays(1),
                START,
                List.of(
                        question(1, absolute(scale(0, 10), 0), "0"),
                        question(2, absolute(scale(0, 10), 0), "1"),
                        question(3, absolute(scale(0, 10), 0), "2"),
                        question(4, absolute(scale(0, 10), 0), "5")
                )
        );

        /* Ни один не прошёл правило — фолбэк «до трёх вопросов с наименьшим
           относительным баллом»: вопросы 1, 2 и 3. */
        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(1), id(2), id(3)), selection.questionIds());
    }

    /** Верхняя граница абсолютного порога вопроса — 1000 включительно. */
    @Test
    void questionAbsoluteUpperBoundIsValid() {

        assertEquals(
                OptionalInt.of(1000),
                SurveyRepeatSelector.repeatThresholdAbsolute(
                        node("{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":1000}"))
        );
        assertEquals(
                OptionalInt.empty(),
                SurveyRepeatSelector.repeatThresholdAbsolute(
                        node("{\"repeatThresholdMode\":\"absolute\",\"repeatThreshold\":1001}"))
        );
        /* Значение 150 для процентного порога — вне 0..100, поэтому процентное
           правило его не читает и действует шаблон. */
        assertEquals(
                OptionalInt.empty(),
                SurveyRepeatSelector.repeatThreshold(
                        node("{\"repeatThresholdMode\":\"percent\",\"repeatThreshold\":150}"))
        );
    }

    /** Тип порога: только два значения; всё остальное и отсутствие — null. */
    @Test
    void thresholdModeIsRead() {

        assertEquals("percent", SurveyRepeatSelector.questionThresholdMode(
                node("{\"repeatThresholdMode\":\"percent\"}")));
        assertEquals("absolute", SurveyRepeatSelector.questionThresholdMode(
                node("{\"repeatThresholdMode\":\" Absolute \"}")));
        assertNull(SurveyRepeatSelector.questionThresholdMode(
                node("{\"repeatThresholdMode\":\"sometimes\"}")));
        assertNull(SurveyRepeatSelector.questionThresholdMode(
                node("{\"repeatThreshold\":40}")));
        assertNull(SurveyRepeatSelector.questionThresholdMode(null));
    }

    /** Абсолютного порога нет ({@code null}) — процентная логика не изменилась. */
    @Test
    void nullAbsoluteKeepsPercentRule() {

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                new SurveyRepeatSettings(SurveyRepeatSettings.MODE_ADAPTIVE, 7, 50, null),
                START.minusDays(1),
                START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "5"),
                        question(3, scale(0, 10), "4")
                )
        );

        assertEquals(List.of(id(1), id(3)), selection.questionIds());
    }

    /**
     * Абсолютный порог у вопроса без балла не срабатывает: текстовый вопрос,
     * вопрос без весов вариантов и ответ вне шкалы слабыми не считаются.
     */
    @Test
    void absoluteThresholdIgnoresQuestionsWithoutScore() {

        UUID scored = id(1);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ABSOLUTE_3,
                START.minusDays(1),
                START,
                List.of(
                        new SurveyRepeatSelector.Candidate(scored, 1, scale(0, 10), "2"),
                        new SurveyRepeatSelector.Candidate(
                                id(2), 2, node("{\"type\":\"text\"}"), "запись"),
                        new SurveyRepeatSelector.Candidate(id(3), 3, single("[]"), "Вариант"),
                        new SurveyRepeatSelector.Candidate(id(4), 4, scale(1, 5), "7")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(scored), selection.questionIds());
    }

    /**
     * «Слабых нет» и при абсолютном пороге: короткое прохождение — до трёх
     * вопросов с наименьшим <b>относительным</b> баллом (шкалы у вопросов
     * разные, поэтому сравнивать абсолютные значения нельзя).
     */
    @Test
    void absoluteThresholdFallbackTakesThreeLowestFractions() {

        UUID first = id(1);
        UUID second = id(2);
        UUID third = id(3);
        UUID fourth = id(4);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ABSOLUTE_3,
                START.minusDays(1),
                START,
                List.of(
                        question(1, scale(0, 10), "9"),
                        question(2, scale(0, 100), "80"),
                        question(3, scale(0, 10), "7"),
                        question(4, scale(0, 10), "10")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        // 0,7 (Q3) < 0,8 (Q2) < 0,9 (Q1) < 1,0 (Q4); порядок — как в опросе.
        assertEquals(List.of(first, second, third), selection.questionIds());
        assertFalse(selection.questionIds().contains(fourth));
    }

    /**
     * Границы абсолютного порога: 0 — не слабее ни один балл (строго меньше
     * нуля не бывает), поэтому набор полный через фолбэк из всех вопросов;
     * 1000 — слабыми становятся все оцениваемые вопросы, и набор совпадает с
     * полным, то есть помечается {@code full}.
     */
    @Test
    void absoluteThresholdBoundaries() {

        SurveyRepeatSettings zero = new SurveyRepeatSettings(
                SurveyRepeatSettings.MODE_ADAPTIVE, 7, 50, 0);

        SurveyRepeatSelector.Selection noneWeak = SurveyRepeatSelector.decide(
                zero,
                START.minusDays(1),
                START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9"),
                        question(3, scale(0, 10), "6"),
                        question(4, scale(0, 10), "8")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, noneWeak.repeatType());
        // Слабых нет — фолбэк: три наименьших относительных балла (0,2; 0,6; 0,8).
        assertEquals(List.of(id(1), id(3), id(4)), noneWeak.questionIds());

        SurveyRepeatSettings high = new SurveyRepeatSettings(
                SurveyRepeatSettings.MODE_ADAPTIVE, 7, 50, 1000);

        SurveyRepeatSelector.Selection allWeak = SurveyRepeatSelector.decide(
                high, START.minusDays(1), START, mixed());

        assertTrue(allWeak.full());
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, allWeak.repeatType());
    }

    /**
     * Абсолютный балл множественного выбора — сумма весов отмеченных
     * вариантов: «A; B» при пороге 3 даёт 2 (слабый), «A; B; C» — 3 (нет).
     */
    @Test
    void absoluteThresholdUsesSumOfMultipleChoice() {

        JsonNode question = node("""
                {"type":"multiple","options":["A","B","C"],"optionWeights":[1,1,1]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ABSOLUTE_3,
                START.minusDays(1),
                START,
                List.of(
                        new SurveyRepeatSelector.Candidate(id(1), 1, question, "A; B"),
                        new SurveyRepeatSelector.Candidate(id(2), 2, question, "A; B; C")
                )
        );

        assertEquals(List.of(id(1)), selection.questionIds());
    }

    // ── План таймлайна (v256) ───────────────────────────────────────

    /** Дата начала назначения для проверок плана. */
    private static final LocalDate PLAN_START = LocalDate.of(2026, 1, 5);

    /**
     * Первое прохождение всегда полное — даже если по плану этот день
     * пауза: пока опрос не пройден, отбирать «слабые» вопросы не из чего.
     */
    @Test
    void planFirstPassIsFullEvenInPauseBlock() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"pause"}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), null, START,
                List.of(question(1, single("[0,1,2]"), "Нет"))
        );

        assertTrue(selection.full());
        assertFalse(selection.skipped());
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, selection.repeatType());
    }

    /** Блок pause — прохождение не создаётся. */
    @Test
    void planPauseBlockSkipsPass() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full"},
                  {"fromDay":8,"toDay":30,"kind":"pause"}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START.plusDays(7)), START.minusDays(1), START,
                mixed()
        );

        assertTrue(selection.skipped());
    }

    /** Блок full — все вопросы и тип прохождения full. */
    @Test
    void planFullBlockGivesAllQuestions() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full"}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START.plusDays(3)), START.minusDays(1), START,
                mixed()
        );

        assertTrue(selection.full());
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, selection.repeatType());
    }

    /**
     * include = selected — только перечисленные вопросы и в порядке
     * определения; порог не применяется, поэтому вопрос с высоким баллом
     * (Q1, 90 %) тоже попадает в набор, хотя порог 40 % он не прошёл бы.
     */
    @Test
    void planSelectedBlockKeepsOnlyListedQuestions() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"selected",
                   "questionIds":[3,1],
                   "threshold":{"mode":"percent","value":40}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "9"),
                        question(2, scale(0, 10), "2"),
                        question(3, scale(0, 10), "5")
                )
        );

        assertFalse(selection.skipped());
        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(1), id(3)), selection.questionIds());
    }

    /**
     * include = below с единым порогом блока: вопрос слабее порога — в
     * наборе. Порог 40 %: Q1 (20 %) да, Q3 (40 %) нет — сравнение строгое,
     * Q2 (90 %) нет.
     */
    @Test
    void planBelowBlockUsesUniformThreshold() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":40}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9"),
                        question(3, scale(0, 10), "4")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /** Единый абсолютный порог блока: «балл строго меньше 3». */
    @Test
    void planBelowBlockUsesUniformAbsoluteThreshold() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"absolute","value":3}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "3"),
                        question(3, scale(0, 10), "8")
                )
        );

        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /**
     * Точечный порог вопроса в блоке главнее единого: Q2 при пороге 40 %
     * слабым не был бы (40 % — не «строго ниже»), но абсолютный порог 5 в
     * блоке делает его слабым.
     */
    @Test
    void planPerQuestionThresholdOverridesUniform() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":40},
                   "questionThresholds":{"2":{"mode":"absolute","value":5}}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "4"),
                        question(3, scale(0, 10), "9")
                )
        );

        assertEquals(List.of(id(1), id(2)), selection.questionIds());
    }

    /**
     * Единого порога нет ({@code uniformThreshold = false}) — действуют
     * пороги вопросов из определения (v249/v255): Q1 при своём пороге 60 %
     * слабый (50 %), Q2 при пороге 30 % — нет.
     */
    @Test
    void planFallsBackToQuestionThresholdFromDefinition() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below"}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, threshold(scale(0, 10), 60), "5"),
                        question(2, threshold(scale(0, 10), 30), "5")
                )
        );

        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /** Порогов нет ни в блоке, ни у вопросов — общий порог шаблона (50 %). */
    @Test
    void planFallsBackToTemplateThreshold() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below"}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9")
                )
        );

        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /**
     * Слабых нет — прежний фолбэк: до трёх вопросов с наименьшим
     * относительным баллом, тип прохождения остаётся типом блока.
     */
    @Test
    void planFallsBackToLowestScoresWhenNoWeakQuestions() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":1}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9"),
                        question(3, scale(0, 10), "6"),
                        question(4, scale(0, 10), "8")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(1), id(3), id(4)), selection.questionIds());
        assertFalse(selection.questionIds().contains(id(2)));
    }

    // ── Направление порога (v258) ───────────────────────────────────

    /**
     * {@code direction = greater} в процентном пороге блока: в набор попадают
     * вопросы <b>выше</b> порога. Порог 40 %: Q1 (20 %) — нет, Q2 (90 %) — да,
     * Q3 (ровно 40 %) — нет: сравнение строгое, как и у {@code less}.
     */
    @Test
    void planGreaterPercentThresholdSelectsQuestionsAbove() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":40,"direction":"greater"}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9"),
                        question(3, scale(0, 10), "4")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(2)), selection.questionIds());
    }

    /** {@code direction = greater} в абсолютном пороге блока: «балл строго выше 3». */
    @Test
    void planGreaterAbsoluteThresholdSelectsQuestionsAbove() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"absolute","value":3,"direction":"greater"}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "3"),
                        question(3, scale(0, 10), "8")
                )
        );

        // Ровно порог (3) не проходит: сравнение строгое, как и у «меньше 3».
        assertEquals(List.of(id(3)), selection.questionIds());
    }

    /** Явный {@code direction = less} — прежнее правило «ниже порога». */
    @Test
    void planExplicitLessDirectionKeepsWeakQuestions() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":40,"direction":"less"}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9"),
                        question(3, scale(0, 10), "4")
                )
        );

        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /**
     * Направление принадлежит выбранному порогу, а не блоку: точечный порог
     * вопроса с {@code greater} главнее общего порога блока с {@code less}
     * (первая ступень лестницы). Q1 идёт по общему порогу 40 % «ниже»
     * (20 % — да), Q2 — по своему порогу 40 % «выше» (90 % — да), Q3 по общему
     * порогу не попадает (60 % не ниже 40 %).
     */
    @Test
    void planPerQuestionGreaterThresholdOverridesUniformLess() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":40,"direction":"less"},
                   "questionThresholds":{"2":{"mode":"percent","value":40,
                                              "direction":"greater"}}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9"),
                        question(3, scale(0, 10), "6")
                )
        );

        assertEquals(List.of(id(1), id(2)), selection.questionIds());
    }

    /**
     * Лестница порогов сохраняет направление каждого порога: порог вопроса в
     * блоке ({@code greater}) главнее порога вопроса из определения, а порог из
     * определения направления не имеет и всегда сравнивает «ниже».
     */
    @Test
    void planThresholdLadderKeepsEachThresholdDirection() {

        // Блок без uniformThreshold: у Q1 свой порог «выше 80 %», у Q2 порога
        // нет — действует порог вопроса из определения «ниже 30 %».
        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "questionThresholds":{"1":{"mode":"percent","value":80,
                                              "direction":"greater"}}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, threshold(scale(0, 10), 10), "9"),
                        question(2, threshold(scale(0, 10), 30), "2")
                )
        );

        assertEquals(List.of(id(1), id(2)), selection.questionIds());

        // Обратное: порог вопроса из определения «ниже 30 %» не переворачивается
        // общим порогом блока с greater — направление принадлежит выбранному
        // порогу, а у порога из определения его нет (всегда less).
        RepeatPlan blockGreater = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "threshold":{"mode":"percent","value":30,"direction":"greater"}}
                ]}
                """);

        SurveyRepeatSelector.Selection fromDefinition = SurveyRepeatSelector.decide(
                ADAPTIVE, blockGreater, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, threshold(scale(0, 10), 30), "2"),
                        question(2, threshold(scale(0, 10), 30), "9")
                )
        );

        assertEquals(List.of(id(1)), fromDefinition.questionIds());
    }

    /**
     * Фолбэк «ни один вопрос не прошёл порог» при {@code greater}: берутся до
     * трёх вопросов с <b>наибольшим</b> относительным баллом (при равенстве —
     * раньше по опросу) и возвращаются в порядке определения. Тип прохождения
     * остаётся типом блока.
     */
    @Test
    void planFallsBackToHighestScoresWhenNoQuestionAbove() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":100,"direction":"greater"}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9"),
                        question(3, scale(0, 10), "6"),
                        question(4, scale(0, 10), "8")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        // Наибольшие баллы — Q2 (90 %), Q4 (80 %), Q3 (60 %); в наборе они
        // идут в порядке определения. Q1 (20 %) в фолбэк не попадает.
        assertEquals(List.of(id(2), id(3), id(4)), selection.questionIds());
        assertFalse(selection.questionIds().contains(id(1)));
    }

    /** Блок review — тип прохождения review (миграция 39), набор по порогу. */
    @Test
    void planReviewBlockGivesReviewRepeatType() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"review","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":50}}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9")
                )
        );

        assertEquals(SurveyRepeatSelector.REPEAT_REVIEW, selection.repeatType());
        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /**
     * review с include = all: набор полный, но тип прохождения остаётся
     * review — его задаёт блок, а не размер набора.
     */
    @Test
    void planReviewBlockWithAllQuestionsKeepsReviewType() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":30,"kind":"review","include":"all"}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START, mixed());

        assertTrue(selection.full());
        assertEquals(SurveyRepeatSelector.REPEAT_REVIEW, selection.repeatType());
    }

    /** День вне всех блоков плана — полный набор, а не пустое прохождение. */
    @Test
    void planDayOutsideBlocksGivesFullSet() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"pause"}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START.plusDays(10)), START.minusDays(1), START,
                mixed()
        );

        assertTrue(selection.full());
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, selection.repeatType());
    }

    /**
     * Определение без плана: правило периода прежнее — цикл истёк, набор
     * полный; план {@code null} ничего не меняет.
     */
    @Test
    void decideWithoutPlanKeepsLegacyRules() {

        SurveyRepeatSelector.Selection elapsed = SurveyRepeatSelector.decide(
                ADAPTIVE, (RepeatPlan) null, context(PLAN_START),
                START.minusDays(7), START, mixed()
        );

        assertTrue(elapsed.full());
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, elapsed.repeatType());

        SurveyRepeatSelector.Selection beforeCycle = SurveyRepeatSelector.decide(
                ADAPTIVE, (RepeatPlan) null, context(PLAN_START),
                START.minusDays(1), START, mixed()
        );

        assertFalse(beforeCycle.full());
        assertEquals(List.of(id(1)), beforeCycle.questionIds());
    }

    // ── Однодневное тестирование как источник (v257) ────────────────

    /**
     * План: тест дня 1 и период дней 2–30, который собирает вопросы по его
     * ответам (порог периода — единый, 50 %).
     */
    private static RepeatPlan testPlan() {
        return plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test"},
                  {"id":"p1","fromDay":2,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":50},
                   "sourceTestId":"t1"}
                ]}
                """);
    }

    /**
     * Период собирает вопросы по ответам тестирования, а не по последним
     * ответам: в тесте два вопроса выше нормы и один ниже — в период попадает
     * только он. Последние ответы дали бы другой набор (там слабый Q1), так
     * что тест различает источники.
     */
    @Test
    void planPeriodUsesAnswersOfTestPass() {

        RepeatPlan plan = testPlan();

        List<SurveyRepeatSelector.Candidate> lastAnswers = List.of(
                question(1, scale(0, 10), "2"),
                question(2, scale(0, 10), "9"),
                question(3, scale(0, 10), "9")
        );

        List<SurveyRepeatSelector.Candidate> testAnswers = List.of(
                question(1, scale(0, 10), "9"),
                question(2, scale(0, 10), "9"),
                question(3, scale(0, 10), "2")
        );

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                plan,
                context(PLAN_START.plusDays(3)),
                START.minusDays(1),
                START,
                lastAnswers,
                planBlockId -> "t1".equals(planBlockId) ? testAnswers : null
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(3)), selection.questionIds(),
                "слабым считается вопрос 3 — по ответам теста, а не по последним ответам");
        assertEquals("p1", selection.planBlockId());
    }

    /**
     * Тестирование ещё не пройдено: ответов нет — работает прежнее правило
     * (последние ответы), падения нет.
     */
    @Test
    void planPeriodFallsBackToLastAnswersWithoutTestPass() {

        RepeatPlan plan = testPlan();

        List<SurveyRepeatSelector.Candidate> lastAnswers = List.of(
                question(1, scale(0, 10), "2"),
                question(2, scale(0, 10), "9"),
                question(3, scale(0, 10), "9")
        );

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                plan,
                context(PLAN_START.plusDays(3)),
                START.minusDays(1),
                START,
                lastAnswers,
                planBlockId -> null
        );

        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, selection.repeatType());
        assertEquals(List.of(id(1)), selection.questionIds());
        assertEquals("p1", selection.planBlockId());
    }

    /** Ответы теста без единого балла — тоже фолбэк на прежнее правило. */
    @Test
    void planPeriodIgnoresEmptyTestAnswers() {

        RepeatPlan plan = testPlan();

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                plan,
                context(PLAN_START.plusDays(3)),
                START.minusDays(1),
                START,
                List.of(
                        question(1, scale(0, 10), "2"),
                        question(2, scale(0, 10), "9")
                ),
                planBlockId -> List.of()
        );

        assertEquals(List.of(id(1)), selection.questionIds());
    }

    /**
     * Тест-блок сам по себе создаёт прохождение: полный набор вопросов, тип
     * review (миграция 39) и id блока для survey_instances.plan_block_id.
     */
    @Test
    void planTestBlockCreatesReviewPassWithAllQuestions() {

        RepeatPlan plan = testPlan();

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                plan,
                context(PLAN_START),
                START.minusDays(1),
                START,
                mixed()
        );

        assertFalse(selection.skipped());
        assertEquals(SurveyRepeatSelector.REPEAT_REVIEW, selection.repeatType());
        assertTrue(selection.full());
        assertEquals("t1", selection.planBlockId());
    }

    /**
     * Первое прохождение по плану остаётся полным (прежнее правило), но связь
     * с блоком дня записывается: тест первого дня — обычное начало плана, и
     * период обязан найти его ответы по plan_block_id.
     */
    @Test
    void planFirstPassKeepsBlockLink() {

        RepeatPlan plan = testPlan();

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE,
                plan,
                context(PLAN_START.plusDays(3)),
                null,
                START,
                mixed()
        );

        assertTrue(selection.full());
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, selection.repeatType());
        assertEquals("p1", selection.planBlockId());
    }

    /** Блок без id всё равно работает: связь просто не записывается. */
    @Test
    void planBlockWithoutIdHasNoBlockLink() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full"}
                ]}
                """);

        SurveyRepeatSelector.Selection selection = SurveyRepeatSelector.decide(
                ADAPTIVE, plan, context(PLAN_START), START.minusDays(1), START, mixed());

        assertTrue(selection.full());
        assertNull(selection.planBlockId());
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private static UUID id(int number) {
        return UUID.fromString("00000000-0000-0000-0000-00000000000" + number);
    }

    /**
     * Пара вопросов для проверок периода: 20 % (legacy-правило — повторяется)
     * и 90 % (не повторяется). Короткое прохождение — {@code [id(1)]}, полное —
     * пустой список id.
     */
    private static List<SurveyRepeatSelector.Candidate> mixed() {
        return List.of(
                question(1, scale(0, 10), "2"),
                question(2, scale(0, 10), "9")
        );
    }

    private static RepeatPeriod weekly(int weekday) {
        return new RepeatPeriod(RepeatPeriod.WEEKLY, ADAPTIVE.cycleDays(), weekday, 1);
    }

    private static RepeatPeriod monthly(int monthDay) {
        return new RepeatPeriod(RepeatPeriod.MONTHLY, ADAPTIVE.cycleDays(), 1, monthDay);
    }

    /** План таймлайна из JSON-объекта {@code repeatPlan}. */
    private static RepeatPlan plan(String planJson) {

        JsonNode meta = node("{\"title\":\"Опрос\",\"repeatPlan\":" + planJson + "}");
        RepeatPlan plan = RepeatPlan.of(meta);

        if (plan == null) {
            throw new IllegalStateException("план не разобран: " + planJson);
        }

        return plan;
    }

    /** Контекст плана: дата прохождения и дата начала назначения. */
    private static SurveyRepeatSelector.PlanContext context(LocalDate date) {
        return new SurveyRepeatSelector.PlanContext(date, PLAN_START);
    }

    private static SurveyRepeatSelector.Selection decideOn(
            RepeatPeriod period,
            OffsetDateTime lastFullAt,
            OffsetDateTime instanceStart
    ) {

        return SurveyRepeatSelector.decide(ADAPTIVE, period, lastFullAt, instanceStart, mixed());
    }

    private static SurveyRepeatSelector.Candidate question(int number, JsonNode definition, String answer) {
        return new SurveyRepeatSelector.Candidate(id(number), number, definition, answer);
    }

    private static JsonNode single(String weights) {
        return node("""
                {"type":"single","options":["Нет","Иногда","Часто"],"optionWeights":%s}
                """.formatted(weights));
    }

    /** Вопрос definition с порогом повтора (v250): поле добавляется в копию узла. */
    private static JsonNode threshold(JsonNode question, int percent) {

        ObjectNode copy = ((ObjectNode) question).deepCopy();
        copy.put("repeatThreshold", percent);

        return copy;
    }

    /**
     * Вопрос definition с абсолютным порогом повтора (v255):
     * {@code repeatThresholdMode = "absolute"} и число баллов.
     */
    private static JsonNode absolute(JsonNode question, int value) {

        ObjectNode copy = ((ObjectNode) question).deepCopy();
        copy.put("repeatThresholdMode", "absolute");
        copy.put("repeatThreshold", value);

        return copy;
    }

    /** Вопрос definition только с типом порога (без числа) — v255. */
    private static JsonNode mode(JsonNode question, String mode) {

        ObjectNode copy = ((ObjectNode) question).deepCopy();
        copy.put("repeatThresholdMode", mode);

        return copy;
    }

    private static JsonNode scale(int min, int max) {
        return node("""
                {"type":"scale","scaleMin":%d,"scaleMax":%d}
                """.formatted(min, max));
    }

    private static JsonNode node(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
