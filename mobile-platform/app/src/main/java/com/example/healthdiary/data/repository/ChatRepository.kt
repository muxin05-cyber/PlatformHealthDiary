package com.example.healthdiary.data.repository

import android.content.ContentValues
import com.example.healthdiary.core.security.AccountAccess
import com.example.healthdiary.core.security.CryptoManager
import com.example.healthdiary.core.security.RecordAad
import com.example.healthdiary.core.storage.AppDatabase
import com.example.healthdiary.core.util.AppDispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Сообщение Советчика в локальном хранилище.
 * Текст расшифровывается при чтении.
 */
data class StoredChatMessage(
    val id: String,
    val sender: String,
    val text: String,
    val createdAt: Long
)

/**
 * История общения с Советчиком.
 *
 * Раньше история жила в памяти ViewModel и пропадала при
 * перезапуске, а кнопка «Удалить историю» ничего не удаляла.
 * Теперь она пишется в БД (текст шифруется) и удаляется по
 * запросу из настроек.
 */
class ChatRepository(
    private val database: AppDatabase,
    private val crypto: CryptoManager,
    /** Аккаунт, открытый на устройстве: чужие сообщения не отдаются. */
    private val currentAccountId: () -> String? = { null }
) {

    private val _messages = MutableStateFlow<List<StoredChatMessage>>(emptyList())

    val messages: StateFlow<List<StoredChatMessage>> = _messages.asStateFlow()

    private fun owns(accountId: String): Boolean =
        AccountAccess.isOwner(accountId, currentAccountId())

    suspend fun load(accountId: String) = withContext(AppDispatchers.io) {

        if (!owns(accountId)) {
            _messages.value = emptyList()
            return@withContext
        }

        /*
         * Берём последние сообщения, а не всю историю: она растёт
         * бесконечно, а расшифровывать и держать в памяти тысячи
         * сообщений на телефоне незачем. Порядок восстанавливаем
         * после выборки.
         */
        val messages = database.readableDatabase.rawQuery(
            "SELECT id, sender, text_encrypted, created_at " +
                    "FROM ${AppDatabase.TABLE_CHAT} " +
                    "WHERE account_id = ? " +
                    "ORDER BY created_at DESC, id DESC LIMIT $HISTORY_LIMIT",
            arrayOf(accountId)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {

                    val messageId = cursor.getString(0)

                    /*
                     * Текст привязан к своему id (AAD): переставленная
                     * строка не расшифруется и не выдаст чужой ответ
                     * под другим сообщением. Записи до появления AAD
                     * читаются запасным путём.
                     */
                    val text = crypto.decryptFor(
                        accountId,
                        cursor.getString(2),
                        RecordAad.chat(accountId, messageId)
                    ).orEmpty()

                    add(
                        StoredChatMessage(
                            id = messageId,
                            sender = cursor.getString(1),
                            text = text,
                            createdAt = cursor.getLong(3)
                        )
                    )
                }
            }
        }.asReversed()

        _messages.value = messages
    }

    suspend fun append(
        accountId: String,
        sender: String,
        text: String,
        createdAt: Long = System.currentTimeMillis()
    ): StoredChatMessage? = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext null

        val message = StoredChatMessage(
            id = UUID.randomUUID().toString(),
            sender = sender,
            text = text,
            createdAt = createdAt
        )

        database.writableDatabase.insertOrThrow(
            AppDatabase.TABLE_CHAT,
            null,
            ContentValues().apply {
                put("id", message.id)
                put("account_id", accountId)
                put("sender", sender)
                put(
                    "text_encrypted",
                    crypto.encryptFor(
                        accountId,
                        text,
                        RecordAad.chat(accountId, message.id)
                    )
                )
                put("created_at", createdAt)
            }
        )

        _messages.value = _messages.value + message

        message
    }

    suspend fun clear(accountId: String) = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext

        database.writableDatabase.delete(
            AppDatabase.TABLE_CHAT,
            "account_id = ?",
            arrayOf(accountId)
        )

        _messages.value = emptyList()
    }

    private companion object {
        /** Сколько последних сообщений держим в памяти и показываем. */
        const val HISTORY_LIMIT = 400
    }
}
