package org.backend.repository;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Характеризационный интеграционный тест вьюхи {@code surveys.v_survey_card}
 * и {@link SurveyCardRepository} (волна 2b, §2.1 и §4 плана).
 *
 * Зачем он нужен. Юнит-тесты сервисов мокают {@code JdbcTemplate}, поэтому
 * правила, живущие в SQL (какая версия считается «последней опубликованной»,
 * что считается числом вопросов, откуда берётся {@code respondent_code}),
 * ими не защищены. Здесь те же данные читаются **и репозиторием, и прежними
 * запросами**, скопированными в тест дословно, — и результаты сравниваются
 * поле в поле, включая порядок строк. Так видно, что перевод сервисов на
 * вьюху не изменил ни одного значения.
 *
 * Тест идёт против реальной {@code healthdiary_test} (профиль {@code test}),
 * без Spring-контекста: репозиторий — обычный класс поверх
 * {@link JdbcTemplate}. Данные создаются в {@link #seed()} и удаляются в
 * {@link #cleanup()}; справочники, которых в базе не было, удаляются тоже.
 * Если базы нет, тест падает на подключении с понятным сообщением — как и
 * {@code AuthProfileIT}, он не создаёт схему сам.
 *
 * Что фиксируется данными:
 *
 * <ul>
 *   <li>у шаблона A две published-версии: v2 (version_number 2, но
 *       {@code published_at} старее) и v1. Карточка обязана отдать v2 —
 *       выбор идёт по {@code version_number DESC}, а не по {@code published_at};</li>
 *   <li>черновик v3 (9 вопросов) не влияет ни на версию, ни на число вопросов
 *       (у v2 их 3);</li>
 *   <li>шаблон B в архиве, шаблон C без опубликованной версии;
 *       {@code version_id/version_number/respondent_code} у C — {@code null},
 *       вопросов 0;</li>
 *   <li>каталог: только public + не архив + published (A, G), поиск по
 *       названию и {@code category_label}, но не по {@code category_code}
 *       (G без подписи не находится по «other»);</li>
 *   <li>библиотека врача: public (A, G), свой закрытый (E), закрытый по
 *       grant (F); чужой закрытый (D) и архив B не попадают;</li>
 *   <li>{@code taken}/{@code favorite} считаются по аккаунту и совпадают с
 *       прежними EXISTS.</li>
 * </ul>
 */
class SurveyCardRepositoryIT {

    /** Куда пишем: только тестовая база; рабочую {@code DB} тест не трогает. */
    private static final String URL = env("TEST_DB_URL",
            "jdbc:postgresql://localhost:5432/healthdiary_test");

    private static JdbcTemplate jdbc;
    private static SurveyCardRepository repository;

    private static final List<String> createdAccessLevels = new ArrayList<>();
    private static final List<String> createdRespondents = new ArrayList<>();
    private static final List<String> createdCategories = new ArrayList<>();

    private static final List<UUID> templateIds = new ArrayList<>();
    private static final List<UUID> versionIds = new ArrayList<>();
    private static final List<UUID> accountIds = new ArrayList<>();
    private static UUID patientId;

    private static final OffsetDateTime BASE = OffsetDateTime.now(ZoneOffset.UTC).minusHours(1);

    private static UUID templateA;   // public, две published-версии и черновик
    private static UUID templateB;   // public, архив
    private static UUID templateC;   // closed, только черновик
    private static UUID templateD;   // closed, чужой, без grant
    private static UUID templateE;   // closed, свой (владелец-врач) + избранное
    private static UUID templateF;   // closed, чужой, grant врачу
    private static UUID templateG;   // public, без category_label

    private static UUID account;         // создатель A, C
    private static UUID otherAccount;    // создатель D, F
    private static UUID clinician;       // врач: владелец E, grant на F

    private static int publicIdA;

    @BeforeAll
    static void seed() {
        assertThat(URL)
                .as("Тест пишет в базу, поэтому идёт только в тестовую (healthdiary_test), "
                        + "как AuthProfileIT: см. application-test.properties")
                .doesNotEndWith("/DB");

        jdbc = new JdbcTemplate(new SingleConnectionDataSource(
                URL,
                env("DB_USER", "postgres"),
                env("DB_PASSWORD", "12345"),
                true
        ));

        awaitDatabase();

        seedDictionaries();

        account = insertAccount();
        otherAccount = insertAccount();
        clinician = insertAccount();
        patientId = insertPatient();

        templateA = insertTemplate("IT Карточка A публичный", "Описание A",
                "other", "ИТ-категория", "public", false, account, BASE);
        templateB = insertTemplate("IT Карточка B архивный", null,
                "other", null, "public", true, account, BASE.minusMinutes(1));
        templateC = insertTemplate("IT Карточка C черновик", null,
                "other", null, "closed", false, account, BASE.minusMinutes(2));
        templateD = insertTemplate("IT Карточка D чужой закрытый", null,
                "other", null, "closed", false, otherAccount, BASE.minusMinutes(3));
        templateE = insertTemplate("IT Карточка E свой закрытый", null,
                "other", null, "closed", false, clinician, BASE.minusMinutes(4));
        templateF = insertTemplate("IT Карточка F закрытый по гранту", null,
                "other", null, "closed", false, otherAccount, BASE.minusMinutes(5));
        templateG = insertTemplate("IT Карточка G без подписи", null,
                "other", null, "public", false, account, BASE.minusMinutes(6));

        // A: v1 published (свежий published_at), v2 published (старый published_at), v3 draft.
        UUID a1 = insertVersion(templateA, 1, "A v1", "published", "patient",
                BASE.minusMinutes(30));
        UUID a2 = insertVersion(templateA, 2, "A v2", "published", "clinician",
                BASE.minusDays(5));
        UUID a3 = insertVersion(templateA, 3, "A v3", "draft", "mixed", null);

        UUID b1 = insertVersion(templateB, 1, "B v1", "published", "patient", BASE);
        UUID c1 = insertVersion(templateC, 1, "C v1", "draft", "patient", null);
        UUID d1 = insertVersion(templateD, 1, "D v1", "published", "patient", BASE);
        UUID e1 = insertVersion(templateE, 1, "E v1", "published", "patient", BASE);
        UUID f1 = insertVersion(templateF, 1, "F v1", "published", "patient", BASE);
        UUID g1 = insertVersion(templateG, 1, "G v1", "published", "patient", BASE);

        insertQuestions(a1, 1);
        insertQuestions(a2, 3);
        insertQuestions(a3, 9);
        insertQuestions(b1, 2);
        insertQuestions(c1, 4);
        insertQuestions(d1, 1);
        insertQuestions(e1, 2);
        insertQuestions(f1, 1);
        insertQuestions(g1, 2);

        publicIdA = jdbc.queryForObject(
                "SELECT public_id FROM surveys.survey_templates WHERE id = ?",
                Integer.class,
                templateA
        );

        // Пациент «добавил себе» A — флаг taken.
        jdbc.update("""
                INSERT INTO surveys.survey_assignments
                    (patient_id, survey_template_id, version_policy, starts_at, is_active)
                VALUES (?, ?, 'latest_published', now(), true)
                """, patientId, templateA);

        // Врач владеет E (избранное) и получил доступ к F по коду.
        jdbc.update("""
                INSERT INTO surveys.clinician_favorites (account_id, template_id)
                VALUES (?, ?)
                """, clinician, templateE);
        jdbc.update("""
                INSERT INTO surveys.clinician_survey_grants (account_id, template_id)
                VALUES (?, ?)
                """, clinician, templateF);

        repository = new SurveyCardRepository(jdbc);
    }

    @AfterAll
    static void cleanup() {
        if (jdbc == null) {
            return;
        }

        // Порядок обратный FK: назначения → grant/избранное → вопросы →
        // версии (вопросы ссылаются на версию RESTRICT) → шаблоны → люди.
        if (patientId != null) {
            jdbc.update("DELETE FROM surveys.survey_assignments WHERE patient_id = ?", patientId);
        }
        if (clinician != null) {
            jdbc.update("DELETE FROM surveys.clinician_survey_grants WHERE account_id = ?", clinician);
            jdbc.update("DELETE FROM surveys.clinician_favorites WHERE account_id = ?", clinician);
        }
        if (!versionIds.isEmpty()) {
            jdbc.update("DELETE FROM surveys.survey_template_questions WHERE template_version_id IN ("
                    + placeholders(versionIds.size()) + ")", versionIds.toArray());
        }
        if (!templateIds.isEmpty()) {
            jdbc.update("DELETE FROM surveys.survey_template_versions WHERE survey_template_id IN ("
                    + placeholders(templateIds.size()) + ")", templateIds.toArray());
            jdbc.update("DELETE FROM surveys.survey_templates WHERE id IN ("
                    + placeholders(templateIds.size()) + ")", templateIds.toArray());
        }
        // Журнал изменений пишется триггером и на INSERT, и на DELETE версий,
        // поэтому чистим его после удаления версий.
        if (!versionIds.isEmpty()) {
            jdbc.update("DELETE FROM surveys.definition_changes WHERE survey_template_version_id IN ("
                    + placeholders(versionIds.size()) + ")", versionIds.toArray());
        }
        if (patientId != null) {
            jdbc.update("DELETE FROM users.users WHERE id = ?", patientId);
        }
        for (UUID id : accountIds) {
            jdbc.update("DELETE FROM users.accounts WHERE id = ?", id);
        }

        // Справочники, которых до теста не было, возвращаем в исходное состояние.
        for (String code : createdAccessLevels) {
            jdbc.update("DELETE FROM surveys.access_levels WHERE code = ?", code);
        }
        for (String code : createdRespondents) {
            jdbc.update("DELETE FROM surveys.respondent_kinds WHERE code = ?", code);
        }
        for (String code : createdCategories) {
            jdbc.update("DELETE FROM surveys.survey_categories WHERE code = ?", code);
        }
    }

    // ── Карточка ────────────────────────────────────────────────────

    /**
     * Карточка A: версия — v2 (номер 2), хотя у v1 published_at свежее.
     * Это и есть зафиксированное правило «последняя published = max(version_number)».
     */
    @Test
    void cardUsesLatestPublishedVersionByNumberNotPublishedAt() {
        SurveyCard card = repository.findById(templateA).orElseThrow();

        assertThat(card.versionNumber()).isEqualTo(2);
        assertThat(card.versionId()).isEqualTo(versionId(templateA, 2));
        assertThat(card.respondentCode()).isEqualTo("clinician");
        assertThat(card.questionsCount()).isEqualTo(3);
        assertThat(card.archived()).isFalse();
        assertThat(card.published()).isTrue();
        assertThat(card.category()).isEqualTo("ИТ-категория");
        assertThat(card.publicId()).isEqualTo(publicIdA);
    }

    /** Шаблон без опубликованной версии остаётся строкой карточки с null-версией. */
    @Test
    void draftOnlyTemplateHasNoVersionAndZeroQuestions() {
        SurveyCard card = repository.findById(templateC).orElseThrow();

        assertThat(card.versionId()).isNull();
        assertThat(card.versionNumber()).isNull();
        assertThat(card.respondentCode()).isNull();
        assertThat(card.questionsCount()).isZero();
        assertThat(card.published()).isFalse();
        assertThat(card.archived()).isFalse();
    }

    /** Архивность — поле карточки, а не причина «строки нет». */
    @Test
    void archivedTemplateIsStillReturnedWithPublishedVersion() {
        SurveyCard card = repository.findById(templateB).orElseThrow();

        assertThat(card.archived()).isTrue();
        assertThat(card.versionNumber()).isEqualTo(1);
        assertThat(card.questionsCount()).isEqualTo(2);
    }

    /** Карточка репозитория = прежний loadTemplate (AssignmentService) поле в поле. */
    @Test
    void cardMatchesLegacyTemplateQuery() {
        for (UUID templateId : List.of(templateA, templateB, templateC, templateD)) {
            LegacyCard legacy = legacyCard(templateId);
            SurveyCard card = repository.findById(templateId).orElseThrow();

            assertThat(card.templateId()).isEqualTo(legacy.id());
            assertThat(card.title()).isEqualTo(legacy.title());
            assertThat(card.archived()).isEqualTo(legacy.archived());
            assertThat(card.accessLevel()).isEqualTo(legacy.accessLevel());
            assertThat(card.createdByAccountId()).isEqualTo(legacy.createdByAccountId());
            assertThat(card.versionId()).isEqualTo(legacy.publishedVersionId());
        }
    }

    /** Пачка карточек эквивалентна одиночным чтениям (порядок — по updated_at). */
    @Test
    void batchLoadEqualsSingleLoads() {
        List<UUID> ids = List.of(templateA, templateB, templateC, templateD,
                templateE, templateF, templateG);

        List<SurveyCard> batch = repository.findByIds(ids);

        assertThat(batch).hasSize(ids.size());
        assertThat(batch).extracting(SurveyCard::templateId)
                .containsExactly(templateA, templateB, templateC, templateD,
                        templateE, templateF, templateG);

        for (SurveyCard card : batch) {
            assertThat(repository.findById(card.templateId())).contains(card);
        }
    }

    @Test
    void findByPublicIdReturnsCard() {
        assertThat(repository.findByPublicId(publicIdA)).contains(repository.findById(templateA).orElseThrow());
        assertThat(repository.findByPublicId(-1)).isEmpty();
    }

    // ── Каталог пациента ────────────────────────────────────────────

    @Test
    void catalogMatchesLegacyQuery() {
        List<CatalogSnapshot> fromRepository = catalogSnapshots(
                repository.findCatalog("public", "", 50));

        List<CatalogSnapshot> fromLegacy = legacyCatalog(patientId, "", 50);

        assertThat(fromRepository).containsExactlyElementsOf(fromLegacy);

        // Ручная фиксация смысла: только A (public, published, активный) и
        // G (public без подписи); B архивный, C черновик, закрытые — нет.
        assertThat(fromRepository).extracting(CatalogSnapshot::id)
                .containsExactly(templateA, templateG);
        assertThat(fromRepository.get(0).taken()).isTrue();
        assertThat(fromRepository.get(1).taken()).isFalse();
    }

    @Test
    void catalogSearchMatchesLegacyQuery() {
        for (String query : List.of("IT Карточка A", "ИТ-категория", "other", "%", "  ")) {
            assertThat(catalogSnapshots(repository.findCatalog("public", query, 50)))
                    .as("Поиск «%s»", query)
                    .containsExactlyElementsOf(legacyCatalog(patientId, query, 50));
        }

        // Категория без подписи не находится по коду категории: прежний
        // фильтр смотрел на category_label, а не на coalesce(label, code).
        assertThat(repository.findCatalog("public", "other", 50)).isEmpty();

        assertThat(repository.findCatalog("public", "ИТ-категория", 50))
                .extracting(SurveyCard::templateId)
                .containsExactly(templateA);

        assertThat(repository.findCatalog("public", "", 1))
                .extracting(SurveyCard::templateId)
                .containsExactly(templateA);
    }

    /** Список «уже добавлен» совпадает с прежним EXISTS в каталоге. */
    @Test
    void takenFlagsMatchLegacyExists() {
        assertThat(repository.findActiveAssignedTemplateIds(
                patientId, List.of(templateA, templateB, templateC, templateG)))
                .containsExactly(templateA);
    }

    // ── Библиотека врача ────────────────────────────────────────────

    @Test
    void clinicianLibraryMatchesLegacyQuery() {
        List<LibrarySnapshot> fromRepository = librarySnapshots(
                repository.findAvailableForClinician(clinician),
                repository.findFavoriteTemplateIds(clinician, allTemplateIds())
        );

        List<LibrarySnapshot> fromLegacy = legacyLibrary(clinician);

        assertThat(fromRepository).containsExactlyElementsOf(fromLegacy);
        assertThat(fromRepository).extracting(LibrarySnapshot::id)
                .containsExactly(templateA, templateE, templateF, templateG);
        assertThat(fromRepository)
                .filteredOn(row -> row.id().equals(templateE))
                .singleElement()
                .satisfies(row -> assertThat(row.favorite()).isTrue());
    }

    /** Флаги берутся по аккаунту: у другого аккаунта их нет. */
    @Test
    void clinicianFlagsArePerAccount() {
        assertThat(repository.findAvailableForClinician(otherAccount))
                .extracting(SurveyCard::templateId)
                .containsExactlyInAnyOrder(templateA, templateD, templateF, templateG);
        assertThat(repository.findFavoriteTemplateIds(otherAccount, allTemplateIds())).isEmpty();
        // account — владелец A, C, G; C без опубликованной версии, поэтому её нет.
        assertThat(repository.findAvailableForClinician(account))
                .extracting(SurveyCard::templateId)
                .containsExactlyInAnyOrder(templateA, templateG);
    }

    // ── Прежние запросы: дословные копии из сервисов ────────────────

    /**
     * {@code AssignmentService.loadTemplate} до волны 2b: подзапрос версии.
     */
    private static LegacyCard legacyCard(UUID templateId) {
        return jdbc.query("""
                        SELECT t.id, t.title, t.is_archived, t.access_level,
                               t.created_by_account_id,
                               (SELECT vv.id
                                  FROM surveys.survey_template_versions vv
                                 WHERE vv.survey_template_id = t.id AND vv.status = 'published'
                                 ORDER BY vv.version_number DESC
                                 LIMIT 1) AS published_version_id
                          FROM surveys.survey_templates t
                         WHERE t.id = ?
                        """,
                (rs, rowNum) -> new LegacyCard(
                        rs.getObject("id", UUID.class),
                        rs.getString("title"),
                        rs.getBoolean("is_archived"),
                        rs.getString("access_level"),
                        rs.getObject("created_by_account_id", UUID.class),
                        rs.getObject("published_version_id", UUID.class)
                ),
                templateId
        ).get(0);
    }

    /** {@code AssignmentService.catalog} до волны 2b: JOIN LATERAL + EXISTS taken. */
    private static List<CatalogSnapshot> legacyCatalog(UUID patientId, String query, int limit) {
        List<Object> args = new ArrayList<>();
        args.add(patientId);
        args.add("public");

        String filter = "";
        if (query != null && !query.trim().isEmpty()) {
            String like = "%" + escapeLike(query.trim()) + "%";
            filter = " AND (t.title ILIKE ? ESCAPE '\\' OR coalesce(t.category_label, '') ILIKE ? ESCAPE '\\')";
            args.add(like);
            args.add(like);
        }
        args.add(limit);

        return jdbc.query("""
                        SELECT t.id, t.title, t.description,
                               coalesce(t.category_label, t.category_code) AS category,
                               (SELECT count(*) FROM surveys.survey_template_questions q
                                 WHERE q.template_version_id = v.id) AS questions,
                               t.updated_at,
                               EXISTS (SELECT 1 FROM surveys.survey_assignments a
                                        WHERE a.patient_id = ?
                                          AND a.survey_template_id = t.id
                                          AND a.is_active = true) AS taken
                          FROM surveys.survey_templates t
                          JOIN LATERAL (
                               SELECT vv.id
                                 FROM surveys.survey_template_versions vv
                                WHERE vv.survey_template_id = t.id AND vv.status = 'published'
                                ORDER BY vv.version_number DESC
                                LIMIT 1
                          ) v ON true
                         WHERE t.is_archived = false AND t.access_level = ?
                        """ + filter + """
                         ORDER BY t.updated_at DESC, t.title
                         LIMIT ?
                        """,
                (rs, rowNum) -> new CatalogSnapshot(
                        rs.getObject("id", UUID.class),
                        rs.getString("title"),
                        rs.getString("description"),
                        rs.getString("category"),
                        rs.getInt("questions"),
                        rs.getObject("updated_at", OffsetDateTime.class),
                        rs.getBoolean("taken")
                ),
                args.toArray()
        );
    }

    /** {@code ClinicianSurveyLibraryService.AVAILABLE} до волны 2b (только доступные). */
    private static List<LibrarySnapshot> legacyLibrary(UUID accountId) {
        List<LegacyLibraryRow> rows = jdbc.query("""
                        SELECT t.id, t.public_id, t.title, t.description,
                               coalesce(t.category_label, t.category_code) AS category,
                               t.access_level, t.created_by_account_id,
                               v.respondent_code, v.version_number,
                               (SELECT count(*)
                                  FROM surveys.survey_template_questions q
                                 WHERE q.template_version_id = v.id) AS questions,
                               EXISTS (SELECT 1
                                         FROM surveys.clinician_favorites f
                                        WHERE f.account_id = ? AND f.template_id = t.id) AS favorite,
                               (t.access_level = 'public'
                                OR t.created_by_account_id = ?
                                OR EXISTS (SELECT 1
                                             FROM surveys.clinician_survey_grants g
                                            WHERE g.account_id = ? AND g.template_id = t.id)) AS available
                          FROM surveys.survey_templates t
                          JOIN LATERAL (
                               SELECT vv.id, vv.respondent_code, vv.version_number
                                 FROM surveys.survey_template_versions vv
                                WHERE vv.survey_template_id = t.id AND vv.status = 'published'
                                ORDER BY vv.version_number DESC
                                LIMIT 1
                          ) v ON true
                         WHERE t.is_archived = false
                         ORDER BY t.updated_at DESC, t.title
                        """,
                (rs, rowNum) -> new LegacyLibraryRow(
                        rs.getObject("id", UUID.class),
                        rs.getInt("public_id"),
                        rs.getString("title"),
                        rs.getString("description"),
                        rs.getString("category"),
                        rs.getString("access_level"),
                        rs.getString("respondent_code"),
                        rs.getInt("version_number"),
                        rs.getInt("questions"),
                        rs.getBoolean("favorite"),
                        rs.getBoolean("available")
                ),
                accountId,
                accountId,
                accountId
        );

        // Прежний сервис считал available в SQL и фильтровал в Java — итог
        // тот же: только доступные строки в прежнем порядке.
        return rows.stream()
                .filter(LegacyLibraryRow::available)
                .map(row -> new LibrarySnapshot(
                        row.id(),
                        row.publicId(),
                        row.title(),
                        row.description(),
                        row.category(),
                        row.accessLevel(),
                        row.respondentCode(),
                        row.versionNumber(),
                        row.questions(),
                        row.favorite()
                ))
                .toList();
    }

    private static List<CatalogSnapshot> catalogSnapshots(List<SurveyCard> cards) {
        List<CatalogSnapshot> snapshots = new ArrayList<>();

        for (SurveyCard card : cards) {
            boolean taken = repository.findActiveAssignedTemplateIds(
                    patientId,
                    List.of(card.templateId())
            ).contains(card.templateId());

            snapshots.add(new CatalogSnapshot(
                    card.templateId(),
                    card.title(),
                    card.description(),
                    card.category(),
                    card.questionsCount(),
                    card.updatedAt(),
                    taken
            ));
        }

        return snapshots;
    }

    private static List<LibrarySnapshot> librarySnapshots(
            List<SurveyCard> cards,
            Set<UUID> favorites
    ) {
        List<LibrarySnapshot> snapshots = new ArrayList<>();

        for (SurveyCard card : cards) {
            snapshots.add(new LibrarySnapshot(
                    card.templateId(),
                    card.publicId(),
                    card.title(),
                    card.description(),
                    card.category(),
                    card.accessLevel(),
                    card.respondentCode(),
                    card.versionNumber() == null ? 0 : card.versionNumber(),
                    card.questionsCount(),
                    favorites.contains(card.templateId())
            ));
        }

        return snapshots;
    }

    // ── Подготовка данных ───────────────────────────────────────────

    /**
     * Первое подключение с коротким ретраем: после соседнего Spring-контекста
     * ({@code AuthProfileIT}) PostgreSQL иногда отвечает отказом на первый
     * коннект, и тест должен быть детерминированным, а не падать от гонки
     * старта. Если базы нет вовсе — падаем с понятным текстом, как и
     * {@code AuthProfileIT}.
     */
    private static void awaitDatabase() {
        RuntimeException last = null;

        for (int attempt = 1; attempt <= 10; attempt++) {
            try {
                jdbc.queryForObject("SELECT 1", Integer.class);
                return;
            } catch (RuntimeException e) {
                last = e;

                try {
                    Thread.sleep(500);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        throw new IllegalStateException(
                "Тестовая база недоступна: " + URL
                        + ". Подготовьте её: .\\db\\bootstrap.ps1 -Database healthdiary_test",
                last
        );
    }

    /** Справочники: создаём недостающие строки и запоминаем, что создали. */
    private static void seedDictionaries() {
        for (String code : List.of("public", "closed")) {
            int inserted = jdbc.update("""
                    INSERT INTO surveys.access_levels (code, display_name)
                    VALUES (?, ?) ON CONFLICT DO NOTHING
                    """, code, code);
            if (inserted > 0) {
                createdAccessLevels.add(code);
            }
        }

        for (String code : List.of("patient", "clinician", "mixed")) {
            int inserted = jdbc.update("""
                    INSERT INTO surveys.respondent_kinds (code, display_name, ui_code)
                    VALUES (?, ?, ?) ON CONFLICT DO NOTHING
                    """, code, code, code);
            if (inserted > 0) {
                createdRespondents.add(code);
            }
        }

        int category = jdbc.update("""
                INSERT INTO surveys.survey_categories (code, display_name)
                VALUES ('other', 'other') ON CONFLICT DO NOTHING
                """);
        if (category > 0) {
            createdCategories.add("other");
        }
    }

    private static UUID insertAccount() {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO users.accounts (identity_provider, external_subject)
                        VALUES ('it-survey-card', ?)
                        RETURNING id
                        """,
                UUID.class,
                UUID.randomUUID().toString()
        );

        accountIds.add(id);
        return id;
    }

    private static UUID insertPatient() {
        return jdbc.queryForObject("""
                        INSERT INTO users.users (name, surname)
                        VALUES ('IT', 'Карточка')
                        RETURNING id
                        """,
                UUID.class
        );
    }

    private static UUID insertTemplate(
            String title,
            String description,
            String categoryCode,
            String categoryLabel,
            String accessLevel,
            boolean archived,
            UUID createdBy,
            OffsetDateTime updatedAt
    ) {
        UUID id = jdbc.queryForObject("""
                        INSERT INTO surveys.survey_templates
                            (title, description, category_code, category_label, access_level,
                             created_by_account_id, is_archived, respondent_code, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'patient', ?)
                        RETURNING id
                        """,
                UUID.class,
                title,
                description,
                categoryCode,
                categoryLabel,
                accessLevel,
                createdBy,
                archived,
                Timestamp.from(updatedAt.toInstant())
        );

        templateIds.add(id);
        return id;
    }

    private static UUID insertVersion(
            UUID templateId,
            int versionNumber,
            String title,
            String status,
            String respondentCode,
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
                versionNumber,
                title,
                status,
                respondentCode,
                publishedAt == null ? null : Timestamp.from(publishedAt.toInstant())
        );

        versionIds.add(id);
        return id;
    }

    private static void insertQuestions(UUID versionId, int count) {
        for (int i = 1; i <= count; i++) {
            jdbc.update("""
                            INSERT INTO surveys.survey_template_questions
                                (template_version_id, question_code, question_text_snapshot,
                                 question_type_code, order_number)
                            VALUES (?, ?, ?, 'text', ?)
                            """,
                    versionId,
                    "Q" + i,
                    "Вопрос " + i,
                    i
            );
        }
    }

    // ── Мелочи ──────────────────────────────────────────────────────

    private static UUID versionId(UUID templateId, int number) {
        return jdbc.queryForObject("""
                        SELECT id FROM surveys.survey_template_versions
                         WHERE survey_template_id = ? AND version_number = ?
                        """,
                UUID.class,
                templateId,
                number
        );
    }

    private static List<UUID> allTemplateIds() {
        return List.of(templateA, templateB, templateC, templateD,
                templateE, templateF, templateG);
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    private static String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    // ── Снимки для сравнения ────────────────────────────────────────

    private record LegacyCard(
            UUID id,
            String title,
            boolean archived,
            String accessLevel,
            UUID createdByAccountId,
            UUID publishedVersionId
    ) {
    }

    private record CatalogSnapshot(
            UUID id,
            String title,
            String description,
            String category,
            int questions,
            OffsetDateTime updatedAt,
            boolean taken
    ) {
    }

    private record LibrarySnapshot(
            UUID id,
            int publicId,
            String title,
            String description,
            String category,
            String accessLevel,
            String respondentCode,
            int versionNumber,
            int questions,
            boolean favorite
    ) {
    }

    /** Строка прежнего запроса библиотеки вместе с вычисленным в SQL {@code available}. */
    private record LegacyLibraryRow(
            UUID id,
            int publicId,
            String title,
            String description,
            String category,
            String accessLevel,
            String respondentCode,
            int versionNumber,
            int questions,
            boolean favorite,
            boolean available
    ) {
    }
}
