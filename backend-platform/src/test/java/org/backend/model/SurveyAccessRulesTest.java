package org.backend.model;

import org.backend.model.enums.AccessLevel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Правила доступа (v176) — та самая таблица, по которой сервисы решают:
 * можно ли добавить опрос себе, назначить его, нужен ли код, виден ли он
 * врачу.
 *
 * Проверяется, что «закрытый» — не украшение: без владения и без grant он
 * не открывается ни пациенту, ни врачу, а публичный доступен всем.
 */
class SurveyAccessRulesTest {

    @Test
    void patientAddsPublicHimselfButClosedOnlyByCode() {
        assertTrue(SurveyAccessRules.canSelfAdd(AccessLevel.PUBLIC));
        assertFalse(SurveyAccessRules.canSelfAdd(AccessLevel.CLOSED));
    }

    @Test
    void anyClinicianAssignsPublicSummary() {
        assertTrue(SurveyAccessRules.canAssign(AccessLevel.PUBLIC, false, false));
        assertTrue(SurveyAccessRules.canAssign(AccessLevel.PUBLIC, true, false));
        assertTrue(SurveyAccessRules.canAssign(AccessLevel.PUBLIC, false, true));
    }

    @Test
    void closedIsAssignableOnlyToOwnerOrGranted() {
        assertFalse(SurveyAccessRules.canAssign(AccessLevel.CLOSED, false, false));
        assertTrue(SurveyAccessRules.canAssign(AccessLevel.CLOSED, true, false));
        assertTrue(SurveyAccessRules.canAssign(AccessLevel.CLOSED, false, true));
        assertTrue(SurveyAccessRules.canAssign(AccessLevel.CLOSED, true, true));
    }

    @Test
    void codeIsRequiredOnlyForClosedWithoutAccess() {
        assertFalse(SurveyAccessRules.codeRequired(AccessLevel.PUBLIC, false, false));
        assertTrue(SurveyAccessRules.codeRequired(AccessLevel.CLOSED, false, false));
        assertFalse(SurveyAccessRules.codeRequired(AccessLevel.CLOSED, true, false));
        assertFalse(SurveyAccessRules.codeRequired(AccessLevel.CLOSED, false, true));
    }

    @Test
    void codesAreCreatedByOwnerOfClosedSurveyOnly() {
        assertTrue(SurveyAccessRules.canCreateAccessCodes(AccessLevel.CLOSED, true));
        assertFalse(SurveyAccessRules.canCreateAccessCodes(AccessLevel.CLOSED, false));
        assertFalse(SurveyAccessRules.canCreateAccessCodes(AccessLevel.PUBLIC, true));
        assertFalse(SurveyAccessRules.canCreateAccessCodes(AccessLevel.PUBLIC, false));
    }

    @Test
    void patientCodeIsAcceptedOnlyForClosed() {
        assertTrue(SurveyAccessRules.acceptsPatientCode(AccessLevel.CLOSED));
        assertFalse(SurveyAccessRules.acceptsPatientCode(AccessLevel.PUBLIC));
    }

    @Test
    void clinicianSeesPublicOwnAndGranted() {
        assertTrue(SurveyAccessRules.visibleToClinician(AccessLevel.PUBLIC, false, false));
        assertFalse(SurveyAccessRules.visibleToClinician(AccessLevel.CLOSED, false, false));
        assertTrue(SurveyAccessRules.visibleToClinician(AccessLevel.CLOSED, true, false));
        assertTrue(SurveyAccessRules.visibleToClinician(AccessLevel.CLOSED, false, true));
    }

    @Test
    void patientSearchShowsOnlyPublicWithoutCode() {
        assertTrue(SurveyAccessRules.visibleInPatientSearch(AccessLevel.PUBLIC));
        assertFalse(SurveyAccessRules.visibleInPatientSearch(AccessLevel.CLOSED));
    }
}
