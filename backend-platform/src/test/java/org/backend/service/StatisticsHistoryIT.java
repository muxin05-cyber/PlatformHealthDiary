package org.backend.service;

import org.backend.dto.CategoryStatsDto;
import org.backend.dto.DayStatsDto;
import org.backend.dto.StatisticsHistoryItemDto;
import org.backend.security.CryptoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * История опросов, которые больше не актуальны, и статистика пациента.
 *
 * <h2>Что проверяется</h2>
 *
 * <ul>
 *   <li>удаление опроса пациентом ({@code DELETE /api/surveys/{templateId}/assignment},
 *       здесь — {@link AssignmentService#removeOwnAssignment}) убирает его
 *       прохождения из основной статистики: категорий и дней календаря;</li>
 *   <li>{@code GET /api/statistics/history} отдаёт только неактуальные
 *       опросы: удалённые пациентом ({@code removed = true}) и с истёкшим
 *       сроком назначения ({@code expired = true}, {@code ends_at} в прошлом);</li>
 *   <li>действующие опросы и прохождения без назначения
 *       ({@code assignment_id IS NULL} — «на приёме», публичный/старый
 *       сценарий) в историю НЕ попадают;</li>
 *   <li>сортировка (новые сверху) и {@code limit} применяются <b>после</b>
 *       фильтра: активное прохождение не занимает место в ленте;</li>
 *   <li>пропуски по удалённому назначению не считаются: после удаления
 *       расписание погашено, ожидаемых дней у него нет.</li>
 * </ul>
 *
 * <p>База — только {@code healthdiary_test}; тест идёт в транзакции и
 * откатывается (как {@code SurveyAssignmentRemovalIT}).
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class StatisticsHistoryIT {

    private static final ZoneId MSK = ZoneId.of("Europe/Moscow");

    @Value("${spring.datasource.url}")
    private String datasourceUrl;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CryptoService crypto;

    @Autowired
    private AssignmentService assignments;

    @Autowired
    private StatisticsService statistics;

    private UUID patientAccount;
    private UUID patientId;
    private UUID clinicianAccount;

    /** Актуальный опрос: категория neuro, назначение активно. */
    private UUID activeTemplate;
    private UUID activeVersion;
    private UUID activeAssignment;

    /** Опрос, который пациент удалит: категория cardio. */
    private UUID removedTemplate;
    private UUID removedVersion;
    private UUID removedAssignment;

    private LocalDate today;
    private LocalDate activeDay;
    private LocalDate removedDay;

    @BeforeEach
    void seed() {
        assertThat(datasourceUrl)
                .as("Тест пишет в базу, поэтому идёт только в healthdiary_test")
                .doesNotEndWith("/DB");

        today = LocalDate.now(MSK);
        activeDay = today.minusDays(2);
        removedDay = today.minusDays(5);

        patientAccount = insertAccount("it_stats_patient@test.ru");
        patientId = insertPatient("Иван", "Статистиков");
        link(patientAccount, patientId);
        grantRole(patientAccount, "patient");

        clinicianAccount = insertAccount("it_stats_doctor@test.ru");
        grantRole(clinicianAccount, "clinician");

        activeTemplate = insertPublishedSurvey("Активный опрос", "neuro", "Неврология");
        activeVersion = versionOf(activeTemplate);
        activeAssignment = insertAssignment(activeTemplate);
        insertSchedule(activeAssignment, "daily", "09:00");
        insertInstance(activeTemplate, activeVersion, activeAssignment, activeDay, 5, 3);

        removedTemplate = insertPublishedSurvey("Удалённый опрос", "cardio", "Кардиология");
        removedVersion = versionOf(removedTemplate);
        removedAssignment = insertAssignment(removedTemplate);
        insertSchedule(removedAssignment, "daily", "09:00");
        insertInstance(removedTemplate, removedVersion, removedAssignment, removedDay, 4, 2);
    }

    // ── Основная статистика ─────────────────────────────────────────

    /**
     * После удаления опрос исчезает из категорий и дней, но остаётся в
     * истории с {@code removed = true}; активный опрос — в статистике и вне
     * истории.
     */
    @Test
    void removalDropsSurveyFromStatisticsButKeepsItInHistory() {

        // До удаления оба опроса в статистике, а история пуста: оба актуальны.
        assertThat(categories())
                .as("оба опроса видны до удаления")
                .extracting(CategoryStatsDto::getCategoryCode)
                .contains("neuro", "cardio");

        assertThat(day(removedDay).getCompleted())
                .as("прохождение удаляемого опроса ещё в календаре")
                .isEqualTo(1);

        assertThat(statistics.getHistory(patientId, null))
                .as("действующие опросы в историю не попадают")
                .isEmpty();

        assignments.removeOwnAssignment(patientAccount, removedTemplate);

        List<CategoryStatsDto> afterRemoval = categories();

        assertThat(afterRemoval)
                .as("удалённый опрос не участвует в категориях")
                .extracting(CategoryStatsDto::getCategoryCode)
                .doesNotContain("cardio");

        CategoryStatsDto neuro = category(afterRemoval, "neuro");
        assertThat(neuro)
                .as("активный опрос остаётся в категориях")
                .isNotNull();
        assertThat(neuro.getCompletedDays())
                .as("день завершённого активного опроса считается")
                .isEqualTo(1);

        DayStatsDto removedDayStats = day(removedDay);
        assertThat(removedDayStats.getCompleted())
                .as("прохождение удалённого опроса в календарь не попадает")
                .isZero();
        assertThat(removedDayStats.getTotal()).isZero();

        DayStatsDto activeDayStats = day(activeDay);
        assertThat(activeDayStats.getCompleted())
                .as("активный опрос остаётся в календаре")
                .isEqualTo(1);
        assertThat(activeDayStats.getStatus()).isEqualTo("completed");

        List<StatisticsHistoryItemDto> history = statistics.getHistory(patientId, null);

        assertThat(history)
                .as("в истории только удалённый опрос")
                .hasSize(1);

        StatisticsHistoryItemDto old = history.get(0);
        assertThat(old.templateId()).isEqualTo(removedTemplate);
        assertThat(old.title()).isEqualTo("Удалённый опрос");
        assertThat(old.category()).isEqualTo("Кардиология");
        assertThat(old.answers()).isEqualTo(2);
        assertThat(old.total()).isEqualTo(4);
        assertThat(old.status()).isEqualTo("completed");
        assertThat(old.removed())
                .as("удалённый опрос остаётся в истории с флагом removed")
                .isTrue();
        assertThat(old.expired())
                .as("срок не задан — флаг expired выключен")
                .isFalse();
        assertThat(OffsetDateTime.parse(old.completedAt()).toLocalDate())
                .isEqualTo(removedDay);
    }

    // ── История: что попадает и что нет ─────────────────────────────

    /** Истёкшее назначение: опрос в истории с {@code expired = true}. */
    @Test
    void expiredAssignmentIsInHistory() {

        UUID expiredTemplate = insertPublishedSurvey("Истёкший опрос", "cardio", "Кардиология");
        UUID expiredVersion = versionOf(expiredTemplate);
        UUID expiredAssignment = insertAssignment(expiredTemplate);
        expire(expiredAssignment);

        insertInstance(expiredTemplate, expiredVersion, expiredAssignment, today.minusDays(3), 6, 6);

        List<StatisticsHistoryItemDto> history = statistics.getHistory(patientId, null);

        assertThat(history)
                .as("активный опрос в историю не попадает, истёкший — попадает")
                .hasSize(1)
                .extracting(StatisticsHistoryItemDto::templateId)
                .doesNotContain(activeTemplate);

        StatisticsHistoryItemDto expired = history.get(0);
        assertThat(expired.templateId()).isEqualTo(expiredTemplate);
        assertThat(expired.title()).isEqualTo("Истёкший опрос");
        assertThat(expired.removed())
                .as("назначение не погашено")
                .isFalse();
        assertThat(expired.expired())
                .as("ends_at в прошлом — срок истёк")
                .isTrue();
        assertThat(OffsetDateTime.parse(expired.completedAt()).toLocalDate())
                .isEqualTo(today.minusDays(3));
    }

    /**
     * {@code removed} и {@code expired} считаются по одному назначению и
     * независимы: погашено, истекло, либо оба сразу.
     */
    @Test
    void removedAndExpiredFlagsAreIndependent() {

        // Только удалён: is_active = false, ends_at IS NULL.
        assignments.removeOwnAssignment(patientAccount, removedTemplate);

        // Только истёк: is_active = true, ends_at в прошлом.
        UUID expiredTemplate = insertPublishedSurvey("Истёкший опрос", "neuro", null);
        UUID expiredVersion = versionOf(expiredTemplate);
        UUID expiredAssignment = insertAssignment(expiredTemplate);
        expire(expiredAssignment);
        insertInstance(expiredTemplate, expiredVersion, expiredAssignment, today.minusDays(4), 5, 5);

        // Удалён и истёк одновременно.
        UUID bothTemplate = insertPublishedSurvey("Снятый и истёкший", "cardio", "Кардиология");
        UUID bothVersion = versionOf(bothTemplate);
        UUID bothAssignment = insertAssignment(bothTemplate);
        deactivate(bothAssignment);
        expire(bothAssignment);
        insertInstance(bothTemplate, bothVersion, bothAssignment, today.minusDays(6), 3, 3);

        List<StatisticsHistoryItemDto> history = statistics.getHistory(patientId, null);

        assertThat(history).hasSize(3);

        StatisticsHistoryItemDto removed = itemFor(history, removedTemplate);
        assertThat(removed.removed()).isTrue();
        assertThat(removed.expired()).isFalse();

        StatisticsHistoryItemDto expired = itemFor(history, expiredTemplate);
        assertThat(expired.removed()).isFalse();
        assertThat(expired.expired()).isTrue();

        StatisticsHistoryItemDto both = itemFor(history, bothTemplate);
        assertThat(both.removed()).isTrue();
        assertThat(both.expired()).isTrue();
    }

    /**
     * Действующий опрос и прохождение без назначения в историю не попадают —
     * даже если назначение активно и срок ещё не наступил.
     */
    @Test
    void activeAndAssignmentlessSurveysAreNotInHistory() {

        // Активное назначение со сроком в будущем — всё ещё актуально.
        jdbc.update("""
                        UPDATE surveys.survey_assignments
                           SET ends_at = now() + interval '1 day'
                         WHERE id = ?
                        """,
                activeAssignment
        );

        // Прохождение без назначения («на приёме», публичный/старый сценарий).
        insertInstance(
                activeTemplate,
                activeVersion,
                null,
                patientId,
                today.minusDays(3),
                "completed",
                5,
                5
        );

        Integer completed = jdbc.queryForObject("""
                        SELECT count(*)
                          FROM surveys.survey_instances
                         WHERE user_id = ? AND status = 'completed'
                        """,
                Integer.class,
                patientId
        );

        assertThat(completed)
                .as("завершённые прохождения в базе есть")
                .isEqualTo(3);

        assertThat(statistics.getHistory(patientId, null))
                .as("активные и безназначенческие прохождения — не история")
                .isEmpty();
    }

    // ── История: сортировка и лимит после фильтра ───────────────────

    /**
     * Порядок — новые сверху; {@code limit} обрезает ленту <b>после</b>
     * фильтра. Самое свежее прохождение здесь — активное: если бы фильтр
     * применялся после {@code limit}, оно попало бы в ответ.
     */
    @Test
    void historySortsAndRespectsLimitAfterFiltering() {

        LocalDate removedNewest = today.minusDays(1);
        LocalDate removedMiddle = today.minusDays(3);

        assignments.removeOwnAssignment(patientAccount, removedTemplate);
        insertInstance(removedTemplate, removedVersion, removedAssignment, removedNewest, 4, 4);
        insertInstance(removedTemplate, removedVersion, removedAssignment, removedMiddle, 4, 3);

        // Самое свежее в базе — прохождение ДЕЙСТВУЮЩЕГО опроса.
        insertInstance(activeTemplate, activeVersion, activeAssignment, today, 5, 5);

        List<StatisticsHistoryItemDto> all = statistics.getHistory(patientId, null);

        assertThat(all)
                .as("активный опрос не занимает место в ленте")
                .extracting(StatisticsHistoryItemDto::templateId)
                .containsOnly(removedTemplate);

        assertThat(all)
                .extracting(StatisticsHistoryItemDto::completedAt)
                .as("новые сверху")
                .isSortedAccordingTo((left, right) ->
                        OffsetDateTime.parse(right).compareTo(OffsetDateTime.parse(left)));

        assertThat(all)
                .extracting(item -> OffsetDateTime.parse(item.completedAt()).toLocalDate())
                .containsExactly(removedNewest, removedMiddle, removedDay);

        assertThat(statistics.getHistory(patientId, 2))
                .as("limit оставляет самые свежие ИЗ ИСТОРИИ, а не из всех прохождений")
                .hasSize(2)
                .extracting(item -> OffsetDateTime.parse(item.completedAt()).toLocalDate())
                .containsExactly(removedNewest, removedMiddle);
    }

    /** У пациента без неактуальных прохождений история пустая, а не null. */
    @Test
    void historyIsEmptyWithoutCompletedInstances() {

        UUID otherAccount = insertAccount("it_stats_empty@test.ru");
        UUID otherPatient = insertPatient("Пётр", "Пустой");
        link(otherAccount, otherPatient);
        grantRole(otherAccount, "patient");

        // Начатое, но не завершённое прохождение историей не является.
        insertInstance(
                activeTemplate,
                activeVersion,
                null,
                otherPatient,
                today,
                "active",
                0,
                0
        );

        assertThat(statistics.getHistory(otherPatient, null)).isEmpty();
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    private static StatisticsHistoryItemDto itemFor(
            List<StatisticsHistoryItemDto> history,
            UUID templateId
    ) {
        return history.stream()
                .filter(item -> templateId.equals(item.templateId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Нет истории для шаблона " + templateId));
    }

    /** Погасить назначение, не трогая прохождения: как {@code DELETE .../assignment}. */
    private void deactivate(UUID assignmentId) {
        jdbc.update(
                "UPDATE surveys.survey_assignments SET is_active = false WHERE id = ?",
                assignmentId
        );
    }

    /** Истёкший срок назначения: {@code ends_at} в прошлом, назначение активно. */
    private void expire(UUID assignmentId) {
        jdbc.update("""
                        UPDATE surveys.survey_assignments
                           SET ends_at = now() - interval '1 day'
                         WHERE id = ?
                        """,
                assignmentId
        );
    }

    private List<CategoryStatsDto> categories() {
        return statistics.getCategoriesStats(patientId);
    }

    private static CategoryStatsDto category(List<CategoryStatsDto> stats, String code) {
        return stats.stream()
                .filter(item -> code.equals(item.getCategoryCode()))
                .findFirst()
                .orElse(null);
    }

    private DayStatsDto day(LocalDate date) {
        List<DayStatsDto> days = statistics.getDaysStats(patientId, date, date);

        assertThat(days).as("ровно один день").hasSize(1);
        return days.get(0);
    }

    private UUID versionOf(UUID template) {
        return jdbc.queryForObject(
                "SELECT id FROM surveys.survey_template_versions WHERE survey_template_id = ?",
                UUID.class,
                template
        );
    }

    private UUID insertAccount(String email) {
        UUID id = UUID.randomUUID();

        jdbc.update("""
                        INSERT INTO users.accounts (id, identity_provider, external_subject, email)
                        VALUES (?, 'it', ?, ?)
                        """,
                id,
                "it-stats-" + id,
                email == null ? null : crypto.encrypt(email)
        );

        return id;
    }

    private UUID insertPatient(String name, String surname) {
        return jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES (?, ?)
                        RETURNING id
                        """,
                UUID.class,
                crypto.encrypt(name),
                crypto.encrypt(surname)
        );
    }

    private void link(UUID accountId, UUID patient) {
        jdbc.update("""
                        INSERT INTO users.account_patient_links (account_id, patient_id)
                        VALUES (?, ?)
                        """,
                accountId,
                patient
        );
    }

    private void grantRole(UUID accountId, String roleCode) {
        jdbc.update("""
                        INSERT INTO users.account_roles (account_id, role_code)
                        VALUES (?, ?)
                        ON CONFLICT DO NOTHING
                        """,
                accountId,
                roleCode
        );
    }

    private UUID insertPublishedSurvey(String title, String categoryCode, String categoryLabel) {
        UUID created = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, category_code, category_label, access_level, respondent_code,
                             created_by_account_id)
                        VALUES (?, ?, ?, 'closed', 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                title,
                categoryCode,
                categoryLabel,
                clinicianAccount
        );

        jdbc.update("""
                        INSERT INTO surveys.survey_template_versions
                            (survey_template_id, version_number, title, category_code,
                             category_label, status, respondent_code, published_at)
                        VALUES (?, 1, ?, ?, ?, 'published', 'patient', now())
                        """,
                created,
                title,
                categoryCode,
                categoryLabel
        );

        return created;
    }

    private UUID insertAssignment(UUID templateId) {
        return jdbc.queryForObject("""
                        INSERT INTO surveys.survey_assignments
                            (patient_id, survey_template_id, assigned_by_account_id,
                             version_policy, is_active)
                        VALUES (?, ?, ?, 'latest_published', true)
                        RETURNING id
                        """,
                UUID.class,
                patientId,
                templateId,
                clinicianAccount
        );
    }

    private void insertSchedule(UUID assignmentId, String mode, String time) {
        jdbc.update("""
                        INSERT INTO surveys.survey_assignment_schedules
                            (assignment_id, frequency_type, time_of_day, timezone_name, is_active)
                        VALUES (?, ?, ?::time, ?, true)
                        """,
                assignmentId,
                mode,
                time,
                MSK.getId()
        );
    }

    private UUID insertInstance(
            UUID template,
            UUID version,
            UUID assignment,
            LocalDate day,
            int total,
            int answered
    ) {
        return insertInstance(
                template, version, assignment, patientId, day, "completed", total, answered
        );
    }

    /**
     * Прохождение пациента. {@code completed} получает {@code completed_at}
     * (+10 минут), начатое — только {@code started_at}.
     */
    private UUID insertInstance(
            UUID template,
            UUID version,
            UUID assignment,
            UUID patient,
            LocalDate day,
            String status,
            int total,
            int answered
    ) {
        OffsetDateTime startedAt = day.atTime(9, 0).atZone(MSK).toOffsetDateTime();
        OffsetDateTime completedAt = "completed".equals(status)
                ? startedAt.plusMinutes(10)
                : null;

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
                template,
                version,
                assignment,
                startedAt,
                completedAt,
                status,
                total,
                answered
        );
    }
}
