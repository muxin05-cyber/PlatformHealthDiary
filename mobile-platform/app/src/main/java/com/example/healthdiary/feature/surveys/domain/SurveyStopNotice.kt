package com.example.healthdiary.feature.surveys.domain

import com.example.healthdiary.data.remote.dto.NotificationDto

/**
 * «Врач остановил опрос» — сообщение пациенту.
 *
 * Сервер отдаёт такое уведомление, когда врач останавливает прохождение
 * опроса. Клиент показывает его один раз: заголовок, название опроса и
 * причину. Модель уже разобранная — DTO остаётся в слое сети, а UI не
 * знает ни про JSON, ни про nullable-поля.
 */
data class SurveyStopNotice(
    /** id уведомления на сервере: им отмечается «прочитано». */
    val id: Long,
    /** Вид уведомления (`survey_archived`); сохраняется как есть. */
    val kind: String,
    /** Заголовок с сервера либо умолчание ([SurveyStops.DEFAULT_TITLE]). */
    val title: String,
    /** Полный текст с сервера — запасной вариант, если разобрать нечего. */
    val body: String,
    /** Название опроса; null — сервер его не прислал. */
    val surveyTitle: String?,
    /** Момент создания ISO-8601 для порядка показа; null — неизвестен. */
    val createdAt: String?,
    /** Причина, вырезанная из [body]; null — «Причина:» в тексте нет. */
    val reason: String?
) {

    /** Ключ «уже показано» в настройках устройства. */
    val key: String
        get() = id.toString()
}

/**
 * Чистая логика уведомлений «опрос остановлен».
 *
 * Как и [AssignmentWatch], это объект без Android и сети: маппинг DTO,
 * разбор причины, порядок показа и очередь «показано/прочитано»
 * покрыты юнит-тестами (`SurveyStopNoticeTest`), а ViewModel и
 * репозиторий остаются тонкими. Так поведение можно проверить без
 * устройства и без сервера.
 *
 * <h2>Какие уведомления показываем</h2>
 *
 * Все, что пришли в `unreadOnly=true`, а не только `survey_archived`:
 * сервер сам присылает заголовок и текст, и скрывать новый вид
 * уведомления молча — значит терять сообщение врача только потому,
 * что клиент знает меньше сервера. Непонятные записи (без id) при этом
 * отбрасываются по одной и не роняют весь список.
 */
object SurveyStops {

    /** Вид уведомления «врач остановил опрос». */
    const val KIND_SURVEY_ARCHIVED = "survey_archived"

    /** Заголовок по умолчанию, если сервер его не прислал. */
    const val DEFAULT_TITLE = "Опрос остановлен"

    /** Подпись причины: сервер кладёт её в текст уведомления. */
    const val REASON_MARKER = "Причина:"

    /**
     * DTO → сообщение для показа.
     *
     * @return null, если записи нечего показать: нет id (нечего
     *         отмечать прочитанным) — так отбрасываются битые и чужие
     *         элементы, а не весь ответ сервера.
     */
    fun of(dto: NotificationDto?): SurveyStopNotice? {

        if (dto == null || dto.id <= 0L) return null

        val body = dto.body?.trim().orEmpty()

        return SurveyStopNotice(
            id = dto.id,
            kind = dto.kind?.trim().orEmpty(),
            title = dto.title?.trim().orEmpty().ifBlank { DEFAULT_TITLE },
            body = body,
            surveyTitle = dto.surveyTitle?.trim()?.takeIf { it.isNotEmpty() },
            createdAt = dto.createdAt?.trim()?.takeIf { it.isNotEmpty() },
            reason = reason(body)
        )
    }

    /** Весь ответ сервера → список сообщений (урезанные элементы пропускаются). */
    fun ofAll(items: List<NotificationDto?>?): List<SurveyStopNotice> =
        items.orEmpty().mapNotNull(::of)

    /**
     * Причина из текста уведомления.
     *
     * Сервер собирает текст как «Врач остановил прохождение опроса
     * «Название». Причина: нет необходимости.» — отдельного поля для
     * причины нет. Здесь вырезается всё после последнего
     * [REASON_MARKER] (регистр не важен): в названии опроса тоже могут
     * встретиться слова «причина», и первое вхождение оказалось бы не
     * тем. Пустая причина (маркер без текста) — null, тогда карточка
     * показывает полный текст.
     */
    fun reason(body: String?): String? {

        val text = body?.trim().orEmpty()

        if (text.isEmpty()) return null

        val index = text.lastIndexOf(REASON_MARKER, ignoreCase = true)

        if (index < 0) return null

        return text
            .substring(index + REASON_MARKER.length)
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    /**
     * Порядок показа: свежие первыми.
     *
     * `createdAt` — ISO-8601, поэтому сравнение строк лексикографическое
     * (разбирать даты не нужно и нельзя: `java.time` на API 24
     * недоступен). При равном или отсутствующем времени порядок задаёт
     * id: он у сервера растёт вместе с временем.
     */
    fun ordered(notices: List<SurveyStopNotice>): List<SurveyStopNotice> =
        notices.sortedWith(
            compareByDescending<SurveyStopNotice> { it.createdAt.orEmpty() }
                .thenByDescending { it.id }
        )

    /**
     * Очередь к показу: уведомления, о которых пациенту ещё не
     * сообщали.
     *
     * `shownKeys` — то, что уже показывалось на этом устройстве (в
     * prefs, на аккаунт). Сервер продолжит присылать непрочитанное,
     * пока отметка «прочитано» не дойдёт, и без этой проверки одно и
     * то же сообщение всплывало бы при каждом запуске.
     */
    fun queue(
        shownKeys: Set<String>,
        notices: List<SurveyStopNotice>
    ): List<SurveyStopNotice> =
        ordered(notices.filter { it.key !in shownKeys })

    /** Ближайшее к показу уведомление или null, если очередь пуста. */
    fun next(
        shownKeys: Set<String>,
        notices: List<SurveyStopNotice>
    ): SurveyStopNotice? = queue(shownKeys, notices).firstOrNull()

    /** Набор «показано» с добавленным ключом (идемпотентно). */
    fun afterShown(shownKeys: Set<String>, notice: SurveyStopNotice): Set<String> =
        shownKeys + notice.key

    /** Набор «прочитано» с добавленным ключом (идемпотентно). */
    fun afterRead(pendingKeys: Set<String>, notice: SurveyStopNotice): Set<String> =
        pendingKeys + notice.key

    /** Набор «прочитано» без ключа (сервер подтвердил отметку). */
    fun afterReadConfirmed(
        pendingKeys: Set<String>,
        notice: SurveyStopNotice
    ): Set<String> = pendingKeys - notice.key
}
