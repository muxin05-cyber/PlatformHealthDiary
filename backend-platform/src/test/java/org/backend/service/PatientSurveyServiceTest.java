package org.backend.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Рекомендованное время для карточки «Мои опросы» (v250) — чистое правило
 * {@link PatientSurveyService#recommendedTime}, без БД: время активного
 * расписания назначения отдаётся как есть.
 *
 * <p>Автор назначения не важен: расписание опроса ({@code meta.schedule}
 * версии) пишется и при назначении врачом, и при добавлении себе
 * ({@code /take}, ввод кода), поэтому подсказка «Врач рекомендует проходить
 * в HH:mm» нужна и для опроса, который пациент добавил сам.
 */
class PatientSurveyServiceTest {

    @Test
    void scheduleTimeIsPassedThrough() {

        assertEquals("09:00", PatientSurveyService.recommendedTime("09:00"));
        assertEquals("08:30", PatientSurveyService.recommendedTime("08:30"));
        assertEquals("23:59", PatientSurveyService.recommendedTime("23:59"));
    }

    /**
     * Времени нет (старое назначение без расписания, режим без времени,
     * битая строка) — {@code null}: клиент не показывает подсказку.
     */
    @Test
    void missingScheduleTimeStaysNull() {

        assertNull(PatientSurveyService.recommendedTime(null));
        assertNull(PatientSurveyService.recommendedTime(""));
        assertNull(PatientSurveyService.recommendedTime("  "));
    }
}
