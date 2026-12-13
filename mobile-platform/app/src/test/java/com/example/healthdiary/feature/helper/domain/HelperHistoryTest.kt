package com.example.healthdiary.feature.helper.domain

import com.example.healthdiary.feature.helper.domain.model.ChatMessage
import com.example.healthdiary.feature.helper.domain.model.HelperPreset
import com.example.healthdiary.feature.helper.domain.model.MessageSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Слияние локальной и серверной истории Советчика.
 *
 * Проверяется именно поведение, которое видит пользователь:
 * диалог не дублируется после выгрузки истории с сервера,
 * приходит в правильном порядке, ограничен по длине
 * и не показывает служебный промпт готового запроса.
 */
class HelperHistoryTest {

    private val baseTime = 1_800_000_000_000L

    private fun message(
        id: String,
        sender: MessageSender,
        text: String,
        minutesFromBase: Long
    ) = ChatMessage(
        id = id,
        text = text,
        sender = sender,
        timestamp = baseTime + minutesFromBase * 60_000L
    )

    @Test
    fun `серверные копии локальных сообщений не дублируются`() {

        val local = listOf(
            message("local-1", MessageSender.USER, "Как мне спать лучше?", 0),
            message("local-2", MessageSender.ASSISTANT, "Ложитесь в одно и то же время.", 1)
        )

        /*
         * Сервер сохраняет пару уже после ответа модели: те же тексты,
         * но другие id и время на пару секунд позже.
         */
        val remote = listOf(
            message("server-1", MessageSender.USER, "Как мне спать лучше?", 0),
            message("server-2", MessageSender.ASSISTANT, "Ложитесь в одно и то же время.", 1)
        )

        val merged = HelperHistory.merge(local, remote)

        assertEquals(2, merged.size)
        assertEquals(listOf("local-1", "local-2"), merged.map { it.id })
    }

    @Test
    fun `сообщения с сервера из прошлой установки добавляются`() {

        val local = listOf(
            message("local-1", MessageSender.USER, "Болит голова", 10)
        )

        val remote = listOf(
            message("server-1", MessageSender.USER, "Как улучшить сон?", -10),
            message("server-2", MessageSender.ASSISTANT, "Совет про сон", -9),
            message("server-3", MessageSender.USER, "Болит голова", 10),
            message("server-4", MessageSender.ASSISTANT, "Ответ про голову", 11)
        )

        val merged = HelperHistory.merge(local, remote)

        assertEquals(
            listOf("server-1", "server-2", "local-1", "server-4"),
            merged.map { it.id }
        )
    }

    @Test
    fun `история идёт в хронологическом порядке`() {

        val remote = listOf(
            message("server-2", MessageSender.ASSISTANT, "Ответ", 5),
            message("server-1", MessageSender.USER, "Вопрос", 4)
        )

        val merged = HelperHistory.merge(emptyList(), remote)

        assertEquals(listOf("server-1", "server-2"), merged.map { it.id })
        assertEquals(merged.map { it.timestamp }.sorted(), merged.map { it.timestamp })
    }

    @Test
    fun `старые сообщения отбрасываются по лимиту`() {

        val remote = (0 until 80).map { index ->
            message(
                id = "server-$index",
                sender = if (index % 2 == 0) MessageSender.USER else MessageSender.ASSISTANT,
                text = "Сообщение $index",
                minutesFromBase = index.toLong()
            )
        }

        val merged = HelperHistory.merge(emptyList(), remote)

        assertEquals(HelperHistory.HISTORY_LIMIT, merged.size)

        assertTrue(
            "Лимит должен оставлять последние сообщения",
            merged.first().timestamp > baseTime
        )
        assertEquals("server-79", merged.last().id)
    }

    @Test
    fun `предел показа положительный и равен пятидесяти`() {

        // Лимит — осознанное решение: 50 сообщений = 25 пар.
        assertEquals(50, HelperHistory.HISTORY_LIMIT)
        assertTrue(HelperHistory.HISTORY_LIMIT > 0)
    }

    @Test
    fun `нулевой лимит не возвращает ничего`() {

        val messages = listOf(
            message("server-1", MessageSender.USER, "Вопрос", 0)
        )

        assertTrue(HelperHistory.merge(messages, messages, limit = 0).isEmpty())
    }

    @Test
    fun `промпт готового запроса показывается заголовком пресета`() {

        val preset = HelperPreset.OVERALL

        val prompt = preset.buildPrompt(
            "Период: последние 7 дней\nОтветы на опросы (1):\n- Как спали? → Плохо"
        )

        assertEquals(
            preset.title,
            HelperHistory.displayText(MessageSender.USER, prompt)
        )

        // Обычная реплика пользователя не меняется.
        assertEquals(
            "Как улучшить сон?",
            HelperHistory.displayText(MessageSender.USER, "Как улучшить сон?")
        )

        // Ответ Советчика тоже не трогаем: его текст — это разбор.
        assertEquals(
            "Рекомендация: больше гулять",
            HelperHistory.displayText(
                MessageSender.ASSISTANT,
                "Рекомендация: больше гулять"
            )
        )
    }

    @Test
    fun `локальный готовый запрос не дублируется серверным промптом`() {

        val preset = HelperPreset.WEEK

        val prompt = preset.buildPrompt("Период: последние 7 дней")

        val local = listOf(
            message("local-1", MessageSender.USER, preset.title, 0),
            message("local-2", MessageSender.ASSISTANT, "Разбор", 1)
        )

        val remote = listOf(
            message("server-1", MessageSender.USER, prompt, 0),
            message("server-2", MessageSender.ASSISTANT, "Разбор", 1)
        )

        val merged = HelperHistory.merge(local, remote)

        assertEquals(2, merged.size)
        assertEquals(
            listOf(preset.title, "Разбор"),
            merged.map { it.text }
        )
    }

    @Test
    fun `удалённая история не возвращается из серверного кэша`() {

        val messages = listOf(
            message("server-1", MessageSender.USER, "Старый вопрос", -60),
            message("server-2", MessageSender.ASSISTANT, "Старый ответ", -59)
        )

        // Момент удаления — сразу после старой переписки.
        val clearedAt = baseTime

        assertTrue(HelperHistory.newerThan(messages, clearedAt).isEmpty())

        val fresh = listOf(
            message("server-3", MessageSender.USER, "Новый вопрос", 5)
        )

        assertEquals(
            listOf("server-3"),
            HelperHistory.newerThan(fresh, clearedAt).map { it.id }
        )

        // Без отметки удаления фильтр ничего не отбрасывает.
        assertEquals(2, HelperHistory.newerThan(messages, 0L).size)
    }

    @Test
    fun `поздний дубль вне окна времени не схлопывается`() {

        /*
         * Один и тот же текст, отправленный повторно через час, —
         * это два разных сообщения: они не должны склеиваться,
         * иначе из истории пропадает законный повтор.
         */
        val local = listOf(
            message("local-1", MessageSender.USER, "Оцени моё состояние", 0)
        )

        val remote = listOf(
            message("server-1", MessageSender.USER, "Оцени моё состояние", 120)
        )

        val merged = HelperHistory.merge(local, remote)

        assertEquals(2, merged.size)
        assertEquals(
            listOf("local-1", "server-1"),
            merged.map { it.id }
        )
    }

    @Test
    fun `разные отправители с одинаковым текстом не смешиваются`() {

        val local = listOf(
            message("local-1", MessageSender.USER, "Спасибо", 0)
        )

        val remote = listOf(
            message("server-1", MessageSender.ASSISTANT, "Спасибо", 0)
        )

        assertEquals(2, HelperHistory.merge(local, remote).size)
    }

    @Test
    fun `пустые сообщения не попадают в историю`() {

        val local = listOf(
            message("local-1", MessageSender.USER, "   ", 0)
        )

        val remote = listOf(
            message("server-1", MessageSender.USER, "", 0)
        )

        assertTrue(HelperHistory.merge(local, remote).isEmpty())
    }
}
