package com.example.healthdiary.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Отбор демонстрационных опросов.
 *
 * С v175 демо-наполнения нет, а остатки стираются при открытии
 * локальной базы. Важно, чтобы фильтр не задел настоящие назначения
 * сервера: они приходят с UUID, и удалить их значило бы стереть
 * реальные опросы пациента.
 */
class DemoSurveysTest {

    @Test
    fun `known demo ids are demo`() {
        DemoSurveys.IDS.forEach { id ->
            assertTrue(id, DemoSurveys.isDemoId(id))
        }
    }

    @Test
    fun `demo prefix is caught even for unknown ids`() {
        assertTrue(DemoSurveys.isDemoId("mock_daily_002"))
        assertTrue(DemoSurveys.isDemoId("mock_weekly_2027"))
    }

    @Test
    fun `server uuids are not demo`() {
        assertFalse(DemoSurveys.isDemoId("3f2b8c1e-4c7a-4f1b-9f0e-1234567890ab"))
        assertFalse(DemoSurveys.isDemoId("a1b2c3d4-e5f6-7a8b-9c0d-1e2f3a4b5c6d"))
    }

    @Test
    fun `empty and blank values are not demo`() {
        assertFalse(DemoSurveys.isDemoId(null))
        assertFalse(DemoSurveys.isDemoId(""))
        assertFalse(DemoSurveys.isDemoId("   "))
    }
}
