package com.example.healthdiary.feature.home.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Тексты плашки на Главной.
 *
 * Главное правило: офлайн — не повод показывать «Нет интернета», если
 * опросы уже сохранены на устройстве. Тогда плашка говорит «показаны
 * сохранённые опросы» и что новые появятся при подключении. Пустое
 * состояние честное: без кэша и без сети опросов действительно нет.
 */
class OfflineBannerStateTest {

    @Test
    fun `офлайн с кэшем говорит о сохранённых опросах, а не об ошибке`() {

        val banner = offlineBannerState(
            isOnline = false,
            pendingAnswers = 0,
            rejectedAnswers = 0,
            hasSavedSurveys = true
        )

        assertNotNull(banner)
        banner!!

        assertEquals("Показаны сохранённые опросы", banner.message)
        assertTrue(banner.detail.contains("Новые загрузятся"))
        assertTrue(banner.detail.contains("подключение"))
        assertTrue(!banner.message.equals("Нет интернета"))
    }

    @Test
    fun `офлайн с кэшем и очередью не теряет неотправленные ответы`() {

        val banner = offlineBannerState(
            isOnline = false,
            pendingAnswers = 4,
            rejectedAnswers = 0,
            hasSavedSurveys = true
        )

        assertNotNull(banner)
        banner!!

        assertEquals("Показаны сохранённые опросы", banner.message)
        assertTrue(banner.detail.contains("4"))
        assertTrue(banner.detail.contains("автоматически"))
    }

    @Test
    fun `офлайн без кэша - пустое состояние вместо сохранённых опросов`() {

        val banner = offlineBannerState(
            isOnline = false,
            pendingAnswers = 0,
            rejectedAnswers = 0,
            hasSavedSurveys = false
        )

        assertNotNull(banner)
        banner!!

        assertEquals("Нет интернета", banner.message)
        assertTrue(banner.detail.contains("Сохранённых опросов нет"))
    }

    @Test
    fun `обычная очередь при сети говорит об автоматической отправке`() {

        val banner = offlineBannerState(
            isOnline = true,
            pendingAnswers = 2,
            rejectedAnswers = 0,
            hasSavedSurveys = true
        )

        assertNotNull(banner)
        banner!!

        assertEquals("Ответы ждут отправки: 2", banner.message)
        assertEquals("Отправятся автоматически при стабильной сети", banner.detail)
    }

    @Test
    fun `всё отправлено и сеть есть - плашки нет`() {

        assertNull(
            offlineBannerState(
                isOnline = true,
                pendingAnswers = 0,
                rejectedAnswers = 0,
                hasSavedSurveys = true
            )
        )

        assertNull(
            offlineBannerState(
                isOnline = true,
                pendingAnswers = 0,
                rejectedAnswers = 0,
                hasSavedSurveys = false
            )
        )
    }

    @Test
    fun `отклонённые ответы важнее остальных состояний`() {

        val banner = offlineBannerState(
            isOnline = false,
            pendingAnswers = 3,
            rejectedAnswers = 2,
            hasSavedSurveys = true
        )

        assertNotNull(banner)
        banner!!

        assertEquals("Сервер отклонил ответов: 2", banner.message)
        assertTrue(banner.detail.contains("можно повторить"))
    }

    @Test
    fun `в обычной очереди нет призыва к ручной отправке`() {

        val banner = offlineBannerState(
            isOnline = true,
            pendingAnswers = 1,
            rejectedAnswers = 0,
            hasSavedSurveys = true
        )!!

        /* v192: кнопки «Отправить» больше нет — и текст её не обещает. */
        assertTrue(!banner.message.contains("Отправить"))
        assertTrue(!banner.detail.contains("Отправить"))
    }
}
