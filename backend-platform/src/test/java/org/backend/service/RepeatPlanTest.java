package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.backend.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * План таймлайна адаптивного опроса (v256): разбор
 * {@code definition.meta.repeatPlan}, день плана, выбор блока по дате и
 * проверка payload конструктора — без БД и без часов.
 *
 * <h2>Что фиксируется</h2>
 *
 * <ul>
 *   <li>привязка {@code cycle}: день 1/8/15/30 цикла и переход на новый круг
 *       ({@code ((day − 1) % cycleDays) + 1});</li>
 *   <li>привязка {@code calendar}: число месяца (1/14/31), последний блок с
 *       {@code toDay = 31} растягивается до конца февраля;</li>
 *   <li>терпимое чтение: пустой/битый план — «плана нет», неизвестный
 *       {@code kind} — {@code full}, блок с {@code fromDay > toDay}
 *       отбрасывается;</li>
 *   <li>тип прохождения по виду блока: {@code full → full},
 *       {@code below → focused}, {@code review → review};</li>
 *   <li>{@code 400} при сохранении: план без блоков, пересечения,
 *       {@code fromDay > toDay}, дни вне диапазона, неизвестные
 *       {@code kind/include/mode}, пороги вне диапазона, {@code cycleDays}
 *       вне 7..90 и ссылки на несуществующие вопросы.</li>
 * </ul>
 */
class RepeatPlanTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ── День плана и выбор блока ────────────────────────────────────

    /**
     * Привязка cycle: день считается от даты назначения, блок выбирается по
     * дню цикла. План на 30 дней — блоки 1–7 полный, 8–14 ниже порога,
     * 15–21 обзор, 22–30 пауза. День 30 — пауза, день 31 — снова день 1
     * (полный блок нового круга).
     */
    @Test
    void cycleBlocksAreChosenByDayOfCycle() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"b1","fromDay":1,"toDay":7,"kind":"full"},
                  {"id":"b2","fromDay":8,"toDay":14,"kind":"below","include":"below"},
                  {"id":"b3","fromDay":15,"toDay":21,"kind":"review","include":"below"},
                  {"id":"b4","fromDay":22,"toDay":30,"kind":"pause"}
                ]}
                """);

        LocalDate start = LocalDate.of(2026, 1, 5);

        assertEquals("b1", block(plan, start, start));
        assertEquals("b2", block(plan, start.plusDays(7), start));
        assertEquals("b3", block(plan, start.plusDays(14), start));
        assertEquals("b4", block(plan, start.plusDays(29), start));

        // 31-й день — первый день второго круга.
        assertEquals(1, plan.dayOf(start.plusDays(30), start));
        assertEquals("b1", block(plan, start.plusDays(30), start));

        // 59-й день — 29-й день второго круга (последний круг паузы).
        assertEquals(29, plan.dayOf(start.plusDays(58), start));
        assertEquals("b4", block(plan, start.plusDays(58), start));

        assertTrue(plan.cycle());
        assertFalse(plan.calendar());
    }

    /** Привязка calendar: день — число месяца, 1/14/31 попадают в разные блоки. */
    @Test
    void calendarBlocksAreChosenByDayOfMonth() {

        RepeatPlan plan = plan("""
                {"anchoring":"calendar","blocks":[
                  {"id":"b1","fromDay":1,"toDay":13,"kind":"full"},
                  {"id":"b2","fromDay":14,"toDay":21,"kind":"below","include":"below"},
                  {"id":"b3","fromDay":22,"toDay":31,"kind":"review","include":"selected"}
                ]}
                """);

        assertEquals(1, plan.dayOf(LocalDate.of(2026, 1, 1), null));
        assertEquals("b1", block(plan, LocalDate.of(2026, 1, 1)));
        assertEquals("b2", block(plan, LocalDate.of(2026, 1, 14)));
        assertEquals("b3", block(plan, LocalDate.of(2026, 1, 31)));

        assertTrue(plan.calendar());
    }

    /**
     * Последний блок календарного плана с {@code toDay = 31} растягивается до
     * конца месяца: 28 февраля попадает в блок 21–31, хотя числа 31 в феврале
     * нет. Иначе пациент остался бы без опроса в последнюю неделю февраля.
     */
    @Test
    void calendarLastBlockStretchesToEndOfShortMonth() {

        RepeatPlan plan = plan("""
                {"anchoring":"calendar","blocks":[
                  {"id":"b1","fromDay":1,"toDay":20,"kind":"full"},
                  {"id":"b2","fromDay":21,"toDay":31,"kind":"below","include":"below"}
                ]}
                """);

        assertEquals("b1", block(plan, LocalDate.of(2026, 2, 20)));
        assertEquals("b2", block(plan, LocalDate.of(2026, 2, 21)));
        assertEquals("b2", block(plan, LocalDate.of(2026, 2, 28)));

        // Апрель короче на день — то же растяжение: 30-е в последнем блоке.
        assertEquals("b2", block(plan, LocalDate.of(2026, 4, 30)));
    }

    /** День вне блоков — {@code null}: набор в этом случае полный. */
    @Test
    void dayOutsideBlocksHasNoBlock() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"b1","fromDay":1,"toDay":7,"kind":"full"}
                ]}
                """);

        LocalDate start = LocalDate.of(2026, 1, 5);

        assertNull(block(plan, start.plusDays(7), start));
        assertNull(block(plan, start.plusDays(20), start));
    }

    // ── Терпимое чтение определения ─────────────────────────────────

    @Test
    void absentOrEmptyPlanReadsAsNoPlan() {

        assertNull(RepeatPlan.of(meta("{\"title\":\"Опрос\"}")));
        assertNull(RepeatPlan.of(meta("{\"repeatPlan\":{}}")));
        assertNull(RepeatPlan.of(meta("{\"repeatPlan\":{\"blocks\":[]}}")));
        assertNull(RepeatPlan.of(meta("{\"repeatPlan\":\"строка\"}")));
        assertNull(RepeatPlan.of(null));
    }

    /**
     * Битые блоки не роняют чтение: блок без дней и с обратным порядком
     * отбрасывается, неизвестный {@code kind} читается как {@code full},
     * неизвестный {@code include} — по виду блока.
     */
    @Test
    void brokenBlocksAreIgnoredOnRead() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":"30","blocks":[
                  {"id":"broken","fromDay":10,"toDay":3,"kind":"full"},
                  {"id":"nodays","kind":"below"},
                  {"id":"b2","fromDay":1,"toDay":7,"kind":"sometimes"},
                  "строка"
                ]}
                """);

        assertNotNull(plan);
        assertEquals(1, plan.blocks().size());
        assertEquals(30, plan.cycleDays());
        assertEquals(RepeatPlan.KIND_FULL, plan.blocks().get(0).kind());
    }

    @Test
    void blockFieldsAreParsed() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":14,"blocks":[
                  {"id":"b1","fromDay":1,"toDay":7,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":40},
                   "questionThresholds":{"1":{"mode":"absolute","value":3}},
                   "questionIds":[1,2],
                   "affectsNext":true,
                   "patientTitle":"Недельный обзор"}
                ]}
                """);

        RepeatPlan.Block block = plan.blocks().get(0);

        assertEquals("b1", block.id());
        assertEquals(1, block.fromDay());
        assertEquals(7, block.toDay());
        assertTrue(block.uniformThreshold());
        assertTrue(block.affectsNext());
        assertTrue(block.threshold().percent());
        assertEquals(40, block.threshold().value());
        assertTrue(block.questionThresholds().get("1").absolute());
        assertEquals(3, block.questionThresholds().get("1").value());
        assertEquals(List.of("1", "2"), block.questionIds());
        assertEquals("Недельный обзор", block.patientTitle());
        assertEquals(14, plan.cycleDays());
    }

    /** Порог вне диапазона при чтении — «порога нет», а не исключение. */
    @Test
    void invalidThresholdIsIgnoredOnRead() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"b1","fromDay":1,"toDay":7,"kind":"below","include":"below",
                   "threshold":{"mode":"percent","value":0},
                   "questionThresholds":{"1":{"mode":"absolute","value":5000}}}
                ]}
                """);

        assertNull(plan.blocks().get(0).threshold());
        assertTrue(plan.blocks().get(0).questionThresholds().isEmpty());
    }

    /**
     * Направление порога (v258) читается и у общего порога блока, и у каждого
     * порога в {@code questionThresholds}. Отсутствие поля и неизвестное
     * значение — {@code less}: планы, сохранённые до появления поля, не меняют
     * поведения, а опечатка в уже сохранённом определении не роняет генератор.
     * Регистр не значим, как и у {@code mode}.
     */
    @Test
    void thresholdDirectionIsParsedAndDefaultsToLess() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"b1","fromDay":1,"toDay":7,"kind":"below","include":"below",
                   "threshold":{"mode":"percent","value":40,"direction":"greater"},
                   "questionThresholds":{
                     "1":{"mode":"absolute","value":3,"direction":"greater"},
                     "2":{"mode":"absolute","value":3,"direction":"LESS"},
                     "3":{"mode":"percent","value":50}}},
                  {"id":"b2","fromDay":8,"toDay":14,"kind":"below","include":"below",
                   "threshold":{"mode":"absolute","value":2,"direction":"up"}}
                ]}
                """);

        RepeatPlan.Threshold greater = plan.blocks().get(0).threshold();

        assertEquals(40, greater.value());
        assertEquals(RepeatPlan.THRESHOLD_DIRECTION_GREATER, greater.direction());
        assertTrue(greater.greater());
        assertFalse(greater.less());

        assertTrue(plan.blocks().get(0).questionThresholds().get("1").greater());
        assertEquals(RepeatPlan.THRESHOLD_DIRECTION_LESS,
                plan.blocks().get(0).questionThresholds().get("2").direction());

        // Поля нет — прежнее правило «строго ниже порога».
        RepeatPlan.Threshold absent = plan.blocks().get(0).questionThresholds().get("3");
        assertEquals(RepeatPlan.THRESHOLD_DIRECTION_LESS, absent.direction());
        assertFalse(absent.greater());

        // Неизвестное значение читается как less, порог при этом сохраняется.
        RepeatPlan.Threshold unknown = plan.blocks().get(1).threshold();
        assertNotNull(unknown);
        assertEquals(2, unknown.value());
        assertFalse(unknown.greater());
        assertEquals(RepeatPlan.THRESHOLD_DIRECTION_LESS, unknown.direction());
    }

    /**
     * Сравнение с учётом направления строгое в обе стороны: ровно порог не
     * попадает ни в {@code less}, ни в {@code greater}; проценты сравниваются
     * по долям, чтобы ровные 70 % не «проскакивали» из-за double.
     */
    @Test
    void thresholdMatchesRespectsDirection() {

        RepeatPlan.Threshold lessPercent = RepeatPlan.Threshold.percentOf(40);
        RepeatPlan.Threshold greaterPercent =
                new RepeatPlan.Threshold(RepeatPlan.THRESHOLD_MODE_PERCENT, 40,
                        RepeatPlan.THRESHOLD_DIRECTION_GREATER);

        // 20 % и 60 %: у «меньше» проходит только 20 %, у «больше» — только 60 %.
        assertTrue(lessPercent.matches(2, 0.2));
        assertFalse(lessPercent.matches(6, 0.6));
        assertFalse(greaterPercent.matches(2, 0.2));
        assertTrue(greaterPercent.matches(6, 0.6));

        // Ровно порог (40 %) не проходит ни туда, ни туда.
        assertFalse(lessPercent.matches(4, 0.4));
        assertFalse(greaterPercent.matches(4, 0.4));

        RepeatPlan.Threshold lessAbsolute = RepeatPlan.Threshold.absoluteOf(3);
        RepeatPlan.Threshold greaterAbsolute =
                new RepeatPlan.Threshold(RepeatPlan.THRESHOLD_MODE_ABSOLUTE, 3,
                        RepeatPlan.THRESHOLD_DIRECTION_GREATER);

        assertTrue(lessAbsolute.matches(2, 0.2));
        assertFalse(lessAbsolute.matches(3, 0.3));
        assertFalse(greaterAbsolute.matches(2, 0.2));
        assertTrue(greaterAbsolute.matches(8, 0.8));
        assertFalse(greaterAbsolute.matches(3, 0.3));

        // Ровные 70 % при пороге 70 %: сравнение по долям, а не по процентам.
        RepeatPlan.Threshold seventy = RepeatPlan.Threshold.percentOf(70);
        assertFalse(seventy.matches(7, 0.7));
    }

    // ── Тип прохождения ─────────────────────────────────────────────

    @Test
    void repeatTypeFollowsBlockKind() {

        assertEquals(SurveyRepeatSelector.REPEAT_FULL,
                SurveyRepeatSelector.repeatTypeOf(RepeatPlan.KIND_FULL));
        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED,
                SurveyRepeatSelector.repeatTypeOf(RepeatPlan.KIND_BELOW));
        assertEquals(SurveyRepeatSelector.REPEAT_REVIEW,
                SurveyRepeatSelector.repeatTypeOf(RepeatPlan.KIND_REVIEW));

        // Неизвестный/пустой вид — «плана нет», то есть полное прохождение.
        assertEquals(SurveyRepeatSelector.REPEAT_FULL, SurveyRepeatSelector.repeatTypeOf(null));
        assertEquals(SurveyRepeatSelector.REPEAT_FULL,
                SurveyRepeatSelector.repeatTypeOf("sometimes"));
        // Тестирование пишется типом review: CHECK миграции 39 не расширялся,
        // тождество прохождения задаёт survey_instances.plan_block_id.
        assertEquals(SurveyRepeatSelector.REPEAT_REVIEW,
                SurveyRepeatSelector.repeatTypeOf(RepeatPlan.KIND_TEST));

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full"},
                  {"fromDay":8,"toDay":14,"kind":"below","include":"below"},
                  {"fromDay":15,"toDay":21,"kind":"review","include":"below"}
                ]}
                """);

        assertEquals(SurveyRepeatSelector.REPEAT_FULL, plan.blocks().get(0).repeatType());
        assertEquals(SurveyRepeatSelector.REPEAT_FOCUSED, plan.blocks().get(1).repeatType());
        assertEquals(SurveyRepeatSelector.REPEAT_REVIEW, plan.blocks().get(2).repeatType());
    }

    // ── Проверка payload при сохранении ─────────────────────────────

    /** Корректный план с паузой, порогами и выбранными вопросами — без ошибок. */
    @Test
    void validPlanPassesValidation() {

        validate("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"b1","fromDay":1,"toDay":7,"kind":"full","include":"all"},
                  {"id":"b2","fromDay":8,"toDay":14,"kind":"below","include":"below",
                   "threshold":{"mode":"percent","value":40},
                   "questionThresholds":{"1":{"mode":"absolute","value":3}}},
                  {"id":"b3","fromDay":15,"toDay":21,"kind":"review","include":"selected",
                   "questionIds":[1,3]},
                  {"id":"b4","fromDay":22,"toDay":30,"kind":"pause"}
                ]}
                """);
    }

    @Test
    void planWithoutBlocksIs400() {
        assertPlanRejected("{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":[]}", "блок");
        assertPlanRejected("{\"anchoring\":\"cycle\",\"cycleDays\":30}", "блок");
    }

    @Test
    void overlappingBlocksAre400() {
        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full"},
                  {"fromDay":5,"toDay":10,"kind":"below","include":"below"}
                ]}
                """, "пересека");

        // Полное совпадение — тоже пересечение.
        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full"},
                  {"fromDay":1,"toDay":7,"kind":"pause"}
                ]}
                """, "пересека");
    }

    @Test
    void fromDayAfterToDayIs400() {
        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":8,"toDay":7,"kind":"full"}
                ]}
                """, "больше toDay");
    }

    @Test
    void daysOutsideRangeAre400() {
        // Цикл: дни ограничены cycleDays.
        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":31,"kind":"full"}
                ]}
                """, "вне диапазона");

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":0,"toDay":7,"kind":"full"}
                ]}
                """, "вне диапазона");

        // Календарь: 1..31.
        assertPlanRejected("""
                {"anchoring":"calendar","blocks":[
                  {"fromDay":1,"toDay":32,"kind":"full"}
                ]}
                """, "вне диапазона");
    }

    @Test
    void unknownKindIncludeAndThresholdModeAre400() {
        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"sometimes"}
                ]}
                """, "kind");

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full","include":"weak"}
                ]}
                """, "include");

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"below","include":"below",
                   "threshold":{"mode":"ratio","value":40}}
                ]}
                """, "threshold.mode");
    }

    @Test
    void thresholdsOutsideRangeAre400() {
        for (String threshold : new String[]{
                "{\"mode\":\"percent\",\"value\":0}",
                "{\"mode\":\"percent\",\"value\":101}",
                "{\"mode\":\"absolute\",\"value\":-1}",
                "{\"mode\":\"absolute\",\"value\":1001}",
                "{\"mode\":\"percent\",\"value\":\"abc\"}"
        }) {
            assertPlanRejected("""
                    {"anchoring":"cycle","cycleDays":30,"blocks":[
                      {"fromDay":1,"toDay":7,"kind":"below","include":"below",
                       "threshold":%s}
                    ]}
                    """.formatted(threshold), "threshold");
        }
    }

    /**
     * Направление порога (v258) при сохранении: {@code less|greater} допустимо
     * и в общем пороге блока, и в {@code questionThresholds}, и в тест-блоке
     * ({@code kind = test}); отсутствие поля — тоже допустимо, это прежнее
     * «строго ниже порога».
     */
    @Test
    void thresholdDirectionValuesPassValidation() {

        validate("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test",
                   "uniformThreshold":true,
                   "threshold":{"mode":"absolute","value":3,"direction":"greater"},
                   "questionThresholds":{"1":{"mode":"percent","value":40,
                                              "direction":"greater"}}},
                  {"id":"b1","fromDay":2,"toDay":30,"kind":"below","include":"below",
                   "threshold":{"mode":"percent","value":40,"direction":"less"}}
                ]}
                """);

        // Нет поля — допустимо (старые клиенты): направление не требуется.
        validate("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"below","include":"below",
                   "threshold":{"mode":"percent","value":40},
                   "questionThresholds":{"1":{"mode":"absolute","value":3}}}
                ]}
                """);
    }

    /**
     * Неизвестное направление порога — {@code 400} до записи: молчаливое
     * чтение {@code "up"} как {@code less} показало бы врачу в блоке «выше
     * порога» совсем не те вопросы.
     */
    @Test
    void unknownThresholdDirectionIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"below","include":"below",
                   "threshold":{"mode":"percent","value":40,"direction":"up"}}
                ]}
                """, "direction");

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"below","include":"below",
                   "questionThresholds":{"1":{"mode":"absolute","value":3,
                                              "direction":"below"}}}
                ]}
                """, "direction");

        // Число вместо строки — тоже не направление.
        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"below","include":"below",
                   "threshold":{"mode":"absolute","value":3,"direction":1}}
                ]}
                """, "direction");

        // Объект/массив на месте направления — 400, а не «поля нет».
        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":1,"kind":"test","id":"t1",
                   "threshold":{"mode":"absolute","value":3,
                                "direction":{"value":"greater"}}}
                ]}
                """, "direction");
    }

    @Test
    void unknownQuestionReferencesAre400() {
        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full","include":"selected",
                   "questionIds":[1,99]}
                ]}
                """, "99");

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"below","include":"below",
                   "questionThresholds":{"99":{"mode":"percent","value":40}}}
                ]}
                """, "99");
    }

    @Test
    void cycleDaysOutsideRangeIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":6,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full"}
                ]}
                """, "cycleDays");

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":91,"blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full"}
                ]}
                """, "cycleDays");

        // В режиме цикла период обязателен.
        assertPlanRejected("""
                {"anchoring":"cycle","blocks":[
                  {"fromDay":1,"toDay":7,"kind":"full"}
                ]}
                """, "cycleDays");
    }

    /** В календарном режиме cycleDays не используется — отсутствие допустимо. */
    @Test
    void calendarPlanDoesNotRequireCycleDays() {

        validate("""
                {"anchoring":"calendar","blocks":[
                  {"fromDay":1,"toDay":31,"kind":"full"}
                ]}
                """);

        validate("""
                {"anchoring":"calendar","cycleDays":90,"blocks":[
                  {"fromDay":1,"toDay":31,"kind":"full"}
                ]}
                """);
    }

    @Test
    void planThatIsNotObjectIs400() {
        assertPlanRejected("\"строка\"", "JSON-объект");
    }

    /** Определение без плана проверку не проходит вовсе — сохранение как раньше. */
    @Test
    void surveyWithoutPlanPasses() {

        RepeatPlan.validate(survey("{\"title\":\"Опрос\"}", questions()));
        RepeatPlan.validate(survey("{\"title\":\"Опрос\",\"repeatMode\":\"adaptive\"}", questions()));
        RepeatPlan.validate(null);
    }

    // ── Однодневное тестирование и sourceTestId (v257) ──────────────

    /**
     * Тест-блок читается как обычный блок со своими полями: вид {@code test},
     * {@code include} по умолчанию {@code all} (ответы теста — источник для
     * периодов, обрезать их без просьбы врача нельзя), найден по id через
     * {@link RepeatPlan#testBlock}.
     */
    @Test
    void testBlockIsParsedAndFoundById() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test",
                   "uniformThreshold":true,
                   "threshold":{"mode":"absolute","value":3},
                   "questionThresholds":{"2":{"mode":"percent","value":40}}},
                  {"id":"p1","fromDay":2,"toDay":30,"kind":"below","include":"below"}
                ]}
                """);

        RepeatPlan.Block test = plan.blocks().get(0);

        assertTrue(test.test());
        assertEquals(RepeatPlan.KIND_TEST, test.kind());
        assertEquals(RepeatPlan.INCLUDE_ALL, test.include());
        assertTrue(test.uniformThreshold());
        assertEquals(3, test.threshold().value());
        assertEquals(40, test.questionThresholds().get("2").value());
        assertNull(test.sourceTestId());

        // Вид test → прохождение типа review (CHECK миграции 39 не расширялся).
        assertEquals(SurveyRepeatSelector.REPEAT_REVIEW, test.repeatType());

        assertEquals(test, plan.testBlock("t1"));
        assertNull(plan.testBlock("p1"), "период не является тестированием");
        assertNull(plan.testBlock("нет-такого"));
        assertNull(plan.testBlock(null));
    }

    /** Период со ссылкой на тестирование: ссылка разрешается при чтении. */
    @Test
    void sourceTestIdIsResolvedOnRead() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test"},
                  {"id":"p1","fromDay":2,"toDay":30,"kind":"below","include":"below",
                   "sourceTestId":"t1","threshold":{"mode":"percent","value":40}}
                ]}
                """);

        RepeatPlan.Block period = plan.blocks().get(1);

        assertEquals("t1", period.sourceTestId());
        assertTrue(period.usesTestAnswers());
        assertFalse(plan.blocks().get(0).usesTestAnswers());
    }

    /**
     * Терпимое чтение: битая или бесполезная ссылка снимается, а не роняет
     * создание прохождения. Снимаются: ссылка на несуществующий блок, на не
     * тест-блок, на тест не строго раньше периода и ссылка на себя.
     */
    @Test
    void brokenTestReferencesAreIgnoredOnRead() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"f1","fromDay":1,"toDay":1,"kind":"full"},
                  {"id":"t9","fromDay":9,"toDay":9,"kind":"test"},
                  {"id":"p1","fromDay":2,"toDay":2,"kind":"below","include":"below",
                   "sourceTestId":"missing"},
                  {"id":"p2","fromDay":3,"toDay":3,"kind":"below","include":"below",
                   "sourceTestId":"f1"},
                  {"id":"p3","fromDay":4,"toDay":4,"kind":"below","include":"below",
                   "sourceTestId":"t9"},
                  {"id":"p4","fromDay":5,"toDay":5,"kind":"below","include":"below",
                   "sourceTestId":"p4"},
                  {"id":"p5","fromDay":10,"toDay":11,"kind":"below","include":"below",
                   "sourceTestId":"t9"}
                ]}
                """);

        for (RepeatPlan.Block block : plan.blocks()) {
            if ("p5".equals(block.id())) {
                // Тест дня 9 действительно раньше периода дней 10–11.
                assertEquals("t9", block.sourceTestId(), block.id());
            } else if (block.id() != null && block.id().startsWith("p")) {
                assertNull(block.sourceTestId(), block.id());
            }
        }
    }

    /**
     * Тест длиннее одного дня при чтении не обрезается и не отбрасывается: он
     * живёт как тест на своём диапазоне, а ссылка на него действует, если он
     * заканчивается раньше периода. Обрезка до одного дня объявила бы
     * остальные дни дырой в плане и отдала бы по ним полный набор — потеря
     * данных пациента ради формальности. Строгая проверка — при сохранении.
     */
    @Test
    void multiDayTestBlockIsReadAsIs() {

        RepeatPlan plan = plan("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":3,"kind":"test"},
                  {"id":"p1","fromDay":4,"toDay":30,"kind":"below","include":"below",
                   "sourceTestId":"t1"}
                ]}
                """);

        RepeatPlan.Block test = plan.testBlock("t1");

        assertNotNull(test);
        assertEquals(1, test.fromDay());
        assertEquals(3, test.toDay());
        assertTrue(test.test());
        assertEquals("t1", plan.blocks().get(1).sourceTestId());
    }

    /** Корректный план с тестированием и периодом проходит проверку. */
    @Test
    void validTestPlanPassesValidation() {

        validate("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test"},
                  {"id":"p1","fromDay":2,"toDay":30,"kind":"below","include":"below",
                   "uniformThreshold":true,
                   "threshold":{"mode":"percent","value":40},
                   "questionThresholds":{"1":{"mode":"absolute","value":3}},
                   "sourceTestId":"t1"}
                ]}
                """);

        // Календарная привязка: то же правило на числах месяца.
        validate("""
                {"anchoring":"calendar","blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test"},
                  {"id":"p1","fromDay":2,"toDay":31,"kind":"below","include":"below",
                   "sourceTestId":"t1"}
                ]}
                """);
    }

    /** Тест обязан занимать ровно один день: «тест на неделю» — это период. */
    @Test
    void testBlockLongerThanOneDayIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":2,"kind":"test"}
                ]}
                """, "ровно");
    }

    /** На тест-блок нельзя ссылаться из него самого. */
    @Test
    void testBlockWithSourceTestIdIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test"},
                  {"id":"t2","fromDay":3,"toDay":3,"kind":"test","sourceTestId":"t1"}
                ]}
                """, "не может ссылаться");

        // В том числе на самого себя.
        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test","sourceTestId":"t1"}
                ]}
                """, "не может ссылаться");
    }

    /** Тест без id нельзя указать в sourceTestId — значит, и сохранять нельзя. */
    @Test
    void testBlockWithoutIdIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"fromDay":1,"toDay":1,"kind":"test"}
                ]}
                """, "должен задавать id");
    }

    /** Ссылка на блок, которого нет в плане. */
    @Test
    void unknownSourceTestIdIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"p1","fromDay":2,"toDay":30,"kind":"below","include":"below",
                   "sourceTestId":"missing"}
                ]}
                """, "которого нет в плане");
    }

    /** Источником ответов может быть только тестирование. */
    @Test
    void sourceTestIdToNonTestBlockIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"f1","fromDay":1,"toDay":1,"kind":"full"},
                  {"id":"p1","fromDay":2,"toDay":30,"kind":"below","include":"below",
                   "sourceTestId":"f1"}
                ]}
                """, "только тестирование");
    }

    /** Ссылка на себя: тестирование должно быть отдельным блоком. */
    @Test
    void sourceTestIdToSelfIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"p1","fromDay":2,"toDay":30,"kind":"below","include":"below",
                   "sourceTestId":"p1"}
                ]}
                """, "на сам этот блок");
    }

    /**
     * Ссылка вперёд: тестирование должно заканчиваться строго раньше периода,
     * иначе ответов теста в момент создания прохождения ещё нет.
     */
    @Test
    void sourceTestIdLaterThanPeriodIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"p1","fromDay":1,"toDay":10,"kind":"below","include":"below",
                   "sourceTestId":"t1"},
                  {"id":"t1","fromDay":20,"toDay":20,"kind":"test"}
                ]}
                """, "строго раньше");
    }

    /** Два блока с одним id — ссылка неоднозначна, это 400. */
    @Test
    void duplicateBlockIdsAre400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test"},
                  {"id":"t1","fromDay":3,"toDay":3,"kind":"test"},
                  {"id":"p1","fromDay":4,"toDay":30,"kind":"below","include":"below",
                   "sourceTestId":"t1"}
                ]}
                """, "уникален");
    }

    /** {@code sourceTestId} не строка и не число — 400, а не молчаливое «нет ссылки». */
    @Test
    void nonScalarSourceTestIdIs400() {

        assertPlanRejected("""
                {"anchoring":"cycle","cycleDays":30,"blocks":[
                  {"id":"t1","fromDay":1,"toDay":1,"kind":"test"},
                  {"id":"p1","fromDay":2,"toDay":30,"kind":"below","include":"below",
                   "sourceTestId":{"id":"t1"}}
                ]}
                """, "sourceTestId");
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** План из JSON-объекта {@code repeatPlan}. */
    private static RepeatPlan plan(String planJson) {

        RepeatPlan plan = RepeatPlan.of(meta("{\"title\":\"Опрос\",\"repeatPlan\":" + planJson + "}"));

        assertNotNull(plan, () -> "план не разобран: " + planJson);
        return plan;
    }

    private static String block(RepeatPlan plan, LocalDate date) {
        return blockOrNull(plan, date, null);
    }

    private static String block(RepeatPlan plan, LocalDate date, LocalDate start) {
        return blockOrNull(plan, date, start);
    }

    private static String blockOrNull(RepeatPlan plan, LocalDate date, LocalDate start) {

        RepeatPlan.Block block = plan.blockFor(date, start);

        return block == null ? null : block.id();
    }

    /** Валидация плана из JSON-объекта {@code repeatPlan} с тремя вопросами. */
    private static void validate(String planJson) {
        RepeatPlan.validate(survey(
                "{\"title\":\"Опрос\",\"repeatPlan\":" + planJson + "}", questions()));
    }

    /** План должен быть отклонён с {@code 400} и текстом, содержащим {@code hint}. */
    private static void assertPlanRejected(String planJson, String hint) {

        String surveyJson = "{\"title\":\"Опрос\",\"repeatPlan\":" + planJson + "}";

        assertThatThrownBy(() -> RepeatPlan.validate(survey(surveyJson, questions())))
                .as(planJson)
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {

                    ApiException api = (ApiException) error;

                    assertThat(api.status()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(api.getMessage()).contains(hint);
                });
    }

    // ── Вспомогательное: JSON ───────────────────────────────────────

    private static JsonNode meta(String json) {
        return node(json);
    }
    private static JsonNode survey(String metaJson, String questionsJson) {
        return node("{\"meta\":" + metaJson + ",\"questions\":" + questionsJson + "}");
    }

    private static String questions() {
        return """
                [
                  {"id":1,"type":"scale","text":"Q1"},
                  {"id":2,"type":"scale","text":"Q2"},
                  {"id":3,"type":"scale","text":"Q3"}
                ]
                """;
    }

    private static JsonNode node(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
