package org.backend.model;

import org.backend.model.enums.AccessLevel;

/**
 * Правила доступа к опросу — одной таблицей истины (v176).
 *
 * До v176 каждое правило было размазано по сервисам: `take` сравнивал
 * строку {@code "all"}, `redeem` — {@code "link"}, коды проверяли третий
 * уровень, а назначение не проверяло уровень вовсе. Теперь решения
 * принимаются здесь, а сервисы только читают из БД «кто владелец» и «есть
 * ли grant»; так правила проверяются unit-тестами без БД и не расходятся
 * между {@code take}, {@code assign}, {@code redeem} и поиском.
 *
 * «Владелец» — создатель опроса ({@code survey_templates.created_by_account_id}),
 * «grant» — постоянный доступ врача, полученный вводом кода
 * ({@code surveys.clinician_survey_grants}).
 */
public final class SurveyAccessRules {

    private SurveyAccessRules() {
    }

    /**
     * Публичный опрос пациент добавляет себе сам (`POST /api/surveys/{id}/take`).
     * Закрытый — только по коду ({@code /api/surveys/redeem}) или назначением
     * врача, иначе {@code 403}.
     */
    public static boolean canSelfAdd(AccessLevel level) {
        return level.selfAddable();
    }

    /**
     * Кто может назначить опрос пациенту (кабинет и конструктор).
     *
     * Публичный — любой врач (v151: опросы общие). Закрытый — только создатель
     * или врач с grant; иначе {@code 403}, иначе «закрытый» ничего не значил
     * бы: любой врач назначал бы чужой закрытый опрос по UUID.
     */
    public static boolean canAssign(AccessLevel level, boolean owner, boolean granted) {
        return level == AccessLevel.PUBLIC || owner || granted;
    }

    /** Нужен ли код, чтобы получить опрос: закрытый и нет доступа (owner/grant). */
    public static boolean codeRequired(AccessLevel level, boolean owner, boolean granted) {
        return level == AccessLevel.CLOSED && !owner && !granted;
    }

    /** Коды доступа выдаёт только владелец закрытого опроса. */
    public static boolean canCreateAccessCodes(AccessLevel level, boolean owner) {
        return level.allowsAccessCodes() && owner;
    }

    /** Пациентский ввод кода принимается только для закрытых опросов. */
    public static boolean acceptsPatientCode(AccessLevel level) {
        return level.allowsAccessCodes();
    }

    /**
     * Виден ли опрос врачу в библиотеке (поиск, избранное, панель назначения):
     * публичные — всем врачам, закрытые — создателю и врачам с grant.
     */
    public static boolean visibleToClinician(AccessLevel level, boolean owner, boolean granted) {
        return level == AccessLevel.PUBLIC || owner || granted;
    }

    /**
     * Виден ли опрос пациенту в поиске без кода: публичные — всегда, закрытые
     * — только точным ID (карточка «закрытый, нужен код»).
     */
    public static boolean visibleInPatientSearch(AccessLevel level) {
        return level == AccessLevel.PUBLIC;
    }
}
