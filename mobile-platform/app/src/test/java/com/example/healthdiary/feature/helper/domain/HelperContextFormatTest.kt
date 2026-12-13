package com.example.healthdiary.feature.helper.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Возрастная группа вместо точного возраста в контексте Советчика.
 *
 * Проверяются границы диапазонов: 17/18, 29/30, 44/45, 59/60 — именно на них
 * возраст «переезжает» в соседнюю группу, поэтому ошибка на единицу здесь
 * заметна, а внутри диапазона — нет.
 */
class HelperContextFormatTest {

    @Test
    fun `границы групп 17-18-29-30`() {
        assertEquals("<18", HelperContextFormat.ageGroup("17"))
        assertEquals("18–29", HelperContextFormat.ageGroup("18"))
        assertEquals("18–29", HelperContextFormat.ageGroup("29"))
        assertEquals("30–44", HelperContextFormat.ageGroup("30"))
    }

    @Test
    fun `границы групп 44-45-59-60-65`() {
        assertEquals("30–44", HelperContextFormat.ageGroup("44"))
        assertEquals("45–59", HelperContextFormat.ageGroup("45"))
        assertEquals("45–59", HelperContextFormat.ageGroup("59"))
        assertEquals("60+", HelperContextFormat.ageGroup("60"))
        assertEquals("60+", HelperContextFormat.ageGroup("65"))
    }

    @Test
    fun `маленький и очень большой возраст не выпадают из групп`() {
        assertEquals("<18", HelperContextFormat.ageGroup("0"))
        assertEquals("<18", HelperContextFormat.ageGroup("1"))
        assertEquals("60+", HelperContextFormat.ageGroup("120"))
    }

    @Test
    fun `нецифровое значение не превращается в группу`() {
        // Поле «Возраст» — свободный ввод: «45 лет» отправить нельзя,
        // иначе модель получит возраст, который мы не распознали.
        assertNull(HelperContextFormat.ageGroup("45 лет"))
        assertNull(HelperContextFormat.ageGroup("сорок пять"))
        assertNull(HelperContextFormat.ageGroup("4 5"))
        assertNull(HelperContextFormat.ageGroup("45,5"))
        assertNull(HelperContextFormat.ageGroup("-45"))
    }

    @Test
    fun `пустое значение и null не дают группы`() {
        assertNull(HelperContextFormat.ageGroup(""))
        assertNull(HelperContextFormat.ageGroup("   "))
        assertNull(HelperContextFormat.ageGroup(null))
    }

    @Test
    fun `пробелы по краям не мешают разбору`() {
        assertEquals("45–59", HelperContextFormat.ageGroup(" 45 "))
        assertEquals("60+", HelperContextFormat.ageGroup("\t60\n"))
    }

    @Test
    fun `группа не содержит точного возраста`() {
        // Главное свойство правки: ни одно значение не возвращается как есть.
        val groups = listOf("17", "25", "35", "50", "70").map {
            HelperContextFormat.ageGroup(it)
        }

        groups.forEachIndexed { index, group ->
            assertFalse(
                "Группа «$group» повторяет точный возраст",
                group == listOf("17", "25", "35", "50", "70")[index]
            )
        }
    }
}
