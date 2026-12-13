package org.backend.service;

import org.backend.dto.AccessCodeDto;
import org.backend.dto.AccessCodeRequestDto;
import org.backend.exception.ApiErrors;
import org.backend.model.enums.AccessLevel;
import org.backend.repository.SurveyCardRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Коды доступа к опубликованному закрытому опросу.
 *
 * Код создаёт только создатель опроса (владелец). Врач передаёт код
 * пациенту; пациент вводит его, и сервер создаёт назначение
 * (AssignmentService.redeem). Тот же код врач может ввести один раз сам —
 * он получит постоянный доступ к опросу и сможет его назначать
 * (ClinicianSurveyLibraryService.redeemCode); при этом код не расходуется.
 *
 * Код — 8 символов из алфавита без похожих (нет 0/O, 1/I): его диктуют
 * голосом и переписывают вручную.
 *
 * Коды действуют только для {@code access_level = 'closed'} (v176): у
 * публичного опроса код был бы вторым, невидимым в интерфейсе способом
 * доступа, а публичный и так виден всем. Старые коды опросов, которые при
 * миграции стали закрытыми, продолжают работать; коды публичных опросов
 * redeem отклоняет (409).
 */
@Service
public class SurveyAccessCodeService {

    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_LENGTH = 8;
    private static final int GENERATION_ATTEMPTS = 12;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final ConstructorSurveyService constructorSurveys;
    private final SurveyCardRepository surveyCards;

    public SurveyAccessCodeService(
            JdbcTemplate jdbc,
            ConstructorSurveyService constructorSurveys,
            SurveyCardRepository surveyCards
    ) {
        this.jdbc = jdbc;
        this.constructorSurveys = constructorSurveys;
        this.surveyCards = surveyCards;
    }

    @Transactional
    public AccessCodeDto create(UUID accountId, UUID templateId, AccessCodeRequestDto request) {
        constructorSurveys.requireOwnership(accountId, templateId);
        requireClosedPublished(templateId);

        OffsetDateTime expiresAt = request == null ? null : request.expiresAt();
        Integer maxUses = request == null ? null : request.maxUses();

        if (expiresAt != null && !expiresAt.isAfter(OffsetDateTime.now())) {
            throw ApiErrors.badRequest("Срок действия кода должен быть в будущем");
        }

        if (maxUses != null && maxUses <= 0) {
            throw ApiErrors.badRequest("Число использований должно быть больше нуля");
        }

        for (int attempt = 0; attempt < GENERATION_ATTEMPTS; attempt++) {
            String code = generateCode();

            try {
                return jdbc.queryForObject("""
                                INSERT INTO surveys.survey_access_codes
                                    (survey_template_id, code, created_by_account_id, expires_at, max_uses)
                                VALUES (?, ?, ?, ?, ?)
                                RETURNING code, is_active, expires_at, max_uses, used_count, created_at
                                """,
                        (rs, rowNum) -> new AccessCodeDto(
                                rs.getString("code"),
                                rs.getBoolean("is_active"),
                                rs.getObject("expires_at", OffsetDateTime.class),
                                rs.getObject("max_uses", Integer.class),
                                rs.getInt("used_count"),
                                rs.getObject("created_at", OffsetDateTime.class)
                        ),
                        templateId,
                        code,
                        accountId,
                        expiresAt,
                        maxUses
                );
            } catch (DuplicateKeyException ignored) {
                // Крайне маловероятная коллизия: пробуем следующий код.
            }
        }

        throw ApiErrors.conflict("Не удалось подобрать уникальный код, повторите попытку");
    }

    @Transactional(readOnly = true)
    public List<AccessCodeDto> list(UUID accountId, UUID templateId) {
        constructorSurveys.requireOwnership(accountId, templateId);

        return jdbc.query("""
                        SELECT code, is_active, expires_at, max_uses, used_count, created_at
                          FROM surveys.survey_access_codes
                         WHERE survey_template_id = ?
                         ORDER BY created_at DESC
                        """,
                (rs, rowNum) -> new AccessCodeDto(
                        rs.getString("code"),
                        rs.getBoolean("is_active"),
                        rs.getObject("expires_at", OffsetDateTime.class),
                        rs.getObject("max_uses", Integer.class),
                        rs.getInt("used_count"),
                        rs.getObject("created_at", OffsetDateTime.class)
                ),
                templateId
        );
    }

    @Transactional
    public void revoke(UUID accountId, UUID templateId, String rawCode) {
        constructorSurveys.requireOwnership(accountId, templateId);

        String code = normalizeCode(rawCode);

        if (code.isEmpty()) {
            throw ApiErrors.notFound("Код доступа не найден");
        }

        int updated = jdbc.update("""
                UPDATE surveys.survey_access_codes
                   SET is_active = false
                 WHERE survey_template_id = ? AND code = ?
                """, templateId, code);

        if (updated == 0) {
            throw ApiErrors.notFound("Код доступа не найден");
        }
    }

    /**
     * Код доступа выдаётся только для опубликованного закрытого опроса.
     * Сначала проверяем публикацию (как раньше, 409 для черновика и архива),
     * затем уровень: иначе пациент получил бы код для публичного опроса и
     * открыл бы им то, что и так видно всем.
     */
    private void requireClosedPublished(UUID templateId) {
        var card = surveyCards.findById(templateId).orElse(null);

        if (card == null) {
            throw ApiErrors.notFound(ApiErrors.SURVEY_NOT_FOUND);
        }

        if (card.archived() || !card.published()) {
            throw ApiErrors.conflict("Код доступа можно создать только для опубликованного опроса");
        }

        if (!AccessLevel.of(card.accessLevel()).allowsAccessCodes()) {
            throw ApiErrors.conflict(
                    "Код доступа можно создать только для закрытого опроса. "
                            + "Смените уровень доступа на «Закрытый» и опубликуйте опрос"
            );
        }
    }

    private static String generateCode() {
        StringBuilder builder = new StringBuilder(CODE_LENGTH);

        for (int i = 0; i < CODE_LENGTH; i++) {
            builder.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }

        return builder.toString();
    }

    /** Та же нормализация, что при вводе кода пациентом. */
    public static String normalizeCode(String raw) {
        return raw == null ? "" : raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }
}
