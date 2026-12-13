package com.example.healthdiary.feature.helper.domain

import com.example.healthdiary.feature.helper.domain.model.ChatMessage
import com.example.healthdiary.feature.helper.domain.model.MessageSender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Кодек кэша серверной истории.
 *
 * Кэш лежит в SharedPreferences зашифрованным, но JSON внутри —
 * обычный, и он переживает перезапуск приложения. Значит, старая
 * запись (или запись, сделанная другой версией) не должна ронять
 * открытие чата.
 */
class HelperHistoryCacheCodecTest {

    private val messages = listOf(
        ChatMessage(
            id = "server-1",
            text = "Как улучшить сон?",
            sender = MessageSender.USER,
            timestamp = 1_800_000_000_000L
        ),
        ChatMessage(
            id = "server-2",
            text = "Ложитесь в одно и то же время.",
            sender = MessageSender.ASSISTANT,
            timestamp = 1_800_000_060_000L
        )
    )

    @Test
    fun `кэш переживает кодирование и декодирование`() {

        val cache = HelperHistoryCache(
            clearedAt = 1_700_000_000_000L,
            messages = messages
        )

        val restored = HelperHistoryCacheCodec.decode(
            HelperHistoryCacheCodec.encode(cache)
        )

        assertEquals(cache, restored)
    }

    @Test
    fun `пустой кэш тоже кодируется`() {

        val cache = HelperHistoryCache()

        assertEquals(
            cache,
            HelperHistoryCacheCodec.decode(HelperHistoryCacheCodec.encode(cache))
        )
    }

    @Test
    fun `повреждённая запись не роняет чтение`() {

        assertNull(HelperHistoryCacheCodec.decode(null))
        assertNull(HelperHistoryCacheCodec.decode(""))
        assertNull(HelperHistoryCacheCodec.decode("не json"))
        assertNull(HelperHistoryCacheCodec.decode("{\"messages\": 42}"))
    }

    @Test
    fun `битые сообщения отбрасываются по одному`() {

        val json = """
            {
              "clearedAt": 0,
              "messages": [
                {"id": "ok", "sender": "USER", "text": "Вопрос", "timestamp": 1800000000000},
                {"id": "", "sender": "USER", "text": "Без id", "timestamp": 1800000000000},
                {"id": "no-sender", "sender": "ROBOT", "text": "Не тот автор", "timestamp": 1800000000000},
                {"id": "no-text", "sender": "USER", "text": "", "timestamp": 1800000000000},
                {"id": "no-time", "sender": "USER", "text": "Без времени", "timestamp": 0}
              ]
            }
        """.trimIndent()

        val decoded = HelperHistoryCacheCodec.decode(json)

        assertEquals(listOf("ok"), decoded?.messages?.map { it.id })
    }

    @Test
    fun `кэш не длиннее лимита показа`() {

        val many = (0 until HelperHistory.HISTORY_LIMIT + 10).map { index ->
            ChatMessage(
                id = "server-$index",
                text = "Сообщение $index",
                sender = MessageSender.USER,
                timestamp = 1_800_000_000_000L + index
            )
        }

        val restored = HelperHistoryCacheCodec.decode(
            HelperHistoryCacheCodec.encode(
                HelperHistoryCache(clearedAt = 0L, messages = many)
            )
        )

        assertEquals(HelperHistory.HISTORY_LIMIT, restored?.messages?.size)
        assertEquals(
            "server-${HelperHistory.HISTORY_LIMIT + 9}",
            restored?.messages?.last()?.id
        )
    }
}
