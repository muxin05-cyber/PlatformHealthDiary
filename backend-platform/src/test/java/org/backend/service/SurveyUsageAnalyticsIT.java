package org.backend.service;

import org.backend.dto.QuestionDynamicsDto;
import org.backend.dto.SurveyUsageAnalyticsDto;
import org.backend.exception.ApiException;
import org.backend.repository.SurveyAnalyticsRepository;
import org.backend.repository.SurveyAnalyticsRepository.PatientAnswerRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientBirthdayRow;
import org.backend.repository.SurveyAnalyticsRepository.PatientProfileRow;
import org.backend.repository.SurveyAnalyticsRepository.QuestionRow;
import org.backend.repository.SurveyUsageRepository;
import org.backend.security.CryptoService;
import org.backend.security.EnvKeyProvider;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.env.MockEnvironment;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Интеграционный тест аналитики использования опроса
 * (GET /api/constructor/surveys/{id}/analytics) на реальной
 * {@code healthdiary_test}.
 *
 * <p>Сервис собирается вручную, как в {@code SurveyCardRepositoryIT}: база и
 * SQL настоящие, Spring-контекст не поднимается. Так тест проверяет именно
 * SQL + расчёт, не тратя время на старт приложения.
 *
 * <h2>Что засеяно и что этим проверяется</h2>
 *
 * Опрос опубликован дважды: v1 (респондент {@code patient}) и v2
 * ({@code mixed}) — последняя опубликованная, именно по ней строится блок
 * вопросов. Три прохождения:
 * <ul>
 *   <li>P1, v1, завершено, ответ дан 3 дня назад — событие вне блока вопросов
 *       последней версии (у v1 свои идентификаторы вопросов), но внутри
 *       сводки и графика;</li>
 *   <li>P2, v1, начато вчера, ответов нет — «в процессе»;</li>
 *   <li>P1, v2, завершено сегодня, отвечены все 3 вопроса — источник
 *       распределения (choice), статистики (scale) и последних значений
 *       (text).</li>
 * </ul>
 *
 * Отсюда конкретные числа: назначений 2, пациентов 2 (P1 в двух
 * прохождениях), прохождений 3, завершено 2, доля завершения 2/3 = 0,6667,
 * средняя заполненность (1 + 0 + 1) / 3 = 0,6667.
 *
 * <p>Отдельно проверяются коды доступа (чужой аккаунт — 403 «Чужой опрос»,
 * несуществующий — 404 «Опрос не найден») и черновик без опубликованной
 * версии: вопросов нет, статус {@code draft}, респондент из шаблона.
 *
 * <p>Данные удаляются в {@link #cleanup()}; рабочая {@code DB} не
 * затрагивается (адрес проверяется в {@link #seed()}).
 */
class SurveyUsageAnalyticsIT {

    /** Только тестовая база: рабочую {@code DB} тест не трогает. */
    private static final String URL = env("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/healthdiary_test");

    /** Ключи из {@code src/test/resources/application-test.properties}. */
    private static final String CRYPTO_KEY = "chWZOO0ozy2xCBgfr6yU3MbB+UhWTLS1Ebpqtu7SKng=";
    private static final String EMAIL_HASH_KEY = "cz1mlbezq0l/lAWo7CNWYStxFn61o9iv4rUL3AaupSk=";

    private static final ZoneId SCHEDULE_ZONE = ZoneId.of("Europe/Moscow");

    /**
     * Фиксированные часы вместо системных: «сегодня» и даты графика не должны
     * зависеть от того, когда запустили тесты (в 00:10 по Москве прохождение
     * «минус 30 минут» уехало бы во вчера). Тот же приём описан в
     * {@link ScheduleTime}: тесты управляют временем через {@link Clock}.
     */
    private static final OffsetDateTime NOW =
            OffsetDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneOffset.UTC);

    /** Сегодня в зоне расписания при {@link #NOW}: 15.01.2026, 15:00 MSK. */
    private static final LocalDate TODAY = LocalDate.of(2026, 1, 15);

    private static final Clock CLOCK = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC);

    private static JdbcTemplate jdbc;
    private static SurveyUsageAnalyticsService service;
    private static SurveyUsageDynamicsService dynamics;
    private static SurveyAnalyticsRepository analyticsRepository;
    private static CryptoService crypto;

    private static final List<UUID> templateIds = new ArrayList<>();
    private static final List<UUID> versionIds = new ArrayList<>();
    private static final List<UUID> instanceIds = new ArrayList<>();
    private static final List<UUID> patientIds = new ArrayList<>();
    private static final List<UUID> accountIds = new ArrayList<>();

    private static UUID owner;
    private static UUID otherAccount;

    private static UUID patientOne;
    private static UUID patientTwo;

    private static UUID template;
    private static UUID draftTemplate;
    private static UUID archivedTemplate;

    private static UUID versionOne;
    private static UUID versionTwo;

    private static UUID choiceQuestion;
    private static UUID scaleQuestion;
    private static UUID textQuestion;

    /**
     * Строка вопроса прохождения для {@link #choiceQuestion}: кабинет может
     * прислать её идентификатор вместо кода вопроса.
     */
    private static UUID choiceInstanceQuestionId;

    @BeforeAll
    static void seed() {
        assertThat(URL)
                .as("Тест пишет в базу, поэтому идёт только в тестовую (healthdiary_test)")
                .doesNotEndWith("/DB");

        jdbc = new JdbcTemplate(new SingleConnectionDataSource(
                URL,
                env("DB_USER", "postgres"),
                env("DB_PASSWORD", "12345"),
                true
        ));

        crypto = new CryptoService(new EnvKeyProvider(
                CRYPTO_KEY,
                "",
                EMAIL_HASH_KEY,
                new MockEnvironment()
        ));

        service = new SurveyUsageAnalyticsService(
                new SurveyUsageRepository(jdbc),
                new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc)),
                new ScheduleTime(SCHEDULE_ZONE.getId(), CLOCK),
                crypto
        );

        // Динамика ответов (задача B) на тех же данных: SQL окна и поиск
        // вопроса по коду/RU работают с настоящей базой, а не с моками.
        analyticsRepository = new SurveyAnalyticsRepository(jdbc);
        dynamics = new SurveyUsageDynamicsService(
                new SurveyUsageRepository(jdbc),
                analyticsRepository,
                new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc)),
                new ScheduleTime(SCHEDULE_ZONE.getId(), CLOCK),
                crypto
        );

        owner = insertAccount();
        otherAccount = insertAccount();

        // Владельцу — ещё и роль кабинета: витрины /api/analytics требуют её
        // (SurveyAccessGuard), а путь сервиса динамики проверяется здесь на
        // настоящей базе, а не на моках.
        jdbc.update("INSERT INTO users.account_roles (account_id, role_code) "
                + "VALUES (?, 'survey_architect')", owner);
        patientOne = insertPatient("IT", "Аналитика Один");
        patientTwo = insertPatient("IT", "Аналитика Два");

        /*
         * Профиль — зашифрованный, как в рабочей базе (CryptoService):
         * возраст из него читает ИИ-разбор, когда даты рождения нет.
         */
        insertProfile(patientOne, "45", "Москва");
        insertProfile(patientTwo, "65", null);

        template = insertTemplate(owner, "IT Аналитика опроса", false, "patient");
        draftTemplate = insertTemplate(owner, "IT Аналитика черновик", false, "clinician");
        archivedTemplate = insertTemplate(owner, "IT Аналитика архив", true, "patient");

        versionOne = insertVersion(template, 1, "v1", "published", "patient", NOW.minusDays(10));
        versionTwo = insertVersion(template, 2, "v2", "published", "mixed", NOW.minusDays(2));

        // Версия черновика не видна карточке (опубликованных нет), поэтому её
        // respondent_code не важен; респондент берётся из шаблона ('clinician').
        UUID draftVersion = insertVersion(draftTemplate, 1, "черновик", "draft", "patient", null);
        UUID archivedVersion = insertVersion(archivedTemplate, 1, "архив", "published",
                "patient", NOW.minusDays(5));

        // v1: один текстовый вопрос — прохождение по нему не попадает в блок
        // вопросов последней версии, но входит в totals и график.
        UUID legacyQuestion = insertQuestion(versionOne, "Q1", "Старый вопрос", "text", 1);

        // v2: три вопроса — выбор, шкала, текст.
        choiceQuestion = insertQuestion(versionTwo, "Q1", "Как самочувствие?", "choice", 1);
        scaleQuestion = insertQuestion(versionTwo, "Q2", "Оцените усталость", "scale", 2);
        textQuestion = insertQuestion(versionTwo, "Q3", "Что беспокоит?", "text", 3);

        insertOption(choiceQuestion, "Да", 1);
        insertOption(choiceQuestion, "Нет", 2);
        insertOption(choiceQuestion, "Не знаю", 3);

        insertQuestion(draftVersion, "Q1", "Вопрос черновика", "text", 1);
        insertQuestion(archivedVersion, "Q1", "Вопрос архива", "text", 1);

        UUID assignmentOne = insertAssignment(patientOne);
        UUID assignmentTwo = insertAssignment(patientTwo);

        /*
         * Аналитика АВТОРА опроса (миграция 31, F2) считается по ВСЕМ
         * респондентам, без фильтра «моих пациентов»: владелец опроса
         * (survey_architect) обычно никого не добавлял в «мои». Поэтому строк
         * clinician_patients здесь намеренно НЕТ — тест заодно ловит регрессию,
         * когда такой фильтр делал отчёт автора пустым.
         */

        // P1, v1, завершено 3 дня назад; 1 из 1 вопроса.
        UUID first = insertInstance(patientOne, versionOne, assignmentOne,
                NOW.minusDays(3), NOW.minusDays(3), "completed", 1, 1);
        UUID firstQuestion = insertInstanceQuestion(first, versionOne, legacyQuestion, 1,
                "Старый вопрос", "text");
        insertAnswer(firstQuestion, legacyQuestion, crypto.encrypt("старый ответ"),
                NOW.minusDays(3));

        // P2, v1, в процессе с вчера, 0 из 1.
        insertInstance(patientTwo, versionOne, assignmentTwo,
                NOW.minusDays(1), null, "active", 1, 0);

        // P1, v2, завершено сегодня; все 3 вопроса.
        UUID third = insertInstance(patientOne, versionTwo, assignmentOne,
                NOW.minusMinutes(30), NOW.minusMinutes(10), "completed", 3, 3);

        choiceInstanceQuestionId = insertInstanceQuestion(third, versionTwo, choiceQuestion,
                1, "Как самочувствие?", "choice");
        UUID scaleInstanceQuestion = insertInstanceQuestion(third, versionTwo, scaleQuestion,
                2, "Оцените усталость", "scale");
        UUID textInstanceQuestion = insertInstanceQuestion(third, versionTwo, textQuestion,
                3, "Что беспокоит?", "text");

        // Перезаписанный ответ: клиент шлёт новый clientId, в таблице две
        // строки на один вопрос прохождения. Аналитика обязана взять последнюю.
        insertAnswer(choiceInstanceQuestionId, choiceQuestion, crypto.encrypt("Нет"),
                NOW.minusMinutes(25));
        insertAnswer(choiceInstanceQuestionId, choiceQuestion, crypto.encrypt("Да"),
                NOW.minusMinutes(20));

        insertAnswer(scaleInstanceQuestion, scaleQuestion, crypto.encrypt("7"),
                NOW.minusMinutes(18));

        // Открытое значение (не шифротекст) — старые/ручные данные: должно
        // читаться как есть, без падения на расшифровке.
        insertAnswer(textInstanceQuestion, textQuestion, "Устаю к вечеру",
                NOW.minusMinutes(12));
    }

    @AfterAll
    static void cleanup() {
        if (jdbc == null) {
            return;
        }

        // Порядок обратный FK: ответы → вопросы прохождения → прохождения →
        // назначения → варианты → вопросы → версии → шаблоны → люди.
        if (!templateIds.isEmpty()) {
            jdbc.update("""
                            DELETE FROM surveys.answers a
                             USING surveys.survey_instance_questions q,
                                   surveys.survey_instances i
                             WHERE a.instance_question_id = q.id
                               AND q.instance_id = i.id
                               AND i.template_id IN (""" + placeholders(templateIds.size()) + ")",
                    templateIds.toArray());
        }

        if (!instanceIds.isEmpty()) {
            jdbc.update("DELETE FROM surveys.survey_instance_questions WHERE instance_id IN ("
                    + placeholders(instanceIds.size()) + ")", instanceIds.toArray());
            jdbc.update("DELETE FROM surveys.survey_instances WHERE id IN ("
                    + placeholders(instanceIds.size()) + ")", instanceIds.toArray());
        }

        if (!templateIds.isEmpty()) {
            jdbc.update("DELETE FROM surveys.survey_assignments WHERE survey_template_id IN ("
                    + placeholders(templateIds.size()) + ")", templateIds.toArray());

            jdbc.update("""
                            DELETE FROM surveys.survey_question_options
                             WHERE template_question_id IN (
                                   SELECT id FROM surveys.survey_template_questions
                                    WHERE template_version_id IN ("""
                    + placeholders(versionIds.size()) + "))", versionIds.toArray());

            jdbc.update("DELETE FROM surveys.survey_template_questions WHERE template_version_id IN ("
                    + placeholders(versionIds.size()) + ")", versionIds.toArray());

            jdbc.update("DELETE FROM surveys.survey_template_versions WHERE survey_template_id IN ("
                    + placeholders(templateIds.size()) + ")", templateIds.toArray());

            // Журнал изменений пишется триггером и на INSERT, и на DELETE версий.
            if (!versionIds.isEmpty()) {
                jdbc.update("DELETE FROM surveys.definition_changes WHERE survey_template_version_id IN ("
                        + placeholders(versionIds.size()) + ")", versionIds.toArray());
            }

            jdbc.update("DELETE FROM surveys.survey_templates WHERE id IN ("
                    + placeholders(templateIds.size()) + ")", templateIds.toArray());
        }

        for (UUID id : patientIds) {
            jdbc.update("DELETE FROM users.patient_profiles WHERE patient_id = ?", id);
            jdbc.update("DELETE FROM users.users WHERE id = ?", id);
        }

        for (UUID id : accountIds) {
            jdbc.update("DELETE FROM users.accounts WHERE id = ?", id);
        }
    }

    // ── Сводка ──────────────────────────────────────────────────────

    @Test
    void totalsCountAssignmentsPatientsAndCompletion() {

        SurveyUsageAnalyticsDto.Totals totals = service.analytics(owner, template).totals();

        assertThat(totals.assignments()).isEqualTo(2);
        assertThat(totals.patients()).isEqualTo(2);
        assertThat(totals.instances()).isEqualTo(3);
        assertThat(totals.completed()).isEqualTo(2);
        assertThat(totals.completionRate()).isEqualTo(0.6667);
        assertThat(totals.averageFill()).isEqualTo(0.6667);
        assertThat(totals.lastActivityAt()).isNotNull();
        assertThat(totals.lastActivityAt()).isAfter(NOW.minusHours(2));
    }

    /**
     * F2 (регрессия): аналитика АВТОРА опроса непустая, хотя у владельца нет
     * ни одной строки в «моих» ({@code users.clinician_patients}). Раньше
     * фильтр «моих пациентов» применялся и к автору, и отчёт
     * {@code survey_architect} без пациентов был пустым.
     */
    @Test
    void authorAnalyticsIsNotEmptyWithoutMinePatients() {

        SurveyUsageAnalyticsDto report = service.analytics(owner, template);

        assertThat(report.totals().patients()).isEqualTo(2);
        assertThat(report.totals().instances()).isEqualTo(3);
        assertThat(report.totals().assignments()).isEqualTo(2);
        assertThat(report.byRespondent()).isNotEmpty();
    }

    @Test
    void headerDescribesPublishedSurvey() {

        SurveyUsageAnalyticsDto.Survey survey = service.analytics(owner, template).survey();

        assertThat(survey.templateId()).isEqualTo(template);
        assertThat(survey.title()).isEqualTo("IT Аналитика опроса");
        assertThat(survey.publicId()).isPositive();
        assertThat(survey.accessLevel()).isEqualTo("closed");
        assertThat(survey.status()).isEqualTo("published");
        assertThat(survey.respondent()).isEqualTo("mixed");
        assertThat(survey.publishedVersionNumber()).isEqualTo(2);
    }

    // ── Респонденты ─────────────────────────────────────────────────

    @Test
    void respondentBreakdownUsesVersionRespondent() {

        List<SurveyUsageAnalyticsDto.RespondentUsage> byRespondent =
                service.analytics(owner, template).byRespondent();

        assertThat(byRespondent).hasSize(2);

        Map<String, SurveyUsageAnalyticsDto.RespondentUsage> byCode = new java.util.LinkedHashMap<>();
        byRespondent.forEach(row -> byCode.put(row.respondent(), row));

        assertThat(byCode).containsOnlyKeys("patient", "mixed");
        assertThat(byCode.get("patient").instances()).isEqualTo(2);
        assertThat(byCode.get("patient").completed()).isEqualTo(1);
        assertThat(byCode.get("mixed").instances()).isEqualTo(1);
        assertThat(byCode.get("mixed").completed()).isEqualTo(1);
    }

    // ── График ──────────────────────────────────────────────────────

    @Test
    void timelineCoversThirtyDaysWithEmptyDays() {

        List<SurveyUsageAnalyticsDto.TimelinePoint> timeline =
                service.analytics(owner, template).timeline();

        assertThat(timeline).hasSize(SurveyUsageAnalyticsService.TIMELINE_DAYS);

        LocalDate lastDay = LocalDate.parse(timeline.get(timeline.size() - 1).date());
        assertThat(lastDay).isEqualTo(TODAY);

        assertThat(timeline.get(0).date())
                .isEqualTo(TODAY.minusDays(SurveyUsageAnalyticsService.TIMELINE_DAYS - 1).toString());

        int started = timeline.stream().mapToInt(SurveyUsageAnalyticsDto.TimelinePoint::started).sum();
        int completed = timeline.stream().mapToInt(SurveyUsageAnalyticsDto.TimelinePoint::completed).sum();

        assertThat(started).isEqualTo(3);
        assertThat(completed).isEqualTo(2);

        SurveyUsageAnalyticsDto.TimelinePoint today = timeline.get(timeline.size() - 1);
        assertThat(today.date()).isEqualTo("2026-01-15");
        assertThat(today.started()).isEqualTo(1);
        assertThat(today.completed()).isEqualTo(1);

        SurveyUsageAnalyticsDto.TimelinePoint yesterday = timeline.get(timeline.size() - 2);
        assertThat(yesterday.date()).isEqualTo("2026-01-14");
        assertThat(yesterday.started()).isEqualTo(1);
        assertThat(yesterday.completed()).isZero();

        SurveyUsageAnalyticsDto.TimelinePoint threeDaysAgo = timeline.get(timeline.size() - 4);
        assertThat(threeDaysAgo.date()).isEqualTo("2026-01-12");
        assertThat(threeDaysAgo.started()).isEqualTo(1);
        assertThat(threeDaysAgo.completed()).isEqualTo(1);

        // Пустые дни — нули, а не пропуски: ось дат у всех опросов одинаковая.
        // Активных дней три (15, 14 и 12 января), остальные 27 — пустые.
        assertThat(timeline).filteredOn(point -> point.started() == 0 && point.completed() == 0)
                .hasSize(SurveyUsageAnalyticsService.TIMELINE_DAYS - 3);
    }

    // ── Вопросы ─────────────────────────────────────────────────────

    @Test
    void questionsComeFromLatestPublishedVersion() {

        List<SurveyUsageAnalyticsDto.QuestionUsage> questions =
                service.analytics(owner, template).questions();

        assertThat(questions).hasSize(3);
        assertThat(questions).extracting(SurveyUsageAnalyticsDto.QuestionUsage::orderNumber)
                .containsExactly(1, 2, 3);
        assertThat(questions.get(0).questionId()).isEqualTo(choiceQuestion);
        assertThat(questions.get(1).questionId()).isEqualTo(scaleQuestion);
        assertThat(questions.get(2).questionId()).isEqualTo(textQuestion);
        assertThat(questions).extracting(SurveyUsageAnalyticsDto.QuestionUsage::type)
                .containsExactly("choice", "scale", "text");
        assertThat(questions).extracting(SurveyUsageAnalyticsDto.QuestionUsage::text)
                .containsExactly("Как самочувствие?", "Оцените усталость", "Что беспокоит?");
    }

    @Test
    void choiceQuestionHasDistributionWithPercent() {

        SurveyUsageAnalyticsDto.QuestionUsage choice = service.analytics(owner, template)
                .questions()
                .get(0);

        assertThat(choice.answered()).isEqualTo(1);
        assertThat(choice.stats()).isNull();
        assertThat(choice.lastValues()).isNull();

        // Варианты идут в порядке анкеты, даже с нулём ответов; перезаписанный
        // ответ учтён один раз — последним значением («Да», не «Нет»).
        assertThat(choice.distribution())
                .extracting(SurveyUsageAnalyticsDto.DistributionEntry::label,
                        SurveyUsageAnalyticsDto.DistributionEntry::count,
                        SurveyUsageAnalyticsDto.DistributionEntry::percent)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("Да", 1, 100.0),
                        org.assertj.core.groups.Tuple.tuple("Нет", 0, 0.0),
                        org.assertj.core.groups.Tuple.tuple("Не знаю", 0, 0.0)
                );
    }

    @Test
    void scaleQuestionHasNumericStats() {

        SurveyUsageAnalyticsDto.QuestionUsage scale = service.analytics(owner, template)
                .questions()
                .get(1);

        assertThat(scale.answered()).isEqualTo(1);
        assertThat(scale.distribution()).isNull();
        assertThat(scale.stats()).isNotNull();
        assertThat(scale.stats().average()).isEqualTo(7.0);
        assertThat(scale.stats().median()).isEqualTo(7.0);
        assertThat(scale.stats().min()).isEqualTo(7.0);
        assertThat(scale.stats().max()).isEqualTo(7.0);
        assertThat(scale.stats().answered()).isEqualTo(1);
    }

    @Test
    void textQuestionReturnsLastValues() {

        SurveyUsageAnalyticsDto.QuestionUsage text = service.analytics(owner, template)
                .questions()
                .get(2);

        assertThat(text.answered()).isEqualTo(1);
        assertThat(text.distribution()).isNull();
        assertThat(text.stats()).isNull();
        // Значение лежало в value_text открытым текстом — принято как есть.
        assertThat(text.lastValues()).containsExactly("Устаю к вечеру");
    }

    // ── Черновик, архив ─────────────────────────────────────────────

    @Test
    void draftHasNoQuestionsAndFallbackRespondent() {

        SurveyUsageAnalyticsDto analytics = service.analytics(owner, draftTemplate);

        assertThat(analytics.survey().status()).isEqualTo("draft");
        assertThat(analytics.survey().publishedVersionNumber()).isNull();
        // У версии respondent_code пустой, поэтому берётся значение шаблона.
        assertThat(analytics.survey().respondent()).isEqualTo("clinician");
        assertThat(analytics.questions()).isEmpty();
        assertThat(analytics.byRespondent()).isEmpty();
        assertThat(analytics.timeline())
                .hasSize(SurveyUsageAnalyticsService.TIMELINE_DAYS)
                .allSatisfy(point -> {
                    assertThat(point.started()).isZero();
                    assertThat(point.completed()).isZero();
                });
        assertThat(analytics.totals().instances()).isZero();
        assertThat(analytics.totals().completionRate()).isZero();
        assertThat(analytics.totals().averageFill()).isZero();
        assertThat(analytics.totals().lastActivityAt()).isNull();
    }

    @Test
    void archivedSurveyIsReportedAsArchived() {

        SurveyUsageAnalyticsDto analytics = service.analytics(owner, archivedTemplate);

        assertThat(analytics.survey().status()).isEqualTo("archived");
        assertThat(analytics.survey().publishedVersionNumber()).isEqualTo(1);
        assertThat(analytics.questions()).hasSize(1);
    }

    // ── Динамика ответов и агрегаты пациентов (задача B) ─────────────

    /**
     * Варианты по дням: перезаписанный ответ («Нет» → «Да») считается один
     * раз, дни без ответов — нулями, серии в порядке анкеты.
     */
    @Test
    void dynamicsChoiceCountsLastAnswerPerInstance() {

        QuestionRow question = analyticsRepository.findQuestionByCode(versionTwo, "Q1").orElseThrow();
        QuestionDynamicsDto dto = dynamics.build(question, 7);

        assertThat(dto.questionCode()).isEqualTo("Q1");
        assertThat(dto.kind()).isEqualTo("choice");
        assertThat(dto.days()).isEqualTo(7);
        assertThat(dto.buckets()).hasSize(7);
        assertThat(dto.buckets().get(6).date()).isEqualTo(TODAY.toString());
        assertThat(dto.buckets().get(6).answers()).isEqualTo(1);
        assertThat(dto.buckets().get(5).answers()).isZero();
        assertThat(dto.buckets().get(6).average()).isNull();

        assertThat(dto.series()).extracting(QuestionDynamicsDto.Series::label)
                .containsExactly("Да", "Нет", "Не знаю");

        QuestionDynamicsDto.Series yes = dto.series().get(0);
        assertThat(yes.points()).hasSize(7);
        assertThat(yes.points().get(6).count()).isEqualTo(1);
        assertThat(dto.series().get(1).points().get(6).count()).isZero();
    }

    @Test
    void dynamicsScaleHasDailyAverage() {

        QuestionRow question = analyticsRepository.findQuestionByCode(versionTwo, "Q2").orElseThrow();
        QuestionDynamicsDto dto = dynamics.build(question, 7);

        assertThat(dto.kind()).isEqualTo("scale");
        assertThat(dto.series()).isEmpty();
        assertThat(dto.buckets().get(6).answers()).isEqualTo(1);
        assertThat(dto.buckets().get(6).average()).isEqualTo(7.0);
        assertThat(dto.buckets().get(5).average()).isNull();
    }

    @Test
    void dynamicsTextHasAnswersOnly() {

        QuestionRow question = analyticsRepository.findQuestionByCode(versionTwo, "Q3").orElseThrow();
        QuestionDynamicsDto dto = dynamics.build(question, 7);

        assertThat(dto.kind()).isEqualTo("text");
        assertThat(dto.series()).isEmpty();
        assertThat(dto.buckets().get(6).answers()).isEqualTo(1);
        assertThat(dto.buckets().get(6).average()).isNull();
    }

    /** Код вопроса сравнивается без учёта регистра, UUID работает вторым способом. */
    @Test
    void questionIsFoundByCodeOrUuid() {

        assertThat(analyticsRepository.findQuestionByCode(versionTwo, "q1")).isPresent();
        assertThat(analyticsRepository.findQuestionByCode(versionTwo, "Q404")).isEmpty();
        assertThat(analyticsRepository.findQuestionById(versionTwo, choiceQuestion)).isPresent();
        assertThat(analyticsRepository.findQuestionById(versionOne, choiceQuestion))
                .as("вопрос чужой версии не виден")
                .isEmpty();
    }

    /**
     * Третий способ адресации — {@code survey_instance_questions.id}: строка
     * вопроса прохождения знает {@code template_question_id}, и по нему
     * находится вопрос версии. Чужой шаблон и мусорный UUID дают пусто.
     */
    @Test
    void questionIsFoundByInstanceQuestionId() {

        QuestionRow byInstanceQuestion = analyticsRepository
                .findQuestionByInstanceQuestionId(template, choiceInstanceQuestionId)
                .orElseThrow();

        assertThat(byInstanceQuestion.questionId()).isEqualTo(choiceQuestion);
        assertThat(byInstanceQuestion.questionCode()).isEqualTo("Q1");

        assertThat(analyticsRepository.findQuestionByInstanceQuestionId(archivedTemplate,
                choiceInstanceQuestionId))
                .as("вопрос прохождения чужого шаблона не виден")
                .isEmpty();

        assertThat(analyticsRepository.findQuestionByInstanceQuestionId(template, UUID.randomUUID()))
                .as("мусорный UUID — пусто, а не 500")
                .isEmpty();
    }

    /**
     * Сервис динамики принимает идентификатор вопроса прохождения так же, как
     * код и UUID вопроса версии: ряд строится по найденному вопросу.
     */
    @Test
    void dynamicsIsBuiltFromInstanceQuestionId() {

        QuestionDynamicsDto dto = dynamics.dynamics(
                owner, template, choiceInstanceQuestionId.toString(), 7);

        assertThat(dto.questionCode()).isEqualTo("Q1");
        assertThat(dto.kind()).isEqualTo("choice");
        assertThat(dto.buckets().get(6).answers()).isEqualTo(1);
        assertThat(dto.series()).extracting(QuestionDynamicsDto.Series::label)
                .containsExactly("Да", "Нет", "Не знаю");
    }

    /** Агрегаты пациентов: только счётчики, ни имён, ни дат рождения в DTO. */
    @Test
    void patientAggregatesAreAnonymous() {

        List<PatientBirthdayRow> birthdays = analyticsRepository.findPatientBirthdays(template);

        assertThat(birthdays).hasSize(2);
        assertThat(birthdays).extracting(PatientBirthdayRow::patientId)
                .containsExactlyInAnyOrder(patientOne, patientTwo);
        assertThat(analyticsRepository.findPatientDiseases(template)).isEmpty();

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                birthdays, List.of(), List.of(), TODAY, crypto);

        assertThat(aggregates.patients()).isEqualTo(2);
        assertThat(aggregates.unknownAge()).isEqualTo(2);
        assertThat(aggregates.ageGroups()).containsExactly(
                new PatientAggregator.AgeGroup(PatientAggregator.UNKNOWN_AGE, 2));
    }

    /**
     * Профиль и ответы с пациентом — вход ИИ-разбора: возраст расшифровывается
     * из зашифрованного поля, ответы отдаются вместе с пациентом.
     */
    @Test
    void aiFactsUseDecryptedProfileAndPatientAnswers() {

        List<PatientProfileRow> profiles = analyticsRepository.findPatientProfiles(template);

        assertThat(profiles).hasSize(2);
        assertThat(profiles).extracting(PatientProfileRow::patientId)
                .containsExactlyInAnyOrder(patientOne, patientTwo);

        PatientAggregator.Aggregates aggregates = PatientAggregator.aggregate(
                List.of(), profiles, List.of(), TODAY, crypto);

        assertThat(aggregates.unknownAge())
                .as("возраст читается из зашифрованного профиля")
                .isZero();
        assertThat(aggregates.ageGroups()).containsExactly(
                new PatientAggregator.AgeGroup("45–54", 1),
                new PatientAggregator.AgeGroup("65 и старше", 1));
        assertThat(aggregates.profileFill().filled()).isEqualTo(2);

        List<PatientAnswerRow> answers = analyticsRepository.findPatientAnswers(template);

        // Ответы трёх вопросов v2 плюс ответ старого вопроса v1 (он отсеется
        // фильтром вопросов версии в фактах).
        assertThat(answers).hasSize(4);
        assertThat(answers).extracting(PatientAnswerRow::patientId).containsOnly(patientOne);

        SurveyFacts.Facts facts = SurveyFacts.build(
                analyticsRepository.findQuestions(versionTwo),
                answers,
                List.of(),
                profiles,
                List.of(),
                TODAY,
                crypto
        );

        assertThat(facts.answers()).as("только вопросы последней версии").isEqualTo(3);
        assertThat(facts.respondents()).isEqualTo(1);
        assertThat(facts.periodStart()).isEqualTo(TODAY);
        assertThat(facts.periodEnd()).isEqualTo(TODAY);
    }

    /** Отчёт для кабинета не требует владения шаблоном — только роль (проверяет сервис). */
    @Test
    void staffAnalyticsDoesNotRequireOwnership() {

        SurveyUsageAnalyticsDto report = service.staffAnalytics(template);

        assertThat(report.totals().instances()).isEqualTo(3);
        assertThat(report.questions()).hasSize(3);
    }
    // ── Доступ ──────────────────────────────────────────────────────

    @Test
    void foreignAccountGetsForbidden() {

        assertThatThrownBy(() -> service.analytics(otherAccount, template))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(exception.message()).isEqualTo("Чужой опрос");
                });
    }

    @Test
    void missingSurveyGetsNotFound() {

        assertThatThrownBy(() -> service.analytics(owner, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(exception.message()).isEqualTo("Опрос не найден");
                });
    }

    // ── Подготовка данных ───────────────────────────────────────────

    private static UUID insertAccount() {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO users.accounts (identity_provider, external_subject)
                        VALUES ('it-survey-usage', ?)
                        RETURNING id
                        """,
                UUID.class,
                UUID.randomUUID().toString()
        );

        accountIds.add(id);
        return id;
    }

    private static UUID insertPatient(String name, String surname) {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES (?, ?)
                        RETURNING id
                        """,
                UUID.class,
                name,
                surname
        );

        patientIds.add(id);
        return id;
    }

    /** Профиль пациента: возраст и место проживания шифруются, как в проде. */
    private static void insertProfile(UUID patientId, String age, String place) {
        jdbc.update("""
                        INSERT INTO users.patient_profiles
                            (patient_id, age, place_of_inhabit, updated_at)
                        VALUES (?, ?, ?, now())
                        """,
                patientId,
                age == null ? null : crypto.encrypt(age),
                place == null ? null : crypto.encrypt(place)
        );
    }

    private static UUID insertTemplate(UUID createdBy, String title, boolean archived, String respondent) {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, created_by_account_id,
                             is_archived, respondent_code)
                        VALUES (?, 'other', 'closed', ?, ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                title,
                createdBy,
                archived,
                respondent
        );

        templateIds.add(id);
        return id;
    }

    private static UUID insertVersion(
            UUID templateId,
            int number,
            String title,
            String status,
            String respondent,
            OffsetDateTime publishedAt
    ) {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, status,
                             respondent_code, published_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                number,
                title,
                status,
                respondent,
                publishedAt == null ? null : Timestamp.from(publishedAt.toInstant())
        );

        versionIds.add(id);
        return id;
    }

    private static UUID insertQuestion(
            UUID versionId,
            String code,
            String text,
            String type,
            int order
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
                type,
                order
        );
    }

    private static void insertOption(UUID questionId, String label, int order) {
        jdbc.update("""
                        INSERT INTO surveys.survey_question_options
                            (template_question_id, option_code, label, order_number)
                        VALUES (?, ?, ?, ?)
                        """,
                questionId,
                "O" + order,
                label,
                order
        );
    }

    private static UUID insertAssignment(UUID patientId) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, version_policy, starts_at, is_active)
                        VALUES (?, ?, 'latest_published', now(), true)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                template
        );
    }

    private static UUID insertInstance(
            UUID patientId,
            UUID versionId,
            UUID assignmentId,
            OffsetDateTime startedAt,
            OffsetDateTime completedAt,
            String status,
            int total,
            int answered
    ) {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, completed_at, status, questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                template,
                versionId,
                assignmentId,
                Timestamp.from(startedAt.toInstant()),
                completedAt == null ? null : Timestamp.from(completedAt.toInstant()),
                status,
                total,
                answered
        );

        instanceIds.add(id);
        return id;
    }

    private static UUID insertInstanceQuestion(
            UUID instanceId,
            UUID versionId,
            UUID questionId,
            int order,
            String text,
            String type
    ) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             order_number, question_text_snapshot, question_type_snapshot,
                             display_status)
                        VALUES (?, ?, ?, ?, ?, ?, 'answered')
                        RETURNING id
                        """,
                UUID.class,
                instanceId,
                versionId,
                questionId,
                order,
                text,
                type
        );
    }

    private static void insertAnswer(
            UUID instanceQuestionId,
            UUID questionId,
            String valueText,
            OffsetDateTime answeredAt
    ) {
        jdbc.update("""
                        INSERT INTO surveys.answers
                            (instance_question_id, template_question_id, answer_kind,
                             value_text, answered_at)
                        VALUES (?, ?, 'text', ?, ?)
                        """,
                instanceQuestionId,
                questionId,
                valueText,
                Timestamp.from(answeredAt.toInstant())
        );
    }

    // ── Мелочи ──────────────────────────────────────────────────────

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
