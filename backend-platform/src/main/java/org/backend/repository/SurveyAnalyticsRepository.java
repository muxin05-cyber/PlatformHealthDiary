package org.backend.repository;

import org.backend.repository.SurveyUsageRepository.AnswerRow;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * SQL для новых витрин аналитики ({@code /api/analytics/**}): динамика
 * ответов по вопросу и обезличенные агрегаты пациентов для ИИ-разбора.
 *
 * <p>Отдельный репозиторий, а не методы в {@link SurveyUsageRepository}: там
 * экран «Аналитика использования» (сводка, график, распределения), здесь —
 * точечные выборки по одному вопросу и агрегаты по пациентам. Общими
 * остаются только чтение шапки опроса (оно так и живёт в
 * {@link SurveyUsageRepository#findSurvey}) и строка ответа
 * {@link AnswerRow} — второй такой же record разошёлся бы с первым.
 *
 * <h2>Новых таблиц и индексов нет</h2>
 *
 * Все выборки идут по существующим FK и таблицам, фильтр — по одному
 * {@code template_id} или одному {@code template_question_id}: ответов одного
 * опроса в дипломном объёме немного, а тяжёлая агрегация всё равно делается
 * в Java (значения ответов и заболевания хранятся зашифрованными, см.
 * {@link org.backend.service.SurveyAnswerValues}).
 *
 * <p>Методы не открывают транзакцию сами — их вызывает сервис внутри
 * {@code @Transactional(readOnly = true)}.
 */
@Repository
public class SurveyAnalyticsRepository {

    private final JdbcTemplate jdbc;

    public SurveyAnalyticsRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── Вопросы версии ──────────────────────────────────────────────

    /**
     * Вопрос версии по идентификатору.
     *
     * <p>Второй способ найти вопрос в пути
     * ({@code /questions/{questionCode}/dynamics}): часть экранов
     * веб-аналитики знает только {@code template_question_id}, а не код
     * {@code Q3}. Поиск ограничен версией опроса: идентификатор чужого
     * вопроса не должен открывать ответы другого шаблона.
     *
     * @param versionId  версия шаблона; {@code null} — вопроса нет;
     * @param questionId {@code surveys.survey_template_questions.id}
     */
    public Optional<QuestionRow> findQuestionById(UUID versionId, UUID questionId) {

        if (versionId == null || questionId == null) {
            return Optional.empty();
        }

        List<QuestionRow> rows = jdbc.query("""
                        SELECT id, question_code, order_number, question_text_snapshot,
                               question_type_code
                          FROM surveys.survey_template_questions
                         WHERE template_version_id = ?
                           AND id = ?
                        """,
                (rs, rowNum) -> new QuestionRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("question_code"),
                        rs.getInt("order_number"),
                        rs.getString("question_text_snapshot"),
                        rs.getString("question_type_code")
                ),
                versionId,
                questionId
        );

        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Вопрос версии по идентификатору <b>вопроса прохождения</b>
     * ({@code surveys.survey_instance_questions.id}).
     *
     * <p>Третий способ адресации в пути
     * {@code /questions/{questionCode}/dynamics}: кабинет иногда присылает
     * идентификатор вопроса из прохождения (он же лежит в
     * {@code surveys.answers.instance_question_id}), а не
     * {@code template_question_id}. Строка вопроса прохождения знает
     * {@code template_question_id} — по нему и находится вопрос версии.
     *
     * <p>Ограничение — шаблон, а не версия: вопрос прохождения принадлежит
     * конкретному экземпляру, и после публикации новой версии старые
     * прохождения остаются с прежними вопросами. Ответы в динамике
     * фильтруются по {@code template_question_id}, поэтому ряд по такому
     * вопросу строится. Чужой шаблон ответов не открывает: {@code si.template_id}
     * сверяется с опросом из пути.
     *
     * @param templateId        опрос из пути ({@code surveys.survey_templates.id});
     * @param instanceQuestionId {@code surveys.survey_instance_questions.id}
     */
    public Optional<QuestionRow> findQuestionByInstanceQuestionId(UUID templateId, UUID instanceQuestionId) {

        if (templateId == null || instanceQuestionId == null) {
            return Optional.empty();
        }

        List<QuestionRow> rows = jdbc.query("""
                        SELECT q.id, q.question_code, q.order_number, q.question_text_snapshot,
                               q.question_type_code
                          FROM surveys.survey_instance_questions siq
                          JOIN surveys.survey_instances si ON si.id = siq.instance_id
                          JOIN surveys.survey_template_questions q ON q.id = siq.template_question_id
                         WHERE siq.id = ?
                           AND si.template_id = ?
                         LIMIT 1
                        """,
                (rs, rowNum) -> new QuestionRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("question_code"),
                        rs.getInt("order_number"),
                        rs.getString("question_text_snapshot"),
                        rs.getString("question_type_code")
                ),
                instanceQuestionId,
                templateId
        );

        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Вопросы версии с кодами, в порядке анкеты.
     *
     * <p>Нужны ИИ-разбору: аналитика использования ({@code QuestionUsage})
     * отдаёт идентификатор вопроса, но не его код, а код нужен, чтобы
     * запросить динамику тем же путём, что и клиент.
     *
     * @param versionId версия шаблона; {@code null} — пустой список
     */
    public List<QuestionRow> findQuestions(UUID versionId) {

        if (versionId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT id, question_code, order_number, question_text_snapshot,
                               question_type_code
                          FROM surveys.survey_template_questions
                         WHERE template_version_id = ?
                         ORDER BY order_number, question_code
                        """,
                (rs, rowNum) -> new QuestionRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("question_code"),
                        rs.getInt("order_number"),
                        rs.getString("question_text_snapshot"),
                        rs.getString("question_type_code")
                ),
                versionId
        );
    }

    // ── Вопрос версии ───────────────────────────────────────────────

    /**
     * Вопрос последней опубликованной версии по коду ({@code Q3}).
     *
     * Код сравнивается без учёта регистра: в определении конструктора код
     * приходит из клиента, и «q3» вместо «Q3» не должен давать 404. Коды
     * внутри версии уникальны (их выдаёт конструктор), поэтому выборка
     * возвращает одну строку.
     *
     * @param versionId    версия шаблона; {@code null} — вопроса нет;
     * @param questionCode код вопроса из пути
     */
    public Optional<QuestionRow> findQuestionByCode(UUID versionId, String questionCode) {

        if (versionId == null || questionCode == null || questionCode.isBlank()) {
            return Optional.empty();
        }

        List<QuestionRow> rows = jdbc.query("""
                        SELECT id, question_code, order_number, question_text_snapshot,
                               question_type_code
                          FROM surveys.survey_template_questions
                         WHERE template_version_id = ?
                           AND lower(question_code) = lower(?)
                         ORDER BY order_number
                         LIMIT 1
                        """,
                (rs, rowNum) -> new QuestionRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("question_code"),
                        rs.getInt("order_number"),
                        rs.getString("question_text_snapshot"),
                        rs.getString("question_type_code")
                ),
                versionId,
                questionCode.trim()
        );

        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    // ── Ответы на вопрос ────────────────────────────────────────────

    /**
     * Последние ответы на один вопрос за окно — источник динамики.
     *
     * <p><b>Порядок операций важен:</b> сначала
     * {@code DISTINCT ON (instance_question_id)} с сортировкой по
     * {@code answered_at DESC} (повторный ответ на тот же вопрос считается
     * один раз — последним значением, как в
     * {@link SurveyUsageRepository#findLatestAnswers}), затем окно по времени
     * ответа. Если фильтровать окно до схлопывания, прохождение с
     * перезаписанным ответом отдало бы в окне устаревшее значение.
     *
     * <p>Состоявшиеся прохождения: {@code si.started_at <= now()} — то же
     * правило, что у {@code SurveyUsageRepository.findInstances} (v235):
     * запланированный на будущее экземпляр не может иметь ответов, но
     * правило важнее «не может» — витрина обязана считать по нему.
     *
     * @param questionId    вопрос версии;
     * @param fromInclusive начало окна включительно (момент, а не дата);
     * @param toExclusive   конец окна не включая (начало следующего дня)
     */
    public List<AnswerRow> findQuestionAnswers(
            UUID questionId,
            OffsetDateTime fromInclusive,
            OffsetDateTime toExclusive
    ) {

        if (questionId == null || fromInclusive == null || toExclusive == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT latest.template_question_id, latest.instance_id, latest.answer_kind,
                               latest.value_text, latest.value_number, latest.value_date,
                               latest.answered_at
                          FROM (
                              SELECT DISTINCT ON (a.instance_question_id)
                                     a.template_question_id, siq.instance_id, a.answer_kind,
                                     a.value_text, a.value_number, a.value_date, a.answered_at
                                FROM surveys.answers a
                                JOIN surveys.survey_instance_questions siq
                                  ON siq.id = a.instance_question_id
                                JOIN surveys.survey_instances si
                                  ON si.id = siq.instance_id
                               WHERE a.template_question_id = ?
                                 AND si.started_at <= now()
                               ORDER BY a.instance_question_id, a.answered_at DESC, a.id DESC
                          ) latest
                         WHERE latest.answered_at >= ?
                           AND latest.answered_at < ?
                         ORDER BY latest.answered_at
                        """,
                (rs, rowNum) -> new AnswerRow(
                        rs.getObject("template_question_id", UUID.class),
                        rs.getObject("instance_id", UUID.class),
                        rs.getString("answer_kind"),
                        rs.getString("value_text"),
                        rs.getBigDecimal("value_number") == null
                                ? null
                                : rs.getBigDecimal("value_number").doubleValue(),
                        rs.getObject("value_date", LocalDate.class),
                        rs.getObject("answered_at", OffsetDateTime.class)
                ),
                questionId,
                fromInclusive,
                toExclusive
        );
    }

    // ── Агрегаты пациентов (для ИИ-разбора) ─────────────────────────

    /**
     * Даты рождения пациентов, у которых есть состоявшиеся прохождения
     * опроса, — источник возрастных групп.
     *
     * <p>Отдаются только значение и идентификатор пациента внутри запроса:
     * наружу из сервиса уходят уже группы (см.
     * {@link org.backend.service.SurveyAiAnalysisService}), а не даты.
     *
     * @param templateId опрос
     */
    public List<PatientBirthdayRow> findPatientBirthdays(UUID templateId) {

        if (templateId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT DISTINCT u.id AS patient_id, u.birthday
                          FROM surveys.survey_instances i
                          JOIN users.users u ON u.id = i.user_id
                         WHERE i.template_id = ?
                           AND i.started_at <= now()
                        """,
                (rs, rowNum) -> new PatientBirthdayRow(
                        rs.getObject("patient_id", UUID.class),
                        rs.getObject("birthday", LocalDate.class)
                ),
                templateId
        );
    }

    /**
     * Строки {@code users.patient_profiles} пациентов с прохождениями опроса —
     * источник возраста, когда даты рождения нет, и заполненности профиля.
     *
     * <p>{@code age}, {@code place_of_inhabit}, {@code allergies} и
     * {@code health_notes} хранятся зашифрованными ({@code CryptoService}),
     * поэтому SQL отдаёт значения как в БД, а расшифровка и решение «что из
     * этого не ПДн» — на стороне Java
     * ({@link org.backend.service.PatientAggregator}).
     *
     * @param templateId опрос
     */
    public List<PatientProfileRow> findPatientProfiles(UUID templateId) {

        if (templateId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT DISTINCT p.patient_id, p.age, p.place_of_inhabit,
                                        p.allergies, p.health_notes
                          FROM surveys.survey_instances i
                          JOIN users.patient_profiles p ON p.patient_id = i.user_id
                         WHERE i.template_id = ?
                           AND i.started_at <= now()
                        """,
                (rs, rowNum) -> new PatientProfileRow(
                        rs.getObject("patient_id", UUID.class),
                        rs.getString("age"),
                        rs.getString("place_of_inhabit"),
                        rs.getString("allergies"),
                        rs.getString("health_notes")
                ),
                templateId
        );
    }

    /**
     * Последние ответы на вопросы опроса вместе с пациентом — источник связей
     * «возраст/заболевание → средний ответ» и сравнения полупериодов.
     *
     * <p>Правила те же, что у динамики ({@link #findQuestionAnswers}):
     * на вопрос каждого прохождения — последний ответ
     * ({@code DISTINCT ON (instance_question_id)}), только состоявшиеся
     * прохождения ({@code started_at <= now()}). Фильтра по версии нет:
     * решение, какие вопросы печатать, принимает сервис — ответы старой версии
     * просто не попадают в выборку известных вопросов.
     *
     * @param templateId опрос
     */
    public List<PatientAnswerRow> findPatientAnswers(UUID templateId) {

        if (templateId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT latest.patient_id, latest.template_question_id, latest.answer_kind,
                               latest.value_text, latest.value_number, latest.value_date,
                               latest.answered_at
                          FROM (
                              SELECT DISTINCT ON (a.instance_question_id)
                                     si.user_id AS patient_id, a.template_question_id,
                                     a.answer_kind, a.value_text, a.value_number,
                                     a.value_date, a.answered_at
                                FROM surveys.answers a
                                JOIN surveys.survey_instance_questions siq
                                  ON siq.id = a.instance_question_id
                                JOIN surveys.survey_instances si
                                  ON si.id = siq.instance_id
                               WHERE si.template_id = ?
                                 AND si.started_at <= now()
                               ORDER BY a.instance_question_id, a.answered_at DESC, a.id DESC
                          ) latest
                         ORDER BY latest.answered_at
                        """,
                (rs, rowNum) -> new PatientAnswerRow(
                        rs.getObject("patient_id", UUID.class),
                        rs.getObject("template_question_id", UUID.class),
                        rs.getString("answer_kind"),
                        rs.getString("value_text"),
                        rs.getBigDecimal("value_number") == null
                                ? null
                                : rs.getBigDecimal("value_number").doubleValue(),
                        rs.getObject("value_date", LocalDate.class),
                        rs.getObject("answered_at", OffsetDateTime.class)
                ),
                templateId
        );
    }

    // ── Один пациент (ИИ-разбор по конкретному пациенту) ────────────

    /**
     * Последние ответы <b>одного пациента</b> на вопросы опроса — источник
     * ИИ-разбора по конкретному пациенту
     * ({@code POST /api/analytics/surveys/{id}/ai-analysis?patientId=…}).
     *
     * <p>Зачем отдельный метод, если есть {@link #findPatientAnswers(UUID)}:
     * разбор по пациенту обязан не видеть чужих ответов <b>в принципе</b>, а
     * не отфильтровывать их после выборки. Фильтр стоит в SQL
     * ({@code si.user_id = ?}), поэтому «другой пациент» не может повлиять на
     * числа даже при ошибке в сервисе.
     *
     * <p>Правила те же, что у общей выборки: последний ответ на вопрос
     * прохождения ({@code DISTINCT ON (instance_question_id)}), только
     * состоявшиеся прохождения ({@code started_at <= now()}), фильтра по
     * версии нет — какие вопросы печатать, решает сервис.
     *
     * @param templateId опрос;
     * @param patientId  {@code surveys.survey_instances.user_id}
     *                   ({@code users.users.id}); {@code null} — пустой список
     */
    public List<PatientAnswerRow> findPatientAnswers(UUID templateId, UUID patientId) {

        if (templateId == null || patientId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT latest.patient_id, latest.template_question_id, latest.answer_kind,
                               latest.value_text, latest.value_number, latest.value_date,
                               latest.answered_at
                          FROM (
                              SELECT DISTINCT ON (a.instance_question_id)
                                     si.user_id AS patient_id, a.template_question_id,
                                     a.answer_kind, a.value_text, a.value_number,
                                     a.value_date, a.answered_at
                                FROM surveys.answers a
                                JOIN surveys.survey_instance_questions siq
                                  ON siq.id = a.instance_question_id
                                JOIN surveys.survey_instances si
                                  ON si.id = siq.instance_id
                               WHERE si.template_id = ?
                                 AND si.user_id = ?
                                 AND si.started_at <= now()
                               ORDER BY a.instance_question_id, a.answered_at DESC, a.id DESC
                          ) latest
                         ORDER BY latest.answered_at
                        """,
                (rs, rowNum) -> new PatientAnswerRow(
                        rs.getObject("patient_id", UUID.class),
                        rs.getObject("template_question_id", UUID.class),
                        rs.getString("answer_kind"),
                        rs.getString("value_text"),
                        rs.getBigDecimal("value_number") == null
                                ? null
                                : rs.getBigDecimal("value_number").doubleValue(),
                        rs.getObject("value_date", LocalDate.class),
                        rs.getObject("answered_at", OffsetDateTime.class)
                ),
                templateId,
                patientId
        );
    }

    /**
     * Прохождения опроса одним пациентом — объём и пропуски для разбора по
     * пациенту.
     *
     * <p>Версия прохождения отдаётся, чтобы сервис считал «пропущено» только
     * по прохождениям <b>последней опубликованной</b> версии: вопросы старой
     * версии в разборе не печатаются, и их отсутствие — не пропуск
     * (ветвление), а другая анкета.
     *
     * @param templateId опрос;
     * @param patientId  {@code users.users.id}; {@code null} — пустой список
     */
    public List<PatientInstanceRow> findPatientInstances(UUID templateId, UUID patientId) {

        if (templateId == null || patientId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT i.id, i.template_version_id, i.status, i.questions_total,
                               i.questions_answered, i.started_at, i.completed_at
                          FROM surveys.survey_instances i
                         WHERE i.template_id = ?
                           AND i.user_id = ?
                           AND i.started_at <= now()
                         ORDER BY i.started_at, i.id
                        """,
                (rs, rowNum) -> new PatientInstanceRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("template_version_id", UUID.class),
                        rs.getString("status"),
                        rs.getInt("questions_total"),
                        rs.getInt("questions_answered"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("completed_at", OffsetDateTime.class)
                ),
                templateId,
                patientId
        );
    }

    /** Дата рождения пациента; пусто — строки нет или поле не заполнено. */
    public Optional<PatientBirthdayRow> findPatientBirthday(UUID patientId) {

        if (patientId == null) {
            return Optional.empty();
        }

        List<PatientBirthdayRow> rows = jdbc.query("""
                        SELECT id AS patient_id, birthday
                          FROM users.users
                         WHERE id = ?
                        """,
                (rs, rowNum) -> new PatientBirthdayRow(
                        rs.getObject("patient_id", UUID.class),
                        rs.getObject("birthday", LocalDate.class)
                ),
                patientId
        );

        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /** Строка профиля пациента (значения зашифрованы); пусто — профиля нет. */
    public Optional<PatientProfileRow> findPatientProfile(UUID patientId) {

        if (patientId == null) {
            return Optional.empty();
        }

        List<PatientProfileRow> rows = jdbc.query("""
                        SELECT patient_id, age, place_of_inhabit, allergies, health_notes
                          FROM users.patient_profiles
                         WHERE patient_id = ?
                        """,
                (rs, rowNum) -> new PatientProfileRow(
                        rs.getObject("patient_id", UUID.class),
                        rs.getString("age"),
                        rs.getString("place_of_inhabit"),
                        rs.getString("allergies"),
                        rs.getString("health_notes")
                ),
                patientId
        );

        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Заболевания одного пациента (значения зашифрованы, как в БД).
     *
     * <p>Имя с {@code Rows} — чтобы не путать с агрегатным
     * {@link #findPatientDiseases(UUID)} «все пациенты опроса»: у этих двух
     * методов одинаковый тип аргумента, и одна опечатка в сервисе незаметно
     * подменила бы одного пациента всеми.
     */
    public List<PatientDiseaseRow> findPatientDiseaseRows(UUID patientId) {

        if (patientId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT DISTINCT patient_id, disease
                          FROM users.patient_diseases
                         WHERE patient_id = ?
                        """,
                (rs, rowNum) -> new PatientDiseaseRow(
                        rs.getObject("patient_id", UUID.class),
                        rs.getString("disease")
                ),
                patientId
        );
    }

    /**
     * Пары «пациент + заболевание» пациентов, у которых есть состоявшиеся
     * прохождения опроса, — источник агрегата по хроническим заболеваниям.
     *
     * <p>{@code disease} хранится расшифрованным только на стороне Java
     * ({@code CryptoService}), поэтому SQL возвращает пару как в БД, а
     * дедупликация «пациент × заболевание» происходит здесь: один пациент с
     * одной болезнью не должен считаться дважды, даже если завёл её два раза.
     *
     * @param templateId опрос
     */
    public List<PatientDiseaseRow> findPatientDiseases(UUID templateId) {

        if (templateId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT DISTINCT d.patient_id, d.disease
                          FROM surveys.survey_instances i
                          JOIN users.patient_diseases d ON d.patient_id = i.user_id
                         WHERE i.template_id = ?
                           AND i.started_at <= now()
                        """,
                (rs, rowNum) -> new PatientDiseaseRow(
                        rs.getObject("patient_id", UUID.class),
                        rs.getString("disease")
                ),
                templateId
        );
    }

    // ── Все опросы пациента (общий ИИ-разбор по всем опросам) ───────

    /**
     * Последние ответы <b>одного пациента по всем его опросам</b> —
     * источник общего ИИ-разбора пациента
     * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
     *
     * <p>В отличие от {@link #findPatientAnswers(UUID, UUID)}, фильтра по
     * шаблону нет: разбор общий, и в него входят все опросы, которые пациент
     * проходил. Чужих данных в выборке нет по построению — фильтр стоит в SQL
     * ({@code si.user_id = ?}), а не отсеивает строки после чтения.
     *
     * <p>Вместе с ответом отдаётся вопрос версии (код, текст, тип, порядок) и
     * название шаблона: разбор печатает «Опрос «Дневник боли», Q1 «Была ли
     * головная боль?»», а не «Q1» — коды вопросов в разных опросах
     * повторяются. JOIN на вопрос левый: ответ без строки вопроса (вопрос
     * версии удалён) не должен выпадать из выборки счётом — его пропустит
     * разбор, но объём «сколько ответов» останется верным.
     *
     * <p>Правила те же, что у остальных витрин: последний ответ на вопрос
     * прохождения ({@code DISTINCT ON (instance_question_id)}), только
     * состоявшиеся прохождения ({@code started_at <= now()}).
     *
     * @param patientId {@code surveys.survey_instances.user_id}
     *                  ({@code users.users.id}); {@code null} — пустой список
     */
    public List<PatientSurveyAnswerRow> findPatientSurveyAnswers(UUID patientId) {

        if (patientId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT latest.template_id, latest.template_title, latest.template_version_id,
                               latest.question_id, latest.question_code, latest.question_text,
                               latest.question_type, latest.question_order,
                               latest.answer_kind, latest.value_text, latest.value_number,
                               latest.value_date, latest.answered_at
                          FROM (
                              SELECT DISTINCT ON (a.instance_question_id)
                                     si.template_id, t.title AS template_title,
                                     q.template_version_id,
                                     a.template_question_id AS question_id,
                                     q.question_code, q.question_text_snapshot AS question_text,
                                     q.question_type_code AS question_type,
                                     COALESCE(q.order_number, 0) AS question_order,
                                     a.answer_kind, a.value_text, a.value_number,
                                     a.value_date, a.answered_at
                                FROM surveys.answers a
                                JOIN surveys.survey_instance_questions siq
                                  ON siq.id = a.instance_question_id
                                JOIN surveys.survey_instances si
                                  ON si.id = siq.instance_id
                                LEFT JOIN surveys.survey_template_questions q
                                  ON q.id = a.template_question_id
                                LEFT JOIN surveys.survey_templates t
                                  ON t.id = si.template_id
                               WHERE si.user_id = ?
                                 AND si.started_at <= now()
                               ORDER BY a.instance_question_id, a.answered_at DESC, a.id DESC
                          ) latest
                         ORDER BY latest.answered_at
                        """,
                (rs, rowNum) -> new PatientSurveyAnswerRow(
                        rs.getObject("template_id", UUID.class),
                        rs.getString("template_title"),
                        rs.getObject("template_version_id", UUID.class),
                        rs.getObject("question_id", UUID.class),
                        rs.getString("question_code"),
                        rs.getString("question_text"),
                        rs.getString("question_type"),
                        rs.getInt("question_order"),
                        rs.getString("answer_kind"),
                        rs.getString("value_text"),
                        rs.getBigDecimal("value_number") == null
                                ? null
                                : rs.getBigDecimal("value_number").doubleValue(),
                        rs.getObject("value_date", LocalDate.class),
                        rs.getObject("answered_at", OffsetDateTime.class)
                ),
                patientId
        );
    }

    /**
     * Прохождения <b>одного пациента по всем его опросам</b> — объём и
     * пропуски общего разбора пациента.
     *
     * <p>Отличие от {@link #findPatientInstances(UUID, UUID)} только в
     * отсутствии фильтра по шаблону; версия прохождения отдаётся, чтобы
     * «пропущено» считалось по прохождениям той версии, к которой относится
     * вопрос, а не по всем сразу.
     *
     * @param patientId {@code users.users.id}; {@code null} — пустой список
     */
    public List<PatientSurveyInstanceRow> findPatientSurveyInstances(UUID patientId) {

        if (patientId == null) {
            return List.of();
        }

        return jdbc.query("""
                        SELECT i.id, i.template_id, t.title AS template_title,
                               i.template_version_id, i.status, i.questions_total,
                               i.questions_answered, i.started_at, i.completed_at
                          FROM surveys.survey_instances i
                          LEFT JOIN surveys.survey_templates t ON t.id = i.template_id
                         WHERE i.user_id = ?
                           AND i.started_at <= now()
                         ORDER BY i.started_at, i.id
                        """,
                (rs, rowNum) -> new PatientSurveyInstanceRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("template_id", UUID.class),
                        rs.getString("template_title"),
                        rs.getObject("template_version_id", UUID.class),
                        rs.getString("status"),
                        rs.getInt("questions_total"),
                        rs.getInt("questions_answered"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("completed_at", OffsetDateTime.class)
                ),
                patientId
        );
    }

    // ── База знаний опросов пациента ────────────────────────────────

    /**
     * Названия документов базы знаний, приложенных к опросам пациента, —
     * источник блока {@code sources} общего ИИ-разбора
     * ({@code POST /api/analytics/patients/{patientId}/ai-analysis}).
     *
     * <p>Возвращаются <b>только названия</b>: содержимое документов в этот
     * разбор не передаётся, и выдавать их за прочитанную литературу нельзя.
     * Берутся документы, которые вообще допустимы как источник (правовой
     * статус {@code permitted} или {@code public_domain}, не архивные) — то
     * же правило, что у поиска по базе знаний; список без содержимого не
     * создаёт новых прав.
     *
     * @param templateIds опросы пациента; {@code null}/пусто — пустой список
     */
    public List<KbDocumentTitleRow> findKbDocumentTitles(List<UUID> templateIds) {

        if (templateIds == null || templateIds.isEmpty()) {
            return List.of();
        }

        List<UUID> ids = templateIds.stream()
                .filter(id -> id != null)
                .distinct()
                .toList();

        if (ids.isEmpty()) {
            return List.of();
        }

        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));

        return jdbc.query("""
                        SELECT d.survey_template_id, t.title AS survey_title,
                               d.title, d.file_name
                          FROM helper.kb_documents d
                          JOIN surveys.survey_templates t ON t.id = d.survey_template_id
                         WHERE d.survey_template_id IN (%s)
                           AND d.status <> 'archived'
                           AND d.rights_status IN ('permitted', 'public_domain')
                         ORDER BY t.title, d.uploaded_at DESC
                        """.formatted(placeholders),
                (rs, rowNum) -> new KbDocumentTitleRow(
                        rs.getObject("survey_template_id", UUID.class),
                        rs.getString("survey_title"),
                        rs.getString("title"),
                        rs.getString("file_name")
                ),
                ids.toArray()
        );
    }

    // ── Строки ──────────────────────────────────────────────────────

    /**
     * Вопрос версии по коду.
     *
     * @param questionId  {@code surveys.survey_template_questions.id};
     * @param questionCode код вопроса ({@code Q3}) — как в БД;
     * @param orderNumber порядок в анкете;
     * @param text        текст вопроса;
     * @param type        {@code question_type_code}.
     */
    public record QuestionRow(UUID questionId, String questionCode, int orderNumber, String text, String type) {

        /** Тип в нижнем регистре — для сравнения с наборами типов. */
        public String normalizedType() {
            return type == null ? "" : type.trim().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Пациент и его дата рождения.
     *
     * @param patientId {@code users.users.id};
     * @param birthday  дата рождения; {@code null} — не заполнена.
     */
    public record PatientBirthdayRow(UUID patientId, LocalDate birthday) {
    }

    /**
     * Прохождение опроса одним пациентом.
     *
     * @param instanceId        {@code surveys.survey_instances.id};
     * @param versionId         версия шаблона, по которой шло прохождение;
     * @param status            active | partial | completed | abandoned;
     * @param questionsTotal    сколько вопросов было в прохождении;
     * @param questionsAnswered сколько отвечено;
     * @param startedAt         начало;
     * @param completedAt       завершение; {@code null} — не завершено.
     */
    public record PatientInstanceRow(
            UUID instanceId,
            UUID versionId,
            String status,
            int questionsTotal,
            int questionsAnswered,
            OffsetDateTime startedAt,
            OffsetDateTime completedAt
    ) {
    }

    /**
     * Пациент и его заболевания.
     *
     * @param patientId {@code users.users.id};
     * @param disease   значение {@code users.patient_diseases.disease}
     *                  (зашифрованное, если ключ настроен).
     */
    public record PatientDiseaseRow(UUID patientId, String disease) {
    }

    /**
     * Строка профиля пациента в том виде, в каком она лежит в БД.
     *
     * <p>Все четыре текстовых поля зашифрованы. Наружу из агрегатора уходят
     * только счётчики: значения здесь — вход для расшифровки, а не данные для
     * промпта.
     *
     * @param patientId       {@code users.users.id};
     * @param age             {@code users.patient_profiles.age} (шифротекст);
     * @param placeOfInhabit  место проживания (шифротекст);
     * @param allergies       аллергии (шифротекст);
     * @param healthNotes     заметки о здоровье (шифротекст).
     */
    public record PatientProfileRow(
            UUID patientId,
            String age,
            String placeOfInhabit,
            String allergies,
            String healthNotes
    ) {
    }

    /**
     * Последний ответ на вопрос вместе с пациентом.
     *
     * @param patientId  {@code surveys.survey_instances.user_id};
     * @param questionId вопрос версии ({@code surveys.survey_template_questions.id});
     * @param answerKind text | number | boolean | date | json | choice…;
     * @param valueText  зашифрованный текст ответа (как в БД);
     * @param valueNumber число, если оно есть;
     * @param valueDate  дата, если она есть;
     * @param answeredAt время ответа.
     */
    public record PatientAnswerRow(
            UUID patientId,
            UUID questionId,
            String answerKind,
            String valueText,
            Double valueNumber,
            LocalDate valueDate,
            OffsetDateTime answeredAt
    ) {
    }

    /**
     * Последний ответ одного пациента вместе с вопросом и опросом — строка
     * общего разбора пациента по <b>всем</b> опросам.
     *
     * <p>Почему вопрос и шаблон идут в строке, а не отдельными выборками:
     * коды вопросов ({@code Q1}) в разных опросах повторяются, и «Q1 = «Да»»
     * без названия опроса неоднозначно. Название шаблона и текст вопроса
     * берутся из БД здесь же, чтобы сервис не делал N запросов по числу
     * опросов.
     *
     * @param templateId    {@code surveys.survey_templates.id};
     * @param templateTitle название опроса (может быть {@code null}, если
     *                      шаблон удалён);
     * @param versionId     версия шаблона, к которой относится вопрос;
     * @param questionId    вопрос версии ({@code survey_template_questions.id});
     *                      {@code null} — строки вопроса нет;
     * @param questionCode  код вопроса ({@code Q3}); {@code null} — нет строки;
     * @param questionText  текст вопроса;
     * @param questionType  {@code question_type_code};
     * @param questionOrder порядок в анкете (0 — строки вопроса нет);
     * @param answerKind    text | number | boolean | date | json | choice…;
     * @param valueText     зашифрованный текст ответа (как в БД);
     * @param valueNumber   число, если оно есть;
     * @param valueDate     дата, если она есть;
     * @param answeredAt    время ответа.
     */
    public record PatientSurveyAnswerRow(
            UUID templateId,
            String templateTitle,
            UUID versionId,
            UUID questionId,
            String questionCode,
            String questionText,
            String questionType,
            int questionOrder,
            String answerKind,
            String valueText,
            Double valueNumber,
            LocalDate valueDate,
            OffsetDateTime answeredAt
    ) {

        /** Тип вопроса в нижнем регистре — как у {@link QuestionRow}. */
        public String normalizedType() {
            return questionType == null ? "" : questionType.trim().toLowerCase(Locale.ROOT);
        }
    }

    /**
     * Прохождение одного пациента по любому его опросу — строка общего
     * разбора пациента по всем опросам.
     *
     * @param instanceId        {@code surveys.survey_instances.id};
     * @param templateId        опрос прохождения;
     * @param templateTitle     название опроса (может быть {@code null});
     * @param versionId         версия шаблона, по которой шло прохождение;
     * @param status            active | partial | completed | abandoned;
     * @param questionsTotal    сколько вопросов было в прохождении;
     * @param questionsAnswered сколько отвечено;
     * @param startedAt         начало;
     * @param completedAt       завершение; {@code null} — не завершено.
     */
    public record PatientSurveyInstanceRow(
            UUID instanceId,
            UUID templateId,
            String templateTitle,
            UUID versionId,
            String status,
            int questionsTotal,
            int questionsAnswered,
            OffsetDateTime startedAt,
            OffsetDateTime completedAt
    ) {
    }

    /**
     * Документ базы знаний, приложенный к опросу пациента: только название и
     * привязка — содержимое в разбор не передаётся.
     *
     * @param templateId   опрос, к которому приложен документ;
     * @param surveyTitle  название опроса;
     * @param title        название документа;
     * @param fileName     исходное имя файла; {@code null} — неизвестно.
     */
    public record KbDocumentTitleRow(
            UUID templateId,
            String surveyTitle,
            String title,
            String fileName
    ) {
    }
}
