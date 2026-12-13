package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.data.remote.dto.StatisticsHistoryItemDto
import com.google.gson.Gson

/**
 * Локальный кэш истории прохождений.
 *
 * Зачем кэш. Список приходит с сервера, и без сети раздел «История»
 * показывал бы только ошибку — при этом прохождения пациент уже
 * видел, а сервер их не меняет задним числом. Поэтому последний
 * успешный ответ сохраняется на устройстве и показывается сразу при
 * открытии раздела; сеть только обновляет его.
 *
 * Данные медицинские, поэтому в prefs лежит AES-GCM шифротекст с
 * ключом аккаунта ([com.example.healthdiary.core.storage.PreferencesStore]),
 * а здесь — уже расшифрованная модель.
 */
data class StatisticsHistoryCache(
    val entries: List<StatisticsHistoryEntry> = emptyList()
) {

    val isEmpty: Boolean get() = entries.isEmpty()
}

/**
 * JSON-представление кэша истории.
 *
 * Разбор намеренно терпимый: повреждённая или частично заполненная
 * запись — это «кэша нет», а не падение раздела. Формат приватный,
 * читает его только этот файл; версия отбрасывает записи прежнего
 * формата после правок.
 */
object StatisticsHistoryCodec {

    const val FORMAT_VERSION = 1

    private val gson = Gson()

    fun encode(cache: StatisticsHistoryCache): String =
        gson.toJson(
            CacheJson(
                version = FORMAT_VERSION,
                entries = cache.entries.map { entry ->
                    EntryJson(
                        templateId = entry.templateId,
                        title = entry.title,
                        category = entry.category,
                        completedAt = entry.completedAtIso,
                        answers = entry.answers,
                        total = entry.total,
                        removed = entry.removed,
                        expired = entry.expired
                    )
                }
            )
        )

    /**
     * @return кэш либо `null`, если записи нет, она повреждена или
     *         сделана другой версией формата
     */
    fun decode(json: String?): StatisticsHistoryCache? {

        val raw = json?.takeIf { it.isNotBlank() } ?: return null

        val parsed = runCatching {
            gson.fromJson(raw, CacheJson::class.java)
        }.getOrNull() ?: return null

        if (parsed.version != FORMAT_VERSION) return null

        val entries = parsed.entries ?: return null

        return StatisticsHistoryCache(
            entries = entries.mapNotNull { it.toEntry() }
        )
    }

    /**
     * Запись кэша → модель. Маппинг тот же, что у ответа сервера:
     * одна подстановка заголовка, остальное как есть.
     */
    private fun EntryJson.toEntry(): StatisticsHistoryEntry =
        StatisticsHistoryItemDto(
            templateId = templateId,
            title = title,
            category = category,
            completedAt = completedAt,
            answers = answers,
            total = total,
            removed = removed,
            expired = expired
        ).toHistoryEntry()

    /*
     * Все параметры с значениями по умолчанию: у классов есть
     * конструктор без аргументов, поэтому Gson не создаёт объект через
     * Unsafe и не оставляет поля `null`. Иначе старая запись без нового
     * поля разбиралась бы в объект с `entries = null`.
     */
    internal class CacheJson(
        var version: Int = 0,
        var entries: List<EntryJson>? = null
    )

    internal class EntryJson(
        var templateId: String? = null,
        var title: String? = null,
        var category: String? = null,
        var completedAt: String? = null,
        var answers: Int = 0,
        var total: Int = 0,
        var removed: Boolean = false,
        /*
         * Поле добавлено позже: запись прежнего формата его не содержит.
         * Значение по умолчанию `false` — «в старой копии просрочки нет»:
         * карточка останется в истории, если опрос удалён, и не
         * появится, если активен. Формат кэша от этого не меняется:
         * поле дописано в конец и читается терпимо.
         */
        var expired: Boolean = false
    )
}
