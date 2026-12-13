package org.backend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.backend.dto.SurveyDraftSummaryDto;
import org.backend.exception.ApiException;
import org.backend.repository.SurveyCardRepository;
import org.backend.time.ScheduleTime;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
 * Фасад конструктора: запреты (архивный опрос нельзя править, «свой вариант»
 * расписания нельзя публиковать) и делегирование компонентам после распила
 * сервиса ({@code docs/backend-refactor-plan.md}, §2.8).
 *
 * Часть тестов идёт через настоящие компоненты (guard, версии, проекции,
 * публикация) с mock-{@code JdbcTemplate} — так проверяется прежнее поведение.
 * Вторая часть — через mock-компоненты: проверяется именно то, что фасад
 * передаёт работу валидатору, писателю проекций и сервису публикации, а сам
 * собирает карточку ответа. Тест без Spring и без БД.
 */
class ConstructorSurveyServiceTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID TEMPLATE = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID VERSION = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID DRAFT = UUID.fromString("66666666-6666-6666-6666-666666666666");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ClinicianAccess clinicianAccess = mock(ClinicianAccess.class);

    /** Настоящий guard: владение и роль проверяются тем же кодом, что в бою. */
    private final SurveyAccessGuard accessGuard = new SurveyAccessGuard(jdbc, clinicianAccess);

    private final ObjectMapper mapper = new ObjectMapper();
    private final SurveyDefinitionCodec codec = new SurveyDefinitionCodec(mapper);
    private final SurveyPayloadValidator validator = new SurveyPayloadValidator(codec);
    private final SurveyMediaService media = new SurveyMediaService(jdbc, codec, "./media");
    private final SurveyProjectionWriter writer = new SurveyProjectionWriter(jdbc, codec, media);
    private final SurveyDraftVersionStore versions = new SurveyDraftVersionStore(jdbc);

    /** Настоящий AssignmentService: публикация проверяет расписание его правилом. */
    private final AssignmentService assignmentService = new AssignmentService(
            jdbc,
            new ObjectMapper(),
            mock(PatientResolver.class),
            accessGuard,
            mock(SurveyInstanceGenerator.class),
            new ScheduleTime(ScheduleTime.DEFAULT_TIMEZONE, Clock.systemUTC()),
            mock(ClinicianSurveyGrants.class),
            mock(SurveyCardRepository.class),
            mock(ClinicianHistoryService.class),
            mock(ClinicianPatientLinks.class)
    );

    private final SurveyPublicationService publication = new SurveyPublicationService(
            jdbc,
            codec,
            accessGuard,
            assignmentService,
            writer,
            versions,
            mock(PatientNotificationService.class)
    );

    private final ConstructorSurveyService service = new ConstructorSurveyService(
            jdbc,
            codec,
            validator,
            writer,
            versions,
            publication,
            accessGuard
    );

    /*
     * Второй фасад — с mock-компонентами: им проверяется делегирование.
     * JdbcTemplate общий: фасад по-прежнему сам пишет шаблон/версию и читает
     * карточку, а работа с definition/проекциями/статусами ушла в компоненты.
     */
    private final SurveyPayloadValidator validatorMock = mock(SurveyPayloadValidator.class);
    private final SurveyProjectionWriter writerMock = mock(SurveyProjectionWriter.class);
    private final SurveyDraftVersionStore versionsMock = mock(SurveyDraftVersionStore.class);
    private final SurveyPublicationService publicationMock = mock(SurveyPublicationService.class);

    private final ConstructorSurveyService delegating = new ConstructorSurveyService(
            jdbc,
            codec,
            validatorMock,
            writerMock,
            versionsMock,
            publicationMock,
            accessGuard
    );

    // ── Сохранение без изменений (v234) ─────────────────────────────

    /**
     * v234: PUT с тем же definition, что у опубликованной версии, не создаёт
     * версию. Ни одного UPDATE шаблона/версии, ни INSERT — только чтения;
     * в ответе {@code unchanged = true}, статус published, hasDraft = false,
     * номер версии — действующей.
     */
    @Test
    void saveDraftWithoutChangesKeepsPublishedVersion() {
        stubOwner();
        stubNotArchived();
        stubPublishedVersion(VERSION, 1);
        stubSameDefinition(true);
        stubDraft(null);

        SurveyDraftSummaryDto expected = summaryDto(
                SurveyPublicationService.STATUS_PUBLISHED, 1, 1, true, false
        );
        stubSummary(expected, VERSION);

        SurveyDraftSummaryDto result = service.saveDraft(ACCOUNT, TEMPLATE, payload());

        assertEquals(expected, result);
        assertTrue(result.unchanged());
        assertEquals(SurveyPublicationService.STATUS_PUBLISHED, result.status());
        assertEquals(1, result.versionNumber());
        assertFalse(result.hasDraft());

        // Ни одной записи: номера версий не растут, updated_at не меняется.
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(jdbc, never()).queryForObject(
                contains("INSERT INTO surveys.survey_template_versions"),
                eq(UUID.class),
                any(Object[].class)
        );
        verify(jdbc, never()).queryForObject(
                eq("SELECT surveys.refresh_definition_digest(?)"),
                eq(String.class),
                any()
        );
    }

    /**
     * v234: открытый черновик, повторяющий опубликованную версию, удаляется
     * вместе с проекциями — иначе карточка показывала бы «готовится v2», а
     * публикация отвечала бы 409 «Нет изменений».
     */
    @Test
    void saveDraftWithoutChangesRemovesIdenticalDraft() {
        stubOwner();
        stubNotArchived();
        stubPublishedVersion(VERSION, 1);
        stubSameDefinition(true);
        stubDraft(DRAFT);
        when(jdbc.queryForObject(
                contains("survey_instances"),
                eq(Integer.class),
                any(Object[].class)
        )).thenReturn(0);

        stubSummary(summaryDto(SurveyPublicationService.STATUS_PUBLISHED, 1, 1, true, false), VERSION);

        SurveyDraftSummaryDto result = service.saveDraft(ACCOUNT, TEMPLATE, payload());

        assertTrue(result.unchanged());
        assertFalse(result.hasDraft());

        // Проекции удаляются первыми (варианты → вопросы → разделы), затем строка версии.
        verify(jdbc).update(contains("DELETE FROM surveys.survey_question_options"), eq(DRAFT));
        verify(jdbc).update(
                contains("DELETE FROM surveys.survey_template_versions"),
                eq(DRAFT)
        );
        // Шаблон и версия не перезаписываются: «без изменений» — это не сохранение.
        verify(jdbc, never()).update(contains("UPDATE surveys.survey_templates"), any(Object[].class));
        verify(jdbc, never()).update(contains("UPDATE surveys.survey_template_versions"), any(Object[].class));
    }

    /**
     * v234: если на идентичный черновик уже ссылаются прохождения, строка
     * остаётся (ON DELETE RESTRICT), но карточка всё равно показывает
     * «изменений нет»: hasDraft = false в ответе.
     */
    @Test
    void identicalDraftWithReferencesStaysButCardSaysNoChanges() {
        stubOwner();
        stubNotArchived();
        stubPublishedVersion(VERSION, 1);
        stubSameDefinition(true);
        stubDraft(DRAFT);
        when(jdbc.queryForObject(
                contains("survey_instances"),
                eq(Integer.class),
                any(Object[].class)
        )).thenReturn(1);

        SurveyDraftSummaryDto expected = summaryDto(
                SurveyPublicationService.STATUS_PUBLISHED, 1, 1, true, false
        );
        stubSummary(expected, VERSION);

        SurveyDraftSummaryDto result = service.saveDraft(ACCOUNT, TEMPLATE, payload());

        assertEquals(expected, result);
        verify(jdbc, never()).update(
                contains("DELETE FROM surveys.survey_template_versions"),
                any(Object[].class)
        );
    }

    /**
     * v234: изменённое определение идёт прежним путём — черновик следующего
     * номера, проекции и digest. Проверяется на фасаде с mock-компонентами,
     * чтобы видеть сами вызовы.
     */
    @Test
    void changedDefinitionStillCreatesDraftVersion() {
        stubOwner();
        stubNotArchived();

        when(versionsMock.createNextDraftVersion(any(), any(), any(), any())).thenReturn(DRAFT);
        stubSummary(summaryDto(SurveyPublicationService.STATUS_DRAFT, 1, 1, false, true), DRAFT);

        SurveyDraftSummaryDto result = delegating.saveDraft(ACCOUNT, TEMPLATE, payload());

        assertFalse(result.unchanged());
        verify(versionsMock).createNextDraftVersion(eq(TEMPLATE), eq(ACCOUNT), eq("Опрос"), any());
        verify(writerMock).clearProjections(DRAFT);
        verify(writerMock).writeProjections(eq(DRAFT), eq(ACCOUNT), any(ObjectNode.class), eq(true));
        verify(versionsMock).refreshDigest(DRAFT);
    }

    // ── Запреты (поведение как до распила) ──────────────────────────

    /** Архивный опрос: сохранение черновика — 409 и ни одного UPDATE. */
    @Test
    void saveDraftOfArchivedSurveyIs409() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<UUID>>any(), any()))
                .thenReturn(List.of(ACCOUNT));
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(TEMPLATE)))
                .thenReturn(true);

        ObjectNode payload = new ObjectMapper().createObjectNode();
        payload.putObject("meta").put("title", "Опрос");

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.saveDraft(ACCOUNT, TEMPLATE, payload)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals("Опрос в архиве: редактирование недоступно", e.message());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** Публикация опроса с meta.schedule.mode=custom — 409 до смены статусов. */
    @Test
    void publishWithCustomScheduleModeIs409() throws Exception {
        stubRowMapperQueries();

        when(jdbc.query(anyString(), ArgumentMatchers.<ResultSetExtractor<Object>>any(), eq(TEMPLATE)))
                .thenReturn(Optional.of(VERSION));
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<ResultSetExtractor<Object>>any(),
                eq(VERSION)
        )).thenReturn("""
                {"meta":{"schedule":{"mode":"custom","custom":"как сказал врач"}}}
                """);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(1);

        ApiException e = assertThrows(
                ApiException.class,
                () -> service.publish(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.CONFLICT, e.status());
        assertEquals(AssignmentService.UNSUPPORTED_MODE_MESSAGE, e.message());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    // ── Делегирование компонентам ───────────────────────────────────

    /** createDraft: валидатор → проекции → digest; карточку собирает фасад. */
    @Test
    void createDraftDelegatesValidationProjectionsAndDigest() {
        ObjectNode payload = new ObjectMapper().createObjectNode();
        payload.putObject("meta").put("title", "Опрос");

        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_templates"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(TEMPLATE);
        when(jdbc.queryForObject(
                contains("INSERT INTO surveys.survey_template_versions"),
                eq(UUID.class),
                any(Object[].class)
        )).thenReturn(VERSION);

        SurveyDraftSummaryDto expected = summaryDto("draft", 0, 0);
        stubSummary(expected);

        SurveyDraftSummaryDto result = delegating.createDraft(ACCOUNT, payload);

        assertEquals(expected, result);
        verify(validatorMock).validatePayload(any(ObjectNode.class));
        verify(writerMock).writeProjections(eq(VERSION), eq(ACCOUNT), any(ObjectNode.class), eq(true));
        verify(versionsMock).refreshDigest(VERSION);
        verifyNoInteractions(publicationMock);
    }

    /** publish: решение и запись — в сервисе публикации, карточка — в фасаде. */
    @Test
    void publishDelegatesToPublicationAndBuildsSummary() {
        SurveyPublicationService.DraftState state = new SurveyPublicationService.DraftState(
                TEMPLATE, VERSION, "Опрос", SurveyPublicationService.STATUS_PUBLISHED, null
        );
        when(publicationMock.publish(ACCOUNT, TEMPLATE)).thenReturn(state);
        when(jdbc.queryForObject(
                contains("survey_template_questions"),
                eq(Integer.class),
                eq(VERSION)
        )).thenReturn(4);
        when(jdbc.queryForObject(
                contains("surveys.survey_sections"),
                eq(Integer.class),
                eq(VERSION)
        )).thenReturn(2);

        SurveyDraftSummaryDto expected = summaryDto("published", 4, 2);
        stubSummary(expected);

        SurveyDraftSummaryDto result = delegating.publish(ACCOUNT, TEMPLATE);

        assertEquals(expected, result);
        verify(publicationMock).publish(ACCOUNT, TEMPLATE);
    }

    /** fork: definition приходит из вилки, повторно в БД не считается. */
    @Test
    void forkDelegatesAndUsesDefinitionForCounts() {
        ObjectNode definition = mapper.createObjectNode();
        definition.putObject("meta").put("title", "Черновик");
        definition.putArray("questions").addObject().put("text", "Вопрос");

        SurveyPublicationService.DraftState state = new SurveyPublicationService.DraftState(
                TEMPLATE, VERSION, "Черновик", SurveyPublicationService.STATUS_DRAFT, definition
        );
        when(publicationMock.fork(ACCOUNT, TEMPLATE)).thenReturn(state);

        SurveyDraftSummaryDto expected = summaryDto("draft", 1, 0);
        stubSummary(expected);

        SurveyDraftSummaryDto result = delegating.fork(ACCOUNT, TEMPLATE);

        assertEquals(expected, result);
        verify(publicationMock).fork(ACCOUNT, TEMPLATE);
        // Даже с definition фасад не спрашивает количество вопросов у БД.
        verify(jdbc, never()).queryForObject(
                contains("survey_template_questions"),
                eq(Integer.class),
                any()
        );
    }

    /** archive — только делегат: сама запись живёт в сервисе публикации. */
    @Test
    void archiveDelegatesToPublication() {
        delegating.archive(ACCOUNT, TEMPLATE, "Нет времени на этот опрос");

        verify(publicationMock).archive(ACCOUNT, TEMPLATE, "Нет времени на этот опрос");
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Карточка: форма ответа клиенту — ответственность фасада. */
    private static SurveyDraftSummaryDto summaryDto(String status, int questions, int sections) {
        return summaryDto(status, questions, sections, false, false);
    }

    /** Карточка с признаком «без изменений» (v234) и состоянием черновика. */
    private static SurveyDraftSummaryDto summaryDto(String status, int questions, int sections,
                                                    boolean unchanged, boolean hasDraft) {
        return new SurveyDraftSummaryDto(
                TEMPLATE,
                VERSION,
                1,
                "Опрос",
                status,
                questions,
                sections,
                OffsetDateTime.parse("2026-10-25T09:00:00Z"),
                hasDraft,
                null,
                "closed",
                123456,
                unchanged
        );
    }

    /** Главный запрос карточки: строку собирать не нужно, DTO уже готов. */
    private void stubSummary(SurveyDraftSummaryDto dto) {
        stubSummary(dto, VERSION);
    }

    /** То же для карточки другой версии: запрос идёт с её id. */
    private void stubSummary(SurveyDraftSummaryDto dto, UUID versionId) {
        when(jdbc.queryForObject(
                contains("FROM surveys.survey_templates t"),
                ArgumentMatchers.<RowMapper<SurveyDraftSummaryDto>>any(),
                eq(versionId),
                eq(TEMPLATE)
        )).thenReturn(dto);
    }

    /** Владение: guard читает created_by_account_id и видит владельца. */
    private void stubOwner() {
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<UUID>>any(), any()))
                .thenReturn(List.of(ACCOUNT));
    }

    /** Шаблон не в архиве: сохранение и откат проходят дальше. */
    private void stubNotArchived() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq(TEMPLATE))).thenReturn(false);
    }

    /**
     * Действующая опубликованная версия. Строку собираем как обычный
     * RowMapper — record хранилища публичный, поэтому её видно снаружи.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubPublishedVersion(UUID versionId, int versionNumber) {
        when(jdbc.query(
                contains("SELECT id, version_number, title"),
                ArgumentMatchers.<RowMapper<Object>>any(),
                eq(TEMPLATE)
        )).thenReturn((List<Object>) (List<?>) List.of(
                new SurveyDraftVersionStore.PublishedVersion(versionId, versionNumber, "Опрос")));
    }

    /** Совпадает ли присланное определение с опубликованной версией (SQL jsonb). */
    private void stubSameDefinition(boolean same) {
        when(jdbc.queryForObject(
                contains("definition = ?::jsonb"),
                eq(Boolean.class),
                any(String.class),
                eq(VERSION)
        )).thenReturn(same);
    }

    /** Открытый черновик: {@code null} — черновика нет. */
    @SuppressWarnings("unchecked")
    private void stubDraft(UUID draftId) {
        when(jdbc.query(
                contains("status = 'draft'"),
                ArgumentMatchers.<ResultSetExtractor<Object>>any(),
                eq(TEMPLATE)
        )).thenReturn(draftId == null ? Optional.empty() : Optional.of(draftId));
    }

    /** Payload конструктора: один вопрос, чтобы карточка считала questions = 1. */
    private static ObjectNode payload() {
        ObjectNode survey = new ObjectMapper().createObjectNode();
        survey.putObject("meta").put("title", "Опрос");
        survey.putArray("questions").addObject().put("text", "Вопрос");
        return survey;
    }

    /**
     * Два запроса одного вида (String, RowMapper, Object...): сначала
     * requireOwnership читает владельца, потом публикация — строку шаблона.
     * Строка шаблона строится настоящим RowMapper'ом сервиса поверх
     * mock-ResultSet: приватный record публикации снаружи не собрать.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubRowMapperQueries() {
        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<Object>>any(),
                any()
        ))
                .thenReturn((List<Object>) (List<?>) List.of(ACCOUNT))
                .thenAnswer(invocation -> {
                    RowMapper mapper = invocation.getArgument(1);
                    return (List<Object>) (List<?>) List.of(mapper.mapRow(resultSetOfTemplate(), 0));
                });
    }

    private static ResultSet resultSetOfTemplate() throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getBoolean("is_archived")).thenReturn(false);
        when(resultSet.getString("access_level")).thenReturn("closed");
        return resultSet;
    }
}
