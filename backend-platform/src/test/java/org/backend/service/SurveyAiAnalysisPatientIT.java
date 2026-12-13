package org.backend.service;

import org.backend.dto.SurveyAiAnalysisDto;
import org.backend.exception.ApiException;
import org.backend.repository.SurveyAnalyticsRepository;
import org.backend.repository.SurveyUsageRepository;
import org.backend.security.CryptoService;
import org.backend.security.EnvKeyProvider;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Интеграционный тест ИИ-разбора <b>по одному пациенту</b>
 * ({@code POST /api/analytics/surveys/{id}/ai-analysis?patientId=…}) на
 * реальной {@code healthdiary_test}.
 *
 * <p>Сервис собирается вручную, как в {@code SurveyUsageAnalyticsIT}: SQL и
 * база настоящие, Spring-контекст не поднимается, модель подменяется
 * записывающим стабом. Проверяется то, что нельзя проверить на моках:
 *
 * <ul>
 *   <li><b>чужие пациенты не влияют:</b> у второго пациента есть свои ответы
 *       (число 9.9 и свободный текст), и ни одного из них нет в промпте
 *       первого — выборки ограничены {@code patient_id} в SQL;</li>
 *   <li><b>связи внутри пациента:</b> в дни, когда «головная боль = Да»,
 *       усталость в среднем выше — разница посчитана по дням;</li>
 *   <li><b>связь с заболеваниями:</b> «гипертония — Q2 среднее 5» — ярлык из
 *       профиля вместе со средним ответов;</li>
 *   <li><b>контактов нет:</b> имени, e-mail, телефона, даты рождения и текста
 *       аллергий в промпте нет; адрес в поле города строкой не уходит, а
 *       обычный город («Казань») — уходит;</li>
 *   <li><b>доступ:</b> подтверждённая пациентом связь открывает пациента,
 *       чужой пациент — {@code 403}, несуществующий — {@code 404}, а одно
 *       назначение опроса (без согласия) доступа не даёт;</li>
 *   <li><b>ноль ответов:</b> сводка «Пока нет ответов этого пациента по
 *       опросу» без вызова модели;</li>
 *   <li><b>кэш по пациенту:</b> повторный разбор того же пациента не тратит
 *       вызов, а другой пациент — тратит.</li>
 * </ul>
 *
 * <p>Данные удаляются в {@link #cleanup()}; рабочая {@code DB} не
 * затрагивается (адрес проверяется в {@link #seed()}).
 */
class SurveyAiAnalysisPatientIT {

    /** Только тестовая база: рабочую {@code DB} тест не трогает. */
    private static final String URL = env("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/healthdiary_test");

    /** Ключи из {@code src/test/resources/application-test.properties}. */
    private static final String CRYPTO_KEY = "chWZOO0ozy2xCBgfr6yU3MbB+UhWTLS1Ebpqtu7SKng=";
    private static final String EMAIL_HASH_KEY = "cz1mlbezq0l/lAWo7CNWYStxFn61o9iv4rUL3AaupSk=";

    private static final ZoneId SCHEDULE_ZONE = ZoneId.of("Europe/Moscow");

    /** Фиксированные часы: «сегодня», возраст и дни ответов не зависят от запуска. */
    private static final OffsetDateTime NOW =
            OffsetDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneOffset.UTC);

    /** Сегодня в зоне расписания при {@link #NOW}: 15.01.2026. */
    private static final LocalDate TODAY = LocalDate.of(2026, 1, 15);

    private static final Clock CLOCK = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC);

    /** Свободный ответ пациента: в промпт попасть не должен. */
    private static final String CONTACT =
            "Меня зовут Иван Петров, почта ivan@test.ru, телефон +7 999 123-45-67";

    private static JdbcTemplate jdbc;
    private static CryptoService crypto;
    private static ScheduleTime scheduleTime;
    private static SurveyAccessGuard guard;
    private static SurveyUsageRepository usageRepository;
    private static SurveyAnalyticsRepository analyticsRepository;
    private static SurveyUsageAnalyticsService usageAnalytics;
    private static SurveyUsageDynamicsService dynamics;

    private static final List<UUID> templateIds = new ArrayList<>();
    private static final List<UUID> versionIds = new ArrayList<>();
    private static final List<UUID> instanceIds = new ArrayList<>();
    private static final List<UUID> patientIds = new ArrayList<>();
    private static final List<UUID> accountIds = new ArrayList<>();

    private static UUID doctor;
    private static UUID otherDoctor;

    private static UUID patientWithoutAssignment;
    private static UUID foreignPatient;
    private static UUID patientWithCity;
    private static UUID patientWithoutAnswers;

    /**
     * Пациент только с назначением этого врача и без подтверждённой связи:
     * с миграции 44 назначение доступ к разбору не открывает.
     */
    private static UUID patientWithAssignmentOnly;

    private static UUID template;
    private static UUID version;

    private static UUID headacheQuestion;
    private static UUID fatigueQuestion;
    private static UUID commentQuestion;

    /** Свежий сервис и стаб модели на каждый тест: кэш не протекает между ними. */
    private RecordingLlm llm;
    private SurveyAiAnalysisService service;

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

        scheduleTime = new ScheduleTime(SCHEDULE_ZONE.getId(), CLOCK);
        guard = new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc));

        usageRepository = new SurveyUsageRepository(jdbc);
        analyticsRepository = new SurveyAnalyticsRepository(jdbc);

        usageAnalytics = new SurveyUsageAnalyticsService(
                usageRepository, guard, scheduleTime, crypto);

        dynamics = new SurveyUsageDynamicsService(
                usageRepository, analyticsRepository, guard, scheduleTime, crypto);

        doctor = insertAccount("it-ai-patient-doctor", "doctor@test.ru");
        jdbc.update("INSERT INTO users.account_roles (account_id, role_code) "
                + "VALUES (?, 'clinician')", doctor);

        otherDoctor = insertAccount("it-ai-patient-other", "other@test.ru");
        jdbc.update("INSERT INTO users.account_roles (account_id, role_code) "
                + "VALUES (?, 'clinician')", otherDoctor);

        patientWithoutAssignment = insertPatient("Иван", "Петров", LocalDate.of(1980, 6, 15));
        foreignPatient = insertPatient("Чужой", "Пациентов", null);
        patientWithCity = insertPatient("Анна", "Городская", null);
        patientWithoutAnswers = insertPatient("Пустой", "Безответов", null);
        patientWithAssignmentOnly = insertPatient("Только", "Назначение", null);

        // Аккаунт пациента с почтой: в промпт она попасть не должна.
        UUID patientAccount = insertAccount("it-ai-patient-account", "patient1@test.ru");
        jdbc.update("INSERT INTO users.account_patient_links (account_id, patient_id) "
                + "VALUES (?, ?)", patientAccount, patientWithoutAssignment);

        insertProfile(patientWithoutAssignment, "45",
                "Москва, ул. Ленина 5, кв 3", "пенициллин");
        insertProfile(foreignPatient, "30", "Пермь", null);
        insertProfile(patientWithCity, "30", "Казань", null);

        insertDisease(patientWithoutAssignment, "Гипертония");
        insertDisease(patientWithoutAssignment, "гипертония ");

        template = insertTemplate(doctor, "IT ИИ-разбор пациента");
        version = insertVersion(template, 1, "v1", "published", "patient",
                NOW.minusDays(20));

        headacheQuestion = insertQuestion(version, "Q1", "Была ли головная боль?",
                "choice", 1);
        insertOption(headacheQuestion, "Да", 1);
        insertOption(headacheQuestion, "Нет", 2);

        fatigueQuestion = insertQuestion(version, "Q2", "Интенсивность усталости",
                "scale", 2);
        commentQuestion = insertQuestion(version, "Q3", "Комментарий", "text", 3);

        /*
         * Доступ (миграция 44): разбор по пациенту открывает только
         * подтверждённая пациентом связь.
         *  - p1 — в «моих пациентах» врача (статус accepted по умолчанию);
         *  - p3, p4 — подтверждённая связь этого врача (назначения тоже есть,
         *    но они доступа больше не дают: согласие важнее);
         *  - p5 — только назначение этого врача, без согласия: 403;
         *  - p2 — назначение чужого врача, для нашего — 403.
         */
        jdbc.update("INSERT INTO users.clinician_patients (clinician_account_id, patient_id) "
                + "VALUES (?, ?)", doctor, patientWithoutAssignment);
        jdbc.update("INSERT INTO users.clinician_patients (clinician_account_id, patient_id) "
                + "VALUES (?, ?)", doctor, patientWithCity);
        jdbc.update("INSERT INTO users.clinician_patients (clinician_account_id, patient_id) "
                + "VALUES (?, ?)", doctor, patientWithoutAnswers);

        UUID assignmentOfCityPatient = insertAssignment(patientWithCity, doctor);
        insertAssignment(patientWithoutAnswers, doctor);
        insertAssignment(patientWithAssignmentOnly, doctor);
        insertAssignment(foreignPatient, otherDoctor);

        /*
         * p1: четыре прохождения, по одному в день. «Головная боль = Да» в
         * первые два дня, «Нет» — в последние два; усталость в дни с «Да»
         * 6 и 7, в дни с «Нет» — 3 и 4.
         */
        UUID first = insertInstance(patientWithoutAssignment, version, null, NOW.minusDays(6));
        answer(first, version, headacheQuestion, "choice", "Да", NOW.minusDays(6));
        answer(first, version, fatigueQuestion, "number", "6", NOW.minusDays(6));

        UUID second = insertInstance(patientWithoutAssignment, version, null, NOW.minusDays(4));
        answer(second, version, headacheQuestion, "choice", "Да", NOW.minusDays(4));
        answer(second, version, fatigueQuestion, "number", "7", NOW.minusDays(4));

        UUID third = insertInstance(patientWithoutAssignment, version, null, NOW.minusDays(2));
        answer(third, version, headacheQuestion, "choice", "Нет", NOW.minusDays(2));
        answer(third, version, fatigueQuestion, "number", "3", NOW.minusDays(2));

        UUID fourth = insertInstance(patientWithoutAssignment, version, null, NOW);
        answer(fourth, version, headacheQuestion, "choice", "Нет", NOW);
        answer(fourth, version, fatigueQuestion, "number", "4", NOW);
        answer(fourth, version, commentQuestion, "text", CONTACT, NOW);

        // Чужой пациент: другие числа и свой свободный текст.
        UUID foreign = insertInstance(foreignPatient, version, null, NOW.minusDays(1));
        answer(foreign, version, headacheQuestion, "choice", "Нет", NOW.minusDays(1));
        answer(foreign, version, fatigueQuestion, "number", "9.9", NOW.minusDays(1));
        answer(foreign, version, commentQuestion, "text",
                "свободный ответ чужого пациента", NOW.minusDays(1));

        // Пациент с городом: один ответ, чтобы модель вызывалась.
        UUID city = insertInstance(patientWithCity, version, assignmentOfCityPatient,
                NOW.minusDays(3));
        answer(city, version, fatigueQuestion, "number", "2", NOW.minusDays(3));
    }

    @AfterAll
    static void cleanup() {
        if (jdbc == null) {
            return;
        }

        for (UUID templateId : templateIds) {
            jdbc.update("""
                            DELETE FROM surveys.answers a
                             USING surveys.survey_instance_questions q,
                                   surveys.survey_instances i
                             WHERE a.instance_question_id = q.id
                               AND q.instance_id = i.id
                               AND i.template_id = ?
                            """,
                    templateId);

            jdbc.update("""
                            DELETE FROM surveys.survey_instance_questions
                             WHERE instance_id IN (
                                   SELECT id FROM surveys.survey_instances WHERE template_id = ?)
                            """,
                    templateId);

            jdbc.update("DELETE FROM surveys.survey_instances WHERE template_id = ?", templateId);
            jdbc.update("DELETE FROM surveys.survey_assignments WHERE survey_template_id = ?",
                    templateId);

            jdbc.update("""
                            DELETE FROM surveys.survey_question_options
                             WHERE template_question_id IN (
                                   SELECT id FROM surveys.survey_template_questions
                                    WHERE template_version_id IN (
                                          SELECT id FROM surveys.survey_template_versions
                                           WHERE survey_template_id = ?))
                            """,
                    templateId);

            jdbc.update("""
                            DELETE FROM surveys.survey_template_questions
                             WHERE template_version_id IN (
                                   SELECT id FROM surveys.survey_template_versions
                                    WHERE survey_template_id = ?)
                            """,
                    templateId);

            jdbc.update("DELETE FROM surveys.survey_template_versions WHERE survey_template_id = ?",
                    templateId);

            if (!versionIds.isEmpty()) {
                jdbc.update("DELETE FROM surveys.definition_changes "
                        + "WHERE survey_template_version_id IN ("
                        + placeholders(versionIds.size()) + ")", versionIds.toArray());
            }

            jdbc.update("DELETE FROM surveys.survey_templates WHERE id = ?", templateId);
        }

        for (UUID accountId : accountIds) {
            jdbc.update("DELETE FROM users.clinician_patients WHERE clinician_account_id = ?",
                    accountId);
            jdbc.update("DELETE FROM users.clinician_hidden_patients WHERE clinician_account_id = ?",
                    accountId);
        }

        for (UUID patientId : patientIds) {
            jdbc.update("DELETE FROM users.account_patient_links WHERE patient_id = ?", patientId);
            jdbc.update("DELETE FROM users.patient_diseases WHERE patient_id = ?", patientId);
            jdbc.update("DELETE FROM users.patient_profiles WHERE patient_id = ?", patientId);
            jdbc.update("DELETE FROM users.users WHERE id = ?", patientId);
        }

        for (UUID accountId : accountIds) {
            jdbc.update("DELETE FROM users.account_roles WHERE account_id = ?", accountId);
            jdbc.update("DELETE FROM users.accounts WHERE id = ?", accountId);
        }
    }

    @BeforeEach
    void freshService() {
        llm = new RecordingLlm();
        service = new SurveyAiAnalysisService(
                guard, usageRepository, usageAnalytics, dynamics,
                analyticsRepository, llm, crypto, scheduleTime, CLOCK);
    }

    // ── Факты только этого пациента ─────────────────────────────────

    @Test
    void factsAreOnlyAboutThisPatient() {

        service.analyse(doctor, template, patientWithoutAssignment);

        String prompt = llm.lastPrompt();

        assertThat(prompt).startsWith(PatientAiPromptBuilder.SYSTEM_INSTRUCTION);
        assertThat(prompt).contains("Пациент: возраст 45, заболевания: гипертония");
        assertThat(prompt).contains("ОБЪЁМ ДАННЫХ (только этот пациент)");
        assertThat(prompt).contains("Прохождений: 4; завершено: 4");
        assertThat(prompt).contains("ответов: 9");
        assertThat(prompt).contains("период ответов: 2026-01-09 … 2026-01-15");

        assertThat(prompt)
                .as("ответы и свободный текст чужого пациента в промпт не попадают")
                .doesNotContain("9.9")
                .doesNotContain("свободный ответ чужого пациента");
    }

    @Test
    void dailyDynamicsAndHalvesArePrinted() {

        service.analyse(doctor, template, patientWithoutAssignment);

        String prompt = llm.lastPrompt();

        assertThat(prompt).contains("ВОПРОСЫ: ДИНАМИКА ПО ДНЯМ");
        assertThat(prompt).contains("2026-01-09 = 6 (1 отв.)");
        assertThat(prompt).contains("2026-01-15 = 4 (1 отв.)");
        assertThat(prompt).contains("было → стало: среднее 6.5 → 3.5, дельта -3, "
                + "направление: снижение");
        assertThat(prompt).contains("тренд: снижение");
        assertThat(prompt)
                .as("текстовый вопрос отвечен только в одном прохождении из четырёх")
                .contains("пропущено (ветвление/не задан): 3");
    }

    /** «В дни, когда головная боль = Да, усталость выше» — посчитанная разница. */
    @Test
    void coincidenceWithinPatientIsPrecomputed() {

        service.analyse(doctor, template, patientWithoutAssignment);

        assertThat(llm.lastPrompt()).contains(
                "Q1 «Да» → Q2: в дни с «Да» среднее 6.5 (2 отв.), "
                        + "в остальные дни 3.5 (2 отв.), разница +3");
    }

    /** «У пациента гипертония; средняя интенсивность усталости 5» — факт. */
    @Test
    void diseaseLinkUsesPatientDiseases() {

        service.analyse(doctor, template, patientWithoutAssignment);

        assertThat(llm.lastPrompt()).contains("гипертония — Q2 среднее 5 (4 отв.)");
    }

    // ── Персональные данные ─────────────────────────────────────────

    @Test
    void promptHasNoNameEmailPhoneBirthdayOrAllergyText() {

        service.analyse(doctor, template, patientWithoutAssignment);

        String prompt = llm.lastPrompt();

        assertThat(prompt)
                .doesNotContain("Иван")
                .doesNotContain("Петров")
                .doesNotContain("ivan@test.ru")
                .doesNotContain("patient1@test.ru")
                .doesNotContain("123-45-67")
                .doesNotContain("1980-06-15")
                .doesNotContain("пенициллин");

        assertThat(prompt).contains("Аллергии: указаны");
    }

    /** Адрес в поле города строкой не уходит — только факт «указан». */
    @Test
    void addressLikePlaceIsNotPassedAsText() {

        service.analyse(doctor, template, patientWithoutAssignment);

        assertThat(llm.lastPrompt())
                .contains("город: указан (текст не передаётся)")
                .doesNotContain("Ленина");
    }

    /** Обычный город у своего пациента — можно: врач смотрит своего пациента. */
    @Test
    void plainCityOfThisPatientIsPassed() {

        service.analyse(doctor, template, patientWithCity);

        assertThat(llm.lastPrompt())
                .contains("город: Казань")
                .contains("ответов: 1");
    }

    // ── Доступ ──────────────────────────────────────────────────────

    @Test
    void foreignPatientIsForbiddenAndLlmIsNotCalled() {

        assertThatThrownBy(() -> service.analyse(doctor, template, foreignPatient))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(exception.message()).isEqualTo("Чужой пациент");
                });

        assertThat(llm.prompts).isEmpty();
    }

    @Test
    void unknownPatientIsNotFound() {

        assertThatThrownBy(() -> service.analyse(doctor, template, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(exception.message()).isEqualTo("Пациент не найден");
                });
    }

    /** Подтверждённая пациентом связь открывает разбор (миграция 44). */
    @Test
    void acceptedLinkGrantsAccess() {

        SurveyAiAnalysisDto analysis = service.analyse(doctor, template, patientWithCity);

        assertThat(analysis.summary()).isNotBlank();
        assertThat(llm.prompts).hasSize(1);
    }

    /**
     * Назначение опроса доступа к разбору больше не даёт: с моделью согласия
     * это был бы обход — врач назначал опрос и читал данные пациента, который
     * запрос не подтверждал.
     */
    @Test
    void assignmentAloneDoesNotGrantAccess() {

        assertThatThrownBy(() -> service.analyse(doctor, template, patientWithAssignmentOnly))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.status()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(exception.message()).isEqualTo("Чужой пациент");
                });

        assertThat(llm.prompts).isEmpty();
    }

    /** Другой врач этого пациента не видит. */
    @Test
    void otherDoctorCannotReadThePatient() {

        assertThatThrownBy(() -> service.analyse(otherDoctor, template, patientWithCity))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).status())
                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    // ── Ноль ответов ────────────────────────────────────────────────

    @Test
    void patientWithoutAnswersGetsSummaryWithoutLlmCall() {

        SurveyAiAnalysisDto analysis =
                service.analyse(doctor, template, patientWithoutAnswers);

        assertThat(analysis.summary())
                .isEqualTo(SurveyAiAnalysisService.NO_PATIENT_ANSWERS_SUMMARY);
        assertThat(analysis.markdown())
                .isEqualTo(SurveyAiAnalysisService.NO_PATIENT_ANSWERS_SUMMARY);
        assertThat(analysis.caveats())
                .containsExactly(SurveyAiAnalysisService.NO_ANSWERS_CAVEAT);
        assertThat(llm.prompts).isEmpty();
    }

    // ── Кэш ─────────────────────────────────────────────────────────

    @Test
    void cacheKeyIncludesPatientId() {

        service.analyse(doctor, template, patientWithoutAssignment);
        service.analyse(doctor, template, patientWithoutAssignment);

        assertThat(llm.prompts).hasSize(1);

        service.analyse(doctor, template, patientWithCity);

        assertThat(llm.prompts).hasSize(2);
        assertThat(llm.lastPrompt()).contains("город: Казань");
    }

    /** Общий разбор по всем пациентам остаётся прежним и не смешивается с разбором по пациенту. */
    @Test
    void generalAnalysisStillWorksAndHasItsOwnCacheEntry() {

        service.analyse(doctor, template, patientWithoutAssignment);
        service.analyse(doctor, template);

        assertThat(llm.prompts).hasSize(2);

        String general = llm.lastPrompt();

        assertThat(general).contains("ОБЪЁМ ДАННЫХ");
        assertThat(general).contains("уникальных респондентов: 3");
        assertThat(general).doesNotContain("Пациент: возраст");
    }

    // ── Подготовка данных ───────────────────────────────────────────

    private static UUID insertAccount(String provider, String email) {

        UUID id = jdbc.queryForObject("""
                        INSERT INTO users.accounts (identity_provider, external_subject, email)
                        VALUES (?, ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                provider,
                UUID.randomUUID().toString(),
                crypto.encrypt(email)
        );

        accountIds.add(id);
        return id;
    }

    private static UUID insertPatient(String name, String surname, LocalDate birthday) {

        UUID id = jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname, birthday)
                        VALUES (?, ?, ?)
                        RETURNING id
                        """,
                UUID.class,
                name,
                surname,
                birthday
        );

        patientIds.add(id);
        return id;
    }

    private static void insertProfile(
            UUID patientId,
            String age,
            String place,
            String allergies
    ) {
        jdbc.update("""
                        INSERT INTO users.patient_profiles
                            (patient_id, age, place_of_inhabit, allergies, updated_at)
                        VALUES (?, ?, ?, ?, now())
                        """,
                patientId,
                age == null ? null : crypto.encrypt(age),
                place == null ? null : crypto.encrypt(place),
                allergies == null ? null : crypto.encrypt(allergies)
        );
    }

    private static void insertDisease(UUID patientId, String disease) {
        jdbc.update("INSERT INTO users.patient_diseases (patient_id, disease) VALUES (?, ?)",
                patientId,
                crypto.encrypt(disease));
    }

    private static UUID insertTemplate(UUID createdBy, String title) {

        UUID id = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, access_level, created_by_account_id, respondent_code)
                        VALUES (?, 'other', 'closed', ?, 'patient')
                        RETURNING id
                        """,
                UUID.class,
                title,
                createdBy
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
                Timestamp.from(publishedAt.toInstant())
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

    private static UUID insertAssignment(UUID patientId, UUID assignedBy) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, assigned_by_account_id,
                             version_policy, starts_at, is_active)
                        VALUES (?, ?, ?, 'latest_published', now(), true)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                template,
                assignedBy
        );
    }

    /**
     * Одно прохождение пациента по опросу — день, в который он отвечал.
     * Ответы добавляются к нему через {@link #answer}.
     */
    private static UUID insertInstance(
            UUID patientId,
            UUID versionId,
            UUID assignmentId,
            OffsetDateTime startedAt
    ) {

        UUID instance = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, completed_at, status, questions_total, questions_answered)
                        VALUES (?, ?, ?, ?, ?, ?, 'completed', 3, 3)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                template,
                versionId,
                assignmentId,
                Timestamp.from(startedAt.toInstant()),
                Timestamp.from(startedAt.toInstant())
        );

        instanceIds.add(instance);
        return instance;
    }

    /** Ответ на вопрос прохождения: число в своей колонке, текст — зашифрован. */
    private static void answer(
            UUID instanceId,
            UUID versionId,
            UUID questionId,
            String kind,
            String value,
            OffsetDateTime answeredAt
    ) {

        UUID instanceQuestion = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instance_questions
                            (instance_id, template_version_id, template_question_id,
                             order_number, question_text_snapshot, question_type_snapshot,
                             display_status)
                        VALUES (?, ?, ?, 1, 'вопрос', ?, 'answered')
                        RETURNING id
                        """,
                UUID.class,
                instanceId,
                versionId,
                questionId,
                kind
        );

        if ("number".equals(kind)) {
            jdbc.update("""
                            INSERT INTO surveys.answers
                                (instance_question_id, template_question_id, answer_kind,
                                 value_number, answered_at)
                            VALUES (?, ?, 'number', ?, ?)
                            """,
                    instanceQuestion,
                    questionId,
                    Double.valueOf(value),
                    Timestamp.from(answeredAt.toInstant())
            );
            return;
        }

        jdbc.update("""
                        INSERT INTO surveys.answers
                            (instance_question_id, template_question_id, answer_kind,
                             value_text, answered_at)
                        VALUES (?, ?, 'text', ?, ?)
                        """,
                instanceQuestion,
                questionId,
                crypto.encrypt(value),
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

    /** LLM-стаб: запоминает промпты и отвечает валидным JSON-разбором. */
    private static final class RecordingLlm extends LLMService {

        private final List<String> prompts = new ArrayList<>();

        private String reply = "{\"summary\":\"Средняя усталость снизилась: в дни с «Да» "
                + "она была выше, к концу периода — ниже.\"}";

        private RecordingLlm() {
            super(null);
        }

        @Override
        public String chatToLLM(String prompt) {
            prompts.add(prompt);
            return reply;
        }

        @Override
        public String modelName() {
            return "stub-model";
        }

        private String lastPrompt() {
            return prompts.get(prompts.size() - 1);
        }
    }
}
