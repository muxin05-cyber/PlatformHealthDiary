package com.example.healthdiary.data.repository

import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.remote.api.HelperApi
import com.example.healthdiary.data.remote.dto.HelperMessageDto
import com.example.healthdiary.feature.helper.domain.HelperHistory
import com.example.healthdiary.feature.helper.domain.HelperHistoryCache
import com.example.healthdiary.feature.helper.domain.HelperHistoryCacheCodec
import com.example.healthdiary.feature.helper.domain.model.ChatMessage
import com.example.healthdiary.feature.helper.domain.model.MessageSender
import com.example.healthdiary.core.util.AppDispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/**
 * Серверная история диалога Советчика.
 *
 * Сервер сохраняет пару «вопрос + ответ» при каждом
 * `POST /api/helper/advice` и отдаёт её `GET /api/helper/history`.
 * До этого клиент жил только локальной БД, и после переустановки
 * чат открывался пустым, хотя диалог был на сервере.
 *
 * Здесь два источника, и они не заменяют друг друга:
 *  • кэш в SharedPreferences — последняя полученная с сервера
 *    история; показывается сразу при открытии экрана, работает без
 *    сети (данные — только этого аккаунта, зашифрованы);
 *  • сеть — обновляет кэш при каждом открытии, если есть токен.
 *
 * Один аккаунт — один ключ кэша: после выхода и входа другим
 * пользователем чужая история не подхватится.
 *
 * Ошибки сети и сервера здесь не превращаются в сообщения об ошибке:
 * история не критична, экран должен открыться с тем, что есть
 * локально. Наружу уходит `null` — «обновить не удалось».
 */
class HelperHistoryRepository(
    private val api: HelperApi,
    private val preferences: PreferencesStore
) {

    /**
     * Текущая серверная история по аккаунтам.
     *
     * Общий на процесс поток, а не поле ViewModel: «Удалить историю»
     * нажимается в Настройках, а экран Советчика к этому моменту
     * уже создан и продолжает жить. Если бы копия истории лежала
     * только в ViewModel, удалённый диалог оставался бы на экране
     * до пересоздания вкладки.
     */
    private val histories = MutableStateFlow<Map<String, HelperHistoryCache>>(
        emptyMap()
    )

    /** История аккаунта для показа в чате (без похода в сеть). */
    fun messages(accountId: String): Flow<List<ChatMessage>> =
        histories
            .map { it[accountId]?.messages.orEmpty() }
            .distinctUntilChanged()

    /**
     * Что показывать из кэша, не обращаясь к сети.
     *
     * Читается синхронно при открытии экрана: это SharedPreferences
     * (быстро) и расшифровка короткого JSON.
     */
    suspend fun cached(accountId: String): HelperHistoryCache = withContext(AppDispatchers.io) {

        val json = runCatching {
            preferences.helperHistoryCacheJson(accountId)
        }.getOrNull()

        val cache = HelperHistoryCacheCodec.decode(json) ?: HelperHistoryCache()

        /*
         * Отсечка «до удаления истории» проверяется ещё раз при
         * чтении: файл мог остаться от версии, которая её не
         * применяла, или кэш мог быть записан в обход [clear].
         */
        val restored = cache.copy(
            messages = HelperHistory.newerThan(cache.messages, cache.clearedAt)
        )

        publish(accountId, restored)

        restored
    }

    /**
     * Загружает историю с сервера и обновляет кэш.
     *
     * @return новый кэш либо `null`, если серверного токена нет
     *         (пользователь не входил на сервер) или запрос
     *         не удался — тогда экран остаётся с кэшем из [cached]
     */
    suspend fun refresh(accountId: String): HelperHistoryCache? =
        withContext(AppDispatchers.io) {

            /*
             * Без токена сервер ответит 401: незачем ходить в сеть
             * и ждать таймаут на каждом открытии экрана.
             */
            if (preferences.serverToken.isNullOrBlank()) return@withContext null

            val response = runCatching { api.getHistory() }.getOrNull()
                ?: return@withContext null

            val previous = cached(accountId)

            val messages = response
                .mapNotNull { it.toChatMessage() }
                .let { HelperHistory.newerThan(it, previous.clearedAt) }
                /*
                 * Сервер отдаёт последние сообщения, но лимит показа
                 * — решение клиента (`HelperHistory.HISTORY_LIMIT`):
                 * в кэш не пишем больше, чем можем показать.
                 */
                .takeLast(HelperHistory.HISTORY_LIMIT)

            val fresh = HelperHistoryCache(
                clearedAt = previous.clearedAt,
                messages = messages
            )

            runCatching {
                preferences.setHelperHistoryCacheJson(
                    accountId,
                    HelperHistoryCacheCodec.encode(fresh)
                )
            }

            publish(accountId, fresh)

            fresh
        }

    /**
     * «Удалить историю Советчика»: серверные пары удалить нельзя
     * (у API нет такого метода), поэтому запоминаем момент удаления —
     * всё, что сохранено до него, больше не показывается и не
     * кэшируется.
     */
    suspend fun clear(accountId: String) = withContext(AppDispatchers.io) {

        val cache = HelperHistoryCache(
            clearedAt = System.currentTimeMillis(),
            messages = emptyList()
        )

        runCatching {
            preferences.setHelperHistoryCacheJson(
                accountId,
                HelperHistoryCacheCodec.encode(cache)
            )
        }

        publish(accountId, cache)

        Unit
    }

    /** Сохраняет кэш в памяти: экран Советчика обновится сразу. */
    private fun publish(accountId: String, cache: HelperHistoryCache) {
        histories.update { current -> current + (accountId to cache) }
    }

    /**
     * Строка сервера → сообщение чата.
     *
     * Непонятные сообщения отбрасываются по одному, а не роняют всю
     * историю: сервер мог расшириться (новый отправитель, другой
     * формат времени), и один битый элемент не должен оставить
     * пользователя без диалога.
     */
    private fun HelperMessageDto.toChatMessage(): ChatMessage? {

        val messageId = id?.takeIf { it.isNotBlank() } ?: return null
        val messageText = text?.takeIf { it.isNotBlank() } ?: return null

        val messageSender = when (sender?.trim()?.uppercase()) {
            "USER" -> MessageSender.USER
            "ASSISTANT" -> MessageSender.ASSISTANT
            else -> return null
        }

        val createdAt = DateFormats.epochMillisOfIso(timeCreation) ?: return null

        return ChatMessage(
            id = messageId,
            text = messageText,
            sender = messageSender,
            timestamp = createdAt
        )
    }
}
