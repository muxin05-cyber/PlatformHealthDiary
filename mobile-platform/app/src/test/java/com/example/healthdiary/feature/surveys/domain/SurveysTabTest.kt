package com.example.healthdiary.feature.surveys.domain

import com.example.healthdiary.core.navigation.AppNavigation
import com.example.healthdiary.core.ui.AppPrompt
import com.example.healthdiary.core.ui.mySurveysPrompts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Переименование вкладки и разделы экрана «Опросы» (v287).
 *
 * Тест держит три места, которые должны называться одинаково:
 * нижнюю панель (`AppNavigation`), заголовок экрана
 * ([SurveysTab.SCREEN_TITLE]) и подписи разделов. Раньше это были
 * литералы в трёх файлах, и при переименовании «Мои опросы» → «Опросы»
 * одно из них обязательно осталось бы старым.
 */
class SurveysTabTest {

    @Test
    fun `нижняя вкладка называется Опросы`() {
        assertEquals(
            "Опросы",
            AppNavigation.Screen.MySurveys.label
        )
    }

    @Test
    fun `заголовок экрана совпадает с подписью вкладки`() {
        assertEquals(
            SurveysTab.SCREEN_TITLE,
            AppNavigation.Screen.MySurveys.label
        )
    }

    @Test
    fun `разделов два и они называются по-разному`() {
        assertEquals(
            listOf("Мои опросы", "Мои врачи"),
            SurveysTab.entries.map { it.title }
        )
    }

    @Test
    fun `первым открывается раздел Мои опросы`() {
        assertEquals(SurveysTab.Mine, SurveysTab.DEFAULT)
    }

    @Test
    fun `согласие врача спрашивается раньше назначения опроса`() {
        /*
         * Доступ к медицинским данным решается первым: пока пациент не
         * ответил, врач не видит ни профиль, ни ответы, и назначение от
         * него же выглядело бы странно.
         */
        assertEquals(
            listOf(AppPrompt.DOCTOR_REQUEST),
            mySurveysPrompts(
                hasDoctorRequest = true,
                hasAssignment = true,
                hasReminder = true
            )
        )

        assertTrue(
            AppPrompt.DOCTOR_REQUEST.priority < AppPrompt.NEW_ASSIGNMENT.priority
        )

        assertTrue(
            AppPrompt.NEW_ASSIGNMENT.priority < AppPrompt.SURVEY_REMINDER.priority
        )
    }

    @Test
    fun `без запроса врача очередь вкладки прежняя`() {
        assertEquals(
            listOf(AppPrompt.NEW_ASSIGNMENT),
            mySurveysPrompts(hasAssignment = true, hasReminder = true)
        )

        assertEquals(
            listOf(AppPrompt.SURVEY_REMINDER),
            mySurveysPrompts(hasAssignment = false, hasReminder = true)
        )

        assertTrue(
            mySurveysPrompts(hasAssignment = false, hasReminder = false).isEmpty()
        )
    }
}
