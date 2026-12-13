package org.backend.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * SQL аналитики использования опроса (экран «Аналитика использования»
 * в кабинете архитектора).
 *
 * <p>Выделен отдельным репозиторием, а не добавлен в
 * {@link SurveyCardRepository}: там карточка для каталога и библиотеки, здесь
 * — агрегаты по прохождениям и ответам. Общий у них только источник шапки:
 * {@code surveys.v_survey_card} (миграция 27), чтобы «последняя опубликованная
 * версия» не считалась вторым, расходящимся запросом.
 *
 * <p>Новых таблиц и индексов не появляется: все выборки идут по уже
 * существующим FK и таблицам, фильтр — по одному {@code template_id}
 * (прохождений одного опроса в дипломном объёме немного). Агрегаты по
 * распределениям считаются в сервисе: значения ответов хранятся
 * зашифрованными ({@code CryptoService}), поэтому их всё равно нужно
 * расшифровать в Java до подсчёта.
 *
 * <h2>Чьи пациенты считаются</h2>
 *
 * <p>Семантика выборки задаётся параметром {@code onlyViewerPatients}:
 * <ul>
 *   <li>{@code false} — аналитика АВТОРА опроса: все респонденты, без фильтра
 *       по {@code clinician_patients} и без скрытых. Автор опроса
 *       ({@code survey_architect}) обычно никого не добавлял в «мои», поэтому
 *       фильтр по «моим» сделал бы отчёт пустым;</li>
 *   <li>{@code true} — аналитика КАБИНЕТА врача: только «мои» пациенты
 *       ({@code users.clinician_patients}, миграция 31) и без скрытых этим
 *       врачом ({@code users.clinician_hidden_patients}, миграция 30,
 *       deprecated) — иначе чужие пациенты портили бы статистику, а списки и
 *       аналитика расходились бы.</li>
 * </ul>
 *
 * <p>Методы не открывают транзакцию сами — их вызывает
 * {@link org.backend.service.SurveyUsageAnalyticsService} внутри
 * {@code @Transactional(readOnly = true)}.
 */
@Repository
public class SurveyUsageRepository {

    private final JdbcTemplate jdbc;

    public SurveyUsageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ── Шапка ───────────────────────────────────────────────────────

    /**
     * Шаблон и последняя опубликованная версия одной строкой.
     *
     * {@code respondent} — из версии, а у черновика версии нет, поэтому
     * берётся значение шаблона ({@code survey_templates.respondent_code},
     * NOT NULL, default 'patient'). Без этого fallback экран черновика
     * показывал бы «неизвестно», хотя респондент в базе есть.
     */
    public Optional<SurveyRow> findSurvey(UUID templateId) {
        List<SurveyRow> rows = jdbc.query("""
                        SELECT c.template_id, c.title, c.public_id, c.access_level,
                               c.is_archived, c.version_id, c.version_number,
                               c.respondent_code AS version_respondent_code,
                               t.respondent_code AS template_respondent_code,
                               t.description, t.instruction
                          FROM surveys.v_survey_card c
                          JOIN surveys.survey_templates t ON t.id = c.template_id
                         WHERE c.template_id = ?
                        """,
                (rs, rowNum) -> new SurveyRow(
                        rs.getObject("template_id", UUID.class),
                        rs.getString("title"),
                        rs.getInt("public_id"),
                        rs.getString("access_level"),
                        rs.getBoolean("is_archived"),
                        rs.getObject("version_id", UUID.class),
                        rs.getObject("version_number", Integer.class),
                        rs.getString("version_respondent_code") != null
                                ? rs.getString("version_respondent_code")
                                : rs.getString("template_respondent_code"),
                        rs.getString("description"),
                        rs.getString("instruction")
                ),
                templateId
        );

        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    // ── Назначения и прохождения ────────────────────────────────────

    /**
     * Активные назначения опроса.
     *
     * @param onlyViewerPatients {@code true} — только «мои» пациенты врача
     *                           (миграция 31) и без скрытых им пациентов
     *                           (пункт 10); {@code false} — все респонденты
     *                           (аналитика автора опроса)
     */
    public int countActiveAssignments(UUID templateId, UUID viewerAccountId, boolean onlyViewerPatients) {
        List<Object> args = new ArrayList<>();
        args.add(templateId);

        String viewerFilters = onlyViewerPatients
                ? " AND EXISTS (SELECT 1 FROM users.clinician_patients cp"
                + " WHERE cp.clinician_account_id = ? AND cp.patient_id = a.patient_id" + " AND cp.status = 'accepted')"
                + " AND NOT EXISTS (SELECT 1 FROM users.clinician_hidden_patients h"
                + " WHERE h.clinician_account_id = ? AND h.patient_id = a.patient_id)"
                : "";

        if (onlyViewerPatients) {
            args.add(viewerAccountId);
            args.add(viewerAccountId);
        }

        Integer value = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM surveys.survey_assignments a
                         WHERE a.survey_template_id = ?
                           AND a.is_active = true
                        """ + viewerFilters,
                Integer.class,
                args.toArray()
        );

        return value == null ? 0 : value;
    }

    /**
     * Все прохождения опроса: сводные цифры, средняя заполненность и график
     * считаются из одного набора строк.
     *
     * <p>Без агрегатов в SQL намеренно: заполненность — среднее по прохождениям
     * ({@code questions_answered / questions_total}), а не отношение сумм, и
     * её нужно уметь посчитать чистой функцией и покрыть unit-тестом
     * ({@link org.backend.service.SurveyUsageMath}). Прохождений одного
     * опроса немного, строка — пять полей.
     *
     * <p>Запланированные на будущее экземпляры генератора
     * ({@code started_at > now()}) не считаются состоявшимися (v235): сводка,
     * график и «последняя активность» в витринах кабинета не должны
     * показывать «завтра 09:00» как пройденный опрос.
     *
     * @param onlyViewerPatients {@code true} — только «мои» пациенты врача
     *                           (миграция 31) и без скрытых им пациентов
     *                           (пункт 10); {@code false} — все респонденты
     *                           (аналитика автора опроса)
     */
    public List<InstanceRow> findInstances(UUID templateId, UUID viewerAccountId, boolean onlyViewerPatients) {
        List<Object> args = new ArrayList<>();
        args.add(templateId);

        String viewerFilters = onlyViewerPatients
                ? " AND EXISTS (SELECT 1 FROM users.clinician_patients cp"
                + " WHERE cp.clinician_account_id = ? AND cp.patient_id = i.user_id" + " AND cp.status = 'accepted')"
                + " AND NOT EXISTS (SELECT 1 FROM users.clinician_hidden_patients h"
                + " WHERE h.clinician_account_id = ? AND h.patient_id = i.user_id)"
                : "";

        if (onlyViewerPatients) {
            args.add(viewerAccountId);
            args.add(viewerAccountId);
        }

        return jdbc.query("""
                        SELECT i.user_id, i.status, i.questions_total, i.questions_answered,
                               i.started_at, i.completed_at
                          FROM surveys.survey_instances i
                         WHERE i.template_id = ?
                           AND i.started_at <= now()
                        """ + viewerFilters,
                (rs, rowNum) -> new InstanceRow(
                        rs.getObject("user_id", UUID.class),
                        rs.getString("status"),
                        rs.getInt("questions_total"),
                        rs.getInt("questions_answered"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("completed_at", OffsetDateTime.class)
                ),
                args.toArray()
        );
    }

    /**
     * Самое позднее время ответа по опросу.
     *
     * @param onlyViewerPatients {@code true} — только «мои» пациенты врача
     *                           (миграция 31) и без скрытых им пациентов
     *                           (пункт 10); {@code false} — все респонденты
     *                           (аналитика автора опроса)
     */
    public Optional<OffsetDateTime> findLastAnsweredAt(UUID templateId, UUID viewerAccountId, boolean onlyViewerPatients) {
        List<Object> args = new ArrayList<>();
        args.add(templateId);

        String viewerFilters = onlyViewerPatients
                ? " AND EXISTS (SELECT 1 FROM users.clinician_patients cp"
                + " WHERE cp.clinician_account_id = ? AND cp.patient_id = si.user_id" + " AND cp.status = 'accepted')"
                + " AND NOT EXISTS (SELECT 1 FROM users.clinician_hidden_patients h"
                + " WHERE h.clinician_account_id = ? AND h.patient_id = si.user_id)"
                : "";

        if (onlyViewerPatients) {
            args.add(viewerAccountId);
            args.add(viewerAccountId);
        }

        return Optional.ofNullable(jdbc.queryForObject("""
                        SELECT max(a.answered_at)
                          FROM surveys.answers a
                          JOIN surveys.survey_instance_questions siq
                            ON siq.id = a.instance_question_id
                          JOIN surveys.survey_instances si
                            ON si.id = siq.instance_id
                         WHERE si.template_id = ?
                        """ + viewerFilters,
                OffsetDateTime.class,
                args.toArray()
        ));
    }

    /**
     * Разбивка прохождений по респонденту версии.
     *
     * Признак живёт только в версии ({@code respondent_code}), поэтому JOIN
     * по версии, а {@code coalesce} — на случай старых строк без значения:
     * такие прохождения попадут в {@code patient}, как и в
     * {@code survey_templates.respondent_code} по умолчанию.
     *
     * <p>Считаются только состоявшиеся прохождения
     * ({@code i.started_at <= now()}, v235) — иначе разбивка расходилась бы
     * со сводкой {@link #findInstances}.
     *
     * @param onlyViewerPatients {@code true} — только «мои» пациенты врача
     *                           (миграция 31) и без скрытых им пациентов
     *                           (пункт 10); {@code false} — все респонденты
     *                           (аналитика автора опроса)
     */
    public List<RespondentRow> findRespondentBreakdown(UUID templateId, UUID viewerAccountId, boolean onlyViewerPatients) {
        List<Object> args = new ArrayList<>();
        args.add(templateId);

        String viewerFilters = onlyViewerPatients
                ? " AND EXISTS (SELECT 1 FROM users.clinician_patients cp"
                + " WHERE cp.clinician_account_id = ? AND cp.patient_id = i.user_id" + " AND cp.status = 'accepted')"
                + " AND NOT EXISTS (SELECT 1 FROM users.clinician_hidden_patients h"
                + " WHERE h.clinician_account_id = ? AND h.patient_id = i.user_id)"
                : "";

        if (onlyViewerPatients) {
            args.add(viewerAccountId);
            args.add(viewerAccountId);
        }

        return jdbc.query("""
                        SELECT coalesce(v.respondent_code, t.respondent_code, 'patient') AS respondent,
                               count(*) AS instances,
                               count(*) FILTER (WHERE i.status = 'completed') AS completed
                          FROM surveys.survey_instances i
                          JOIN surveys.survey_template_versions v
                            ON v.id = i.template_version_id
                          JOIN surveys.survey_templates t
                            ON t.id = i.template_id
                         WHERE i.template_id = ?
                           AND i.started_at <= now()
                        """ + viewerFilters + """
                         GROUP BY 1
                         ORDER BY 1
                        """,
                (rs, rowNum) -> new RespondentRow(
                        rs.getString("respondent"),
                        rs.getInt("instances"),
                        rs.getInt("completed")
                ),
                args.toArray()
        );
    }

    // ── Вопросы версии ──────────────────────────────────────────────

    /** Вопросы версии в порядке анкеты (как их видит респондент). */
    public List<QuestionRow> findQuestions(UUID versionId) {
        return jdbc.query("""
                        SELECT id, order_number, question_text_snapshot, question_type_code
                          FROM surveys.survey_template_questions
                         WHERE template_version_id = ?
                         ORDER BY order_number, question_code
                        """,
                (rs, rowNum) -> new QuestionRow(
                        rs.getObject("id", UUID.class),
                        rs.getInt("order_number"),
                        rs.getString("question_text_snapshot"),
                        rs.getString("question_type_code")
                ),
                versionId
        );
    }

    /**
     * Варианты ответа для пачки вопросов: один запрос вместо запроса на
     * каждый вопрос. Скрытые варианты ({@code is_hidden}) не отдаются: в
     * анкете их нет, и в распределении они только создавали бы строки с
     * нулями. Ответы, выбравшие скрытый вариант раньше, придут как значение
     * «не из списка» и всё равно попадут в распределение отдельной строкой.
     */
    public Map<UUID, List<String>> findOptionLabels(Collection<UUID> questionIds) {
        List<UUID> ids = new ArrayList<>(questionIds);

        if (ids.isEmpty()) {
            return Map.of();
        }

        Map<UUID, List<String>> labels = new LinkedHashMap<>();

        jdbc.query("""
                        SELECT template_question_id, label
                          FROM surveys.survey_question_options
                         WHERE template_question_id IN (""" + placeholders(ids.size()) + """
                        ) AND is_hidden = false
                         ORDER BY template_question_id, order_number
                        """,
                (rs) -> {
                    labels
                            .computeIfAbsent(rs.getObject("template_question_id", UUID.class),
                                    key -> new ArrayList<>())
                            .add(rs.getString("label"));
                },
                ids.toArray()
        );

        return labels;
    }

    // ── Ответы ──────────────────────────────────────────────────────

    /**
     * Последний ответ на каждый вопрос каждого прохождения — источник
     * распределений, статистик и «последних значений».
     *
     * {@code DISTINCT ON (instance_question_id)} с сортировкой по
     * {@code answered_at DESC}: повторный ответ на тот же вопрос (клиент
     * шлёт новый {@code clientId}, поэтому в таблице две строки) считается
     * один раз, последним значением. Без этого распределение завышало бы
     * счётчики частями перезаписанного ответа.
     *
     * @param questionIds вопросы версии; пустая коллекция — пустой результат.
     * @param onlyViewerPatients {@code true} — только «мои» пациенты врача
     *                           (миграция 31) и без скрытых им пациентов
     *                           (пункт 10); {@code false} — все респонденты
     *                           (аналитика автора опроса)
     */
    public List<AnswerRow> findLatestAnswers(Collection<UUID> questionIds, UUID viewerAccountId, boolean onlyViewerPatients) {
        List<UUID> ids = new ArrayList<>(questionIds);

        if (ids.isEmpty()) {
            return List.of();
        }

        List<Object> args = new ArrayList<>(ids);

        String viewerFilters = "";

        if (onlyViewerPatients) {
            viewerFilters = " AND EXISTS (SELECT 1 FROM users.clinician_patients cp"
                    + " WHERE cp.clinician_account_id = ? AND cp.patient_id = si.user_id" + " AND cp.status = 'accepted')"
                    + " AND NOT EXISTS (SELECT 1 FROM users.clinician_hidden_patients h"
                    + " WHERE h.clinician_account_id = ? AND h.patient_id = si.user_id)";
            args.add(viewerAccountId);
            args.add(viewerAccountId);
        }

        return jdbc.query("""
                        SELECT DISTINCT ON (a.instance_question_id)
                               a.template_question_id, siq.instance_id, a.answer_kind,
                               a.value_text, a.value_number, a.value_date, a.answered_at
                          FROM surveys.answers a
                          JOIN surveys.survey_instance_questions siq
                            ON siq.id = a.instance_question_id
                          JOIN surveys.survey_instances si
                            ON si.id = siq.instance_id
                         WHERE a.template_question_id IN (""" + placeholders(ids.size()) + """
                        )
                        """ + viewerFilters + """
                         ORDER BY a.instance_question_id, a.answered_at DESC, a.id DESC
                        """,
                (rs, rowNum) -> new AnswerRow(
                        rs.getObject("template_question_id", UUID.class),
                        rs.getObject("instance_id", UUID.class),
                        rs.getString("answer_kind"),
                        rs.getString("value_text"),
                        // numeric → BigDecimal: getObject(…, Double.class) не
                        // гарантирован драйвером, а нам нужен только double.
                        rs.getBigDecimal("value_number") == null
                                ? null
                                : rs.getBigDecimal("value_number").doubleValue(),
                        rs.getObject("value_date", LocalDate.class),
                        rs.getObject("answered_at", OffsetDateTime.class)
                ),
                args.toArray()
        );
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    /**
     * Шапка опроса.
     *
     * @param templateId   surveys.survey_templates.id;
     * @param title        название;
     * @param publicId     публичный ID;
     * @param accessLevel  public | closed;
     * @param archived     {@code survey_templates.is_archived};
     * @param versionId    последняя опубликованная версия; {@code null} — нет;
     * @param versionNumber её номер; {@code null} — нет;
     * @param respondent   respondent_code версии, иначе шаблона;
     * @param description  описание опроса (может быть {@code null});
     * @param instruction  инструкция пациенту (может быть {@code null}).
     */
    public record SurveyRow(
            UUID templateId,
            String title,
            int publicId,
            String accessLevel,
            boolean archived,
            UUID versionId,
            Integer versionNumber,
            String respondent,
            String description,
            String instruction
    ) {
    }

    /**
     * Строка прохождения для сводки.
     *
     * @param patientId        surveys.survey_instances.user_id;
     * @param status           active | partial | completed | abandoned;
     * @param questionsTotal   сколько вопросов было в прохождении;
     * @param questionsAnswered сколько отвечено;
     * @param startedAt        начало;
     * @param completedAt      завершение; {@code null} — не завершено.
     */
    public record InstanceRow(
            UUID patientId,
            String status,
            int questionsTotal,
            int questionsAnswered,
            OffsetDateTime startedAt,
            OffsetDateTime completedAt
    ) {
    }

    /**
     * Строка разбивки по респонденту.
     *
     * @param respondent patient | clinician | mixed;
     * @param instances  прохождений;
     * @param completed  из них завершено.
     */
    public record RespondentRow(String respondent, int instances, int completed) {
    }

    /**
     * Вопрос версии.
     *
     * @param questionId  surveys.survey_template_questions.id;
     * @param orderNumber порядок в анкете;
     * @param text        текст вопроса;
     * @param type        question_type_code (choice, scale, text, …).
     */
    public record QuestionRow(UUID questionId, int orderNumber, String text, String type) {
    }

    /**
     * Последний ответ на вопрос прохождения.
     *
     * @param templateQuestionId вопрос версии;
     * @param instanceId         прохождение (для {@code count(distinct)});
     * @param answerKind         text | number | boolean | date | json | choice…;
     * @param valueText          зашифрованный текст ответа (как в БД);
     * @param valueNumber        число, если оно есть;
     * @param valueDate          дата, если она есть;
     * @param answeredAt         время ответа.
     */
    public record AnswerRow(
            UUID templateQuestionId,
            UUID instanceId,
            String answerKind,
            String valueText,
            Double valueNumber,
            LocalDate valueDate,
            OffsetDateTime answeredAt
    ) {
    }
}
