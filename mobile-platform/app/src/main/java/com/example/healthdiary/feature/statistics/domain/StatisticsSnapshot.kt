package com.example.healthdiary.feature.statistics.domain

import com.example.healthdiary.data.remote.dto.CategoryStatsDto
import com.example.healthdiary.data.remote.dto.DayStatsDto
import com.google.gson.Gson

/**
 * Сохранённая статистика пациента: последний успешный ответ сервера.
 *
 * Зачем кэш. Статистику считает сервер, и без сети экран раньше
 * показывал только текст ошибки — при пропавшем интернете пациент
 * терял доступ к уже полученным данным. Снимок нужен, чтобы показать
 * их с честной пометкой «данные сохранены тогда-то».
 *
 * Что хранится: категории и дни календаря за конкретный месяц плюс
 * момент сохранения. Снимок привязан к аккаунту и месяцу — чужой или
 * прошломесячный кэш показывать нельзя.
 *
 * Данные медицинские, поэтому в prefs они попадают только в
 * зашифрованном виде (AES-GCM, ключ аккаунта в Keystore); здесь —
 * уже расшифрованная модель.
 *
 * @param monthFromIso первое число месяца, за который снят кэш
 */
data class StatisticsSnapshot(
    val accountId: String,
    val monthFromIso: String,
    val categories: List<CategoryStatsDto>,
    val days: List<DayStatsDto>,
    val cachedAt: Long
) {

    /** Относится ли снимок к тому же месяцу. */
    fun matchesMonth(monthFromIso: String): Boolean =
        this.monthFromIso == monthFromIso

    /** Есть ли в снимке хоть что-то, что стоит показывать. */
    val hasData: Boolean
        get() = categories.isNotEmpty() || days.isNotEmpty()
}

/**
 * Сериализация снимка статистики.
 *
 * Вынесена в чистые функции без Android: разбор JSON проверяется
 * юнит-тестами, а не только руками на телефоне. Шифрование живёт
 * уровнем ниже ([com.example.healthdiary.core.storage.PreferencesStore]),
 * здесь — обычный JSON.
 *
 * Разбор намеренно терпимый: повреждённый или частичный JSON — это
 * «кэша нет», а не падение экрана. Данные медицинские, поэтому лучше
 * показать ошибку сети, чем чужой или испорченный снимок.
 */
object StatisticsSnapshotCodec {

    /** Версия формата: старый снимок после смены формата просто отбросится. */
    const val FORMAT_VERSION = 1

    private val gson = Gson()

    /**
     * Транспортная форма: все поля nullable, чтобы битый JSON не
     * превращался в «пустой, но валидный» снимок.
     */
    private data class Envelope(
        val version: Int? = null,
        val accountId: String? = null,
        val monthFromIso: String? = null,
        val categories: List<CategoryStatsDto?>? = null,
        val days: List<DayStatsDto?>? = null,
        val cachedAt: Long? = null
    )

    fun encode(snapshot: StatisticsSnapshot): String = gson.toJson(
        Envelope(
            version = FORMAT_VERSION,
            accountId = snapshot.accountId,
            monthFromIso = snapshot.monthFromIso,
            categories = snapshot.categories,
            days = snapshot.days,
            cachedAt = snapshot.cachedAt
        )
    )

    /**
     * @return снимок либо null, если JSON пуст, повреждён, другого
     *         формата или в нём нет обязательных полей
     */
    fun decode(json: String?): StatisticsSnapshot? {

        if (json.isNullOrBlank()) return null

        val envelope = runCatching {
            gson.fromJson(json, Envelope::class.java)
        }.getOrNull() ?: return null

        if (envelope.version != FORMAT_VERSION) return null

        val accountId = envelope.accountId?.takeIf { it.isNotBlank() } ?: return null
        val monthFromIso = envelope.monthFromIso?.takeIf { it.isNotBlank() } ?: return null
        val cachedAt = envelope.cachedAt?.takeIf { it > 0L } ?: return null

        return StatisticsSnapshot(
            accountId = accountId,
            monthFromIso = monthFromIso,
            categories = envelope.categories.orEmpty().filterNotNull(),
            days = envelope.days.orEmpty().filterNotNull(),
            cachedAt = cachedAt
        )
    }
}
