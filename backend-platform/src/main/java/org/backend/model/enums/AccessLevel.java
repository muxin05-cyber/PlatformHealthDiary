package org.backend.model.enums;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Уровни доступа опроса: два вместо четырёх (v176).
 *
 * До v176 уровней было четыре ({@code all}, {@code assigned}, {@code link},
 * {@code private}) плюс два legacy ({@code organization}, {@code groups}), и
 * пользователь не мог объяснить разницу между «по ссылке», «приватный» и
 * «назначить пациентам». Продукт свёл их к двум:
 *
 * <ul>
 *   <li>{@link #PUBLIC} — «Публичный»: виден в поиске всем, пациент добавляет
 *       себе сам; создавать/публиковать может только кабинетная роль.</li>
 *   <li>{@link #CLOSED} — «Закрытый»: в поиске по названию и врачу не виден,
 *       открывается точным 6-значным ID и кодом доступа; пациент может
 *       создавать такие опросы для личного трекинга (код принадлежит ему).</li>
 * </ul>
 *
 * Реестр в БД {@code surveys.access_levels} содержит ещё шесть legacy-строк
 * ({@code all}, {@code assigned}, {@code link}, {@code private},
 * {@code organization}, {@code groups}) — только для чтения старых дампов:
 * с v176 они помечены {@code is_legacy = true, is_active = false}, шаблоны в
 * них мигрированы (все → {@link #PUBLIC}, остальное → {@link #CLOSED}), и
 * новые значения не пишутся (в БД стоит CHECK на два кода).
 */
public enum AccessLevel {

    /** Виден в поиске всем; добавить себе может любой пациент. */
    PUBLIC("public", "Публичный"),

    /** Только по коду доступа (пациент) или предоставленному доступу (врач). */
    CLOSED("closed", "Закрытый");

    /**
     * Уровень, который пишется, когда значение не задано или не распознано.
     * Безопасный дефолт — закрытый: забытое поле не должно делать опрос
     * публичным (до v170 дефолтом был {@code all}, то есть каталог).
     */
    public static final AccessLevel DEFAULT = CLOSED;

    /**
     * Коды, которые поддерживались до v176. Приходят из старых черновиков,
     * сохранённых определений и запросов старых клиентов; нормализуются:
     * {@code all} → {@link #PUBLIC}, остальные → {@link #CLOSED}.
     */
    private static final Set<String> LEGACY_CODES =
            Set.of("all", "assigned", "link", "private", "organization", "groups");

    private final String code;
    private final String label;

    AccessLevel(String code, String label) {
        this.code = code;
        this.label = label;
    }

    /** Значение, которое лежит в {@code surveys.survey_templates.access_level}. */
    public String code() {
        return code;
    }

    /** Подпись из интерфейса: тексты 403 совпадают с UI. */
    public String label() {
        return label;
    }

    /** Публичный опрос попадает в каталог и в поиск по названию/врачу. */
    public boolean inCatalog() {
        return this == PUBLIC;
    }

    /** Публичный опрос пациент добавляет себе сам — код не нужен. */
    public boolean selfAddable() {
        return this == PUBLIC;
    }

    /** Коды доступа существуют только у закрытых опросов. */
    public boolean allowsAccessCodes() {
        return this == CLOSED;
    }

    /** Закрытый опрос открывается точным 6-значным ID (карточка «нужен код»). */
    public boolean requiresExactIdToFind() {
        return this == CLOSED;
    }

    /** Разобранный поддерживаемый уровень; legacy/мусор — {@link Optional#empty()}. */
    public static Optional<AccessLevel> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }

        String normalized = raw.trim().toLowerCase(Locale.ROOT);

        for (AccessLevel level : values()) {
            if (level.code.equals(normalized)) {
                return Optional.of(level);
            }
        }

        return Optional.empty();
    }

    /** {@code all}/{@code assigned}/{@code link}/{@code private}/{@code organization}/{@code groups}. */
    public static boolean isLegacyCode(String raw) {
        return raw != null && LEGACY_CODES.contains(raw.trim().toLowerCase(Locale.ROOT));
    }

    /** Поддерживаемый уровень, а всё остальное — {@link #DEFAULT} (закрытый). */
    public static AccessLevel of(String raw) {
        return parse(raw).orElse(DEFAULT);
    }

    /** Коды поддерживаемых уровней: для текстов ошибок и тестов. */
    public static List<String> codes() {
        return List.of(PUBLIC.code, CLOSED.code);
    }
}
