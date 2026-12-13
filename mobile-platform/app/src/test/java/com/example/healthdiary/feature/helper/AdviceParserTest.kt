package com.example.healthdiary.feature.helper

import com.example.healthdiary.feature.helper.domain.AdviceBlock
import com.example.healthdiary.feature.helper.domain.AdviceParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Разбор ответа Советчика на блоки.
 *
 * Парсер превращает обычный текст модели в карточку разбора, поэтому
 * ошибки здесь видны пользователю сразу: лишняя звёздочка в тексте,
 * пропавший пункт списка или «Рекомендация:» без текста.
 * Проверяются не формулировки модели, а формы, которые она реально
 * отдаёт: нумерованные списки, списки с тире, подзаголовки с
 * двоеточием, markdown-выделение.
 */
class AdviceParserTest {

    private val structuredAnswer = """
        Оцени моё состояние

        По ответам за неделю видно, что сон остаётся слабым местом:
        в среднем 6 часов, два пробуждения за ночь.

        Что можно улучшить:
        - Ложитесь и вставайте в одно и то же время.
        - Уберите экран за час до сна.
        - Сократите кофе после 16:00.

        **Рекомендация:** начните с режима сна — он влияет на
        усталость сильнее всего.

        Это наблюдения по вашему дневнику, а не диагноз.
    """.trimIndent()

    @Test
    fun `short reply stays a bubble`() {
        assertNull(
            AdviceParser.parse("Функции Советчика на данный момент недоступны")
        )
    }

    @Test
    fun `welcome message stays a bubble`() {
        assertNull(
            AdviceParser.parse(
                "Здравствуйте! Я ваш персональный помощник. Расскажите, " +
                    "как вы себя чувствуете, или выберите готовый разбор."
            )
        )
    }

    @Test
    fun `structured answer gets title, heading and bullets`() {

        val document = AdviceParser.parse(structuredAnswer)

        requireNotNull(document)

        assertEquals("Оцени моё состояние", document.title)

        val heading = document.blocks
            .filterIsInstance<AdviceBlock.Heading>()
            .first()

        assertEquals("Что можно улучшить", heading.text)

        val bullets = document.blocks
            .filterIsInstance<AdviceBlock.Bullets>()
            .first()

        assertEquals(3, bullets.items.size)
        assertEquals(
            "Ложитесь и вставайте в одно и то же время.",
            bullets.items.first()
        )
    }

    @Test
    fun `markdown decoration is removed`() {

        val document = AdviceParser.parse(structuredAnswer)

        requireNotNull(document)

        assertTrue(
            document.callout?.text?.contains("**") == false
        )

        val allText = document.blocks
            .filterIsInstance<AdviceBlock.Paragraph>()
            .joinToString(" ") { it.text }

        assertTrue(!allText.contains("**"))
        assertTrue(!allText.contains("__"))
    }

    @Test
    fun `recommendation becomes a callout`() {

        val document = AdviceParser.parse(structuredAnswer)

        requireNotNull(document)

        assertEquals("Рекомендация", document.callout?.label)
        assertTrue(
            document.callout?.text?.startsWith("начните с режима сна") == true
        )
    }

    @Test
    fun `numbered list is parsed as bullets`() {

        val document = AdviceParser.parse(
            """
                План на неделю

                1. Спать 7–8 часов.
                2. Гулять 30 минут в день.
                3. Пить воду до обеда.

                Важно: если усталость не пройдёт за две недели,
                обсудите это с врачом.
            """.trimIndent()
        )

        requireNotNull(document)

        assertEquals("План на неделю", document.title)

        val bullets = document.blocks
            .filterIsInstance<AdviceBlock.Bullets>()
            .first()

        assertEquals(
            listOf(
                "Спать 7–8 часов.",
                "Гулять 30 минут в день.",
                "Пить воду до обеда."
            ),
            bullets.items
        )

        assertEquals("Важно", document.callout?.label)
    }

    @Test
    fun `long paragraph without lists still becomes a card`() {

        val longText = "Вы отмечаете усталость почти каждый день. " +
            "В ответах за неделю сон короче семи часов четыре раза из " +
            "семи, а вечером вы чаще выбираете «нет сил». Это не диагноз, " +
            "но повод посмотреть на режим сна и уровень нагрузки. " +
            "Обсудите с врачом, если состояние не меняется."

        val document = AdviceParser.parse(longText)

        requireNotNull(document)

        assertTrue(document.blocks.isNotEmpty())
        assertNull(document.callout)
    }

    @Test
    fun `подпись готового запроса заменяет общую подпись`() {

        val document = AdviceParser.parse(
            raw = structuredAnswer,
            kicker = "Оценка вашего состояния"
        )

        requireNotNull(document)

        assertEquals("Оценка вашего состояния", document.kicker)
    }

    @Test
    fun `встроенное выделение сохраняется для отрисовки`() {

        val document = AdviceParser.parse(
            """
                Короткий совет

                Сон **важнее** диеты, а __режим__ — важнее таблеток.

                Продолжайте наблюдения: это не диагноз и не повод
                отменять препараты.
            """.trimIndent()
        )

        requireNotNull(document)

        val paragraph = document.blocks
            .filterIsInstance<AdviceBlock.Paragraph>()
            .first()

        assertTrue(paragraph.text.contains("**важнее**"))
        assertTrue(paragraph.text.contains("__режим__"))

        assertEquals(
            "Сон важнее диеты, а режим — важнее таблеток.",
            com.example.healthdiary.feature.helper.domain.AdviceInline
                .plain(paragraph.text)
        )
    }
}
