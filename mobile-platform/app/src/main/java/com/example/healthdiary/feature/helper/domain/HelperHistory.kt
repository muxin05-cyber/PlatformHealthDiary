package com.example.healthdiary.feature.helper.domain

import com.example.healthdiary.feature.helper.domain.model.ChatMessage
import com.example.healthdiary.feature.helper.domain.model.HelperPreset
import com.example.healthdiary.feature.helper.domain.model.MessageSender
import kotlin.math.abs

/**
 * История диалога Советчика: слияние локальной и серверной.
 *
 * Сервер хранит каждую пару «вопрос + ответ» (helper.messages) и отдаёт
 * её `GET /api/helper/history`, но мобильный клиент до v224 показывал
 * только то, что лежит в локальной БД. После переустановки чат
 * открывался пустым, хотя сервер помнил диалог.
 *
 * Просто сложить два списка нельзя: одни и те же сообщения есть
 * в обоих местах, но с разными идентификаторами. Локальный id —
 * случайный UUID, выданный клиентом при записи в БД; серверный id
 * выдаёт база при сохранении пары. Поэтому дубли ищутся не по id,
 * а по смыслу: тот же автор, тот же текст и близкое время.
 *
 * Правила (чистые функции, покрыты `HelperHistoryTest`):
 *  • серверное сообщение-запрос готового разбора показывается
 *    заголовком пресета, а не служебным промптом со сводкой профиля
 *    (иначе пользователь видел бы стену текста со своими данными);
 *  • серверная копия сообщения, у которой есть локальная пара
 *    (совпал автор, текст и время), не показывается — локальная
 *    остаётся, потому что она уже лежит в БД;
 *  • всё, чего локально нет (диалог с другого устройства или
 *    до переустановки), добавляется;
 *  • результат — в хронологическом порядке и не длиннее
 *    [HISTORY_LIMIT] сообщений: более старые не показываются,
 *    даже если сервер их прислал.
 */
object HelperHistory {

    /**
     * Сколько последних сообщений показываем в чате.
     *
     * 50 сообщений — это 25 пар «вопрос + ответ». Сервер отдаёт
     * последние 30 сообщений (`loadNearHistory`), но лимит нужен
     * и на клиенте: экран не должен зависеть от того, сколько
     * вернул сервер, а локальная БД хранит до 400 строк.
     *
     * Меньше — чат теряет контекст («о чём мы говорили»), больше —
     * переписка становится лентой на десятки экранов, которую
     * пользователь не листает.
     */
    const val HISTORY_LIMIT = 50

    /**
     * Допустимое расхождение времени между локальной и серверной
     * копией одного сообщения.
     *
     * Локальная запись создаётся в момент отправки, серверная —
     * уже после ответа модели: запрос может занять секунды,
     * а «Ответ Советчика печатает…» добавляет ещё 0,6 с. Тридцать
     * минут с запасом покрывают и медленный ответ, и небольшой
     * рассинхрон часов устройства с сервером, но всё ещё не
     * склеивают два осознанных повтора одного и того же вопроса.
     */
    const val DUPLICATE_MATCH_WINDOW_MS = 30 * 60 * 1000L

    /**
     * Текст сообщения для показа.
     *
     * Готовый запрос уходит в модель вместе со сводкой профиля
     * (`HelperPreset.buildPrompt`), и сервер сохраняет именно промпт:
     * в истории он лежал бы огромным блоком с медицинскими данными,
     * которые пользователь не вводил руками. Пользователь видел
     * короткий заголовок пресета — его и восстанавливаем.
     *
     * Заодно это ключ дедупликации: серверный промпт совпадает
     * с локальной записью «Оцени моё состояние».
     */
    fun displayText(sender: MessageSender, text: String): String {

        if (sender != MessageSender.USER) return text

        val trimmed = text.trimStart()

        return HelperPreset.entries
            .firstOrNull { preset -> trimmed.startsWith(preset.instruction) }
            ?.title
            ?: text
    }

    /**
     * Объединяет локальную историю с серверной.
     *
     * @param local сообщения из локальной БД (уже расшифрованные)
     * @param remote сообщения из `GET /api/helper/history`
     * @param limit сколько последних сообщений оставить
     * @return история по возрастанию времени, без дублей,
     *         не длиннее [limit]
     */
    fun merge(
        local: List<ChatMessage>,
        remote: List<ChatMessage>,
        limit: Int = HISTORY_LIMIT
    ): List<ChatMessage> {

        if (limit <= 0) return emptyList()

        val localSorted = local
            .filter { it.text.isNotBlank() }
            .distinctBy { it.id }
            .sortedBy { it.timestamp }

        val localFingerprints = localSorted.map { fingerprint(it) }

        /** Какие локальные сообщения уже «закрыли» серверную копию. */
        val matchedLocal = BooleanArray(localSorted.size)

        val merged = ArrayList<ChatMessage>(localSorted.size + remote.size)

        remote
            .filter { it.text.isNotBlank() }
            .distinctBy { it.id }
            .sortedBy { it.timestamp }
            .forEach { serverMessage ->

                val shown = serverMessage.copy(
                    text = displayText(serverMessage.sender, serverMessage.text)
                )

                val localIndex = localSorted.indices
                    .asSequence()
                    .filter { index ->
                        !matchedLocal[index] &&
                                localFingerprints[index] == fingerprint(shown) &&
                                abs(localSorted[index].timestamp - shown.timestamp) <=
                                DUPLICATE_MATCH_WINDOW_MS
                    }
                    /*
                     * Одинаковых фраз бывает несколько (например, один
                     * и тот же готовый запрос за разные дни): пару ищем
                     * по ближайшему времени, а не по первой попавшейся.
                     */
                    .minByOrNull { index ->
                        abs(localSorted[index].timestamp - shown.timestamp)
                    }

                if (localIndex != null) {
                    matchedLocal[localIndex] = true
                } else {
                    merged += shown
                }
            }

        merged += localSorted

        return merged
            .sortedBy { it.timestamp }
            .takeLast(limit)
    }

    /**
     * Сообщения новее момента [moment] (Unix-время, мс).
     *
     * Нужно после «Удалить историю Советчика»: локальная БД чистится,
     * но сервер старые пары не удаляет, и без отсечки удалённая
     * история вернулась бы в чат при следующей загрузке.
     */
    fun newerThan(
        messages: List<ChatMessage>,
        moment: Long
    ): List<ChatMessage> =
        if (moment <= 0L) messages else messages.filter { it.timestamp > moment }

    /**
     * Ключ сравнения сообщений: автор и текст без лишних пробелов.
     *
     * Id не годится (клиент и сервер выдают разные UUID), а время
     * сравнивается отдельно — с допуском [DUPLICATE_MATCH_WINDOW_MS].
     */
    private fun fingerprint(message: ChatMessage): String =
        "${message.sender.name}\u0000${collapseSpaces(displayText(message.sender, message.text))}"

    private fun collapseSpaces(text: String): String =
        text.replace(Regex("\\s+"), " ").trim()
}
