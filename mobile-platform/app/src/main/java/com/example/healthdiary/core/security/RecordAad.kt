package com.example.healthdiary.core.security

/**
 * Дополнительные аутентифицируемые данные (AAD) для записей локальной БД.
 *
 * Строки таблиц защищены AES-GCM по содержимому, но идентификаторы
 * (`account_id`, `survey_id`, `question_id`, `id` сообщения) лежат
 * отдельными колонками и сами по себе не зашифрованы. Без привязки к ним
 * шифротекст можно перенести в другую строку: данные того же аккаунта
 * расшифруются «на новом месте». С AAD такой перенос ломает тег GCM, и
 * запись честно считается нерасшифрованной.
 *
 * Формат AAD — часть контракта шифрования: если он изменится, старые
 * записи перестанут читаться. Поэтому он фиксирован, версионирован и
 * покрыт тестами: [VERSION] + `:` + поля, разделённые символом
 * [SEPARATOR], с экранированием самого разделителя и `\`.
 *
 * Модуль не использует android.* и покрыт JVM-тестами.
 */
object RecordAad {

    /** Версия формата: её изменение = новая схема данных. */
    private const val VERSION = "aad1"

    private const val SEPARATOR = '\u001F'

    private const val ESCAPE = '\\'

    /** Очередь отправки (outbox): ответ привязан к своему аккаунту и вопросу. */
    fun outbox(accountId: String, surveyId: String, questionId: String): String =
        join("outbox", accountId, surveyId, questionId)

    /** Черновик ответа: ключ строки — (аккаунт, опрос, вопрос). */
    fun draft(accountId: String, surveyId: String, questionId: String): String =
        join("draft", accountId, surveyId, questionId)

    /** Сообщение Советчика: ключ строки — (аккаунт, id сообщения). */
    fun chat(accountId: String, messageId: String): String =
        join("chat", accountId, messageId)

    /** Кэш прохождения опроса: ключ строки — (аккаунт, id прохождения). */
    fun surveyPayload(accountId: String, surveyId: String): String =
        join("survey", accountId, surveyId)

    private fun join(kind: String, vararg fields: String): String =
        buildString {
            append(VERSION)
            append(SEPARATOR)
            append(escape(kind))
            fields.forEach { field ->
                append(SEPARATOR)
                append(escape(field))
            }
        }

    private fun escape(value: String): String =
        buildString(value.length) {
            value.forEach { symbol ->
                when (symbol) {
                    ESCAPE -> append(ESCAPE).append(ESCAPE)
                    SEPARATOR -> append(ESCAPE).append('s')
                    else -> append(symbol)
                }
            }
        }
}
