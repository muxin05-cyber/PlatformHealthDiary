package org.backend.service;

import org.backend.dto.DataSufficiencyDto;
import org.backend.dto.PatientAiAnalysisDto;
import org.backend.dto.SurveyAiAnalysisDto;
import org.backend.dto.SurveyDataSourceDto;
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
 * Интеграционный тест общего ИИ-разбора <b>одного пациента по всем его
 * опросам</b> ({@code POST /api/analytics/patients/{patientId}/ai-analysis}) на
 * реальной {@code healthdiary_test}.
 *
 * <p>Сервис собирается вручную, как в {@code SurveyAiAnalysisPatientIT}: SQL и
 * база настоящие, Spring-контекст не поднимается, модель подменяется
 * записывающим стабом. Проверяется то, что нельзя проверить на моках:
 *
 * <ul>
 *   <li><b>факты по нескольким опросам:</b> пациент проходил два разных
 *       шаблона, и в промпте есть оба — с названиями, объёмом и периодом;</li>
 *   <li><b>совпадения между опросами:</b> в дни, когда в первом опросе
 *       головная боль = «Да», во втором сон короче, и наоборот — средние
 *       посчитаны по дням;</li>
 *   <li><b>дни-пересечения:</b> «дней, когда ответы были по нескольким
 *       опросам: 4»;</li>
 *   <li><b>персональные данные и свободные ответы</b> в промпт не попадают,
 *       ответы второго пациента — тоже (выборки ограничены {@code user_id});</li>
 *   <li><b>ноль ответов</b> — «Пока нет ответов этого пациента» без вызова
 *       модели;</li>
 *   <li><b>доступ:</b> подтверждённая пациентом связь открывает разбор, чужой
 *       пациент — {@code 403}, несуществующий — {@code 404};</li>
 *   <li><b>кэш по паре «пациент + день»:</b> повторный разбор того же пациента
 *       не тратит вызов, другой пациент — тратит, разбор по одному опросу
 *       кэшируется отдельно.</li>
 * </ul>
 *
 * <p>Данные удаляются в {@link #cleanup()}; рабочая {@code DB} не
 * затрагивается (адрес проверяется в {@link #seed()}).
 */
class PatientAllSurveysAiAnalysisIT {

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

    private static final Clock CLOCK = Clock.fixed(NOW.toInstant(), ZoneOffset.UTC);

    /** Свободные ответы пациентов: в промпт попасть не должны. */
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
    private static final List<UUID> accountIds = new ArrayList<>();
    private static final List<UUID> patientIds = new ArrayList<>();

    private static UUID doctor;
    private static UUID otherDoctor;

    /** Пациент с двумя опросами и подтверждённой связью с врачом. */
    private static UUID patient;

    /** Второй пациент врача — у него свои числа, и они не должны попасть в чужой разбор. */
    private static UUID otherPatient;

    /** Пациент без единого ответа. */
    private static UUID patientWithoutAnswers;

    /** Пациент другого врача: 403. */
    private static UUID foreignPatient;

    private static UUID templateA;
    private static UUID templateB;

    private static UUID versionA;
    private static UUID versionB;

    private static UUID headacheQuestion;
    private static UUID fatigueQuestion;
    private static UUID commentQuestion;

    private static UUID sleepQuestion;
    private static UUID anxietyQuestion;
    private static UUID noteQuestion;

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

        /*
         * Формат под тест: тестовая база может быть поднята без строк
         * helper.kb_file_formats (таблица создаётся пустой, строки кладёт
         * только reference_data). Тот же приём, что в KbAdminControllerIT.
         */
        jdbc.update("""
                        INSERT INTO helper.kb_file_formats
                            (extension, mime_type, label, max_size_mb, extractor, note)
                        VALUES ('it_ai_sources', 'text/plain', 'ИТ источники ИИ', 5, 'text',
                                'для PatientAllSurveysAiAnalysisIT')
                        ON CONFLICT DO NOTHING
                        """);
        jdbc.update("DELETE FROM helper.kb_documents WHERE extension = 'it_ai_sources'");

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

        doctor = insertAccount("it-ai-all-doctor", "doctor@test.ru");
        jdbc.update("INSERT INTO users.account_roles (account_id, role_code) "
                + "VALUES (?, 'clinician')", doctor);

        otherDoctor = insertAccount("it-ai-all-other", "other@test.ru");
        jdbc.update("INSERT INTO users.account_roles (account_id, role_code) "
                + "VALUES (?, 'clinician')", otherDoctor);

        patient = insertPatient("Иван", "Петров", LocalDate.of(1981, 1, 15));
        otherPatient = insertPatient("Второй", "Пациентов", null);
        patientWithoutAnswers = insertPatient("Пустой", "Безответов", null);
        foreignPatient = insertPatient("Чужой", "Пациентов", null);

        jdbc.update("INSERT INTO users.clinician_patients (clinician_account_id, patient_id) "
                + "VALUES (?, ?)", doctor, patient);
        jdbc.update("INSERT INTO users.clinician_patients (clinician_account_id, patient_id) "
                + "VALUES (?, ?)", doctor, otherPatient);
        jdbc.update("INSERT INTO users.clinician_patients (clinician_account_id, patient_id) "
                + "VALUES (?, ?)", doctor, patientWithoutAnswers);

        // Профиль: адрес в поле города строкой не уходит, аллергии — только факт.
        insertProfile(patient, "45", "Москва, ул. Ленина 5, кв 3", "пенициллин");
        insertProfile(otherPatient, "30", "Пермь", null);
        insertProfile(foreignPatient, "30", "Казань", null);

        insertDisease(patient, "Гипертония");

        templateA = insertTemplate(doctor, "Дневник боли");
        versionA = insertVersion(templateA, "v1", NOW.minusDays(20));

        headacheQuestion = insertQuestion(versionA, "Q1", "Была ли головная боль?",
                "choice", 1);
        insertOption(headacheQuestion, "Да", 1);
        insertOption(headacheQuestion, "Нет", 2);
        fatigueQuestion = insertQuestion(versionA, "Q2", "Интенсивность усталости",
                "scale", 2);
        commentQuestion = insertQuestion(versionA, "Q3", "Комментарий", "text", 3);

        templateB = insertTemplate(doctor, "Сон и усталость");
        versionB = insertVersion(templateB, "v1", NOW.minusDays(20));

        sleepQuestion = insertQuestion(versionB, "Q1", "Часов сна", "scale", 1);
        anxietyQuestion = insertQuestion(versionB, "Q2", "Была ли тревога?",
                "choice", 2);
        insertOption(anxietyQuestion, "Да", 1);
        insertOption(anxietyQuestion, "Нет", 2);
        noteQuestion = insertQuestion(versionB, "Q3", "Заметка", "text", 3);

        /*
         * Пациент: четыре дня, в каждом отвечал в ОБОИХ опросах.
         * «Головная боль = Да» и «тревога = Да» — первые два дня;
         * сон в эти дни 5 и 5, в остальные 8 и 9.
         */
        UUID day1 = insertInstance(patient, templateA, versionA, NOW.minusDays(6));
        answer(day1, versionA, headacheQuestion, "choice", "Да", NOW.minusDays(6));
        answer(day1, versionA, fatigueQuestion, "number", "6", NOW.minusDays(6));

        UUID day2 = insertInstance(patient, templateA, versionA, NOW.minusDays(4));
        answer(day2, versionA, headacheQuestion, "choice", "Да", NOW.minusDays(4));
        answer(day2, versionA, fatigueQuestion, "number", "7", NOW.minusDays(4));

        UUID day3 = insertInstance(patient, templateA, versionA, NOW.minusDays(2));
        answer(day3, versionA, headacheQuestion, "choice", "Нет", NOW.minusDays(2));
        answer(day3, versionA, fatigueQuestion, "number", "3", NOW.minusDays(2));

        UUID day4 = insertInstance(patient, templateA, versionA, NOW);
        answer(day4, versionA, headacheQuestion, "choice", "Нет", NOW);
        answer(day4, versionA, fatigueQuestion, "number", "4", NOW);
        answer(day4, versionA, commentQuestion, "text", CONTACT, NOW);

        UUID sleep1 = insertInstance(patient, templateB, versionB, NOW.minusDays(6));
        answer(sleep1, versionB, sleepQuestion, "number", "5", NOW.minusDays(6));
        answer(sleep1, versionB, anxietyQuestion, "choice", "Да", NOW.minusDays(6));

        UUID sleep2 = insertInstance(patient, templateB, versionB, NOW.minusDays(4));
        answer(sleep2, versionB, sleepQuestion, "number", "5", NOW.minusDays(4));
        answer(sleep2, versionB, anxietyQuestion, "choice", "Да", NOW.minusDays(4));

        UUID sleep3 = insertInstance(patient, templateB, versionB, NOW.minusDays(2));
        answer(sleep3, versionB, sleepQuestion, "number", "8", NOW.minusDays(2));
        answer(sleep3, versionB, anxietyQuestion, "choice", "Нет", NOW.minusDays(2));

        UUID sleep4 = insertInstance(patient, templateB, versionB, NOW);
        answer(sleep4, versionB, sleepQuestion, "number", "9", NOW);
        answer(sleep4, versionB, anxietyQuestion, "choice", "Нет", NOW);
        answer(sleep4, versionB, noteQuestion, "text", "свободный ответ пациента", NOW);

        // Второй пациент врача: свои числа и свой свободный текст.
        UUID other = insertInstance(otherPatient, templateB, versionB, NOW.minusDays(3));
        answer(other, versionB, sleepQuestion, "number", "9.9", NOW.minusDays(3));
        answer(other, versionB, noteQuestion, "text", "свободный ответ второго пациента",
                NOW.minusDays(3));

        // Пациент другого врача.
        UUID foreign = insertInstance(foreignPatient, templateA, versionA, NOW.minusDays(1));
        answer(foreign, versionA, headacheQuestion, "choice", "Нет", NOW.minusDays(1));
        answer(foreign, versionA, fatigueQuestion, "number", "1.5", NOW.minusDays(1));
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

        jdbc.update("DELETE FROM helper.kb_documents WHERE extension = 'it_ai_sources'");
        jdbc.update("DELETE FROM helper.kb_file_formats WHERE extension = 'it_ai_sources'");
    }

    @BeforeEach
    void freshService() {
        llm = new RecordingLlm();
        service = new SurveyAiAnalysisService(
                guard, usageRepository, usageAnalytics, dynamics,
                analyticsRepository, llm, crypto, scheduleTime, CLOCK);
    }

    // ── Факты по всем опросам ───────────────────────────────────────

    @Test
    void factsCoverEverySurveyOfThisPatient() {

        PatientAiAnalysisDto analysis = service.analysePatientAllSurveys(doctor, patient);

        assertThat(analysis.surveysCount()).isEqualTo(2);
        assertThat(analysis.from()).isEqualTo(LocalDate.of(2026, 1, 9));
        assertThat(analysis.to()).isEqualTo(LocalDate.of(2026, 1, 15));

        // Новые имена — те же значения, что прежние: старый клиент не теряет разбор.
        assertThat(analysis.overview()).isEqualTo(analysis.summary()).isNotBlank();
        assertThat(analysis.facts()).isEqualTo(analysis.patterns()).isNotEmpty();
        assertThat(analysis.hypotheses()).isEqualTo(analysis.correlations());

        // «Данные для анализа»: 18 ответов за 4 дня по 2 опросам, профиль заполнен.
        DataSufficiencyDto data = analysis.dataSufficiency();
        assertThat(data.score()).isEqualTo(56);
        assertThat(data.level()).isEqualTo(DataSufficiencyDto.LEVEL_MEDIUM);
        assertThat(data.answers()).isEqualTo(18);
        assertThat(data.passages()).isEqualTo(8);
        assertThat(data.surveys()).isEqualTo(2);
        assertThat(data.daysWithData()).isEqualTo(4);
        assertThat(data.periodDays()).isEqualTo(7);
        assertThat(data.reasons()).isNotEmpty();

        // Источники собраны сервером: внешние не цитировались, ссылок нет.
        assertThat(analysis.sources()).hasSize(1);
        assertThat(analysis.sources().get(0).title())
                .isEqualTo(SurveyDataSourceDto.GENERAL_TITLE);
        assertThat(analysis.sources().get(0).note())
                .contains("внешние источники не цитировались");
        assertThat(analysis.sources().get(0).note()).doesNotContain("http", "doi", "pmid");

        String prompt = llm.lastPrompt();

        assertThat(prompt).startsWith(PatientAllSurveysPromptBuilder.SYSTEM_INSTRUCTION);
        assertThat(prompt).contains("ОБЪЁМ ДАННЫХ (все опросы пациента)");
        assertThat(prompt).contains("Опросов с ответами: 2");
        assertThat(prompt).contains("ответов: 18");
        assertThat(prompt).contains("период ответов: 2026-01-09 … 2026-01-15");
        assertThat(prompt).contains("«Дневник боли»");
        assertThat(prompt).contains("«Сон и усталость»");
        assertThat(prompt).contains("Пациент: возраст 45, заболевания: гипертония");
        assertThat(prompt).contains("Аллергии: указаны");
        assertThat(prompt).contains("город: указан (текст не передаётся)");
    }

    /**
     * Новый JSON-контракт проходит весь путь: модель отвечает
     * overview/facts/hypotheses, сервер разделяет блоки и помечает гипотезы.
     */
    @Test
    void structuredReplyIsSplitIntoFactsAndHypotheses() {

        PatientAiAnalysisDto analysis = service.analysePatientAllSurveys(doctor, patient);

        assertThat(analysis.overview()).contains("18 ответов");
        assertThat(analysis.facts())
                .containsExactly("Средняя боль 4,1 из 10.", "Сон короче на 1,3 часа.");
        assertThat(analysis.hypotheses())
                .containsExactly("Предположение: Сон и головная боль могут быть связаны.");
        assertThat(analysis.correlations()).isEqualTo(analysis.hypotheses());
        assertThat(analysis.markdown())
                .contains("## Общая картина")
                .contains("## Факты")
                .contains("## Предположения")
                .contains("## Ограничения");
    }

    /**
     * Модель попыталась сослаться на выдуманную статью — в ответе её нет:
     * источники собирает сервер, а не модель.
     */
    @Test
    void inventedSourcesFromModelAreIgnored() {

        llm.reply = """
                {"overview": "За период у пациента 18 ответов по двум опросам.",
                 "facts": ["Средняя боль 4,1 из 10."],
                 "hypotheses": ["Сон и боль могут быть связаны."],
                 "caveats": ["Мало дней."],
                 "sources": [{"title": "Fake Journal 2020", "note": "doi:10.1000/fake"}]}
                """;

        PatientAiAnalysisDto analysis = service.analysePatientAllSurveys(doctor, patient);

        assertThat(analysis.sources())
                .extracting(SurveyDataSourceDto::title)
                .doesNotContain("Fake Journal 2020");
        assertThat(analysis.sources())
                .allSatisfy(source -> assertThat(source.note())
                        .doesNotContain("doi", "Fake", "http"));
    }

    /** «В дни с «Да» по головной боли сон короче» — посчитанная разница. */
    @Test
    void coincidenceBetweenDifferentSurveysIsPrecomputed() {

        service.analysePatientAllSurveys(doctor, patient);

        String prompt = llm.lastPrompt();

        assertThat(prompt).contains(
                "Дневник боли Q1 «Да» → Сон и усталость Q1: в дни с «Да» среднее 5 (2 дн.), "
                        + "в остальные дни 8.5 (2 дн.), разница -3.5");

        // Обратная пара тоже видна: тревога во втором опросе и усталость в первом.
        assertThat(prompt).contains(
                "Сон и усталость Q2 «Да» → Дневник боли Q2: в дни с «Да» среднее 6.5 (2 дн.), "
                        + "в остальные дни 3.5 (2 дн.), разница +3");
    }

    @Test
    void daysWithSeveralSurveysAreCounted() {

        service.analysePatientAllSurveys(doctor, patient);

        String prompt = llm.lastPrompt();

        assertThat(prompt).contains("Дней, когда ответы были по нескольким опросам: 4");
        assertThat(prompt).contains("- 2026-01-09: Дневник боли, Сон и усталость");
    }

    @Test
    void missedQuestionsOfTheSurveyArePrinted() {

        service.analysePatientAllSurveys(doctor, patient);

        assertThat(llm.lastPrompt())
                .as("текстовый вопрос первого опроса отвечен один раз из четырёх прохождений")
                .contains("пропущено (ветвление/не задан): 3");
    }

    // ── Персональные данные ─────────────────────────────────────────

    @Test
    void promptHasNoNameEmailPhoneBirthdayAllergyOrFreeText() {

        service.analysePatientAllSurveys(doctor, patient);

        String prompt = llm.lastPrompt();

        assertThat(prompt)
                .doesNotContain("Иван")
                .doesNotContain("Петров")
                .doesNotContain("ivan@test.ru")
                .doesNotContain("123-45-67")
                .doesNotContain("1981-01-15")
                .doesNotContain("пенициллин")
                .doesNotContain("Ленина")
                .doesNotContain("Меня зовут")
                .doesNotContain("свободный ответ пациента")
                .doesNotContain("свободный ответ второго пациента")
                .as("числа второго пациента в разбор первого не попадают")
                .doesNotContain("9.9");
    }

    // ── Доступ ──────────────────────────────────────────────────────

    @Test
    void foreignPatientIsForbiddenAndLlmIsNotCalled() {

        assertThatThrownBy(() -> service.analysePatientAllSurveys(doctor, foreignPatient))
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

        assertThatThrownBy(() -> service.analysePatientAllSurveys(doctor, UUID.randomUUID()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException exception = (ApiException) error;
                    assertThat(exception.status()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(exception.message()).isEqualTo("Пациент не найден");
                });

        assertThat(llm.prompts).isEmpty();
    }

    @Test
    void withoutAnalyticsRoleIsForbidden() {

        UUID plain = insertAccount("it-ai-all-plain", "plain@test.ru");

        assertThatThrownBy(() -> service.analysePatientAllSurveys(plain, patient))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).status())
                        .isEqualTo(HttpStatus.FORBIDDEN));

        assertThat(llm.prompts).isEmpty();
    }

    // ── Ноль ответов ────────────────────────────────────────────────

    @Test
    void patientWithoutAnswersGetsSummaryWithoutLlmCall() {

        PatientAiAnalysisDto analysis =
                service.analysePatientAllSurveys(doctor, patientWithoutAnswers);

        assertThat(analysis.summary())
                .isEqualTo(SurveyAiAnalysisService.NO_PATIENT_SURVEYS_ANSWERS_SUMMARY);
        assertThat(analysis.markdown())
                .isEqualTo(SurveyAiAnalysisService.NO_PATIENT_SURVEYS_ANSWERS_SUMMARY);
        assertThat(analysis.caveats())
                .containsExactly(SurveyAiAnalysisService.NO_PATIENT_SURVEYS_ANSWERS_CAVEAT);
        assertThat(analysis.surveysCount()).isZero();
        assertThat(analysis.from()).isNull();
        assertThat(analysis.to()).isNull();

        // Оценка достаточности и источники заполнены и без модели.
        assertThat(analysis.overview()).isEqualTo(analysis.summary());
        assertThat(analysis.facts()).isEmpty();
        assertThat(analysis.hypotheses()).isEmpty();
        assertThat(analysis.dataSufficiency().score()).isZero();
        assertThat(analysis.dataSufficiency().level()).isEqualTo(DataSufficiencyDto.LEVEL_LOW);
        assertThat(analysis.dataSufficiency().reasons()).isNotEmpty();
        assertThat(analysis.sources())
                .extracting(SurveyDataSourceDto::title)
                .containsExactly(SurveyDataSourceDto.NO_DATA_TITLE);

        assertThat(llm.prompts).isEmpty();
    }

    /**
     * Модель промолчала оба раза — разбор собирается по фактам, но все блоки
     * заполнены: общая картина, факты, помеченные предположения, достаточность
     * данных и источники.
     */
    @Test
    void fallbackWithoutModelFillsEveryBlock() {

        llm.reply = "";

        PatientAiAnalysisDto analysis = service.analysePatientAllSurveys(doctor, patient);

        assertThat(analysis.caveats()).contains(SurveyAiFallbackBuilder.AUTO_CAVEAT);
        assertThat(analysis.overview()).isNotBlank();
        assertThat(analysis.facts()).isNotEmpty();
        assertThat(analysis.hypotheses()).isNotEmpty();
        assertThat(analysis.hypotheses())
                .allSatisfy(item -> assertThat(item).startsWith("Предположение: "));

        assertThat(analysis.dataSufficiency().score()).isEqualTo(56);
        assertThat(analysis.dataSufficiency().level())
                .isEqualTo(DataSufficiencyDto.LEVEL_MEDIUM);
        assertThat(analysis.sources())
                .extracting(SurveyDataSourceDto::title)
                .containsExactly(SurveyDataSourceDto.GENERAL_TITLE);

        assertThat(llm.prompts).hasSize(2);
    }

    /**
     * Документы базы знаний опросов попадают в {@code sources} только
     * названиями; документ без подтверждённых прав не попадает вовсе.
     */
    @Test
    void knowledgeBaseTitlesBecomeSourcesWithoutContent() {

        UUID permitted = insertKbDocument(
                templateA, versionA, doctor,
                "Гайдлайн по головной боли", "headache.pdf", "permitted");

        UUID restricted = insertKbDocument(
                templateB, versionB, doctor,
                "Закрытая методика", "private.pdf", "restricted");

        try {
            PatientAiAnalysisDto analysis = service.analysePatientAllSurveys(doctor, patient);

            assertThat(analysis.sources())
                    .extracting(SurveyDataSourceDto::title)
                    .contains(SurveyDataSourceDto.GENERAL_TITLE, "Гайдлайн по головной боли")
                    .doesNotContain("Закрытая методика");

            SurveyDataSourceDto document = analysis.sources().stream()
                    .filter(source -> source.title().equals("Гайдлайн по головной боли"))
                    .findFirst()
                    .orElseThrow();

            assertThat(document.note())
                    .contains("Дневник боли")
                    .contains("содержимое в этот разбор не передавалось")
                    .doesNotContain("http", "doi", "pmid");

            // Названия документов в промпт не уходят: модель их не цитирует.
            assertThat(llm.lastPrompt())
                    .doesNotContain("Гайдлайн по головной боли")
                    .doesNotContain("headache.pdf");
        } finally {
            jdbc.update("DELETE FROM helper.kb_documents WHERE id IN (?, ?)", permitted, restricted);
        }
    }

    // ── Кэш ─────────────────────────────────────────────────────────

    @Test
    void cacheIsKeyedByPatientAndDay() {

        service.analysePatientAllSurveys(doctor, patient);
        service.analysePatientAllSurveys(doctor, patient);

        assertThat(llm.prompts).hasSize(1);

        service.analysePatientAllSurveys(doctor, otherPatient);

        assertThat(llm.prompts).hasSize(2);
        assertThat(llm.lastPrompt())
                .contains("Опросов с ответами: 1")
                .contains("«Сон и усталость»");
    }

    /**
     * Разбор по всем опросам не подменяет разбор по одному опросу: у них
     * разные ключи кэша ({@code templateId == null} против шаблона).
     */
    @Test
    void patientWideAnalysisDoesNotShareCacheWithSurveyAnalysis() {

        service.analysePatientAllSurveys(doctor, patient);
        SurveyAiAnalysisDto bySurvey = service.analyse(doctor, templateA, patient);

        assertThat(llm.prompts).hasSize(2);
        assertThat(bySurvey.summary()).isNotBlank();
        assertThat(llm.lastPrompt())
                .contains("ОБЪЁМ ДАННЫХ (только этот пациент)")
                .doesNotContain("ОБЪЁМ ДАННЫХ (все опросы пациента)");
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

    private static void insertProfile(UUID patientId, String age, String place, String allergies) {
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

    /**
     * Документ базы знаний опроса. Файла на диске нет: для блока {@code
     * sources} читаются только метаданные.
     */
    private static UUID insertKbDocument(
            UUID templateId,
            UUID versionId,
            UUID uploadedBy,
            String title,
            String fileName,
            String rightsStatus
    ) {
        return jdbc.queryForObject("""
                        INSERT INTO helper.kb_documents
                            (survey_template_id, survey_version_id, title, file_name,
                             mime_type, extension, size_bytes, storage_key, sha256,
                             rights_status, status, uploaded_by)
                        VALUES (?, ?, ?, ?, 'text/plain', 'it_ai_sources', 1024, ?, ?, ?, 'chunked', ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                versionId,
                title,
                fileName,
                "kb-" + UUID.randomUUID() + ".txt",
                UUID.randomUUID().toString().replace("-", "")
                        + UUID.randomUUID().toString().replace("-", ""),
                rightsStatus,
                uploadedBy
        );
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

    private static UUID insertVersion(UUID templateId, String title, OffsetDateTime publishedAt) {

        UUID id = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, status,
                             respondent_code, published_at)
                        VALUES (?, 1, ?, 'published', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                templateId,
                title,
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

    /** Одно прохождение пациента по опросу — день, в который он отвечал. */
    private static UUID insertInstance(
            UUID patientId,
            UUID templateId,
            UUID versionId,
            OffsetDateTime startedAt
    ) {

        UUID instance = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_instances
                            (user_id, template_id, template_version_id, assignment_id,
                             started_at, completed_at, status, questions_total, questions_answered)
                        VALUES (?, ?, ?, NULL, ?, ?, 'completed', 3, 3)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                versionId,
                Timestamp.from(startedAt.toInstant()),
                Timestamp.from(startedAt.toInstant())
        );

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

        /** Новый контракт: общая картина, факты, предположения, ограничения. */
        private String reply = """
                {"overview": "За период у пациента 18 ответов по двум опросам: средняя боль 4,1 из 10, в дни с головной болью сон короче.",
                 "facts": ["Средняя боль 4,1 из 10.", "Сон короче на 1,3 часа."],
                 "hypotheses": ["Сон и головная боль могут быть связаны."],
                 "caveats": ["Мало дней с данными: 4."]}
                """;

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
