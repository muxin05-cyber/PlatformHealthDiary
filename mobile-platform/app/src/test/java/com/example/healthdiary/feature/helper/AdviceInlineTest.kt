package com.example.healthdiary.feature.helper

import com.example.healthdiary.feature.helper.domain.AdviceEmphasis
import com.example.healthdiary.feature.helper.domain.AdviceInline
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Встроенная разметка ответа Советчика.
 *
 * Модель выделяет важное `**жирным**`, `__подчёркиванием__` и
 * `*курсивом*`. Эти маркеры не должны попадать в текст, но и терять
 * акцент нельзя: разбор — это медицинский текст, где акцент меняет
 * смысл. Проверяются формы, которые реально пишет модель.
 */
class AdviceInlineTest {

    @Test
    fun `обычный текст остаётся одним фрагментом`() {

        val spans = AdviceInline.parse("Сон стал ровнее за неделю.")

        assertEquals(1, spans.size)
        assertEquals("Сон стал ровнее за неделю.", spans[0].text)
        assertEquals(AdviceEmphasis.NONE, spans[0].emphasis)
    }

    @Test
    fun `жирный разбирается и разметка не попадает в текст`() {

        val spans = AdviceInline.parse("Сон **важнее** диеты")

        assertEquals("Сон ", spans[0].text)
        assertEquals(AdviceEmphasis.NONE, spans[0].emphasis)

        assertEquals("важнее", spans[1].text)
        assertEquals(AdviceEmphasis.BOLD, spans[1].emphasis)

        assertEquals(" диеты", spans[2].text)

        assertEquals("Сон важнее диеты", AdviceInline.plain("Сон **важнее** диеты"))
    }

    @Test
    fun `подчёркивание - отдельный вид выделения`() {

        val spans = AdviceInline.parse("__Не пропускайте__ приём лекарств")

        assertEquals(AdviceEmphasis.UNDERLINE, spans.first().emphasis)
        assertEquals("Не пропускайте", spans.first().text)
    }

    @Test
    fun `курсив и код разбираются`() {

        val italic = AdviceInline.parse("Это *не диагноз*")

        assertEquals(AdviceEmphasis.ITALIC, italic[1].emphasis)
        assertEquals("не диагноз", italic[1].text)

        val code = AdviceInline.parse("Показатель `SpO2` в норме")

        assertEquals(AdviceEmphasis.CODE, code[1].emphasis)
        assertEquals("SpO2", code[1].text)
    }

    @Test
    fun `непарные маркеры остаются текстом`() {

        assertEquals(
            "5 * 3 = 15",
            AdviceInline.plain("5 * 3 = 15")
        )

        assertEquals(
            "Одна *звёздочка",
            AdviceInline.plain("Одна *звёздочка")
        )
    }

    @Test
    fun `пустая строка не даёт фрагментов`() {
        assertEquals(0, AdviceInline.parse("").size)
    }
}
