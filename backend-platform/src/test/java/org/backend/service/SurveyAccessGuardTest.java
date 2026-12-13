package org.backend.service;

import org.backend.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Единая точка политик доступа: владение шаблоном, роли кабинета и уровень
 * доступа, который пишется в шаблон при создании/сохранении/копировании.
 *
 * Тест без Spring и без БД: JdbcTemplate — mock, {@link ClinicianAccess}
 * настоящий (он читает только {@code users.account_roles} тем же mock'ом).
 * Проверяются именно те коды и тексты, которые видит клиент: их нельзя
 * менять при рефакторинге, поэтому они закреплены здесь строками, а не
 * «содержит слово».
 */
class SurveyAccessGuardTest {

    private static final UUID ACCOUNT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID TEMPLATE = UUID.fromString("33333333-3333-3333-3333-333333333333");
    private static final UUID DOCUMENT = UUID.fromString("44444444-4444-4444-4444-444444444444");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    /** Настоящий ClinicianAccess: guard проверяет роль через него, а не дублирует SQL. */
    private final SurveyAccessGuard guard = new SurveyAccessGuard(jdbc, new ClinicianAccess(jdbc));

    // ── Владение шаблоном: 403-семантика конструктора ───────────────

    @Test
    void ownerPassesOwnershipCheck() {
        stubOwners(ACCOUNT);

        assertDoesNotThrow(() -> guard.requireSurveyOwner(ACCOUNT, TEMPLATE));
    }

    @Test
    void missingTemplateIs404WithOwnText() {
        stubOwners();

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireSurveyOwner(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Опрос не найден", e.message());
    }

    /** Владелец обнулён (автор удалён) — 403, а не «любой может править». */
    @Test
    void ownerlessTemplateIs403WithNoOwnerText() {
        stubOwners((UUID) null);

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireSurveyOwner(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals(
                "У опроса нет владельца: редактирование и выдача доступны только через администратора",
                e.message()
        );
    }

    @Test
    void foreignTemplateIs403WithOwnText() {
        stubOwners(OTHER);

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireSurveyOwner(ACCOUNT, TEMPLATE)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals("Чужой опрос", e.message());
    }

    // ── Владение шаблоном: 404-семантика слоя базы знаний ──────────

    @Test
    void kbLayerSeesForeignSurveyAsNotFound() {
        stubOwners(OTHER);

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireSurveyOwnerOrNotFound(ACCOUNT, TEMPLATE, "Документ не найден")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Документ не найден", e.message());
    }

    @Test
    void kbLayerSeesOwnerlessSurveyAsNotFound() {
        stubOwners((UUID) null);

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireSurveyOwnerOrNotFound(ACCOUNT, TEMPLATE, "Документ не найден")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Документ не найден", e.message());
    }

    @Test
    void kbLayerSeesMissingSurveyAsNotFound() {
        stubOwners();

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireSurveyOwnerOrNotFound(ACCOUNT, TEMPLATE, "Документ не найден")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Документ не найден", e.message());
    }

    @Test
    void kbLayerAllowsOwner() {
        stubOwners(ACCOUNT);

        assertDoesNotThrow(() -> guard.requireSurveyOwnerOrNotFound(ACCOUNT, TEMPLATE, "Документ не найден"));
    }

    // ── Документ + владелец одним JOIN (§2.8) ──────────────────────

    @Test
    void documentOwnerCheckReturnsDocumentAndStorageKey() {
        stubDocument(ACCOUNT, "abc.pdf");

        SurveyAccessGuard.KbDocumentOwner document = guard.requireDocumentOwnerOrNotFound(
                ACCOUNT, DOCUMENT, "Документ не найден");

        assertEquals(DOCUMENT, document.documentId());
        assertEquals(ACCOUNT, document.ownerAccountId());
        assertEquals("abc.pdf", document.storageKey());
    }

    @Test
    void foreignDocumentIs404WithKbText() {
        stubDocument(OTHER, "abc.pdf");

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireDocumentOwnerOrNotFound(ACCOUNT, DOCUMENT, "Документ не найден")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Документ не найден", e.message());
    }

    @Test
    void ownerlessDocumentIs404WithKbText() {
        stubDocument(null, "abc.pdf");

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireDocumentOwnerOrNotFound(ACCOUNT, DOCUMENT, "Документ не найден")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Документ не найден", e.message());
    }

    @Test
    void missingDocumentIs404WithKbText() {
        stubMissingDocument();

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireDocumentOwnerOrNotFound(ACCOUNT, DOCUMENT, "Документ не найден")
        );

        assertEquals(HttpStatus.NOT_FOUND, e.status());
        assertEquals("Документ не найден", e.message());
    }

    // ── Свой аккаунт ───────────────────────────────────────────────

    @Test
    void sameAccountPasses() {
        assertDoesNotThrow(() -> guard.requireSameAccount(ACCOUNT, ACCOUNT));
    }

    @Test
    void foreignAccountIs403WithOwnText() {
        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireSameAccount(ACCOUNT, OTHER)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals("Чужой аккаунт", e.message());
    }

    /** Легаси-параметр {@code userId} не обязателен: {@code null} — не ошибка. */
    @Test
    void missingRequestedAccountIsAllowed() {
        assertDoesNotThrow(() -> guard.requireSameAccount(ACCOUNT, null));
    }

    /** Ни токена, ни параметра — тоже пропуск: проверять нечего. */
    @Test
    void bothNullsAreAllowed() {
        assertDoesNotThrow(() -> guard.requireSameAccount(null, null));
    }

    // ── Роли кабинета ───────────────────────────────────────────────

    @Test
    void accountWithoutCabinetRoleIs403WithRoleText() {
        stubRoleCount(0);

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireCabinetRole(ACCOUNT)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals("Нет доступа: у аккаунта нет роли врача", e.message());
    }

    @Test
    void accountWithCabinetRolePasses() {
        stubRoleCount(1);

        assertDoesNotThrow(() -> guard.requireCabinetRole(ACCOUNT));
    }

    /** Роль clinician не даёт прав администратора: отказ — свой текст. */
    @Test
    void accountWithoutAdminRoleIs403WithAdminText() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any()))
                .thenReturn(0);

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.requireAdmin(ACCOUNT)
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals(
                "Нет доступа: подтверждать права на документы может только администратор",
                e.message()
        );
    }

    @Test
    void accountWithAdminRolePasses() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any()))
                .thenReturn(1);

        assertDoesNotThrow(() -> guard.requireAdmin(ACCOUNT));
    }

    // ── Уровень доступа при записи ──────────────────────────────────

    /** Закрытый опрос пациенту доступен: роль кабинета не нужна. */
    @Test
    void closedLevelNeedsNoCabinetRole() {
        assertEquals("closed", guard.accessLevelForSave(ACCOUNT, "closed"));
    }

    /** Незаданный уровень — безопасный дефолт closed, а не «всем». */
    @Test
    void missingLevelDefaultsToClosed() {
        assertEquals("closed", guard.accessLevelForSave(ACCOUNT, null));
        assertEquals("closed", guard.accessLevelForSave(ACCOUNT, "  "));
    }

    /** Legacy «all» был каталогом: становится public и требует роль кабинета. */
    @Test
    void legacyAllBecomesPublicAndRequiresCabinetRole() {
        stubRoleCount(0);

        ApiException e = assertThrows(
                ApiException.class,
                () -> guard.accessLevelForSave(ACCOUNT, "all")
        );

        assertEquals(HttpStatus.FORBIDDEN, e.status());
        assertEquals(
                "Опрос с доступом «Публичный» может создавать и публиковать только врач. "
                        + "Выберите «Закрытый» — такой опрос доступен вам и тем, кому вы дадите код",
                e.message()
        );
    }

    /** Публичный опрос врачу разрешён и записывается как public. */
    @Test
    void publicLevelIsAllowedForCabinet() {
        stubRoleCount(1);

        assertEquals("public", guard.accessLevelForSave(ACCOUNT, "public"));
    }

    /** Остальные legacy-коды и мусор нормализуются в closed. */
    @Test
    void legacyAndUnknownLevelsBecomeClosed() {
        assertEquals("closed", guard.accessLevelForSave(ACCOUNT, "organization"));
        assertEquals("closed", guard.accessLevelForSave(ACCOUNT, "groups"));
        assertEquals("closed", guard.accessLevelForSave(ACCOUNT, "surprise"));
    }

    // ── Вспомогательное ─────────────────────────────────────────────

    /** Владелец шаблона: без аргументов — шаблона нет, {@code null} — «ничей». */
    @SuppressWarnings("unchecked")
    private void stubOwners(UUID... owners) {
        List<UUID> rows = owners.length == 0
                ? List.of()
                : Arrays.asList(owners);

        when(jdbc.query(
                anyString(),
                ArgumentMatchers.<RowMapper<UUID>>any(),
                any()
        )).thenReturn(rows);
    }

    private void stubRoleCount(int count) {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any()))
                .thenReturn(count);
    }

    /** Документ и владелец одним JOIN-запросом: {@code null} — владелец обнулён. */
    @SuppressWarnings("unchecked")
    private void stubDocument(UUID owner, String storageKey) {
        when(jdbc.query(
                contains("FROM helper.kb_documents d"),
                ArgumentMatchers.<RowMapper<SurveyAccessGuard.KbDocumentOwner>>any(),
                any()
        )).thenReturn(List.of(new SurveyAccessGuard.KbDocumentOwner(DOCUMENT, owner, storageKey)));
    }

    /** Документа нет: JOIN не вернул строк (чужой документ неотличим от несуществующего). */
    @SuppressWarnings("unchecked")
    private void stubMissingDocument() {
        when(jdbc.query(
                contains("FROM helper.kb_documents d"),
                ArgumentMatchers.<RowMapper<SurveyAccessGuard.KbDocumentOwner>>any(),
                any()
        )).thenReturn(List.of());
    }
}
