package org.backend.service;

import org.backend.dto.SurveyInstanceDto;
import org.backend.dto.SurveyQuestionDto;
import org.backend.model.SurveyInstance;
import org.backend.model.SurveyInstanceQuestion;
import org.backend.model.SurveyQuestionOption;
import org.backend.model.SurveyTemplateQuestion;
import org.backend.model.enums.SurveyType;
import org.backend.repository.SurveyInstanceQuestionRepository;
import org.backend.repository.SurveyInstanceRepository;
import org.backend.repository.SurveyQuestionOptionRepository;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Характеризационный интеграционный тест списка прохождений
 * {@code SurveyService.getSurveys} (волна 2c, §2.4 плана).
 *
 * <h2>Что проверяется</h2>
 *
 * В волне 2c список перестал читать вопросы и расписания «на каждое
 * прохождение»: теперь один запрос прохождений, один запрос вопросов по
 * {@code IN (instanceIds)}, один запрос вариантов ответа и один запрос
 * расписаний по {@code IN (assignmentIds)}, а DTO собираются из {@code Map}.
 * Поведение при этом обязано остаться прежним, поэтому тест:
 *
 * <ol>
 *   <li>сеет реальные прохождения в {@code healthdiary_test} — ночное
 *       (00:30 по Москве), обычное, с расписанием в другой зоне
 *       ({@code Asia/Novosibirsk}), без назначения, с неактивным
 *       расписанием, без вопросов и вне запрошенного диапазона;</li>
 *   <li>сравнивает выдачу с <b>дословно скопированной прежней реализацией</b>
 *       (тот же JPA-репозиторий по одному прохождению + JDBC-запрос
 *       расписания) поле в поле и в том же порядке —
 *       {@code usingRecursiveComparison};</li>
 *   <li>отдельно фиксирует смысл полей, которые чаще всего ломаются при
 *       переходе на пачки: {@code date} в зоне расписания назначения
 *       (ночное прохождение не съезжает на вчера, новосибирское — съезжает
 *       на завтра), порядок прохождений по {@code startedAt}, порядок
 *       вопросов по {@code order_number}, порядок вариантов ответа,
 *       {@code surveyType} по {@code frequency_type} и пустые списки.</li>
 * </ol>
 *
 * База — только {@code healthdiary_test} (как {@code AuthProfileIT}).
 * Тест идёт в транзакции и откатывается: после него в базе не остаётся
 * ни строк, ни сдвинутых последовательностей.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Transactional
class SurveyListIT {

    /** Всё, что сеется, живёт в одной транзакции и откатывается. */
    private static final ZoneId MSK = ZoneId.of("Europe/Moscow");
    private static final ZoneId NOVOSIBIRSK = ZoneId.of("Asia/Novosibirsk");

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private SurveyService surveyService;

    @Autowired
    private SurveyInstanceRepository surveyInstanceRepository;

    @Autowired
    private SurveyInstanceQuestionRepository surveyInstanceQuestionRepository;

    @Autowired
    private SurveyQuestionOptionRepository surveyQuestionOptionRepository;

    @Autowired
    private ScheduleTime scheduleTime;

    @Autowired
    private JdbcTemplate jdbc;

    /** Пациент и «чужой» пациент: чужие прохождения в выдачу не попадают. */
    private UUID patientId;
    private UUID otherPatientId;

    private LocalDate base;

    private UUID templateA;
    private UUID versionA;
    private UUID questionA1;
    private UUID questionA2;
    private UUID questionA3;
    private UUID libraryQuestion;

    private UUID templateB;
    private UUID versionB;
    private UUID questionB1;
    private UUID questionB2;

    /**
     * Отдельные шаблоны для сценариев monthly и «без активного расписания»:
     * на пару «пациент + шаблон» активным может быть только одно назначение
     * (индекс {@code one_active_assignment_per_patient_template}), а список
     * больше не показывает прохождения погашенных назначений — поэтому каждое
     * прохождение живёт под своим шаблоном с активным назначением.
     */
    private UUID templateC;
    private UUID versionC;
    private UUID questionC1;
    private UUID questionC2;
    private UUID questionC3;

    private UUID templateD;
    private UUID versionD;

    /** Назначения: daily, monthly, с неактивным расписанием и weekly в +7. */
    private UUID assignmentDaily;
    private UUID assignmentMonthly;
    private UUID assignmentInactiveSchedule;
    private UUID assignmentNovosibirsk;

    private UUID instanceNight;      // 00:30 MSK — ночное, дата должна остаться той же
    private UUID instanceCompleted;  // завершённое, monthly
    private UUID instanceNoSchedule; // назначение есть, активного расписания нет
    private UUID instanceNovosibirsk;// 20:00 MSK = 00:00 +7 → дата следующего дня
    private UUID instanceNoAssignment;
    private UUID instanceOutOfRange; // попадает в окно чтения, но вне диапазона дат

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Список прохождений сеется в базу, поэтому тест идёт только "
                        + "в healthdiary_test: см. application-test.properties")
                .doesNotEndWith("/DB");

        base = LocalDate.now(MSK).minusDays(14);

        patientId = insertPatient("ИТ Список");
        otherPatientId = insertPatient("ИТ Чужой список");

        libraryQuestion = insertLibraryQuestion("Библиотечный вопрос ИТ");

        templateA = insertTemplate("ИТ Волна 2c: шаблон A", "ИТ-категория A");
        versionA = insertVersion(templateA, "ИТ Волна 2c: A v1", "ИТ-категория A", "other");
        questionA1 = insertQuestion(versionA, "A1", "Вопрос A1", "text", 1);
        questionA2 = insertQuestion(versionA, "A2", "Вопрос A2", "choice", 2);
        questionA3 = insertQuestion(versionA, "A3", "Вопрос A3", "likert", 3);

        // Библиотечный вопрос: DTO обязан отдать id surveys.questions.
        jdbc.update("UPDATE surveys.survey_template_questions SET source_question_id = ? WHERE id = ?",
                libraryQuestion, questionA2);

        // Варианты вставляются не по порядку: порядок в DTO — order_number.
        insertOption(questionA1, "a1-2", "A1-вариант-2", 2);
        insertOption(questionA1, "a1-1", "A1-вариант-1", 1);
        insertOption(questionA2, "a2-1", "A2-вариант-1", 1);

        templateB = insertTemplate("ИТ Волна 2c: шаблон B", null);
        versionB = insertVersion(templateB, "ИТ Волна 2c: B v1", null, "neuro");
        questionB1 = insertQuestion(versionB, "B1", "Вопрос B1", "text", 1);
        questionB2 = insertQuestion(versionB, "B2", "Вопрос B2", "text", 2);

        templateC = insertTemplate("ИТ Волна 2c: шаблон C", "ИТ-категория A");
        versionC = insertVersion(templateC, "ИТ Волна 2c: C v1", "ИТ-категория A", "other");
        questionC1 = insertQuestion(versionC, "C1", "Вопрос C1", "text", 1);
        questionC2 = insertQuestion(versionC, "C2", "Вопрос C2", "choice", 2);
        questionC3 = insertQuestion(versionC, "C3", "Вопрос C3", "likert", 3);

        templateD = insertTemplate("ИТ Волна 2c: шаблон D", null);
        versionD = insertVersion(templateD, "ИТ Волна 2c: D v1", null, "other");

        /*
         * В базе уникален только один активный набор на пару
         * «пациент + шаблон» (индекс one_active_assignment_per_patient_template),
         * поэтому у каждого сценария свой шаблон и своё активное назначение.
         * Чтению расписания это не мешает: расписание ищется по assignment_id,
         * а is_active назначения в этот запрос не входит.
         */
        assignmentDaily = insertAssignment(patientId, templateA, true);
        insertSchedule(assignmentDaily, "daily", MSK, LocalTime.of(9, 0), true);
        assignmentMonthly = insertAssignment(patientId, templateC, true);
        insertSchedule(assignmentMonthly, "monthly", MSK, LocalTime.of(12, 0), true);
        assignmentInactiveSchedule = insertAssignment(patientId, templateD, true);
        insertSchedule(assignmentInactiveSchedule, "daily", MSK, LocalTime.of(15, 0), false);
        assignmentNovosibirsk = insertAssignment(patientId, templateB, true);
        insertSchedule(assignmentNovosibirsk, "weekly", NOVOSIBIRSK, LocalTime.of(20, 0), true);

        instanceNight = insertInstance(
                patientId, templateA, versionA, assignmentDaily,
                atMsk(base, 0, 30), null, "active", 3, 1
        );
        insertInstanceQuestion(instanceNight, versionA, questionA3, 3, "Снимок A3", "likert", "unknown");
        insertInstanceQuestion(instanceNight, versionA, questionA1, 1, "Снимок A1", "text", "answered");
        insertInstanceQuestion(instanceNight, versionA, questionA2, 2, "Снимок A2", "choice", "unknown");

        instanceCompleted = insertInstance(
                patientId, templateC, versionC, assignmentMonthly,
                atMsk(base.plusDays(1), 12, 0), atMsk(base.plusDays(1), 12, 10), "completed", 3, 3
        );
        insertInstanceQuestion(instanceCompleted, versionC, questionC1, 1, "Снимок C1", "text", "answered");
        insertInstanceQuestion(instanceCompleted, versionC, questionC2, 2, "Снимок C2", "choice", "answered");
        insertInstanceQuestion(instanceCompleted, versionC, questionC3, 3, "Снимок C3", "likert", "answered");

        instanceNoSchedule = insertInstance(
                patientId, templateD, versionD, assignmentInactiveSchedule,
                atMsk(base.plusDays(1), 15, 0), null, "active", 0, 0
        );

        instanceNovosibirsk = insertInstance(
                patientId, templateB, versionB, assignmentNovosibirsk,
                atMsk(base.plusDays(1), 20, 0), null, "active", 2, 0
        );
        insertInstanceQuestion(instanceNovosibirsk, versionB, questionB1, 1, "Снимок B1", "text", "shown");
        insertInstanceQuestion(instanceNovosibirsk, versionB, questionB2, 2, "Снимок B2", "text", "unknown");

        instanceNoAssignment = insertInstance(
                patientId, templateB, versionB, null,
                atMsk(base.plusDays(2), 9, 0), null, "active", 2, 0
        );
        insertInstanceQuestion(instanceNoAssignment, versionB, questionB1, 1, "Снимок B1", "text", "unknown");
        insertInstanceQuestion(instanceNoAssignment, versionB, questionB2, 2, "Снимок B2", "text", "unknown");

        instanceOutOfRange = insertInstance(
                patientId, templateA, versionA, assignmentDaily,
                atMsk(base.plusDays(3), 9, 0), null, "active", 1, 0
        );
        insertInstanceQuestion(instanceOutOfRange, versionA, questionA1, 1, "Снимок A1", "text", "unknown");

        // Чужое прохождение в том же окне: пациент берётся из токена, чужие не видны.
        UUID foreignAssignment = insertAssignment(otherPatientId, templateA, true);
        UUID foreignInstance = insertInstance(
                otherPatientId, templateA, versionA, foreignAssignment,
                atMsk(base.plusDays(1), 10, 0), null, "active", 1, 0
        );
        insertInstanceQuestion(foreignInstance, versionA, questionA1, 1, "Снимок A1", "text", "unknown");
    }

    // ── Сравнение с прежней реализацией ─────────────────────────────

    /**
     * Выдача новой реализации совпадает с прежней поле в поле и по порядку:
     * та же дата, то же время, те же вопросы, варианты, статусы, категория
     * и название из снимка версии.
     */
    @Test
    void newBatchLoadEqualsFormerPerInstanceLoad() {
        List<SurveyInstanceDto> fresh = surveyService.getSurveys(patientId, base, base.plusDays(2));
        List<SurveyInstanceDto> legacy = legacyGetSurveys(patientId, base, base.plusDays(2));

        assertThat(fresh).usingRecursiveComparison().isEqualTo(legacy);

        assertThat(fresh).extracting(SurveyInstanceDto::getId)
                .containsExactly(instanceNight, instanceCompleted, instanceNoSchedule,
                        instanceNovosibirsk, instanceNoAssignment);
    }

    /**
     * Тот же набор и при диапазоне в один день (GET /api/surveys/today).
     *
     * Новосибирское прохождение сюда не входит: его дата — следующая
     * (20:00 MSK = 00:00 +7), и фильтр по дате прохождения это учитывает.
     */
    @Test
    void singleDayRangeEqualsFormerImplementation() {
        LocalDate day = base.plusDays(1);

        List<SurveyInstanceDto> fresh = surveyService.getSurveys(patientId, day, day);

        assertThat(fresh).usingRecursiveComparison().isEqualTo(legacyGetSurveys(patientId, day, day));
        assertThat(fresh).extracting(SurveyInstanceDto::getId)
                .containsExactly(instanceCompleted, instanceNoSchedule);
    }

    // ── Зафиксированное поведение ───────────────────────────────────

    /**
     * Порядок прохождений — {@code startedAt}; дата ночного прохождения
     * (00:30 MSK) остаётся датой того же дня, а не «вчера».
     */
    @Test
    void nightInstanceKeepsItsScheduleDate() {
        List<SurveyInstanceDto> list = surveyService.getSurveys(patientId, base, base.plusDays(2));

        SurveyInstanceDto night = list.get(0);

        assertThat(night.getId()).isEqualTo(instanceNight);
        assertThat(night.getStartedAt()).isEqualTo(atMsk(base, 0, 30));
        assertThat(night.getDate()).isEqualTo(base.toString());
        assertThat(night.getSurveyType()).isEqualTo(SurveyType.daily);
        assertThat(night.getStatus()).isEqualTo("PENDING");
        assertThat(night.getStatusCode()).isEqualTo("active");
        assertThat(night.getTemplateId()).isEqualTo(templateA);
        assertThat(night.getCategory()).isEqualTo("ИТ-категория A");
        assertThat(night.getTitle()).isEqualTo("ИТ Волна 2c: A v1");
        assertThat(night.getQuestionsTotal()).isEqualTo(3);
        assertThat(night.getQuestionsAnswered()).isEqualTo(1);
    }

    /** Вопросы — по {@code order_number}, даже если вставлены вразнобой. */
    @Test
    void questionsComeInOrderNumberOrderWithOptionsAndLibraryIds() {
        SurveyInstanceDto night = surveyService.getSurveys(patientId, base, base.plusDays(2)).get(0);

        assertThat(night.getQuestions())
                .extracting(SurveyQuestionDto::getOrderNumber)
                .containsExactly(1, 2, 3);

        SurveyQuestionDto first = night.getQuestions().get(0);
        assertThat(first.getText()).isEqualTo("Снимок A1");
        assertThat(first.getType()).isEqualTo("text");
        assertThat(first.getQuestionCode()).isEqualTo("A1");
        assertThat(first.getDisplayStatus()).isEqualTo("answered");
        assertThat(first.getQuestionId()).isEqualTo(questionA1);
        assertThat(first.getOptions()).containsExactly("A1-вариант-1", "A1-вариант-2");

        SurveyQuestionDto second = night.getQuestions().get(1);
        assertThat(second.getQuestionId())
                .as("У вопроса с source_question_id id библиотечного вопроса")
                .isEqualTo(libraryQuestion);
        assertThat(second.getOptions()).containsExactly("A2-вариант-1");

        SurveyQuestionDto third = night.getQuestions().get(2);
        assertThat(third.getOptions()).as("У вопроса без вариантов — пустой список").isEmpty();
    }

    /**
     * Дата считается в зоне расписания назначения: 20:00 MSK в
     * {@code Asia/Novosibirsk} — это уже 00:00 следующего дня.
     */
    @Test
    void dateFollowsScheduleZoneOfAssignment() {
        SurveyInstanceDto novosibirsk = surveyService
                .getSurveys(patientId, base, base.plusDays(2))
                .stream()
                .filter(dto -> dto.getId().equals(instanceNovosibirsk))
                .findFirst()
                .orElseThrow();

        assertThat(novosibirsk.getStartedAt()).isEqualTo(atMsk(base.plusDays(1), 20, 0));
        assertThat(novosibirsk.getStartedAt().atZoneSameInstant(NOVOSIBIRSK).toLocalDate())
                .isEqualTo(base.plusDays(2));
        assertThat(novosibirsk.getDate()).isEqualTo(base.plusDays(2).toString());
        assertThat(novosibirsk.getSurveyType()).isEqualTo(SurveyType.weekly);
        assertThat(novosibirsk.getCategory()).as("Без подписи — код категории").isEqualTo("neuro");
        assertThat(novosibirsk.getTitle()).isEqualTo("ИТ Волна 2c: B v1");
    }

    /** Завершённое прохождение, тип по {@code frequency_type}, пустые вопросы. */
    @Test
    void statusTypeAndEmptyListsStayAsBefore() {
        List<SurveyInstanceDto> list = surveyService.getSurveys(patientId, base, base.plusDays(2));

        SurveyInstanceDto completed = list.get(1);
        assertThat(completed.getId()).isEqualTo(instanceCompleted);
        assertThat(completed.getStatus()).isEqualTo("COMPLETED");
        assertThat(completed.getStatusCode()).isEqualTo("completed");
        assertThat(completed.getCompletedAt()).isEqualTo(atMsk(base.plusDays(1), 12, 10));
        assertThat(completed.getSurveyType()).isEqualTo(SurveyType.monthly);

        SurveyInstanceDto noSchedule = list.get(2);
        assertThat(noSchedule.getId()).isEqualTo(instanceNoSchedule);
        assertThat(noSchedule.getSurveyType())
                .as("Расписание неактивно — как при его отсутствии: daily")
                .isEqualTo(SurveyType.daily);
        assertThat(noSchedule.getDate()).isEqualTo(base.plusDays(1).toString());
        assertThat(noSchedule.getQuestions()).as("Вопросов нет — пустой список").isEmpty();

        SurveyInstanceDto noAssignment = list.get(4);
        assertThat(noAssignment.getId()).isEqualTo(instanceNoAssignment);
        assertThat(noAssignment.getSurveyType()).isEqualTo(SurveyType.daily);
        assertThat(noAssignment.getQuestions()).hasSize(2);
        assertThat(noAssignment.getQuestions().get(0).getOptions()).isEmpty();
    }

    /** Прохождение вне диапазона дат в список не попадает. */
    @Test
    void instanceOutsideRangeIsFilteredOut() {
        assertThat(surveyService.getSurveys(patientId, base, base.plusDays(2)))
                .extracting(SurveyInstanceDto::getId)
                .doesNotContain(instanceOutOfRange);

        assertThat(surveyService.getSurveys(patientId, base.plusDays(3), base.plusDays(3)))
                .extracting(SurveyInstanceDto::getId)
                .containsExactly(instanceOutOfRange);
    }

    // ── Прежняя реализация: дословная копия до волны 2c ─────────────

    /**
     * {@code SurveyService.getSurveys} до волны 2c: вопросы и расписание
     * читались на каждое прохождение. Копия нужна как эталон выдачи.
     */
    private List<SurveyInstanceDto> legacyGetSurveys(UUID patientId, LocalDate from, LocalDate to) {
        ZoneId zone = scheduleTime.zone();

        OffsetDateTime windowStart = from.minusDays(1).atStartOfDay(zone).toOffsetDateTime();
        OffsetDateTime windowEnd = to.plusDays(2).atStartOfDay(zone).toOffsetDateTime();

        List<SurveyInstance> instances = surveyInstanceRepository
                .findByUserIdAndStartedAtBetween(patientId, windowStart, windowEnd);

        return instances.stream()
                .sorted(Comparator.comparing(SurveyInstance::getStartedAt))
                .map(instance -> {
                    List<SurveyInstanceQuestion> instanceQuestions =
                            surveyInstanceQuestionRepository
                                    .findByInstanceIdOrderByOrderNumber(instance.getId());

                    List<SurveyQuestionDto> questionDtos = instanceQuestions.stream()
                            .map(this::legacyToDto)
                            .toList();

                    return legacyToInstanceDto(instance, questionDtos);
                })
                .filter(dto -> legacyWithinRange(dto.getDate(), from, to))
                .toList();
    }

    /** {@code toInstanceDto} до волны 2c: расписание — отдельным запросом. */
    private SurveyInstanceDto legacyToInstanceDto(
            SurveyInstance instance,
            List<SurveyQuestionDto> questions
    ) {
        String frequencyType = null;
        String timezoneName = null;

        UUID assignmentId = instance.getAssignmentId();

        if (assignmentId != null) {
            List<String[]> rows = jdbc.query(
                    "SELECT frequency_type, timezone_name " +
                            "FROM surveys.survey_assignment_schedules " +
                            "WHERE assignment_id = ? AND is_active = true " +
                            "ORDER BY created_at LIMIT 1",
                    (rs, rowNum) -> new String[]{
                            rs.getString("frequency_type"),
                            rs.getString("timezone_name")
                    },
                    assignmentId
            );

            if (!rows.isEmpty()) {
                frequencyType = rows.get(0)[0];
                timezoneName = rows.get(0)[1];
            }
        }

        SurveyInstanceDto dto = SurveyInstanceDto.fromEntity(
                instance,
                questions,
                scheduleTime.zoneOrDefault(timezoneName)
        );
        dto.setSurveyType(legacySurveyType(frequencyType));
        return dto;
    }

    /** {@code SurveyService.toDto} до волны 2c: варианты — по одному запросу. */
    private SurveyQuestionDto legacyToDto(SurveyInstanceQuestion siq) {
        SurveyTemplateQuestion templateQuestion = siq.getTemplateQuestion();

        SurveyQuestionDto dto = new SurveyQuestionDto();
        dto.setSurveyInstanceQuestionId(siq.getId());
        dto.setTemplateQuestionId(templateQuestion.getId());
        dto.setQuestionId(templateQuestion.getSourceQuestion() != null
                ? templateQuestion.getSourceQuestion().getId()
                : templateQuestion.getId());
        dto.setQuestionCode(templateQuestion.getQuestionCode());
        dto.setText(siq.getQuestionTextSnapshot());
        dto.setType(siq.getQuestionTypeSnapshot());
        dto.setOrderNumber(siq.getOrderNumber());
        dto.setDisplayStatus(siq.getDisplayStatus());
        dto.setOptions(surveyQuestionOptionRepository
                .findByTemplateQuestionIdOrderByOrderNumber(templateQuestion.getId())
                .stream()
                .map(SurveyQuestionOption::getLabel)
                .toList());
        return dto;
    }

    private static SurveyType legacySurveyType(String frequencyType) {
        if (frequencyType == null) {
            return SurveyType.daily;
        }

        return switch (frequencyType) {
            case "weekly", "weekdays" -> SurveyType.weekly;
            case "monthly" -> SurveyType.monthly;
            default -> SurveyType.daily;
        };
    }

    private static boolean legacyWithinRange(String isoDate, LocalDate from, LocalDate to) {

        if (isoDate == null) {
            return false;
        }

        LocalDate date = LocalDate.parse(isoDate);
        return !date.isBefore(from) && !date.isAfter(to);
    }

    // ── Подготовка данных ───────────────────────────────────────────

    private static OffsetDateTime atMsk(LocalDate date, int hour, int minute) {
        return LocalDateTime.of(date, LocalTime.of(hour, minute))
                .atZone(MSK)
                .toOffsetDateTime();
    }

    private UUID insertPatient(String name) {
        return jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES (?, 'ИТ')
                        RETURNING id
                        """,
                UUID.class,
                name
        );
    }

    private UUID insertLibraryQuestion(String text) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.questions (text, category, default_type_code)
                        VALUES (?, 'other', 'choice')
                        RETURNING id
                        """,
                UUID.class,
                text
        );
    }

    private UUID insertTemplate(String title, String categoryLabel) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, category_label, access_level, respondent_code)
                        VALUES (?, 'other', ?, 'closed', 'patient')
                        RETURNING id
                        """,
                UUID.class,
                title,
                categoryLabel
        );
    }

    private UUID insertVersion(
            UUID templateId,
            String title,
            String categoryLabel,
            String categoryCode
    ) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, category_code,
                             category_label, status, respondent_code, published_at)
                        VALUES (?, 1, ?, ?, ?, 'published', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                title,
                categoryCode,
                categoryLabel,
                Timestamp.valueOf(LocalDateTime.now().minusDays(20))
        );
    }

    private UUID insertQuestion(
            UUID versionId,
            String code,
            String text,
            String typeCode,
            int orderNumber
    ) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_questions
                            (template_version_id, question_code, question_text_snapshot,
                             question_type_code, order_number)
                        VALUES (?, ?, ?, ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                versionId,
                code,
                text,
                typeCode,
                orderNumber
        );
    }

    private void insertOption(UUID questionId, String code, String label, int orderNumber) {
        jdbc.update("""
                        INSERT INTO surveys.survey_question_options
                            (template_question_id, option_code, label, order_number)
                        VALUES (?, ?, ?, ?)
                        """,
                questionId,
                code,
                label,
                orderNumber
        );
    }

    private UUID insertAssignment(UUID patient, UUID templateId, boolean active) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, version_policy, is_active)
                        VALUES (?, ?, 'latest_published', ?)
                        RETURNING id
                        """,
                UUID.class,
                patient,
                templateId,
                active
        );
    }

    private void insertSchedule(
            UUID assignmentId,
            String frequencyType,
            ZoneId zone,
            LocalTime timeOfDay,
            boolean active
    ) {
        jdbc.update("""
                        INSERT INTO surveys.survey_assignment_schedules
                            (assignment_id, frequency_type, time_of_day, timezone_name, is_active)
                        VALUES (?, ?, ?, ?, ?)
                        """,
                assignmentId,
                frequencyType,
                java.sql.Time.valueOf(timeOfDay),
                zone.getId(),
                active
        );
    }

    private UUID insertInstance(
            UUID patient,
            UUID templateId,
            UUID versionId,
            UUID assignmentId,
            OffsetDateTime startedAt,
            OffsetDateTime completedAt,
            String status,
            int questionsTotal,
            int questionsAnswered
    ) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, completed_at, status, historical_fidelity_status,
                             questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'complete', ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                patient,
                templateId,
                versionId,
                assignmentId,
                startedAt,
                completedAt,
                status,
                questionsTotal,
                questionsAnswered
        );
    }

    private void insertInstanceQuestion(
            UUID instanceId,
            UUID versionId,
            UUID templateQuestionId,
            int orderNumber,
            String textSnapshot,
            String typeSnapshot,
            String displayStatus
    ) {
        jdbc.update("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             occurrence_number, order_number, question_text_snapshot,
                             question_type_snapshot, display_status)
                        VALUES (?, ?, ?, 1, ?, ?, ?, ?)
                        """,
                instanceId,
                versionId,
                templateQuestionId,
                orderNumber,
                textSnapshot,
                typeSnapshot,
                displayStatus
        );
    }
}
