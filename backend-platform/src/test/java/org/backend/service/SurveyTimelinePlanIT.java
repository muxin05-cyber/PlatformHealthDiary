package org.backend.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.backend.dto.AnswerDto;
import org.backend.dto.SurveyDefinitionDto;
import org.backend.dto.SurveyDraftSummaryDto;
import org.backend.dto.SurveyInstanceDto;
import org.backend.dto.SurveyQuestionDto;
import org.backend.exception.ApiException;
import org.backend.time.MutableClock;
import org.backend.time.ScheduleTime;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * План таймлайна адаптивного опроса (v256) на живой базе
 * {@code healthdiary_test}.
 *
 * <h2>Что проверяется</h2>
 *
 * <ol>
 *   <li>план сохраняется как часть определения ({@code definition.meta.repeatPlan})
 *       и возвращается из {@code GET /api/constructor/surveys/{id}} без
 *       переписывания; определение без плана сохраняется как раньше;</li>
 *   <li>некорректный план — {@code 400} до записи, с понятным текстом;</li>
 *   <li>генератор создаёт прохождения по дням плана: полный набор в блоке
 *       {@code full}, «слабые» вопросы в {@code below}, обзор в
 *       {@code review}, ничего в {@code pause}; тип прохождения —
 *       {@code full}/{@code focused}/{@code review} —
 *       записывается в {@code survey_instances.repeat_type};</li>
 *   <li>направление порога {@code direction} (v258) сохраняется в определении
 *       (и у общего порога блока, и в {@code questionThresholds}) и
 *       учитывается генератором: при {@code greater} в набор попадают вопросы
 *       выше порога;</li>
 *   <li>CHECK {@code survey_instances_repeat_type_check} (миграция 39)
 *       пропускает {@code review} и по-прежнему отвергает неизвестные
 *       значения.</li>
 * </ol>
 *
 * <p>День плана считается от даты {@code starts_at} назначения, поэтому тест
 * параметризован смещением даты: 0 — полный блок, 7 — восьмой день (блок
 * «ниже порога»), 14 — пятнадцатый (обзор), 21 — двадцать второй (пауза).
 * Баллы берутся из {@code optionWeights} определения — как их задаёт
 * конструктор ({@link SurveyQuestionScore}).
 *
 * <p>Тест идёт в транзакции и откатывается.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Transactional
class SurveyTimelinePlanIT {

    private static final ZoneId MSK = ZoneId.of("Europe/Moscow");

    /** Время расписания раньше текущего момента: завершение не уезжает в будущее. */
    private static final LocalTime EARLY = LocalTime.of(0, 5);

    /**
     * План на 30 дней: неделя полная, неделя «по слабым» с единым порогом
     * 40 %, неделя обзора с выбранным вопросом, неделя паузы.
     */
    private static final String REPEAT_PLAN = """
            {
              "anchoring": "cycle",
              "cycleDays": 30,
              "blocks": [
                {"id": "b1", "fromDay": 1, "toDay": 7, "kind": "full",
                 "include": "all", "patientTitle": "Неделя 1"},
                {"id": "b2", "fromDay": 8, "toDay": 14, "kind": "below",
                 "include": "below", "uniformThreshold": true,
                 "threshold": {"mode": "percent", "value": 40},
                 "affectsNext": true, "patientTitle": "Неделя 2"},
                {"id": "b3", "fromDay": 15, "toDay": 21, "kind": "review",
                 "include": "selected", "questionIds": [2],
                 "patientTitle": "Обзор"},
                {"id": "b4", "fromDay": 22, "toDay": 30, "kind": "pause",
                 "patientTitle": "Пауза"}
              ]
            }
            """;

    /** Определение версии: три вопроса «Нет/Иногда/Часто» с весами 0/1/2. */
    private static final String DEFINITION = """
            {
              "meta": {"title": "ИТ план таймлайна", "repeatPlan": %s},
              "sections": [{"id": 1, "title": "Раздел", "order": 1}],
              "questions": [
                {"id": 1, "type": "single", "text": "Q1",
                 "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]},
                {"id": 2, "type": "single", "text": "Q2",
                 "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]},
                {"id": 3, "type": "single", "text": "Q3",
                 "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]}
              ],
              "rules": []
            }
            """.formatted(REPEAT_PLAN);

    /**
     * План с однодневным тестированием (v257): день 1 — полный, день 2 —
     * тест, дни 3–4 — полный, дни 5–30 — период, который собирает вопросы по
     * ответам теста, а не по последним ответам.
     */
    private static final String TEST_PLAN = """
            {
              "anchoring": "cycle",
              "cycleDays": 30,
              "blocks": [
                {"id": "f0", "fromDay": 1, "toDay": 1, "kind": "full"},
                {"id": "t1", "fromDay": 2, "toDay": 2, "kind": "test",
                 "patientTitle": "Тестирование"},
                {"id": "f1", "fromDay": 3, "toDay": 4, "kind": "full"},
                {"id": "p1", "fromDay": 5, "toDay": 30, "kind": "below",
                 "include": "below", "uniformThreshold": true,
                 "threshold": {"mode": "percent", "value": 50},
                 "sourceTestId": "t1", "patientTitle": "По итогам теста"}
              ]
            }
            """;

    /** Определение версии с планом тестирования; те же три вопроса. */
    private static final String TEST_DEFINITION = """
            {
              "meta": {"title": "ИТ тестирование", "repeatPlan": %s},
              "sections": [{"id": 1, "title": "Раздел", "order": 1}],
              "questions": [
                {"id": 1, "type": "single", "text": "Q1",
                 "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]},
                {"id": 2, "type": "single", "text": "Q2",
                 "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]},
                {"id": 3, "type": "single", "text": "Q3",
                 "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]}
              ],
              "rules": []
            }
            """.formatted(TEST_PLAN);

    /**
     * План с порогом «выше» (v258): неделя полная, остальные дни — вопросы
     * выше 40 % максимума. У Q3 свой порог «выше 1 балла» — направление
     * хранится и в {@code questionThresholds}.
     */
    private static final String GREATER_PLAN = """
            {
              "anchoring": "cycle",
              "cycleDays": 30,
              "blocks": [
                {"id": "b1", "fromDay": 1, "toDay": 7, "kind": "full"},
                {"id": "b2", "fromDay": 8, "toDay": 30, "kind": "below",
                 "include": "below", "uniformThreshold": true,
                 "threshold": {"mode": "percent", "value": 40,
                               "direction": "greater"},
                 "questionThresholds": {"3": {"mode": "absolute", "value": 1,
                                              "direction": "greater"}},
                 "patientTitle": "Выше порога"}
              ]
            }
            """;

    /** Определение версии с планом «выше порога»; те же три вопроса. */
    private static final String GREATER_DEFINITION = """
            {
              "meta": {"title": "ИТ выше порога", "repeatPlan": %s},
              "sections": [{"id": 1, "title": "Раздел", "order": 1}],
              "questions": [
                {"id": 1, "type": "single", "text": "Q1",
                 "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]},
                {"id": 2, "type": "single", "text": "Q2",
                 "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]},
                {"id": 3, "type": "single", "text": "Q3",
                 "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]}
              ],
              "rules": []
            }
            """.formatted(GREATER_PLAN);

    private final ObjectMapper mapper = new ObjectMapper();

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SurveyInstanceGenerator generator;

    @Autowired
    private SurveyService surveyService;

    @Autowired
    private ConstructorSurveyService constructor;

    @Autowired
    private ScheduleTime scheduleTime;

    /**
     * Управляемые часы: генератор создаёт прохождение только на сегодняшний
     * день, поэтому «день плана» моделируется сдвигом часов вперёд, а не
     * датой в вызове генератора.
     */
    @Autowired
    private MutableClock clock;

    /**
     * Тест идёт одной транзакцией, а завершение прохождения Hibernate пишет
     * при flush: без него выбор следующего набора (он читает статус сырым
     * SQL) не увидел бы {@code completed}.
     */
    @Autowired
    private EntityManager entityManager;

    private UUID accountId;
    private UUID patientId;
    private LocalDate today;

    /** Адаптивный шаблон с планом; {@code starts_at} назначения — «сегодня». */
    private UUID templateId;
    private UUID versionId;

    /**
     * Часы теста с {@code @Primary}: {@link ScheduleTime} читает «сегодня» из
     * этого бина, поэтому сдвиг часов и есть переход на следующий день плана.
     */
    @TestConfiguration
    static class ClockOverride {

        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock();
        }
    }

    @BeforeEach
    void seed() {

        // Часы — системные: контекст переиспользуется, сдвиг предыдущего теста
        // не должен переехать в этот.
        clock.reset();

        assertThat(datasourceUrl)
                .as("План таймлайна проверяется в живой базе, поэтому тест идёт "
                        + "только в healthdiary_test")
                .doesNotEndWith("/DB");

        today = scheduleTime.today();

        accountId = jdbc.queryForObject("""
                        INSERT INTO users.accounts (identity_provider, external_subject)
                        VALUES ('test', ?)
                        RETURNING id
                        """,
                UUID.class,
                "timeline-plan-" + UUID.randomUUID()
        );

        patientId = insertPatient("ИТ План таймлайна");
        templateId = insertTemplate("ИТ план таймлайна", "adaptive", 7, 50);
        versionId = insertVersion(templateId, DEFINITION);
        insertSingleChoiceQuestions(versionId);
        insertDailySchedule(insertAssignment(patientId, templateId, startOf(today)));
    }

    // ── Хранение плана в определении ────────────────────────────────

    /**
     * План сохраняется как часть определения и возвращается из GET как есть:
     * сервер не переписывает {@code definition} и не выносит план в колонки.
     */
    @Test
    void draftStoresTimelinePlanAndGetReturnsIt() {

        SurveyDraftSummaryDto draft = constructor.createDraft(accountId, payload());

        SurveyDefinitionDto definition = constructor.getDefinition(accountId, draft.id());

        JsonNode plan = definition.definition().path("meta").path("repeatPlan");

        assertThat(plan.path("anchoring").asText()).isEqualTo("cycle");
        assertThat(plan.path("cycleDays").asInt()).isEqualTo(30);
        assertThat(plan.path("blocks")).hasSize(4);

        assertThat(plan.path("blocks").get(0).path("kind").asText()).isEqualTo("full");
        assertThat(plan.path("blocks").get(0).path("patientTitle").asText())
                .isEqualTo("Неделя 1");

        assertThat(plan.path("blocks").get(1).path("uniformThreshold").asBoolean()).isTrue();
        assertThat(plan.path("blocks").get(1).path("affectsNext").asBoolean()).isTrue();
        assertThat(plan.path("blocks").get(1).path("threshold").path("mode").asText())
                .isEqualTo("percent");
        assertThat(plan.path("blocks").get(1).path("threshold").path("value").asInt())
                .isEqualTo(40);

        assertThat(plan.path("blocks").get(2).path("include").asText()).isEqualTo("selected");
        assertThat(plan.path("blocks").get(2).path("questionIds")).hasSize(1);
        assertThat(plan.path("blocks").get(3).path("kind").asText()).isEqualTo("pause");

        // В БД план лежит в том же определении, а не отдельной колонкой.
        Integer rows = jdbc.queryForObject("""
                        SELECT jsonb_array_length(
                                   definition #> '{meta,repeatPlan,blocks}')
                          FROM surveys.survey_template_versions
                         WHERE id = ?
                        """,
                Integer.class,
                definition.versionId()
        );

        assertThat(rows).isEqualTo(4);
    }

    /** Определение без плана сохраняется как раньше; сервер план не дописывает. */
    @Test
    void definitionWithoutPlanStillSaves() {

        ObjectNode payload = payload();
        ((ObjectNode) payload.path("meta")).remove("repeatPlan");

        SurveyDraftSummaryDto draft = constructor.createDraft(accountId, payload);

        JsonNode definition = constructor.getDefinition(accountId, draft.id()).definition();

        assertThat(definition.path("meta").path("repeatPlan").isMissingNode())
                .as("сервер не дописывает план в определение")
                .isTrue();
        assertThat(definition.path("questions")).hasSize(3);
    }

    /**
     * Некорректный план — {@code 400} с понятным текстом до записи: ни
     * шаблон, ни версия не создаются.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidPlans")
    void invalidTimelinePlanIs400(String description, String planJson) {

        ObjectNode payload = payload();
        ((ObjectNode) payload.path("meta")).set("repeatPlan", json(planJson));

        int before = countTemplates();

        assertThatThrownBy(() -> constructor.createDraft(accountId, payload))
                .as(description)
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).status())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(countTemplates())
                .as("отказ до записи: шаблон не создан")
                .isEqualTo(before);
    }

    static Stream<org.junit.jupiter.params.provider.Arguments> invalidPlans() {
        return Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(
                        "план без блоков",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":[]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "пересекающиеся блоки",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"fromDay\":1,\"toDay\":7,\"kind\":\"full\"},"
                                + "{\"fromDay\":5,\"toDay\":10,\"kind\":\"below\","
                                + "\"include\":\"below\"}]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "неизвестный kind",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"fromDay\":1,\"toDay\":7,\"kind\":\"sometimes\"}]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "день вне цикла",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"fromDay\":1,\"toDay\":31,\"kind\":\"full\"}]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "period вне 7..90",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":6,\"blocks\":["
                                + "{\"fromDay\":1,\"toDay\":7,\"kind\":\"full\"}]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "вопрос не из определения",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"fromDay\":1,\"toDay\":7,\"kind\":\"full\","
                                + "\"include\":\"selected\",\"questionIds\":[1,99]}]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "порог вне диапазона",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"fromDay\":1,\"toDay\":7,\"kind\":\"below\","
                                + "\"include\":\"below\","
                                + "\"threshold\":{\"mode\":\"percent\",\"value\":0}}]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "неизвестное направление порога",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"fromDay\":1,\"toDay\":7,\"kind\":\"below\","
                                + "\"include\":\"below\","
                                + "\"threshold\":{\"mode\":\"percent\",\"value\":40,"
                                + "\"direction\":\"up\"}}]}"),
                // v257: тестирование и ссылки на него.
                org.junit.jupiter.params.provider.Arguments.of(
                        "тест длиннее одного дня",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"id\":\"t1\",\"fromDay\":1,\"toDay\":2,"
                                + "\"kind\":\"test\"}]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "тест без id",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"fromDay\":1,\"toDay\":1,\"kind\":\"test\"}]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "ссылка на тестирование вперёд",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"id\":\"p1\",\"fromDay\":1,\"toDay\":10,"
                                + "\"kind\":\"below\",\"include\":\"below\","
                                + "\"sourceTestId\":\"t1\"},"
                                + "{\"id\":\"t1\",\"fromDay\":20,\"toDay\":20,"
                                + "\"kind\":\"test\"}]}"),
                org.junit.jupiter.params.provider.Arguments.of(
                        "ссылка на несуществующее тестирование",
                        "{\"anchoring\":\"cycle\",\"cycleDays\":30,\"blocks\":["
                                + "{\"id\":\"p1\",\"fromDay\":4,\"toDay\":30,"
                                + "\"kind\":\"below\",\"include\":\"below\","
                                + "\"sourceTestId\":\"missing\"}]}")
        );
    }

    /**
     * План с тестированием (v257) сохраняется и читается как есть: вид
     * {@code test}, однодневность и {@code sourceTestId} блока периода не
     * переписываются сервером.
     */
    @Test
    void draftStoresTestBlockAndSourceTestId() {

        ObjectNode payload = payload();
        ((ObjectNode) payload.path("meta")).set("repeatPlan", json(TEST_PLAN));

        SurveyDraftSummaryDto draft = constructor.createDraft(accountId, payload);

        JsonNode plan = constructor.getDefinition(accountId, draft.id())
                .definition().path("meta").path("repeatPlan");

        assertThat(plan.path("blocks")).hasSize(4);

        JsonNode test = plan.path("blocks").get(1);

        assertThat(test.path("kind").asText()).isEqualTo("test");
        assertThat(test.path("id").asText()).isEqualTo("t1");
        assertThat(test.path("fromDay").asInt()).isEqualTo(test.path("toDay").asInt());
        assertThat(test.path("sourceTestId").isMissingNode())
                .as("у тест-блока нет ссылки на тестирование")
                .isTrue();

        JsonNode period = plan.path("blocks").get(3);

        assertThat(period.path("sourceTestId").asText()).isEqualTo("t1");

        // В БД план лежит в определении, отдельных колонок у него нет.
        Integer stored = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM surveys.survey_template_versions
                         WHERE id = ?
                           AND definition #>> '{meta,repeatPlan,blocks,3,sourceTestId}' = 't1'
                           AND definition #>> '{meta,repeatPlan,blocks,1,kind}' = 'test'
                        """,
                Integer.class,
                constructor.getDefinition(accountId, draft.id()).versionId()
        );

        assertThat(stored).isEqualTo(1);
    }

    /**
     * Направление порога (v258) — часть плана и хранится в определении как
     * есть: и у общего порога блока, и у порога в {@code questionThresholds}.
     * Сервер поле не переписывает и не выбрасывает.
     */
    @Test
    void draftStoresThresholdDirectionAndGetReturnsIt() {

        ObjectNode payload = payload();
        ((ObjectNode) payload.path("meta")).set("repeatPlan", json(GREATER_PLAN));

        SurveyDraftSummaryDto draft = constructor.createDraft(accountId, payload);

        SurveyDefinitionDto definition = constructor.getDefinition(accountId, draft.id());
        JsonNode plan = definition.definition().path("meta").path("repeatPlan");

        assertThat(plan.path("blocks")).hasSize(2);

        JsonNode period = plan.path("blocks").get(1);

        assertThat(period.path("threshold").path("mode").asText()).isEqualTo("percent");
        assertThat(period.path("threshold").path("value").asInt()).isEqualTo(40);
        assertThat(period.path("threshold").path("direction").asText())
                .as("направление общего порога блока")
                .isEqualTo("greater");
        assertThat(period.path("questionThresholds").path("3").path("direction").asText())
                .as("направление порога отдельного вопроса")
                .isEqualTo("greater");
        assertThat(period.path("questionThresholds").path("3").path("value").asInt())
                .isEqualTo(1);

        // В БД направление лежит в том же JSON определения.
        Integer stored = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM surveys.survey_template_versions
                         WHERE id = ?
                           AND definition #>> '{meta,repeatPlan,blocks,1,threshold,direction}'
                               = 'greater'
                           AND definition #>> '{meta,repeatPlan,blocks,1,questionThresholds,3,direction}'
                               = 'greater'
                        """,
                Integer.class,
                definition.versionId()
        );

        assertThat(stored).isEqualTo(1);
    }

    // ── Генерация прохождений по дням плана ─────────────────────────

    /**
     * Первое прохождение — полный набор; следующее создаётся по блоку дня.
     * Дата параметризована смещением от {@code starts_at}.
     */
    @ParameterizedTest(name = "день {0} цикла → {1}")
    @CsvSource(delimiter = '|', value = {
            "0|full|Q1 Q2 Q3",
            "7|focused|Q1",
            "14|review|Q2",
            "21|pause|"
    })
    void generatorFollowsTimelinePlan(int dayOffset, String expectedRepeatType, String codes) {

        // Первый проход: всегда полный, даже если бы день был паузой.
        UUID firstId = generate(today);

        assertThat(repeatType(firstId)).isEqualTo("full");
        assertThat(questionCodes(firstId)).containsExactly("Q1", "Q2", "Q3");

        // Ответы: Q1 слабый (0 из 2), Q2 и Q3 — максимум.
        completeInstance(firstId, List.of("Нет", "Часто", "Часто"));

        if (dayOffset == 0) {
            return;
        }

        // День плана: часы двигаются вперёд, и генератор создаёт прохождение
        // уже «на сегодня» — на этот день плана.
        LocalDate date = daysLater(dayOffset);
        int created = generator.generate(patientId, date, date);
        List<UUID> instances = instanceIds(date);

        if ("pause".equals(expectedRepeatType)) {

            assertThat(created).as("пауза: прохождение не создаётся").isZero();
            assertThat(instances).isEmpty();
            return;
        }

        assertThat(created).isEqualTo(1);
        assertThat(instances).hasSize(1);

        UUID instanceId = instances.get(0);

        assertThat(repeatType(instanceId)).isEqualTo(expectedRepeatType);
        assertThat(questionCodes(instanceId)).containsExactly(codes.split(" "));
    }

    /**
     * Тестирование (день 2) и период по его ответам (день 5): генератор
     * создаёт прохождения на разных днях, тест пишется типом {@code review},
     * период собирает вопросы по ответам теста ({@code sourceTestId}), а
     * {@code plan_block_id} (миграция 40) заполняется для каждого блока.
     *
     * <p>Источники специально разные: в тесте слабый Q1 (0 из 2), в последнем
     * полном прохождении — Q2 и Q3. Если бы период смотрел на последние
     * ответы, набор был бы {@code Q2 Q3}; по ответам теста он {@code Q1}.
     */
    @Test
    void generatorUsesTestAnswersForPeriod() {

        UUID testTemplate = insertTemplate("ИТ тестирование", "adaptive", 7, 50);
        UUID testVersion = insertVersion(testTemplate, TEST_DEFINITION);
        insertSingleChoiceQuestions(testVersion);
        insertDailySchedule(insertAssignment(patientId, testTemplate, startOf(today)));

        // День 1 — первый проход пациента: полный набор, блок дня записан.
        UUID first = generate(testTemplate, today);

        assertThat(repeatType(first)).isEqualTo("full");
        assertThat(questionCodes(first)).containsExactly("Q1", "Q2", "Q3");
        assertThat(planBlockId(first)).isEqualTo("f0");

        completeInstance(first, List.of("Часто", "Нет", "Нет"));

        // День 2 — тестирование: полноценное прохождение с полным набором.
        UUID test = generate(testTemplate, daysLater(1));

        assertThat(repeatType(test)).as("тест пишется типом review (миграция 39)")
                .isEqualTo("review");
        assertThat(questionCodes(test)).containsExactly("Q1", "Q2", "Q3");
        assertThat(planBlockId(test)).isEqualTo("t1");

        // В тесте слабый Q1, Q2 и Q3 — максимум.
        completeInstance(test, List.of("Нет", "Часто", "Часто"));

        // День 3 — полное прохождение: его ответы становятся «последними».
        UUID full = generate(testTemplate, daysLater(2));

        assertThat(repeatType(full)).isEqualTo("full");
        assertThat(planBlockId(full)).isEqualTo("f1");

        completeInstance(full, List.of("Часто", "Нет", "Нет"));

        // День 5 — период по ответам теста: только Q1.
        UUID period = generate(testTemplate, daysLater(2));

        assertThat(repeatType(period)).isEqualTo("focused");
        assertThat(questionCodes(period))
                .as("набор периода считается по ответам тестирования, а не по последним")
                .containsExactly("Q1");
        assertThat(planBlockId(period)).isEqualTo("p1");
    }

    /**
     * Блок с порогом «выше» (v258): в набор периода попадают вопросы, балл
     * которых <b>выше</b> порога, а не ниже. Ответы: Q1 — 0 из 2 (0 %), Q2 —
     * 1 из 2 (50 %), Q3 — 2 из 2 (100 %); порог 40 % «выше» даёт {@code Q2 Q3},
     * при прежнем «ниже» набор был бы {@code Q1}.
     */
    @Test
    void generatorSelectsQuestionsAboveThreshold() {

        UUID greaterTemplate = insertTemplate("ИТ выше порога", "adaptive", 7, 50);
        UUID greaterVersion = insertVersion(greaterTemplate, GREATER_DEFINITION);
        insertSingleChoiceQuestions(greaterVersion);
        insertDailySchedule(insertAssignment(patientId, greaterTemplate, startOf(today)));

        // День 1 — первый проход пациента: всегда полный набор.
        UUID first = generate(greaterTemplate, today);

        assertThat(repeatType(first)).isEqualTo("full");
        assertThat(questionCodes(first)).containsExactly("Q1", "Q2", "Q3");
        assertThat(planBlockId(first)).isEqualTo("b1");

        completeInstance(first, List.of("Нет", "Иногда", "Часто"));

        // День 8 — блок «выше порога»: только Q2 и Q3.
        UUID period = generate(greaterTemplate, daysLater(7));

        assertThat(repeatType(period)).isEqualTo("focused");
        assertThat(questionCodes(period))
                .as("direction = greater: в набор попадают вопросы выше порога 40 %")
                .containsExactly("Q2", "Q3");
        assertThat(planBlockId(period)).isEqualTo("b2");
    }

    /**
     * Календарная привязка: блоки — числа месяца. План делит месяц на
     * 1–15 (полный) и 16–31 (пауза), поэтому результат зависит только от
     * сегодняшнего числа, а не от даты назначения.
     */
    @Test
    void calendarPlanUsesDayOfMonth() {

        String definition = """
                {
                  "meta": {"title": "ИТ календарный план", "repeatPlan": {
                    "anchoring": "calendar",
                    "blocks": [
                      {"id": "b1", "fromDay": 1, "toDay": 15, "kind": "full"},
                      {"id": "b2", "fromDay": 16, "toDay": 31, "kind": "pause"}
                    ]}},
                  "sections": [{"id": 1, "title": "Раздел", "order": 1}],
                  "questions": [
                    {"id": 1, "type": "single", "text": "Q1",
                     "options": ["Нет", "Иногда", "Часто"], "optionWeights": [0, 1, 2]}
                  ],
                  "rules": []
                }
                """;

        UUID calendarTemplate = insertTemplate("ИТ календарный план", "adaptive", 7, 50);
        UUID calendarVersion = insertVersion(calendarTemplate, definition);
        insertQuestion(calendarVersion, 1, List.of("Нет", "Иногда", "Часто"));

        /*
         * Прошлое прохождение обязательно: первое прохождение по плану всегда
         * полное (правило v256), и без него блок дня не применялся бы — тест
         * проходил бы только в первой половине месяца, когда полный блок дня
         * совпадает с полным набором.
         */
        insertCompletedInstance(calendarTemplate, calendarVersion, today.minusDays(1));

        // Назначение начинается в первый день месяца, чтобы «сегодня» точно
        // попадало в него при любом числе.
        insertDailySchedule(insertAssignment(
                patientId,
                calendarTemplate,
                startOf(today.withDayOfMonth(1))
        ));

        generator.generate(patientId, today, today);

        // Считаем только прохождения календарного шаблона: у пациента есть и
        // другое назначение из @BeforeEach.
        List<UUID> instances = instanceIds(calendarTemplate, today);

        boolean paused = today.getDayOfMonth() > 15;

        if (paused) {
            assertThat(instances).as("блок паузы: прохождение не создаётся").isEmpty();
        } else {
            assertThat(instances).hasSize(1);
            assertThat(repeatType(instances.get(0))).isEqualTo("full");
            assertThat(questionCodes(instances.get(0))).containsExactly("Q1");
            assertThat(planBlockId(instances.get(0))).isEqualTo("b1");
        }
    }

    // ── CHECK типа прохождения (миграция 39) ────────────────────────

    /**
     * {@code repeat_type = 'review'} допустим (миграция 39), неизвестное
     * значение по-прежнему отвергается ограничением БД.
     */
    @Test
    void repeatTypeCheckAcceptsReviewAndRejectsUnknown() {

        UUID reviewId = insertInstance("review");

        assertThat(repeatType(reviewId)).isEqualTo("review");

        assertThatThrownBy(() -> insertInstance("unexpected"))
                .as("CHECK survey_instances_repeat_type_check")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ── Подготовка данных ───────────────────────────────────────────

    /** Payload конструктора с планом и тремя вопросами. */
    private ObjectNode payload() {

        ObjectNode meta = mapper.createObjectNode();
        meta.put("title", "ИТ план таймлайна");
        meta.put("access", "closed");
        meta.set("repeatMode", mapper.getNodeFactory().textNode("adaptive"));
        meta.set("repeatPlan", json(REPEAT_PLAN));

        ObjectNode section = mapper.createObjectNode();
        section.put("id", 1);
        section.put("title", "Раздел");

        ArrayNode questions = mapper.createArrayNode();

        for (int number = 1; number <= 3; number++) {
            ObjectNode question = mapper.createObjectNode();
            question.put("id", number);
            question.put("sectionId", 1);
            question.put("text", "Q" + number);
            question.put("type", "single");
            question.set("options", mapper.createArrayNode()
                    .add("Нет").add("Иногда").add("Часто"));
            question.set("optionWeights", mapper.createArrayNode()
                    .add(0).add(1).add(2));
            questions.add(question);
        }

        ObjectNode survey = mapper.createObjectNode();
        survey.set("meta", meta);
        survey.set("sections", mapper.createArrayNode().add(section));
        survey.set("questions", questions);
        survey.set("rules", mapper.createArrayNode());

        return survey;
    }

    private JsonNode json(String raw) {
        try {
            return mapper.readTree(raw);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private int countTemplates() {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM surveys.survey_templates",
                Integer.class
        );
        return count == null ? 0 : count;
    }

    /** Создаёт прохождение через настоящий генератор и возвращает его id. */
    private UUID generate(LocalDate date) {
        return generate(templateId, date);
    }

    /**
     * «Через {@code days} дней»: часы теста двигаются вперёд и возвращается
     * новое «сегодня».
     *
     * <p>Генератор создаёт прохождение только на сегодняшний день (и только на
     * наступивший слот), поэтому «день плана» задаётся не датой в вызове, а
     * течением времени: сдвиг часов и есть переход к следующему дню, и
     * назначение с {@code starts_at} первого дня видит в нём ровно тот день
     * плана, который раньше задавали датой.
     */
    private LocalDate daysLater(int days) {
        clock.plusDays(days);
        return scheduleTime.today();
    }

    /**
     * То же для произвольного шаблона пациента: у него может быть несколько
     * назначений, а проверяемое прохождение ищется по шаблону и дате.
     */
    private UUID generate(UUID template, LocalDate date) {

        generator.generate(patientId, date, date);

        List<UUID> ids = instanceIds(template, date);

        assertThat(ids).as("генератор создал ровно одно прохождение на дату").hasSize(1);
        return ids.get(0);
    }

    private List<UUID> instanceIds(LocalDate date) {
        return instanceIds(templateId, date);
    }

    private List<UUID> instanceIds(UUID template, LocalDate date) {
        return jdbc.queryForList(
                """
                        SELECT id
                          FROM surveys.survey_instances
                         WHERE user_id = ? AND template_id = ?
                           AND started_at >= ? AND started_at < ?
                         ORDER BY started_at
                        """,
                UUID.class,
                patientId,
                template,
                Timestamp.from(LocalDateTime.of(date, EARLY).atZone(MSK).toOffsetDateTime().toInstant()),
                Timestamp.from(LocalDateTime.of(date.plusDays(1), EARLY).atZone(MSK).toOffsetDateTime().toInstant())
        );
    }

    /** Пациент проходит прохождение через настоящий сервис. */
    private void completeInstance(UUID instanceId, List<String> answers) {

        SurveyInstanceDto instance = surveyService.getSurvey(instanceId, patientId);

        assertThat(instance.getQuestions()).hasSize(answers.size());

        List<AnswerDto> dtos = new ArrayList<>();

        for (int index = 0; index < answers.size(); index++) {
            SurveyQuestionDto question = instance.getQuestions().get(index);

            AnswerDto dto = new AnswerDto();
            dto.setSurveyInstanceQuestionId(question.getSurveyInstanceQuestionId());
            dto.setAnswerValue(answers.get(index));
            dto.setAnswerKind("text");
            dtos.add(dto);
        }

        surveyService.saveAnswers(instanceId, dtos, patientId, patientId);

        // См. поле entityManager: статус completed должен быть виден выбору
        // следующего набора в этой же транзакции.
        entityManager.flush();
    }

    private String repeatType(UUID instanceId) {
        return jdbc.queryForObject(
                "SELECT repeat_type FROM surveys.survey_instances WHERE id = ?",
                String.class,
                instanceId
        );
    }

    /**
     * {@code plan_block_id} прохождения (миграция 40): id блока плана, по дню
     * которого генератор создал карточку. {@code null} — плана нет или блок
     * дня не найден.
     */
    private String planBlockId(UUID instanceId) {
        return jdbc.queryForObject(
                "SELECT plan_block_id FROM surveys.survey_instances WHERE id = ?",
                String.class,
                instanceId
        );
    }

    /** Коды вопросов прохождения по порядку — снимок набора. */
    private List<String> questionCodes(UUID instanceId) {
        return jdbc.queryForList(
                """
                        SELECT q.question_code
                          FROM surveys.survey_instance_questions iq
                          JOIN surveys.survey_template_questions q
                            ON q.id = iq.template_question_id
                         WHERE iq.instance_id = ?
                         ORDER BY iq.order_number
                        """,
                String.class,
                instanceId
        );
    }

    /**
     * Прохождение с заданным {@code repeat_type} на сегодня — для проверки
     * CHECK. Ответов нет: тесту важно только ограничение.
     */
    private UUID insertInstance(String repeatType) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, started_at, status,
                             questions_total, questions_answered, repeat_type)
                        VALUES (?, ?, ?, ?, 'active', 3, 0, ?)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                versionId,
                Timestamp.from(startOf(today).toInstant()),
                repeatType
        );
    }

    /**
     * Завершённое прохождение без ответов на заданную дату. Нужно там, где
     * важен не состав, а сам факт «пациент уже проходил опрос»: первое
     * прохождение по плану всегда полное, и без прошлого прохождения блок дня
     * не применяется.
     */
    private void insertCompletedInstance(UUID template, UUID version, LocalDate date) {

        Timestamp at = Timestamp.from(startOf(date).toInstant());

        jdbc.update("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, started_at, completed_at,
                             status, questions_total, questions_answered, repeat_type)
                        VALUES (?, ?, ?, ?, ?, 'completed', 1, 1, 'full')
                        """,
                patientId,
                template,
                version,
                at,
                at
        );
    }

    private static OffsetDateTime startOf(LocalDate date) {
        return OffsetDateTime.of(date, EARLY, MSK.getRules().getOffset(date.atStartOfDay()));
    }

    private UUID insertPatient(String name) {
        return jdbc.queryForObject(
                "INSERT INTO users.users (name, surname) VALUES (?, 'ИТ') RETURNING id",
                UUID.class,
                name
        );
    }

    private UUID insertTemplate(String title, String repeatMode, int cycleDays, int lowScorePercent) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, respondent_code,
                             repeat_mode, repeat_cycle_days, repeat_low_score_percent)
                        VALUES (?, 'other', 'closed', 'patient', ?, ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                title,
                repeatMode,
                cycleDays,
                lowScorePercent
        );
    }

    private UUID insertVersion(UUID template, String definition) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, category_code,
                             status, respondent_code, definition, published_at)
                        VALUES (?, 1, ?, 'other', 'published', 'patient', ?::jsonb, ?)
                        RETURNING id
                        """,
                UUID.class,
                template,
                "ИТ план таймлайна v1",
                definition,
                Timestamp.valueOf(LocalDateTime.now().minusDays(20))
        );
    }

    /** Три вопроса одиночного выбора с вариантами «Нет/Иногда/Часто». */
    private void insertSingleChoiceQuestions(UUID version) {

        for (int number = 1; number <= 3; number++) {
            insertQuestion(version, number, List.of("Нет", "Иногда", "Часто"));
        }
    }

    private void insertQuestion(UUID version, int orderNumber, List<String> options) {

        UUID questionId = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_questions
                            (template_version_id, question_code, question_text_snapshot,
                             question_type_code, order_number, config_jsonb)
                        VALUES (?, ?, ?, 'choice', ?, '{}'::jsonb)
                        RETURNING id
                        """,
                UUID.class,
                version,
                "Q" + orderNumber,
                "Вопрос Q" + orderNumber,
                orderNumber
        );

        int optionOrder = 1;

        for (String label : options) {
            jdbc.update("""
                            INSERT INTO surveys.survey_question_options
                                (template_question_id, option_code, label, order_number)
                            VALUES (?, ?, ?, ?)
                            """,
                    questionId,
                    "o" + optionOrder,
                    label,
                    optionOrder++
            );
        }
    }

    private UUID insertAssignment(UUID patient, UUID template, OffsetDateTime startsAt) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, version_policy, starts_at)
                        VALUES (?, ?, 'latest_published', ?)
                        RETURNING id
                        """,
                UUID.class,
                patient,
                template,
                Timestamp.from(startsAt.toInstant())
        );
    }

    private void insertDailySchedule(UUID assignmentId) {
        jdbc.update("""
                        INSERT INTO surveys.survey_assignment_schedules
                            (assignment_id, frequency_type, time_of_day, timezone_name, is_active)
                        VALUES (?, 'daily', ?, ?, true)
                        """,
                assignmentId,
                java.sql.Time.valueOf(EARLY),
                MSK.getId()
        );
    }
}
