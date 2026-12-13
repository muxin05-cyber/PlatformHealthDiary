package org.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Жизненный цикл редакций: публикация (архив/черновик/роль/вопросы),
 * архив, вилка и копия.
 *
 * Тест без Spring и без БД: {@code JdbcTemplate}, роль и проекции — mock'и;
 * guard настоящий, чтобы проверки владения и уровня доступа шли тем же кодом,
 * что в бою. Приоритет проверок закреплён строками: архив → черновик → роль,
 * поэтому повторная публикация остаётся {@code 409}, а не {@code 403}.
 */
class SurveyPublicationServiceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TEMPLATE = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID VERSION = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID NEW_TEMPLATE = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID NEW_VERSION = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    /** Прежняя (retired) версия, которую возвращают в черновик. */
    private static final UUID SOURCE_VERSION = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
    /** Действующая published-версия, от которой откатываются. */
    private static final UUID PUBLISHED = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ClinicianAccess clinicianAccess = mock(ClinicianAccess.class);
    private final SurveyAccessGuard accessGuard = new SurveyAccessGuard(jdbc, clinicianAccess);
    private final SurveyDefinitionCodec codec = new SurveyDefinitionCodec(new ObjectMapper());
    private final AssignmentService assignmentService = mock(AssignmentService.class);
    private final SurveyProjectionWriter projections = mock(SurveyProjectionWriter.class);

    /** Уведомления: сам текст и дедуп адресатов проверяются отдельным тестом. */
    private final PatientNotificationService notifications = mock(PatientNotificationService.class);

    /** Настоящее хранилище версий: SQL идёт через тот же mock JdbcTemplate. */
    private final SurveyDraftVersionStore versions = new SurveyDraftVersionStore(jdbc);

    private final SurveyPublicationService service = new SurveyPublicationService(
            jdbc,
            codec,
            accessGuard,
            assignmentService,
            projections,
            versions,
            notifications
    );

    // ── Публикация ──────────────────────────────────────────────────

    /** Архивный опрос: 409 и ни одного UPDATE (как в прежнем сервисе). */
    @Test
    void publishArchivedIs409() {
        stubTemplateRow(true, "public");

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.publish(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals(ApiErrors.SURVEY_ARCHIVED_PUBLISH, e.message());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** Публичный опрос без роли кабинета — 403 с прежним текстом, без записи. */
    @Test
    void publishPublicWithoutCabinetRoleIs403() {
        stubTemplateRow(false, "public");
        stubDraft(VERSION);
        when(clinicianAccess.hasCabinetRole(ACCOUNT)).thenReturn(false);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.publish(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals(ApiErrors.SURVEY_PUBLIC_FORBIDDEN, e.message());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** Черновика нет — 409 «Нет черновика для публикации» до проверки роли. */
    @Test
    void publishWithoutDraftIs409() {
        stubTemplateRow(false, "closed");
        stubDraft(null);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.publish(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals("Нет черновика для публикации", e.message());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** Опрос без вопросов не публикуется: 400 и ни одной смены статуса. */
    @Test
    void publishWithoutQuestionsIs400() {
        stubTemplateRow(false, "closed");
        stubDraft(VERSION);
        when(clinicianAccess.hasCabinetRole(ACCOUNT)).thenReturn(false);
        when(jdbc.queryForObject(
                contains("survey_template_questions"),
                eq(Integer.class),
                eq(VERSION)
        )).thenReturn(0);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.publish(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Нельзя опубликовать опрос без вопросов", e.message());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** Успешная публикация: retired прежним, published текущей, карточка — по БД. */
    @Test
    void publishRetiresPreviousVersionAndPublishesDraft() {
        stubTemplateRow(false, "closed");
        stubDraft(VERSION);
        when(clinicianAccess.hasCabinetRole(ACCOUNT)).thenReturn(false);
        when(jdbc.queryForObject(
                contains("survey_template_questions"),
                eq(Integer.class),
                eq(VERSION)
        )).thenReturn(3);
        when(jdbc.queryForObject(
                "SELECT title FROM surveys.survey_templates WHERE id = ?",
                String.class,
                TEMPLATE
        )).thenReturn("Опрос");

        SurveyPublicationService.DraftState state = service.publish(ACCOUNT, TEMPLATE);

        assertEquals(TEMPLATE, state.templateId());
        assertEquals(VERSION, state.versionId());
        assertEquals("Опрос", state.title());
        assertEquals(SurveyPublicationService.STATUS_PUBLISHED, state.status());
        assertNull(state.definition());

        verify(jdbc).update(
                contains("SET status = ?"),
                eq(SurveyPublicationService.STATUS_RETIRED),
                eq(TEMPLATE),
                eq(SurveyPublicationService.STATUS_PUBLISHED),
                eq(VERSION)
        );
        verify(jdbc).update(
                contains("SET status = 'published'"),
                eq(VERSION)
        );
        // Пациент публикует закрытый опрос — назначение самому себе.
        verify(assignmentService).assignOwnSurveyToSelf(ACCOUNT, TEMPLATE);
    }

    // ── Архив: остановка опроса с причиной (v235) ───────────────────

    /** Причина пустая/отсутствует — 400 с текстом контракта, без записей. */
    @Test
    void archiveWithoutReasonIs400() {
        stubOwner(ACCOUNT);

        ApiException missing = assertThrows(
                ApiException.class,
                () -> service.archive(ACCOUNT, TEMPLATE, null)
        );

        assertEquals(HttpStatus.BAD_REQUEST, missing.status());
        assertEquals("Укажите причину удаления (минимум 3 символа)", missing.message());

        ApiException blank = assertThrows(
                ApiException.class,
                () -> service.archive(ACCOUNT, TEMPLATE, "   ")
        );

        assertEquals(HttpStatus.BAD_REQUEST, blank.status());
        assertEquals("Укажите причину удаления (минимум 3 символа)", blank.message());

        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verifyNoInteractions(notifications);
    }

    /** Два символа после trim — тоже 400: минимум три. */
    @Test
    void archiveWithTooShortReasonIs400() {
        stubOwner(ACCOUNT);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.archive(ACCOUNT, TEMPLATE, "  ok  ")
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        assertEquals("Укажите причину удаления (минимум 3 символа)", e.message());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /**
     * Успешная остановка: шаблон архивируется с датой, причиной и автором,
     * активные назначения и их расписания гасятся, открытые прохождения
     * становятся abandoned, пациенты получают уведомление с причиной.
     * Причина обрезается по краям перед записью.
     */
    @Test
    void archiveStopsAssignmentsAbandonsInstancesAndNotifiesPatients() {
        UUID first = UUID.fromString("01234567-0000-0000-0000-000000000001");
        UUID second = UUID.fromString("01234567-0000-0000-0000-000000000002");
        UUID third = UUID.fromString("01234567-0000-0000-0000-000000000003");

        stubOwner(ACCOUNT);
        stubArchiveRow(false, "Дневник тревоги");
        when(jdbc.queryForList(
                contains("SELECT patient_id FROM surveys.survey_assignments"),
                eq(UUID.class),
                eq(TEMPLATE)
        )).thenReturn(List.of(first, second));
        when(jdbc.queryForList(
                contains("SELECT user_id FROM surveys.survey_instances"),
                eq(UUID.class),
                eq(TEMPLATE)
        )).thenReturn(List.of(second, third));

        service.archive(ACCOUNT, TEMPLATE, "  Клинически устарел  ");

        // Причина записана обрезанной, автор и дата — в том же UPDATE.
        verify(jdbc).update(
                contains("archive_reason = ?"),
                eq("Клинически устарел"),
                eq(ACCOUNT),
                eq(TEMPLATE)
        );
        // Расписание гасится раньше назначения — генератор не увидит живое
        // назначение без расписания.
        verify(jdbc).update(
                contains("UPDATE surveys.survey_assignment_schedules"),
                eq(TEMPLATE)
        );
        verify(jdbc).update(
                contains("ended_at = coalesce(ended_at, now())"),
                eq(TEMPLATE)
        );
        // Прохождение останавливается, а не удаляется: completed_at не пишется.
        verify(jdbc).update(
                contains("SET status = 'abandoned'"),
                eq(TEMPLATE)
        );
        // Уведомление несёт название и причину; адресаты — объединение обоих
        // наборов (дедуп — ответственность PatientNotificationService).
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UUID>> recipients = ArgumentCaptor.forClass(List.class);
        verify(notifications).notifySurveyArchived(
                recipients.capture(),
                eq(TEMPLATE),
                eq("Дневник тревоги"),
                eq("Клинически устарел")
        );
        assertEquals(List.of(first, second, second, third), recipients.getValue());
    }

    /** Причина длиннее 500 символов обрезается, а не превращается в 400. */
    @Test
    void archiveTruncatesTooLongReason() {
        stubOwner(ACCOUNT);
        stubArchiveRow(false, "Опрос");

        service.archive(ACCOUNT, TEMPLATE, "я".repeat(600));

        ArgumentCaptor<String> reason = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(
                contains("archive_reason = ?"),
                reason.capture(),
                eq(ACCOUNT),
                eq(TEMPLATE)
        );
        assertEquals(500, reason.getValue().length());
    }

    /**
     * Повторный DELETE уже остановленного опроса — успех без изменений:
     * ни UPDATE, ни новых уведомлений (мобильный клиент может повторить
     * запрос после обрыва сети).
     */
    @Test
    void archiveAlreadyArchivedIsIdempotent() {
        stubOwner(ACCOUNT);
        stubArchiveRow(true, "Опрос");

        service.archive(ACCOUNT, TEMPLATE, "Клинически устарел");

        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verifyNoInteractions(notifications);
    }

    /** Причина проверяется и на повторном удалении: без неё — тот же 400. */
    @Test
    void archiveAlreadyArchivedWithoutReasonIs400() {
        stubOwner(ACCOUNT);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.archive(ACCOUNT, TEMPLATE, "")
        );

        assertEquals(HttpStatus.BAD_REQUEST, e.status());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** Чужой опрос — 403 «Чужой опрос» до проверки причины. */
    @Test
    void archiveForeignSurveyIs403() {
        UUID foreign = UUID.fromString("99999999-9999-9999-9999-999999999999");
        stubOwner(foreign);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.archive(ACCOUNT, TEMPLATE, null)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals(ApiErrors.FOREIGN_SURVEY, e.message());
    }

    /** Нормализация причины: trim, минимум 3 символа, максимум 500. */
    @Test
    void normalizeArchiveReasonTrimsAndValidates() {
        assertEquals("Дорого", SurveyPublicationService.normalizeArchiveReason("  Дорого "));
        assertEquals(500, SurveyPublicationService.normalizeArchiveReason("x".repeat(900)).length());
        assertThrows(
                ApiException.class,
                () -> SurveyPublicationService.normalizeArchiveReason("  a ")
        );
        assertThrows(
                ApiException.class,
                () -> SurveyPublicationService.normalizeArchiveReason(null)
        );
    }

    // ── Вилка ───────────────────────────────────────────────────────

    /** Повторная вилка возвращает открытый черновик и ничего не создаёт. */
    @Test
    void forkReturnsExistingDraftWithoutNewVersion() {
        stubOwner(ACCOUNT);
        stubDraft(VERSION);
        when(jdbc.queryForObject(
                "SELECT title FROM surveys.survey_template_versions WHERE id = ?",
                String.class,
                VERSION
        )).thenReturn("Черновик");

        SurveyPublicationService.DraftState state = service.fork(ACCOUNT, TEMPLATE);

        assertEquals(TEMPLATE, state.templateId());
        assertEquals(VERSION, state.versionId());
        assertEquals("Черновик", state.title());
        assertEquals(SurveyPublicationService.STATUS_DRAFT, state.status());
        assertNull(state.definition());

        verify(jdbc, never()).queryForObject(
                contains("INSERT INTO surveys.survey_template_versions"),
                eq(UUID.class),
                any(Object[].class)
        );
        verifyNoInteractions(projections);
    }

    // ── Копия ───────────────────────────────────────────────────────

    /** Копия: новый шаблон и версия v1, проекции — без повторной проверки картинок. */
    @Test
    void copyCreatesSeparateTemplateAndWritesProjections() {
        stubOwner(ACCOUNT);
        stubCopySource();
        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_templates"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(NEW_TEMPLATE);
        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_template_versions"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(NEW_VERSION);

        SurveyPublicationService.DraftState state = service.copy(ACCOUNT, TEMPLATE);

        assertEquals(NEW_TEMPLATE, state.templateId());
        assertEquals(NEW_VERSION, state.versionId());
        assertEquals("Опрос (Копия)", state.title());
        assertEquals(SurveyPublicationService.STATUS_DRAFT, state.status());
        assertNotNull(state.definition());
        assertEquals("Опрос (Копия)", state.definition().path("meta").path("title").asText());

        verify(projections).writeProjections(eq(NEW_VERSION), eq(ACCOUNT), any(), eq(false));
        // digest определения пересчитывается функцией БД, как и раньше.
        verify(jdbc).queryForObject(
                eq("SELECT surveys.refresh_definition_digest(?)"),
                eq(String.class),
                eq(NEW_VERSION)
        );
    }

    // ── Публикация без изменений (v234) ─────────────────────────────

    /**
     * v234: открытый черновик повторяет опубликованную версию — 409 «Нет
     * изменений…», статусы не меняются и назначений не появляется.
     */
    @Test
    void publishDraftThatRepeatsPublishedIs409() {
        stubTemplateRow(false, "closed");
        stubDraft(VERSION);
        stubPublishedNumber(2);
        stubRepeatsPublished(true);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.publish(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals("Нет изменений для публикации: опрос совпадает с версией 2", e.message());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verifyNoInteractions(assignmentService);
    }

    /** v234: черновика нет, но опрос опубликован — тот же 409 с номером версии. */
    @Test
    void publishWithoutDraftAndWithPublishedVersionIs409() {
        stubTemplateRow(false, "closed");
        stubDraft(null);
        stubPublishedNumber(2);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.publish(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals("Нет изменений для публикации: опрос совпадает с версией 2", e.message());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    // ── Откат на прежнюю версию (v234) ──────────────────────────────

    /**
     * Откат: создаётся НОВЫЙ черновик следующего номера с definition,
     * метаданными и респондентом выбранной версии; проекции пишутся без
     * повторной проверки картинок, digest пересчитывается. Действующая
     * опубликованная версия не меняется.
     */
    @Test
    void restoreCreatesNextDraftFromSelectedVersion() {
        stubOwner(ACCOUNT);
        stubNotArchived(false);
        stubRestoreSource("""
                {"meta":{"title":"Старый опрос"},"questions":[{"id":1,"text":"Вопрос"}]}
                """);
        stubDraft(null);
        stubPublishedVersionRecord(PUBLISHED, 3);

        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_template_versions"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(NEW_VERSION);

        SurveyPublicationService.DraftState state = service.restore(ACCOUNT, TEMPLATE, SOURCE_VERSION);

        assertEquals(TEMPLATE, state.templateId());
        assertEquals(NEW_VERSION, state.versionId());
        assertEquals("Старый опрос", state.title());
        assertEquals(SurveyPublicationService.STATUS_DRAFT, state.status());
        assertEquals("Вопрос",
                state.definition().path("questions").get(0).path("text").asText());

        ArgumentCaptor<ObjectNode> definition = ArgumentCaptor.forClass(ObjectNode.class);
        verify(projections).writeProjections(
                eq(NEW_VERSION), eq(ACCOUNT), definition.capture(), eq(false)
        );
        assertEquals("Вопрос", definition.getValue().path("questions").get(0).path("text").asText());

        // Номер версии — следующий по шаблону, digest пересчитан.
        verify(jdbc).queryForObject(
                contains("coalesce(max(version_number), 0) + 1"),
                eq(UUID.class),
                any(Object[].class)
        );
        verify(jdbc).queryForObject(
                eq("SELECT surveys.refresh_definition_digest(?)"),
                eq(String.class),
                eq(NEW_VERSION)
        );
        // Действующая версия не трогается: откат — это новый черновик.
        verify(jdbc, never()).update(contains("SET status"), any(Object[].class));
    }

    /** Версия из другого шаблона: 404 и ни одной вставки. */
    @Test
    void restoreOfForeignVersionIs404() {
        stubOwner(ACCOUNT);
        stubNotArchived(false);
        stubRestoreSource(null);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.restore(ACCOUNT, TEMPLATE, SOURCE_VERSION)
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Версия не найдена", e.message());
        verify(jdbc, never()).queryForObject(
                contains("INSERT INTO surveys.survey_template_versions"),
                eq(UUID.class),
                any(Object[].class)
        );
    }

    /** Выбранная версия — уже открытый черновик: 409, второй черновик не нужен. */
    @Test
    void restoreOfOpenDraftIs409() {
        stubOwner(ACCOUNT);
        stubNotArchived(false);
        stubRestoreSource("{\"meta\":{\"title\":\"Опрос\"}}");
        stubDraft(SOURCE_VERSION);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.restore(ACCOUNT, TEMPLATE, SOURCE_VERSION)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals("Эта версия уже открыта в черновике", e.message());
    }

    /** Открыт другой черновик: сначала публикация или закрытие — 409. */
    @Test
    void restoreWithAnotherDraftOpenIs409() {
        stubOwner(ACCOUNT);
        stubNotArchived(false);
        stubRestoreSource("{\"meta\":{\"title\":\"Опрос\"}}");
        stubDraft(NEW_VERSION);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.restore(ACCOUNT, TEMPLATE, SOURCE_VERSION)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals("Сначала опубликуйте или закройте текущий черновик", e.message());
    }

    /** Пустое определение старой вилки: 409 с понятным текстом. */
    @Test
    void restoreOfEmptyVersionIs409() {
        stubOwner(ACCOUNT);
        stubNotArchived(false);
        stubRestoreSource("{}");

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.restore(ACCOUNT, TEMPLATE, SOURCE_VERSION)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals("Версия 1 пуста: возвращать нечего. Выберите другую версию", e.message());
    }

    /** Действующая версия: возвращать её в черновик нечего — 409. */
    @Test
    void restoreOfPublishedVersionIs409() {
        stubOwner(ACCOUNT);
        stubNotArchived(false);
        stubRestoreSource("{\"meta\":{\"title\":\"Опрос\"}}");
        stubDraft(null);
        stubPublishedVersionRecord(SOURCE_VERSION, 1);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.restore(ACCOUNT, TEMPLATE, SOURCE_VERSION)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals("Это действующая версия: возвращать нечего", e.message());
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Владелец шаблона: пустой список — шаблона нет. */
    @SuppressWarnings("unchecked")
    private void stubOwner(UUID... owners) {
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<UUID>>any(),
                any()
        )).thenReturn(List.of(owners));
    }

    /**
     * Два запроса одного вида (String, RowMapper, Object...): сначала
     * requireOwnership читает владельца, потом публикация — строку шаблона.
     * Строка шаблона строится настоящим RowMapper'ом сервиса поверх
     * mock-ResultSet: приватный record публикации снаружи не собрать.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubTemplateRow(boolean archived, String accessLevel) {
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<Object>>any(),
                any()
        ))
                .thenReturn((List<Object>) (List<?>) List.of(ACCOUNT))
                .thenAnswer(invocation -> {
                    RowMapper mapper = invocation.getArgument(1);
                    ResultSet resultSet = mock(ResultSet.class);
                    when(resultSet.getBoolean("is_archived")).thenReturn(archived);
                    when(resultSet.getString("access_level")).thenReturn(accessLevel);
                    return (List<Object>) (List<?>) List.of(mapper.mapRow(resultSet, 0));
                });
    }

    /** Открытый черновик: null — черновика нет; иначе Optional с его id. */
    @SuppressWarnings("unchecked")
    private void stubDraft(UUID draftId) {
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<ResultSetExtractor<Object>>any(),
                eq(TEMPLATE)
        )).thenReturn(draftId == null ? Optional.empty() : Optional.of(draftId));
    }

    /** Шаблон не в архиве (откат и публикация читают флаг той же колонкой). */
    private void stubNotArchived(boolean archived) {
        when(jdbc.queryForObject(
                "SELECT is_archived FROM surveys.survey_templates WHERE id = ?",
                Boolean.class,
                TEMPLATE
        )).thenReturn(archived);
    }

    /** Строка архивации: флаг архива и название опроса для уведомления. */
    private void stubArchiveRow(boolean archived, String title) {
        stubNotArchived(archived);

        if (!archived) {
            when(jdbc.queryForObject(
                    "SELECT title FROM surveys.survey_templates WHERE id = ?",
                    String.class,
                    TEMPLATE
            )).thenReturn(title);
        }
    }

    /**
     * Выбранная для отката версия. {@code definition == null} — строки нет
     * (версия чужого шаблона → 404). Строку собирает настоящий RowMapper
     * сервиса: record восстановления приватный.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubRestoreSource(String definition) {
        when(jdbc.query(
                contains("WHERE v.id = ? AND v.survey_template_id = ?"),
                ArgumentMatchers.<RowMapper<Object>>any(),
                eq(SOURCE_VERSION),
                eq(TEMPLATE)
        )).thenAnswer(invocation -> {
            if (definition == null) {
                return List.of();
            }
            RowMapper mapper = invocation.getArgument(1);
            ResultSet resultSet = mock(ResultSet.class);
            when(resultSet.getInt("version_number")).thenReturn(1);
            when(resultSet.getString("title")).thenReturn("Старый опрос");
            when(resultSet.getString("description")).thenReturn("Описание");
            when(resultSet.getString("category_code")).thenReturn("other");
            when(resultSet.getString("category_label")).thenReturn("Другое");
            when(resultSet.getString("instruction")).thenReturn(null);
            when(resultSet.getString("respondent_code")).thenReturn("patient");
            when(resultSet.getString("definition")).thenReturn(definition);
            return (List<Object>) (List<?>) List.of(mapper.mapRow(resultSet, 0));
        });
    }

    /** Действующая опубликованная версия: record хранилища публичный. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubPublishedVersionRecord(UUID versionId, int versionNumber) {
        when(jdbc.query(
                contains("SELECT id, version_number, title"),
                ArgumentMatchers.<RowMapper<Object>>any(),
                eq(TEMPLATE)
        )).thenReturn((List<Object>) (List<?>) List.of(
                new SurveyDraftVersionStore.PublishedVersion(versionId, versionNumber, "Опрос")));
    }

    /** Номер действующей опубликованной версии (публикация называет его в 409). */
    private void stubPublishedNumber(int number) {
        when(jdbc.queryForList(
                contains("SELECT version_number"),
                eq(Integer.class),
                eq(TEMPLATE)
        )).thenReturn(List.of(number));
    }

    /** Совпадает ли определение черновика с опубликованным (SQL jsonb). */
    private void stubRepeatsPublished(boolean repeats) {
        when(jdbc.queryForObject(
                contains("IS NOT DISTINCT FROM p.definition"),
                eq(Boolean.class),
                eq(VERSION)
        )).thenReturn(repeats);
    }

    /** Источник копии: поля шаблона + definition текущей редакции. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubCopySource() {        when(jdbc.query(
                contains("JOIN LATERAL"),
                ArgumentMatchers.<RowMapper<Object>>any(),
                eq(TEMPLATE)
        )).thenAnswer(invocation -> {
            RowMapper mapper = invocation.getArgument(1);
            ResultSet resultSet = mock(ResultSet.class);
            when(resultSet.getString("title")).thenReturn("Опрос");
            when(resultSet.getString("description")).thenReturn("Описание");
            when(resultSet.getString("category_code")).thenReturn("other");
            when(resultSet.getString("category_label")).thenReturn("Другое");
            when(resultSet.getString("icon")).thenReturn(null);
            when(resultSet.getString("instruction")).thenReturn(null);
            when(resultSet.getString("access_level")).thenReturn("closed");
            when(resultSet.getString("respondent_code")).thenReturn("patient");
            when(resultSet.getString("assignment_policy")).thenReturn("all");
            when(resultSet.getArray("tags")).thenReturn(null);
            when(resultSet.getString("definition"))
                    .thenReturn("{\"meta\":{\"title\":\"Опрос\"},\"questions\":[]}");
            return (List<Object>) (List<?>) List.of(mapper.mapRow(resultSet, 0));
        });
    }
}
