package com.example.healthdiary.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сводка группы «Опросы» (v262).
 *
 * Группировка нужна, чтобы пять назначений не превращали шторку в пять
 * карточек. Заголовок сводки — единственная строка, которую пациент
 * видит свёрнутой, поэтому её форма проверяется на согласование:
 * «1 опрос», «2 опроса», «5 опросов».
 */
class AssignmentSummaryTest {

    @Test
    fun `один опрос - новый опрос`() {
        assertEquals("Новый опрос", NewAssignmentNotifier.summaryTitle(1))
    }

    @Test
    fun `два-четыре опроса - опроса`() {
        assertEquals("Новых опроса: 2", NewAssignmentNotifier.summaryTitle(2))
        assertEquals("Новых опроса: 4", NewAssignmentNotifier.summaryTitle(4))
    }

    @Test
    fun `пять и больше - опросов`() {
        assertEquals("Новых опросов: 5", NewAssignmentNotifier.summaryTitle(5))
        assertEquals("Новых опросов: 12", NewAssignmentNotifier.summaryTitle(12))
    }

    @Test
    fun `нулевое количество не даёт кривой подписи`() {
        assertEquals("Новые опросы", NewAssignmentNotifier.summaryTitle(0))
    }

    @Test
    fun `сводка не пустая на любом количестве`() {
        (0..20).forEach { count ->
            assertTrue(
                "пустая подпись для $count",
                NewAssignmentNotifier.summaryTitle(count).isNotBlank()
            )
        }
    }
}
