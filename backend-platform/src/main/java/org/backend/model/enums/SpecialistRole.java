package org.backend.model.enums;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Роли специалистов, которые можно выбрать при регистрации через веб.
 *
 * Регистрация пациента (мобильное приложение) роль не передаёт вовсе —
 * аккаунт получает {@code patient}, как и раньше. Веб-форма конструктора
 * при включённом флаге {@code app.auth.role-registration-enabled} может
 * попросить {@link #CLINICIAN} («Врач») или {@link #SURVEY_ARCHITECT}
 * («Архитектор опросов»): обе роли открывают кабинет, а публичный опрос
 * может создавать и публиковать только аккаунт с ролью кабинета
 * ({@code SurveyAccessGuard}).
 *
 * {@code admin} и {@code analytics_viewer} сюда сознательно не входят:
 * первая выдаётся только администратором стенда, вторая — служебная.
 * Любое другое значение роли — ошибка 400, а не молчаливое понижение.
 */
public enum SpecialistRole {

    /** Врач: кабинет пациента, публичные опросы. */
    CLINICIAN("clinician", "Врач"),

    /** Архитектор опросов: конструктор и публичные опросы. */
    SURVEY_ARCHITECT("survey_architect", "Архитектор опросов");

    private final String code;
    private final String label;

    SpecialistRole(String code, String label) {
        this.code = code;
        this.label = label;
    }

    /** Значение, которое лежит в {@code users.account_roles.role_code}. */
    public String code() {
        return code;
    }

    /** Подпись из интерфейса: её же отдаёт {@code /api/auth/registration-options}. */
    public String label() {
        return label;
    }

    /** Разобранный код роли по регистру и пробелам; мусор — пусто. */
    public static Optional<SpecialistRole> parse(String raw) {
        if (raw == null) {
            return Optional.empty();
        }

        String normalized = raw.trim().toLowerCase(Locale.ROOT);

        for (SpecialistRole role : values()) {
            if (role.code.equals(normalized)) {
                return Optional.of(role);
            }
        }

        return Optional.empty();
    }

    /** Роли в порядке показа в интерфейсе. */
    public static List<SpecialistRole> selectable() {
        return List.of(CLINICIAN, SURVEY_ARCHITECT);
    }
}
