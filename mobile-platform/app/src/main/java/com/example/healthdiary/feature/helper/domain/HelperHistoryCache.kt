package com.example.healthdiary.feature.helper.domain

import com.example.healthdiary.feature.helper.domain.model.ChatMessage
import com.example.healthdiary.feature.helper.domain.model.MessageSender
import com.google.gson.Gson

/**
 * Локальный кэш серверной истории Советчика.
 *
 * Зачем кэш, если сообщения и так лежат в локальной БД: серверная
 * история — это не только свои сообщения. В неё попадают пары,
 * которых на этом устройстве нет: диалог с другого телефона или
 * диалог до переустановки приложения. БД после переустановки пустая,
 * а кэш кладётся в SharedPreferences и тоже пустой — но после первого
 * успешного ответа сервера в нём остаётся последняя история, и при
 * отсутствии сети чат открывается с ней, а не с пустым экраном.
 *
 * [clearedAt] — момент, до которого историю показывать нельзя. Он
 * ставится кнопкой «Удалить историю Советчика»: сервер свои пары не
 * удаляет, и без отсечки удалённый диалог вернулся бы из серверной
 * истории. Всё, что пришло позже (новые сообщения), показывается.
 *
 * Хранится зашифрованным на аккаунт (`PreferencesStore`), потому что
 * это медицинский текст, а не настройки.
 */
data class HelperHistoryCache(
    val clearedAt: Long = 0L,
    val messages: List<ChatMessage> = emptyList()
)

/**
 * JSON-представление кэша истории.
 *
 * Gson выбран не ради удобства: Retrofit в проекте уже
 * на `converter-gson`, и второй сериализатор в приложении не нужен.
 * Формат приватный — его читает только этот файл.
 */
object HelperHistoryCacheCodec {

    private val gson = Gson()

    fun encode(cache: HelperHistoryCache): String =
        gson.toJson(
            CacheJson(
                clearedAt = cache.clearedAt,
                messages = cache.messages.map { message ->
                    MessageJson(
                        id = message.id,
                        sender = message.sender.name,
                        text = message.text,
                        timestamp = message.timestamp
                    )
                }
            )
        )

    /**
     * Разбирает кэш.
     *
     * @return кэш либо `null`, если записи нет или она повреждена:
     *         вызывающий код в этом случае просто открывает чат
     *         с локальной историей.
     */
    fun decode(json: String?): HelperHistoryCache? {

        val raw = json?.takeIf { it.isNotBlank() } ?: return null

        val parsed = runCatching {
            gson.fromJson(raw, CacheJson::class.java)
        }.getOrNull() ?: return null

        val messages = parsed.messages
            .orEmpty()
            .mapNotNull { it.toChatMessage() }
            /*
             * Кэш не должен перерасти лимит показа: сервер однажды
             * начнёт отдавать больше, а файл prefs — расти.
             */
            .takeLast(HelperHistory.HISTORY_LIMIT)

        return HelperHistoryCache(
            clearedAt = parsed.clearedAt.coerceAtLeast(0L),
            messages = messages
        )
    }

    private fun MessageJson.toChatMessage(): ChatMessage? {

        val messageId = id?.takeIf { it.isNotBlank() } ?: return null
        val messageText = text?.takeIf { it.isNotBlank() } ?: return null

        val messageSender = runCatching {
            MessageSender.valueOf(sender.orEmpty())
        }.getOrNull() ?: return null

        // Без времени сообщение встанет в 1970 год — лучше потерять его.
        if (timestamp <= 0L) return null

        return ChatMessage(
            id = messageId,
            text = messageText,
            sender = messageSender,
            timestamp = timestamp
        )
    }

    /*
     * Все параметры с значениями по умолчанию: у класса есть
     * настоящий конструктор без аргументов, поэтому Gson не создаёт
     * объект через Unsafe и не оставляет поля `null`. Иначе старый
     * файл без нового поля разбирался бы в объект с `messages = null`.
     */
    internal class CacheJson(
        var clearedAt: Long = 0L,
        var messages: List<MessageJson>? = null
    )

    internal class MessageJson(
        var id: String? = null,
        var sender: String? = null,
        var text: String? = null,
        var timestamp: Long = 0L
    )
}
