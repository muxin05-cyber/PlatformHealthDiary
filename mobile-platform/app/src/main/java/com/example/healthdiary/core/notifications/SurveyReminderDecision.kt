package com.example.healthdiary.core.notifications

/**
 * Решение пациента о напоминании по конкретному опросу (v251).
 *
 * Врач может указать рекомендованное время прохождения; приложение
 * спрашивает, присылать ли уведомление в это время, и запоминает ответ
 * **на устройстве**. Хранится одна пара «шаблон → значение»:
 *  • `"09:00"` — напоминать каждый день в это время;
 *  • `"off"` — решение «не напоминать» (вопрос больше не задаётся);
 *  • `"keep"` — «оставить мои напоминания» (v253): отдельное
 *    напоминание по этому опросу **не создаётся**, пациент продолжает
 *    получать свои обычные напоминания из настроек приложения, а
 *    вопрос больше не задаётся;
 *  • `"later"` — «отложено» (v258): пациент закрыл окно нового
 *    назначения кнопкой «Позже» («Отклонить» в подробностях), и вопрос
 *    про рекомендованное время не задаётся, пока он сам не откроет
 *    опрос.
 *
 * Значения — строки: JSON-объект `{"template-id":"09:00"}` переживает
 * перезапуск, читается и пишется одной строкой prefs и не требует
 * миграции схемы. Ключ — `survey_templates.id` (UUID), поэтому
 * экранирование всё же нужно: строка пишется в JSON вручную.
 *
 * Здесь только чистые функции: разбор, проверка и сборка. Экран,
 * планировщик и получатель будильника используют их, а юнит-тесты
 * (`SurveyReminderDecisionTest`) проверяют без Android.
 */
object SurveyReminderDecision {

    /** Решение «не напоминать»: вопрос по опросу закрыт. */
    const val OFF = "off"

    /**
     * Решение «оставить мои напоминания» (v253).
     *
     * Синоним отказа от **отдельного** правила, а не от напоминаний
     * вообще: расписание из настроек приложения продолжает работать.
     * Именно поэтому значение отдельное, а не `"off"`: `"off"`
     * означал бы «не напоминать и в общие времена», и выбор
     * «оставить как в настройках» молча выключал бы напоминания.
     */
    const val KEEP = "keep"

    /**
     * Решение «отложено» (v258): пациент закрыл окно нового назначения
     * кнопкой «Позже» (или «Отклонить» в подробностях).
     *
     * Это **не** ответ на вопрос о напоминании, а отметка «сейчас не
     * спрашивать»: вопрос «Врач рекомендует проходить в 09:00.
     * Присылать уведомление?» задаётся после закрытия окна назначения,
     * и раньше он всплывал сразу за кнопкой «Позже» — пациент ещё не
     * открыл опрос, а его уже спрашивают про время.
     *
     * Значение живёт в той же карте решений, потому что вопрос
     * откладывается именно по этому опросу. Отдельного будильника оно
     * не создаёт ([timeOf] → null, как у [OFF] и [KEEP]), а снимается
     * тогда, когда пациент сам откроет опрос
     * (`SurveyReminderPrompt.resumeAfterOpen`).
     */
    const val LATER = "later"

    /**
     * Приводит строку к каноничному `"HH:mm"`.
     *
     * @return null, если строка не время: сервер мог прислать мусор,
     *         `"9:00"` (нормализуется в `"09:00"`), `24:00`, пустую
     *         строку или null.
     */
    fun normalizeTime(raw: String?): String? {

        val trimmed = raw?.trim().orEmpty()

        if (trimmed.isEmpty()) return null

        val (hour, minute) = ReminderSchedule.parseTime(trimmed) ?: return null

        return ReminderSchedule.formatTime(hour, minute)
    }

    /**
     * Годится ли значение как решение: `"off"`, `"keep"`, `"later"`
     * или время.
     */
    fun isDecision(value: String?): Boolean =
        value?.trim() == OFF ||
                value?.trim() == KEEP ||
                value?.trim() == LATER ||
                normalizeTime(value) != null

    /**
     * Время из решения.
     *
     * @return `"HH:mm"` для согласия, null — для `"off"`, `"keep"`
     *         (отдельного будильника нет), мусора и отсутствующего
     *         решения
     */
    fun timeOf(value: String?): String? = normalizeTime(value)

    /**
     * Разбор сохранённой строки решений.
     *
     * Разбор намеренно терпимый: битые записи пропускаются, а всё
     * прочитанное до ошибки сохраняется. Из-за одной испорченной пары
     * нельзя терять решения по остальным опросам — иначе пациенту
     * снова зададут уже отвеченные вопросы. Время нормализуется, а
     * пары с невалидным значением отбрасываются: `"off"`, `"keep"` и
     * `"HH:mm"` — единственные допустимые значения.
     *
     * @return решения в порядке появления в строке (пустая карта —
     *         «решённых опросов нет»)
     */
    fun parse(raw: String?): Map<String, String> {

        val text = raw?.trim().orEmpty()

        if (text.length < MIN_DOCUMENT_LENGTH) return emptyMap()
        if (text.first() != '{' || text.last() != '}') return emptyMap()

        val result = LinkedHashMap<String, String>()

        // Индекс последней '}' — за него парсер не выходит.
        val end = text.length - 1
        var index = 1

        while (index < end) {

            while (index < end && (text[index].isWhitespace() || text[index] == ',')) {
                index++
            }

            if (index >= end || text[index] != '"') break

            val key = readString(text, index, end) ?: break
            index = key.second

            while (index < end && text[index].isWhitespace()) index++

            if (index >= end || text[index] != ':') break
            index++

            while (index < end && text[index].isWhitespace()) index++

            if (index >= end || text[index] != '"') break

            val value = readString(text, index, end) ?: break
            index = value.second

            val cleanKey = key.first.trim()
            val cleanValue = normalizeDecision(value.first)

            if (cleanKey.isNotEmpty() && cleanValue != null) {
                result[cleanKey] = cleanValue
            }
        }

        return result
    }

    /**
     * Сборка строки решений.
     *
     * Пары с пустым ключом и невалидным значением не пишутся, ключи
     * сортируются: одна и та же карта всегда даёт одну и ту же строку,
     * и запись без изменений не выглядит изменением.
     *
     * @return `{"id":"09:00",…}`, пустая строка — если решений нет
     */
    fun encode(decisions: Map<String, String>): String {

        val body = decisions.entries
            .mapNotNull { entry ->
                val key = entry.key.trim()
                val value = normalizeDecision(entry.value) ?: return@mapNotNull null
                if (key.isEmpty()) null else key to value
            }
            .sortedBy { it.first }
            .joinToString(",") { (key, value) ->
                "\"${escape(key)}\":\"${escape(value)}\""
            }

        return if (body.isEmpty()) "" else "{$body}"
    }

    /**
     * Значение решения или null, если оно не годится.
     *
     * `"keep"` (оставить напоминания как в настройках) и `"later"`
     * (отложено до открытия опроса) — допустимые значения наравне с
     * `"off"` и временем, иначе ответ пациента не сохранился бы и
     * вопрос задавался заново.
     */
    internal fun normalizeDecision(raw: String?): String? {

        val value = raw?.trim()

        if (value == OFF) return OFF
        if (value == KEEP) return KEEP
        if (value == LATER) return LATER

        return normalizeTime(value)
    }

    /**
     * Читает строку в кавычках, начиная с [start] (индекс `"`).
     *
     * @return текст и индекс сразу после закрывающей кавычки; null —
     *         строка не закрыта до [end]
     */
    private fun readString(
        text: String,
        start: Int,
        end: Int
    ): Pair<String, Int>? {

        val builder = StringBuilder()
        var index = start + 1

        while (index < end) {

            when (val char = text[index]) {

                '\\' -> {
                    index++
                    if (index >= end) return null
                    builder.append(
                        when (text[index]) {
                            'n' -> '\n'
                            't' -> '\t'
                            else -> text[index]
                        }
                    )
                }

                '"' -> return builder.toString() to index + 1

                else -> builder.append(char)
            }

            index++
        }

        return null
    }

    /** Экранирование для JSON-строки (кавычка, обратный слэш, переводы строк). */
    private fun escape(value: String): String = buildString {

        value.forEach { char ->
            when (char) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\t' -> append("\\t")
                else -> append(char)
            }
        }
    }

    /** Минимальная длина документа: `{}` — уже пустой набор. */
    private const val MIN_DOCUMENT_LENGTH = 2
}
