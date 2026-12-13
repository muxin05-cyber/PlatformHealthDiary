package org.backend.service;

import org.backend.dto.ClinicianLibrarySurveyDto;
import org.backend.exception.ApiErrors;
import org.backend.exception.ApiException;
import org.backend.model.SurveyAccessRules;
import org.backend.model.enums.AccessLevel;
import org.backend.repository.SurveyCard;
import org.backend.repository.SurveyCardRepository;
import org.backend.time.ScheduleTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Библиотека врача: доступные опросы, поиск, избранное и ввод кода доступа
 * (v176).
 *
 * Что доступно врачу — одна таблица правил ({@link SurveyAccessRules}):
 * публичные опросы видят все врачи, закрытые — создатель и врач, введший
 * код (`clinician_survey_grants`). Тот же список используется панелью
 * «Назначить» и «Избранное»: избранное — подмножество доступного, хранится
 * на сервере per account, чтобы список переживал переустановку приложения.
 *
 * Карточка опроса (шаблон + последняя published-версия + число вопросов)
 * приходит из {@link SurveyCardRepository}: прежний запрос
 * {@code AVAILABLE} с JOIN LATERAL больше не дублируется в сервисе, а
 * условие доступности перенесено в WHERE репозитория без изменения выдачи.
 *
 * Ключевая механика — {@link #redeemCode}: врач вводит код закрытого опроса
 * один раз и получает постоянный доступ. Код при этом **не расходуется**
 * ({@code used_count} не растёт), в отличие от пациентского
 * {@link AssignmentService#redeem}. Поэтому лимит {@code max_uses} для
 * врача не проверяется: код — постоянный ключ владельца, а лимит
 * ограничивает число пациентов, а не врачей. Активность и срок действия
 * кода проверяются.
 */
@Service
public class ClinicianSurveyLibraryService {

    private static final Logger log = LoggerFactory.getLogger(ClinicianSurveyLibraryService.class);

    /** Сколько опросов отдаём в поиске/библиотеке. */
    private static final int RESULT_LIMIT = 100;

    /** Опрос недоступен врачу (закрытый без grant и не свой). */
    static final String NOT_AVAILABLE =
            "Опрос недоступен: это закрытый опрос другого автора. "
                    + "Введите код доступа, чтобы получить к нему доступ";

    private final JdbcTemplate jdbc;
    private final SurveyAccessGuard accessGuard;
    private final ClinicianSurveyGrants grants;
    private final SurveyAuthorResolver authors;
    private final ScheduleTime scheduleTime;
    private final SurveyCardRepository surveyCards;

    public ClinicianSurveyLibraryService(
            JdbcTemplate jdbc,
            SurveyAccessGuard accessGuard,
            ClinicianSurveyGrants grants,
            SurveyAuthorResolver authors,
            ScheduleTime scheduleTime,
            SurveyCardRepository surveyCards
    ) {
        this.jdbc = jdbc;
        this.accessGuard = accessGuard;
        this.grants = grants;
        this.authors = authors;
        this.scheduleTime = scheduleTime;
        this.surveyCards = surveyCards;
    }

    // ── Библиотека и поиск ──────────────────────────────────────────

    /** Все доступные врачу опубликованные опросы (без строки поиска). */
    @Transactional(readOnly = true)
    public List<ClinicianLibrarySurveyDto> available(UUID accountId) {
        accessGuard.requireCabinetRole(accountId);
        return search(accountId, null);
    }

    /**
     * Поиск по доступным опросам: название, имя автора, точный публичный ID.
     * Публичный ID — удобный способ быстро найти свой/публичный опрос.
     */
    @Transactional(readOnly = true)
    public List<ClinicianLibrarySurveyDto> search(UUID accountId, String query) {
        accessGuard.requireCabinetRole(accountId);

        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);

        /*
         * Доступность (публичный OR создатель OR grant) считает SQL
         * репозитория — ровно тем же условием, что раньше стояло в
         * SELECT/Java-фильтре. Порядок строк — прежний (updated_at DESC, title).
         */
        List<SurveyCard> rows = surveyCards.findAvailableForClinician(accountId);

        Set<UUID> favorites = surveyCards.findFavoriteTemplateIds(
                accountId,
                rows.stream().map(SurveyCard::templateId).toList()
        );

        Map<UUID, String> names = authors.displayNames(rows.stream()
                .map(SurveyCard::createdByAccountId)
                .toList());

        List<ClinicianLibrarySurveyDto> result = new ArrayList<>();

        for (SurveyCard row : rows) {
            String authorName = names.getOrDefault(
                    row.createdByAccountId(),
                    SurveyAuthorResolver.FALLBACK
            );

            if (needle.isEmpty() || matches(row, authorName, needle)) {
                result.add(toDto(row, authorName, favorites.contains(row.templateId())));
            }
        }

        return result.size() > RESULT_LIMIT ? new ArrayList<>(result.subList(0, RESULT_LIMIT)) : result;
    }

    // ── Избранное ───────────────────────────────────────────────────

    /** Избранные опросы врача (подмножество доступных). */
    @Transactional(readOnly = true)
    public List<ClinicianLibrarySurveyDto> favorites(UUID accountId) {
        return search(accountId, null).stream().filter(ClinicianLibrarySurveyDto::favorite).toList();
    }

    /**
     * Добавить в избранное. Идемпотентно: повторный вызов — не ошибка
     * (`created = false`). В избранное попадают только доступные врачу
     * опубликованные опросы — иначе список стал бы обходным путём к чужим
     * закрытым опросам.
     */
    @Transactional
    public FavoriteResult addFavorite(UUID accountId, UUID templateId) {
        accessGuard.requireCabinetRole(accountId);
        SurveyCard template = requireAvailable(accountId, templateId);

        List<UUID> inserted = jdbc.query("""
                        INSERT INTO surveys.clinician_favorites (account_id, template_id)
                        VALUES (?, ?)
                        ON CONFLICT (account_id, template_id) DO NOTHING
                        RETURNING template_id
                        """,
                (rs, rowNum) -> rs.getObject(1, UUID.class),
                accountId,
                templateId
        );

        return new FavoriteResult(!inserted.isEmpty(), cardOf(accountId, template));
    }

    /** Результат «добавить в избранное»: создано ли впервые и карточка. */
    public record FavoriteResult(boolean created, ClinicianLibrarySurveyDto survey) {
    }

    /** Убрать из избранного. Идемпотентно: отсутствие записи — не ошибка. */
    @Transactional
    public void removeFavorite(UUID accountId, UUID templateId) {
        accessGuard.requireCabinetRole(accountId);

        jdbc.update(
                "DELETE FROM surveys.clinician_favorites WHERE account_id = ? AND template_id = ?",
                accountId,
                templateId
        );
    }

    // ── Ввод кода врачом → постоянный доступ ────────────────────────

    /**
     * Врач вводит код закрытого опроса и получает постоянный доступ.
     *
     * Проверяется то же, что у пациента (код существует, активен, не истёк;
     * опрос закрытый, не архивный, опубликован), но {@code used_count} не
     * меняется и {@code max_uses} не проверяется: код не расходуется.
     * Повторный ввод возвращает существующий доступ ({@code created = false}).
     *
     * @param rawCode код в любом регистре и с любыми разделителями
     */
    @Transactional
    public RedeemResult redeemCode(UUID accountId, String rawCode) {
        accessGuard.requireCabinetRole(accountId);

        String code = AssignmentService.normalizeAccessCode(rawCode);

        if (code.isEmpty()) {
            throw ApiErrors.badRequest("Введите код доступа");
        }

        CodeRow codeRow = loadCode(code);

        /*
         * Аудит P2-1: как и у пациента, неверный, отозванный и просроченный
         * код отвечают одинаково — 404 «Код доступа недействителен».
         * Иначе 409 «срок истёк» подтверждал, что код существовал.
         */
        if (codeRow == null) {
            log.debug("Врачебный ввод кода: код не найден (отказ {})",
                    AssignmentService.INVALID_ACCESS_CODE);
            throw invalidCode();
        }

        if (!codeRow.active()) {
            log.debug("Врачебный ввод кода: код отозван (отказ {})",
                    AssignmentService.INVALID_ACCESS_CODE);
            throw invalidCode();
        }

        if (codeRow.expiresAt() != null && codeRow.expiresAt().isBefore(scheduleTime.now())) {
            log.debug("Врачебный ввод кода: срок действия истёк (отказ {})",
                    AssignmentService.INVALID_ACCESS_CODE);
            throw invalidCode();
        }

        SurveyCard template = loadTemplate(codeRow.templateId());

        if (template == null) {
            log.debug("Врачебный ввод кода: опрос недоступен (отказ {})",
                    AssignmentService.INVALID_ACCESS_CODE);
            throw invalidCode();
        }

        if (AccessLevel.of(template.accessLevel()) != AccessLevel.CLOSED) {
            log.warn("Опрос {} публичный (access_level={}): врачебный ввод кода отклонён",
                    template.templateId(), template.accessLevel());
            throw ApiErrors.conflict(AssignmentService.CODE_ONLY_FOR_CLOSED);
        }

        boolean created = grants.grant(accountId, template.templateId(), codeRow.id());

        log.info("Врач {} получил доступ к закрытому опросу {} по коду (новый grant: {})",
                accountId, template.templateId(), created);

        return new RedeemResult(created, cardOf(accountId, template));
    }

    /** Результат ввода кода: создан ли доступ этим вызовом и карточка опроса. */
    public record RedeemResult(boolean created, ClinicianLibrarySurveyDto survey) {
    }

    /** Единый отказ по коду: 404 и текст {@link AssignmentService#INVALID_ACCESS_CODE}. */
    private static ApiException invalidCode() {
        return ApiErrors.notFound(AssignmentService.INVALID_ACCESS_CODE);
    }

    // ── Вспомогательное ────────────────────────────────────────────

    /** Карточка одного опроса с точки зрения врача (для ответа redeem-code). */
    private ClinicianLibrarySurveyDto cardOf(UUID accountId, SurveyCard template) {
        String authorName = authors.displayName(template.createdByAccountId());

        boolean favorite = !surveyCards.findFavoriteTemplateIds(
                accountId,
                List.of(template.templateId())
        ).isEmpty();

        return toDto(template, authorName, favorite);
    }

    private static boolean matches(SurveyCard row, String authorName, String needle) {
        String title = row.title() == null ? "" : row.title().toLowerCase(Locale.ROOT);

        return title.contains(needle)
                || Integer.toString(row.publicId()).equals(needle)
                || authorName.toLowerCase(Locale.ROOT).contains(needle);
    }

    /** Доступность проверяется тем же правилом, что и список. */
    private SurveyCard requireAvailable(UUID accountId, UUID templateId) {

        if (templateId == null) {
            throw ApiErrors.badRequest("Не указан опрос");
        }

        SurveyCard row = loadTemplate(templateId);

        if (row == null) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND);
        }

        boolean owner = accountId.equals(row.createdByAccountId());

        if (!SurveyAccessRules.visibleToClinician(AccessLevel.of(row.accessLevel()), owner,
                grants.hasGrant(accountId, templateId))) {
            throw ApiErrors.forbidden(NOT_AVAILABLE);
        }

        return row;
    }

    /** Код под блокировкой строки — как в пациентском redeem. */
    private CodeRow loadCode(String code) {
        List<CodeRow> rows = jdbc.query("""
                        SELECT id, survey_template_id, is_active, expires_at, max_uses, used_count
                          FROM surveys.survey_access_codes
                         WHERE code = ?
                         FOR UPDATE
                        """,
                (rs, rowNum) -> new CodeRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("survey_template_id", UUID.class),
                        rs.getBoolean("is_active"),
                        rs.getObject("expires_at", OffsetDateTime.class),
                        rs.getObject("max_uses", Integer.class),
                        rs.getInt("used_count")
                ),
                code
        );

        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * Карточка опубликованного не архивного опроса; {@code null}, если
     * опроса нет, он в архиве или у него нет опубликованной версии.
     * Прежний запрос отсекал это в SQL — решение теперь по полям вьюхи.
     */
    private SurveyCard loadTemplate(UUID templateId) {
        SurveyCard card = surveyCards.findById(templateId).orElse(null);

        return card == null || card.archived() || !card.published() ? null : card;
    }

    /**
     * Карточка врача: поля из вьюхи + имя автора и флаг избранного. В
     * библиотеку попадают только доступные опросы, поэтому код не требуется.
     */
    private static ClinicianLibrarySurveyDto toDto(
            SurveyCard card,
            String authorName,
            boolean favorite
    ) {
        return new ClinicianLibrarySurveyDto(
                card.templateId(),
                card.publicId(),
                card.title(),
                card.description(),
                card.category(),
                authorName,
                AccessLevel.of(card.accessLevel()).code(),
                false,
                favorite,
                card.respondentCode(),
                card.questionsCount(),
                card.versionNumber() == null ? 0 : card.versionNumber()
        );
    }

    private record CodeRow(
            UUID id,
            UUID templateId,
            boolean active,
            OffsetDateTime expiresAt,
            Integer maxUses,
            int usedCount
    ) {
    }
}
