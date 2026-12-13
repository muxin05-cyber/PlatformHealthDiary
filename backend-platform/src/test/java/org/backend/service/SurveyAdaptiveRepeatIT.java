package org.backend.service;

import org.backend.dto.AnswerDto;
import org.backend.dto.SurveyInstanceDto;
import org.backend.dto.SurveyQuestionDto;
import org.backend.time.MutableClock;
import org.backend.time.ScheduleTime;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Адаптивные повторные прохождения (миграция 35) на живой базе
 * {@code healthdiary_test}.
 *
 * <h2>Что проверяется</h2>
 *
 * <ol>
 *   <li>первое прохождение — полный набор вопросов ({@code repeat_type=full});</li>
 *   <li>после завершённого полного следующее прохождение — короткое
 *       ({@code repeat_type=focused}) и содержит только вопросы с баллом ниже
 *       порога в последнем полном прохождении;</li>
 *   <li>через {@code repeat_cycle_days} дней снова полный набор, и он же
 *       становится новым «последним полным»;</li>
 *   <li>режим {@code standard} (по умолчанию) ведёт себя как до миграции:
 *       после завершённого полного второе прохождение тоже полное;</li>
 *   <li>баллы другого пациента не влияют на набор: «слабые» вопросы берутся
 *       только из своего последнего полного прохождения;</li>
 *   <li>пациентский API отдаёт {@code repeatType}/{@code isFocused}.</li>
 * </ol>
 *
 * <p>Баллы берутся из {@code definition} версии (блок {@code questions[]}:
 * {@code optionWeights}), как их задаёт конструктор: таблицы
 * {@code survey_option_scores}/{@code survey_question_scoring} приложение пока
 * не заполняет (см. {@link SurveyQuestionScore}).
 *
 * <p>Тест идёт в транзакции и откатывается: после него в базе не остаётся
 * строк.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Transactional
class SurveyAdaptiveRepeatIT {

    private static final ZoneId MSK = ZoneId.of("Europe/Moscow");

    /** Время расписания раньше текущего момента: завершение не уезжает в будущее. */
    private static final LocalTime EARLY = LocalTime.of(0, 5);

    private static final String DEFINITION = """
            {
              "meta": {"title": "ИТ адаптивный режим"},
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
            """;

    /**
     * Определение с «длинной» шкалой вариантов (0..10) для проверок абсолютного
     * порога: процент и абсолютное значение дают разные ответы. Баллы:
     * Никогда=0, Редко=2, Иногда=4, Часто=6, Очень часто=8, Постоянно=10.
     */
    private static final String DEFINITION_ABSOLUTE = """
            {
              "meta": {"title": "ИТ абсолютный порог"},
              "sections": [{"id": 1, "title": "Раздел", "order": 1}],
              "questions": [
                {"id": 1, "type": "single", "text": "Q1",
                 "options": ["Никогда", "Редко", "Иногда", "Часто", "Очень часто", "Постоянно"],
                 "optionWeights": [0, 2, 4, 6, 8, 10]},
                {"id": 2, "type": "single", "text": "Q2",
                 "options": ["Никогда", "Редко", "Иногда", "Часто", "Очень часто", "Постоянно"],
                 "optionWeights": [0, 2, 4, 6, 8, 10]},
                {"id": 3, "type": "single", "text": "Q3",
                 "options": ["Никогда", "Редко", "Иногда", "Часто", "Очень часто", "Постоянно"],
                 "optionWeights": [0, 2, 4, 6, 8, 10]},
                {"id": 4, "type": "single", "text": "Q4",
                 "options": ["Никогда", "Редко", "Иногда", "Часто", "Очень часто", "Постоянно"],
                 "optionWeights": [0, 2, 4, 6, 8, 10]}
              ],
              "rules": []
            }
            """;

    /** Варианты вопроса {@link #DEFINITION_ABSOLUTE} в порядке весов. */
    private static final List<String> ABSOLUTE_OPTIONS = List.of(
            "Никогда", "Редко", "Иногда", "Часто", "Очень часто", "Постоянно");

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SurveyInstanceGenerator generator;

    @Autowired
    private SurveyService surveyService;

    @Autowired
    private ScheduleTime scheduleTime;

    /**
     * Управляемые часы: генератор создаёт прохождение только на сегодняшний
     * день, поэтому «следующий день» адаптивного цикла моделируется сдвигом
     * часов вперёд, а не датой в вызове генератора.
     */
    @Autowired
    private MutableClock clock;

    /**
     * Тест идёт одной транзакцией, а завершение прохождения Hibernate пишет
     * при flush: без него выбор следующего набора (он читает статус сырым
     * SQL) не увидел бы {@code completed} и создал бы полное прохождение
     * вместо короткого.
     */
    @Autowired
    private EntityManager entityManager;

    private UUID patientId;
    private LocalDate today;

    /** Адаптивный шаблон: цикл 7 дней, порог 50 %. */
    private UUID adaptiveTemplate;
    private UUID adaptiveVersion;

    /**
     * Часы теста с {@code @Primary}: {@link ScheduleTime} читает «сегодня» из
     * этого бина, поэтому сдвиг часов и есть переход на следующий день.
     * {@code @Primary} нужен потому, что в приложении уже есть бин
     * {@code Clock} из {@code ClockConfig}.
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
                .as("Адаптивный режим сеется и проверяется в живой базе, "
                        + "поэтому тест идёт только в healthdiary_test")
                .doesNotEndWith("/DB");

        today = scheduleTime.today();

        patientId = insertPatient("ИТ Адаптивный");
        adaptiveTemplate = insertTemplate("ИТ адаптивный опрос", "adaptive", 7, 50);
        adaptiveVersion = insertVersion(adaptiveTemplate, "ИТ адаптивный опрос v1", DEFINITION);
        insertSingleChoiceQuestions(adaptiveVersion);

        UUID assignment = insertAssignment(patientId, adaptiveTemplate);
        insertDailySchedule(assignment);
    }

    // ── Правило: полное → короткое → полное по циклу ────────────────

    @Test
    void secondPassKeepsOnlyWeakQuestionsAndCycleRestoresFull() {

        // 1. Первое прохождение — полное, все три вопроса.
        UUID fullId = generateInstance(adaptiveTemplate, today);

        assertThat(repeatType(fullId)).isEqualTo("full");
        assertThat(questionsTotal(fullId)).isEqualTo(3);
        assertThat(questionCodes(fullId)).containsExactly("Q1", "Q2", "Q3");

        // Пациент ответил: Q1 — низкий балл (0 из 2), Q2 и Q3 — высший.
        completeInstance(fullId, List.of("Нет", "Часто", "Часто"));

        assertThat(status(fullId)).isEqualTo("completed");

        // 2. Следующее прохождение — короткое, только Q1.
        UUID focusedId = generateInstance(adaptiveTemplate, nextDay());

        assertThat(repeatType(focusedId)).isEqualTo("focused");
        assertThat(questionsTotal(focusedId)).isEqualTo(1);
        assertThat(questionCodes(focusedId)).containsExactly("Q1");

        // 3. API пациента отдаёт тип прохождения.
        SurveyInstanceDto focused = surveyService.getSurvey(focusedId, patientId);
        assertThat(focused.getRepeatType()).isEqualTo("focused");
        assertThat(focused.isFocused()).isTrue();
        assertThat(focused.getQuestions()).extracting(SurveyQuestionDto::getQuestionCode)
                .containsExactly("Q1");

        SurveyInstanceDto full = surveyService.getSurvey(fullId, patientId);
        assertThat(full.getRepeatType()).isEqualTo("full");
        assertThat(full.isFocused()).isFalse();

        // 4. Цикл истёк: последнее полное прохождение было 8 дней назад.
        OffsetDateTime eightDaysAgo = scheduleTime.now().minusDays(8);
        backdateInstance(fullId, eightDaysAgo);

        // Генератор вызывается для обычного «сегодня и вперёд»: раз цикл
        // истёк, снова создаётся полный набор.
        UUID afterCycleId = generateInstance(adaptiveTemplate, nextDay());

        assertThat(repeatType(afterCycleId)).isEqualTo("full");
        assertThat(questionsTotal(afterCycleId)).isEqualTo(3);
        assertThat(questionCodes(afterCycleId)).containsExactly("Q1", "Q2", "Q3");
    }

    /** Завершённое короткое прохождение не сбрасывает цикл: «последнее полное» прежнее. */
    @Test
    void focusedPassDoesNotResetTheCycle() {

        UUID fullId = generateInstance(adaptiveTemplate, today);
        completeInstance(fullId, List.of("Нет", "Часто", "Часто"));

        UUID focusedId = generateInstance(adaptiveTemplate, nextDay());
        completeInstance(focusedId, List.of("Часто"));

        assertThat(status(focusedId)).isEqualTo("completed");

        UUID nextId = generateInstance(adaptiveTemplate, nextDay());

        assertThat(repeatType(nextId))
                .as("короткое прохождение не является «последним полным»")
                .isEqualTo("focused");
    }

    // ── Режим по умолчанию не меняется ──────────────────────────────

    @Test
    void standardModeKeepsCreatingFullQuestionSets() {

        UUID standardTemplate = insertTemplate("ИТ обычный опрос", "standard", 7, 50);
        UUID standardVersion = insertVersion(standardTemplate, "ИТ обычный опрос v1", DEFINITION);
        insertSingleChoiceQuestions(standardVersion);
        insertDailySchedule(insertAssignment(patientId, standardTemplate));

        UUID firstId = generateInstance(standardTemplate, today);
        completeInstance(firstId, List.of("Нет", "Нет", "Нет"));

        assertThat(status(firstId)).isEqualTo("completed");

        UUID secondId = generateInstance(standardTemplate, nextDay());

        assertThat(repeatType(secondId)).isEqualTo("full");
        assertThat(questionsTotal(secondId)).isEqualTo(3);
        assertThat(questionCodes(secondId)).containsExactly("Q1", "Q2", "Q3");
    }

    // ── Чужие данные не участвуют ───────────────────────────────────

    @Test
    void weakQuestionsComeFromOwnLastFullPassOnly() {

        UUID otherPatient = insertPatient("ИТ Чужой адаптивный");
        insertDailySchedule(insertAssignment(otherPatient, adaptiveTemplate));

        // Свой полный: слабый Q1.
        UUID ownFull = generateInstance(adaptiveTemplate, today);
        completeInstance(ownFull, List.of("Нет", "Часто", "Часто"));

        // Чужой полный в тот же шаблон: слабый Q2.
        UUID otherFull = generateInstance(otherPatient, adaptiveTemplate, today);
        completeInstance(otherFull, otherPatient, List.of("Часто", "Нет", "Часто"));

        // Следующий день у обоих пациентов: часы двигаются один раз на тест,
        // иначе второй пациент оказался бы на день позже первого.
        clock.plusDays(1);
        LocalDate nextDay = scheduleTime.today();

        UUID ownFocused = generateInstance(adaptiveTemplate, nextDay);
        UUID otherFocused = generateInstance(otherPatient, adaptiveTemplate, nextDay);

        assertThat(questionCodes(ownFocused)).containsExactly("Q1");
        assertThat(questionCodes(otherFocused)).containsExactly("Q2");

        // Чужое прохождение не изменилось.
        assertThat(repeatType(otherFull)).isEqualTo("full");
        assertThat(questionCodes(otherFull)).containsExactly("Q1", "Q2", "Q3");
    }

    // ── Абсолютный порог (миграция 38) ──────────────────────────────

    /**
     * Абсолютный порог «меньше 3»: слабыми считаются вопросы, чей балл в
     * последнем полном прохождении строго меньше 3. По проценту 50 % от
     * максимума 10 слабым был бы ещё и вопрос с баллом 4 — он в короткое
     * прохождение не попадает, потому что абсолютный порог главнее процента.
     */
    @Test
    void absoluteThresholdSelectsQuestionsBelowAbsoluteScore() {

        UUID template = insertTemplate("ИТ абсолютный порог", "adaptive", 7, 50, 3);
        UUID version = insertVersion(template, "ИТ абсолютный порог v1", DEFINITION_ABSOLUTE);
        insertAbsoluteQuestions(version);
        insertDailySchedule(insertAssignment(patientId, template));

        UUID fullId = generateInstance(template, today);

        assertThat(repeatType(fullId)).isEqualTo("full");
        assertThat(questionCodes(fullId)).containsExactly("Q1", "Q2", "Q3", "Q4");

        // Q1 — 2 (меньше 3), Q2 — 4, Q3 — 6, Q4 — 0 (меньше 3).
        completeInstance(fullId, List.of("Редко", "Иногда", "Часто", "Никогда"));

        UUID focusedId = generateInstance(template, nextDay());

        assertThat(repeatType(focusedId)).isEqualTo("focused");
        assertThat(questionCodes(focusedId))
                .as("Q2 (балл 4) слабее 50 %, но не меньше абсолютного порога 3")
                .containsExactly("Q1", "Q4");
    }

    /**
     * Тот же набор ответов без абсолютного порога ({@code null}) — прежнее
     * процентное правило v246: слабее 50 % от максимума 10, то есть Q1 (2),
     * Q2 (4) и Q4 (0). Поведение уже опубликованных опросов не меняется.
     */
    @Test
    void percentThresholdIsUsedWhenAbsoluteIsNull() {

        UUID otherPatient = insertPatient("ИТ Проценты");

        UUID template = insertTemplate("ИТ проценты", "adaptive", 7, 50, null);
        UUID version = insertVersion(template, "ИТ проценты v1", DEFINITION_ABSOLUTE);
        insertAbsoluteQuestions(version);
        insertDailySchedule(insertAssignment(otherPatient, template));

        UUID fullId = generateInstance(otherPatient, template, today);
        completeInstance(fullId, otherPatient, List.of("Редко", "Иногда", "Часто", "Никогда"));

        UUID focusedId = generateInstance(otherPatient, template, nextDay());

        assertThat(repeatType(focusedId)).isEqualTo("focused");
        assertThat(questionCodes(focusedId)).containsExactly("Q1", "Q2", "Q4");
    }

    /**
     * Абсолютный порог и цикл полного прохождения не конфликтуют: после
     * истечения цикла набор снова полный, хотя абсолютный порог задан.
     */
    @Test
    void absoluteThresholdDoesNotBreakFullCycle() {

        UUID template = insertTemplate("ИТ абсолютный порог", "adaptive", 7, 50, 3);
        UUID version = insertVersion(template, "ИТ абсолютный порог v1", DEFINITION_ABSOLUTE);
        insertAbsoluteQuestions(version);
        insertDailySchedule(insertAssignment(patientId, template));

        UUID fullId = generateInstance(template, today);
        completeInstance(fullId, List.of("Редко", "Иногда", "Часто", "Никогда"));

        UUID focusedId = generateInstance(template, nextDay());
        assertThat(questionCodes(focusedId)).containsExactly("Q1", "Q4");

        // Последнее полное «8 дней назад» — цикл 7 дней истёк.
        backdateInstance(fullId, scheduleTime.now().minusDays(8));

        UUID afterCycleId = generateInstance(template, nextDay());

        assertThat(repeatType(afterCycleId)).isEqualTo("full");
        assertThat(questionCodes(afterCycleId)).containsExactly("Q1", "Q2", "Q3", "Q4");
    }

    // ── Подготовка данных ───────────────────────────────────────────

    /**
     * Следующий день теста: часы двигаются вперёд и возвращается новое
     * «сегодня».
     *
     * <p>Генератор создаёт прохождение только на сегодняшний день (и только на
     * наступивший слот), поэтому позвать его «на завтра» нельзя — он вернёт
     * «создано 0». День цикла моделируется течением времени: сдвиг часов и
     * есть переход на следующий день, а всё приложение («сегодня», «сейчас»,
     * зона расписания) видит его так же, как в жизни.
     */
    private LocalDate nextDay() {
        clock.plusDays(1);
        return scheduleTime.today();
    }

    /** Создаёт прохождение через настоящий генератор и возвращает его id. */
    private UUID generateInstance(UUID templateId, LocalDate date) {
        return generateInstance(patientId, templateId, date);
    }

    private UUID generateInstance(UUID patient, UUID templateId, LocalDate date) {

        generator.generate(patient, date, date);

        List<UUID> ids = jdbc.queryForList(
                """
                        SELECT id
                          FROM surveys.survey_instances
                         WHERE user_id = ? AND template_id = ?
                           AND started_at >= ? AND started_at < ?
                         ORDER BY started_at
                        """,
                UUID.class,
                patient,
                templateId,
                Timestamp.from(LocalDateTime.of(date, EARLY).atZone(MSK).toOffsetDateTime().toInstant()),
                Timestamp.from(LocalDateTime.of(date.plusDays(1), EARLY).atZone(MSK).toOffsetDateTime().toInstant())
        );

        assertThat(ids).as("генератор создал ровно одно прохождение на дату").hasSize(1);
        return ids.get(0);
    }

    /**
     * Пациент проходит прохождение: сохраняет ответы через настоящий сервис
     * (шифрование, прогресс, завершение).
     */
    private void completeInstance(UUID instanceId, List<String> answers) {
        completeInstance(instanceId, patientId, answers);
    }

    private void completeInstance(UUID instanceId, UUID ownerId, List<String> answers) {

        SurveyInstanceDto instance = surveyService.getSurvey(instanceId, ownerId);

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

        surveyService.saveAnswers(instanceId, dtos, ownerId, ownerId);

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

    private String status(UUID instanceId) {
        return jdbc.queryForObject(
                "SELECT status FROM surveys.survey_instances WHERE id = ?",
                String.class,
                instanceId
        );
    }

    private int questionsTotal(UUID instanceId) {
        Integer total = jdbc.queryForObject(
                "SELECT questions_total FROM surveys.survey_instances WHERE id = ?",
                Integer.class,
                instanceId
        );
        return total == null ? 0 : total;
    }

    /** Коды вопросов прохождения по порядку — снимок короткого набора. */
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
     * Сдвигает прохождение в прошлое (имитация «прошло 8 дней»). Время начала
     * и завершения меняются вместе: CHECK {@code completed_at >= started_at}
     * иначе не пропустит.
     */
    private void backdateInstance(UUID instanceId, OffsetDateTime moment) {
        jdbc.update(
                """
                        UPDATE surveys.survey_instances
                           SET started_at = ?, completed_at = ?
                         WHERE id = ?
                        """,
                Timestamp.from(moment.toInstant()),
                Timestamp.from(moment.plusMinutes(10).toInstant()),
                instanceId
        );
    }

    private UUID insertPatient(String name) {
        return jdbc.queryForObject(
                "INSERT INTO users.users (name, surname) VALUES (?, 'ИТ') RETURNING id",
                UUID.class,
                name
        );
    }

    private UUID insertTemplate(String title, String repeatMode, int cycleDays, int lowScorePercent) {
        return insertTemplate(title, repeatMode, cycleDays, lowScorePercent, null);
    }

    /**
     * Шаблон с настройками режима; {@code lowScoreAbsolute} — абсолютный порог
     * «низкого» балла (миграция 38), {@code null} — режим процентов.
     */
    private UUID insertTemplate(
            String title,
            String repeatMode,
            int cycleDays,
            int lowScorePercent,
            Integer lowScoreAbsolute
    ) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, respondent_code,
                             repeat_mode, repeat_cycle_days, repeat_low_score_percent,
                             repeat_low_score_absolute)
                        VALUES (?, 'other', 'closed', 'patient', ?, ?, ?, ?::integer)
                        RETURNING id
                        """,
                UUID.class,
                title,
                repeatMode,
                cycleDays,
                lowScorePercent,
                lowScoreAbsolute
        );
    }

    /**
     * Четыре вопроса одиночного выбора с вариантами {@link #ABSOLUTE_OPTIONS} —
     * те же подписи и порядок, что в {@link #DEFINITION_ABSOLUTE}: балл
     * считается по весам из definition, а ответ приходит подписью варианта.
     */
    private void insertAbsoluteQuestions(UUID versionId) {

        for (int number = 1; number <= 4; number++) {

            UUID questionId = jdbc.queryForObject("""
                            INSERT INTO surveys.survey_template_questions
                                (template_version_id, question_code, question_text_snapshot,
                                 question_type_code, order_number, config_jsonb)
                            VALUES (?, ?, ?, 'choice', ?, '{}'::jsonb)
                            RETURNING id
                            """,
                    UUID.class,
                    versionId,
                    "Q" + number,
                    "Вопрос Q" + number,
                    number
            );

            int orderNumber = 1;

            for (String label : ABSOLUTE_OPTIONS) {
                insertOption(questionId, label, orderNumber++);
            }
        }
    }

    private UUID insertVersion(UUID templateId, String title, String definition) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, category_code,
                             status, respondent_code, definition, published_at)
                        VALUES (?, 1, ?, 'other', 'published', 'patient', ?::jsonb, ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                title,
                definition,
                Timestamp.valueOf(LocalDateTime.now().minusDays(20))
        );
    }

    /** Три вопроса одиночного выбора с вариантами «Нет/Иногда/Часто». */
    private void insertSingleChoiceQuestions(UUID versionId) {

        for (int number = 1; number <= 3; number++) {

            UUID questionId = jdbc.queryForObject("""
                            INSERT INTO surveys.survey_template_questions
                                (template_version_id, question_code, question_text_snapshot,
                                 question_type_code, order_number, config_jsonb)
                            VALUES (?, ?, ?, 'choice', ?, '{}'::jsonb)
                            RETURNING id
                            """,
                    UUID.class,
                    versionId,
                    "Q" + number,
                    "Вопрос Q" + number,
                    number
            );

            insertOption(questionId, "Нет", 1);
            insertOption(questionId, "Иногда", 2);
            insertOption(questionId, "Часто", 3);
        }
    }

    private void insertOption(UUID questionId, String label, int orderNumber) {
        jdbc.update("""
                        INSERT INTO surveys.survey_question_options
                            (template_question_id, option_code, label, order_number)
                        VALUES (?, ?, ?, ?)
                        """,
                questionId,
                "o" + orderNumber,
                label,
                orderNumber
        );
    }

    private UUID insertAssignment(UUID patient, UUID templateId) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, version_policy)
                        VALUES (?, ?, 'latest_published')
                        RETURNING id
                        """,
                UUID.class,
                patient,
                templateId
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
