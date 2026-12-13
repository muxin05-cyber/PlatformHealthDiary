package com.example.healthdiary.feature.helper

import com.example.healthdiary.feature.helper.domain.AdviceBlock
import com.example.healthdiary.feature.helper.domain.AdviceInline
import com.example.healthdiary.feature.helper.domain.AdviceParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Оформление ответа Советчика (v262): цитаты, код, нумерованные списки
 * и остатки markdown-разметки.
 *
 * Проверяется то, что пациент видит глазами: в переписке не должно быть
 * сырых `**`, `###`, `>` и ``` — они читались как сломанная вёрстка.
 */
class AdviceFormattingTest {

    @Test
    fun `цитата становится отдельным блоком`() {

        val document = AdviceParser.parseLoose(
            """
                Итог недели

                > Важно: давление выше 140/90 — повод позвонить врачу.
                > Не ждите планового приёма.

                Остальное стабильно.
            """.trimIndent()
        )

        requireNotNull(document)

        val quote = document.blocks.filterIsInstance<AdviceBlock.Quote>().first()

        assertEquals(2, quote.lines.size)
        assertEquals(
            "Важно: давление выше 140/90 — повод позвонить врачу.",
            quote.lines.first()
        )

        /* Маркер «>» не попадает в текст. */
        quote.lines.forEach { line ->
            assertFalse(line.startsWith(">"))
        }
    }

    @Test
    fun `блок кода не разбирается как текст`() {

        val document = AdviceParser.parseLoose(
            """
                Показатели за неделю

                ```
                Давление: 138/86
                Пульс: 72
                ```

                Это не диагноз.
            """.trimIndent()
        )

        requireNotNull(document)

        val code = document.blocks.filterIsInstance<AdviceBlock.Code>().first()

        assertEquals("Давление: 138/86\nПульс: 72", code.text)
    }

    @Test
    fun `незакрытый блок кода всё равно показывается`() {

        val document = AdviceParser.parseLoose(
            """
                Данные

                ```
                Давление: 138/86
            """.trimIndent()
        )

        requireNotNull(document)

        assertTrue(
            document.blocks.filterIsInstance<AdviceBlock.Code>().isNotEmpty()
        )
    }

    @Test
    fun `нумерованный список остаётся нумерованным`() {

        val document = AdviceParser.parseLoose(
            """
                План на неделю

                1. Спать 7–8 часов.
                2. Гулять 30 минут.
                3. Пить воду до обеда.
            """.trimIndent()
        )

        requireNotNull(document)

        val bullets = document.blocks.filterIsInstance<AdviceBlock.Bullets>().first()

        assertTrue("номер списка потерялся", bullets.numbered)
        assertEquals(3, bullets.items.size)

        /* Номера в тексте пунктов не остались. */
        bullets.items.forEach { item ->
            assertFalse(item.startsWith("1."))
        }
    }

    @Test
    fun `маркированный список остаётся маркированным`() {

        val document = AdviceParser.parseLoose(
            """
                Что помогает

                - Прогулка
                - Режим сна
            """.trimIndent()
        )

        requireNotNull(document)

        val bullets = document.blocks.filterIsInstance<AdviceBlock.Bullets>().first()

        assertFalse(bullets.numbered)
    }

    @Test
    fun `короткий ответ тоже разбирается`() {

        /*
         * Раньше короткий ответ возвращал null и рисовался сырым
         * текстом: в пузыре оставались `**` и `###`.
         */
        val document = AdviceParser.parseLoose("**Сон** важнее диеты")

        requireNotNull(document)

        assertEquals(
            "Сон важнее диеты",
            document.blocks
                .filterIsInstance<AdviceBlock.Paragraph>()
                .joinToString(" ") { AdviceInline.plain(it.text) }
        )
    }

    @Test
    fun `пустой ответ не даёт документа`() {
        assertEquals(null, AdviceParser.parseLoose("   "))
    }

    @Test
    fun `остатки разметки убираются из текста`() {

        /*
         * Непарные маркеры — самая частая ошибка модели. В тексте их
         * быть не должно.
         */
        assertEquals(
            "Важно проверить давление",
            AdviceInline.plain("**Важно проверить давление")
        )

        assertEquals(
            "Итог недели",
            AdviceInline.plain("### Итог недели")
        )

        assertEquals(
            "Обычный текст",
            AdviceInline.plain("Обычный текст `")
        )
    }

    @Test
    fun `одиночная звёздочка остаётся текстом`() {

        /* Умножение — не разметка. */
        assertEquals(
            "5 * 3 = 15",
            AdviceInline.plain("5 * 3 = 15")
        )
    }

    @Test
    fun `документ разбора всё ещё узнаётся`() {

        /*
         * «Строгий» разбор (карточка) не должен сломаться от появления
         * новых блоков: короткий ответ остаётся пузырём, длинный —
         * карточкой.
         */
        assertNotNull(AdviceParser.parse("**Здравствуйте!** " + "а".repeat(300)))
    }
}
