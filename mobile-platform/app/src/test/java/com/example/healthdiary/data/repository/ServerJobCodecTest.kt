package com.example.healthdiary.data.repository

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

/**
 * Очереди серверных операций: кодирование записей и классификация
 * ответов. Без Android: и кодек, и классификатор — чистый Kotlin,
 * поэтому проверяются обычными JVM-тестами (см. README).
 */
class ServerJobCodecTest {

    private fun httpError(code: Int): HttpException = HttpException(
        Response.error<Unit>(
            code,
            "{}".toResponseBody("application/json".toMediaType())
        )
    )

    // ── Кодирование ────────────────────────────────────────────────

    @Test
    fun `смена пароля переживает запись и чтение`() {

        val job = PendingPasswordChange(
            accountId = "7f1c0bda-1111-2222-3333-444455556666",
            currentPassword = "Старый пароль 123",
            newPassword = "Новый пароль! 456"
        )

        val decoded = ServerJobCodec.decodePasswordChange(
            ServerJobCodec.encodePasswordChange(job)
        )

        assertEquals(job, decoded)
    }

    @Test
    fun `разделитель и обратная косая черта в пароле не ломают запись`() {

        /*
         * Символ-разделитель полей — управляющий \u0001. Пароль
         * теоретически может содержать и его, и обратную косую черту:
         * запись обязана разбираться без потерь, иначе очередь
         * отправила бы на сервер обрезанный пароль.
         */
        val tricky = "a\u0001b\\c\\s\u0001d"

        val job = PendingPasswordChange(
            accountId = "acc-1",
            currentPassword = tricky,
            newPassword = "\u0001"
        )

        val decoded = ServerJobCodec.decodePasswordChange(
            ServerJobCodec.encodePasswordChange(job)
        )

        assertEquals(tricky, decoded?.currentPassword)
        assertEquals("\u0001", decoded?.newPassword)
    }

    @Test
    fun `удаление аккаунта сохраняет флаг внимания`() {

        val attention = PendingAccountDeletion(
            accountId = "acc-1",
            token = "token-with-=_chars",
            password = "Секрет 12345",
            needsAttention = true
        )

        assertEquals(
            attention,
            ServerJobCodec.decodeAccountDeletion(
                ServerJobCodec.encodeAccountDeletion(attention)
            )
        )

        val plain = attention.copy(needsAttention = false)

        assertEquals(
            plain,
            ServerJobCodec.decodeAccountDeletion(
                ServerJobCodec.encodeAccountDeletion(plain)
            )
        )
    }

    @Test
    fun `пароль в очереди удаления переживает запись и чтение`() {

        /*
         * Пароль уходит на сервер вместе с удалением аккаунта (с v173),
         * поэтому запись обязана вернуть его символ в символ — иначе
         * сервер ответит 401 «Неверный пароль», а данные на сервере
         * останутся.
         */
        val tricky = "a\u0001b\\c\\s\u0001d Пароль"

        val job = PendingAccountDeletion(
            accountId = "acc-1",
            token = "token",
            password = tricky
        )

        assertEquals(
            tricky,
            ServerJobCodec.decodeAccountDeletion(
                ServerJobCodec.encodeAccountDeletion(job)
            )?.password
        )
    }

    @Test
    fun `запись удаления старого формата читается без пароля`() {

        /*
         * До v173 запись была {accountId, token, флаг}. Такие записи
         * могли остаться на устройстве: читаем их с пустым паролем,
         * чтобы обработчик очереди не отправлял заведомо отвергаемый
         * запрос, а сразу показал плашку.
         */
        val legacy = ServerJobCodec.encode(listOf("acc-1", "token", "0"))

        val decoded = ServerJobCodec.decodeAccountDeletion(legacy)

        assertEquals("acc-1", decoded?.accountId)
        assertEquals("token", decoded?.token)
        assertEquals("", decoded?.password)
        assertEquals(false, decoded?.needsAttention)
    }

    @Test
    fun `повреждённая запись не превращается в мусор`() {

        // Не хватает полей — расшифровать нечего.
        assertNull(
            ServerJobCodec.decodePasswordChange(
                ServerJobCodec.encode(listOf("только-аккаунт"))
            )
        )

        // Сломанное экранирование в конце строки.
        assertNull(
            ServerJobCodec.decodePasswordChange("a\\")
        )

        // Неизвестная escape-последовательность.
        assertNull(
            ServerJobCodec.decodePasswordChange("a\\qb")
        )

        assertNull(ServerJobCodec.decodePasswordChange(""))
    }

    // ── Классификация ответов сервера ──────────────────────────────

    @Test
    fun `успешный ответ - операция выполнена`() {
        assertEquals(ServerJobOutcome.OK, ServerJobOutcome.classify(null))
    }

    @Test
    fun `404 при удалении считается успехом`() {
        assertEquals(
            ServerJobOutcome.ALREADY_GONE,
            ServerJobOutcome.classify(httpError(404))
        )
    }

    @Test
    fun `401 и прочие 4xx - сервер отверг`() {
        listOf(400, 401, 403, 409, 422).forEach { code ->
            assertEquals(
                "код $code",
                ServerJobOutcome.REJECTED,
                ServerJobOutcome.classify(httpError(code))
            )
        }
    }

    @Test
    fun `408 и 429 - повторить позже, а не окончательный отказ`() {

        /*
         * Таймаут и ограничение частоты — не приговор: раньше они
         * попадали в REJECTED, обработчик очереди стирал пароль и токен,
         * и удаление аккаунта с изменением пароля терялись навсегда
         * (MOB-03).
         */
        listOf(408, 429).forEach { code ->
            assertEquals(
                "код $code",
                ServerJobOutcome.RETRY,
                ServerJobOutcome.classify(httpError(code))
            )
        }
    }

    @Test
    fun `сеть и 5xx - повторить позже`() {
        assertEquals(
            ServerJobOutcome.RETRY,
            ServerJobOutcome.classify(IOException("нет сети"))
        )

        assertEquals(
            ServerJobOutcome.RETRY,
            ServerJobOutcome.classify(httpError(503))
        )
    }

    @Test
    fun `токены и пароли не попадают в ключи настроек`() {

        /*
         * Проверка формата: в prefs лежит одна строка, а не
         * «accountId:password». Плейнтекст в настройках недопустим —
         * это подсказка для будущих правок, а не проверка шифрования
         * (шифрование делается в AccountQueueProcessor через
         * CryptoManager и в JVM-тестах недоступно).
         */
        val encoded = ServerJobCodec.encodePasswordChange(
            PendingPasswordChange("acc-1", "secret-old", "secret-new")
        )

        assertTrue(encoded.contains("secret-old"))
        assertEquals(2, encoded.count { it == '\u0001' })
    }
}
