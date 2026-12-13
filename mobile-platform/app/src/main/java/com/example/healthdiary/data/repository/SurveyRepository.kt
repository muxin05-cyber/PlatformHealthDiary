package com.example.healthdiary.data.repository

import android.content.ContentValues
import android.util.Log
import com.example.healthdiary.core.security.AccountAccess
import com.example.healthdiary.core.security.CryptoManager
import com.example.healthdiary.core.security.RecordAad
import com.example.healthdiary.core.storage.AppDatabase
import com.example.healthdiary.core.storage.QuestionImageLoader
import com.example.healthdiary.core.telemetry.Breadcrumbs
import com.example.healthdiary.core.util.DateFormats
import com.example.healthdiary.data.remote.api.SurveysApi
import com.example.healthdiary.data.remote.dto.CatalogItemDto
import com.example.healthdiary.data.remote.dto.MySurveyItemDto
import com.example.healthdiary.data.remote.dto.RedeemRequestDto
import com.example.healthdiary.data.remote.dto.SurveyInstanceDto
import com.example.healthdiary.data.remote.dto.SurveyQuestionDto
import com.example.healthdiary.data.remote.dto.SurveyRuleDto
import com.example.healthdiary.data.remote.dto.SurveySearchItemDto
import com.example.healthdiary.data.remote.serverErrorText
import com.example.healthdiary.data.remote.remoteResult
import com.example.healthdiary.data.remote.breadcrumbFailure
import com.example.healthdiary.data.remote.toUserMessage
import com.example.healthdiary.feature.home.domain.model.SurveyType
import com.example.healthdiary.feature.surveys.domain.SurveyInstanceCandidate
import com.example.healthdiary.feature.surveys.domain.SurveyRepeat
import com.google.gson.Gson
import com.example.healthdiary.core.util.AppDispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException
import java.util.UUID

/**
 * Ответ пользователя для сводки Советчика.
 */
data class RecentAnswer(
    val question: String,
    val answer: String,
    val answeredAt: Long
)

/**
 * Опрос в локальном кэше.
 */
data class CachedSurvey(
    val id: String,
    val date: String,
    val status: String,
    val surveyType: SurveyType,
    val category: String,
    val questionsTotal: Int,
    val questionsAnswered: Int,
    val availableUntil: Long?,
    /** Крайний срок прохождения; null — без ограничения. */
    val deadlineAt: Long?,
    val questions: List<SurveyQuestionDto>,
    val completedAt: Long?,
    /** Реальный статус из БД сервера: active | partial | completed | abandoned. */
    val statusCode: String? = null,
    /**
     * Момент начала прохождения (ISO-8601 с зоной, с сервера).
     * В один день может быть несколько прохождений — время различает
     * карточки. null — старая версия сервера или демо-опрос.
     */
    val startedAt: String? = null,
    /**
     * `surveys.survey_templates.id` — опрос, по которому создано
     * прохождение. По нему «Мои опросы» находят прохождение точным
     * совпадением с `MySurveyItem.templateId`. Хранится внутри
     * `payload_json`, поэтому отдельной колонки БД не требует.
     * null — строка закэширована до v179: работает прежний подбор.
     */
    val templateId: String? = null,
    /**
     * Название опроса (v192): приходит с сервера в `payload_json`.
     * Отдельной колонки не требует. null — старый сервер, демо-опрос
     * или прохождение без шаблона: подписью тогда служит `category`.
     */
    val title: String? = null,
    /**
     * Правила переходов (ветвления) опроса (v224). Приходят в
     * `payload_json` вместе с вопросами; у старого сервера/кэша —
     * пустой список, и прохождение идёт линейно.
     */
    val rules: List<SurveyRuleDto> = emptyList(),
    /**
     * Адаптивный повтор (миграция 35): `full` | `focused`. Приходит в
     * `payload_json`; null — строка закэширована до появления поля.
     */
    val repeatType: String? = null,
    /**
     * Флаг сервера `isFocused` как есть: `true` — прохождение короткое.
     * Хранится отдельно от [repeatType], чтобы не выдумывать решение
     * сервера; итоговое условие — в [isFocused].
     */
    val isFocusedFlag: Boolean = false,
    /**
     * Длина цикла адаптивного режима в днях. Сервер пока её в
     * прохождении не присылает, поэтому обычно null.
     */
    val repeatCycleDays: Int? = null
) {

    /**
     * Короткое прохождение: только вопросы с низким баллом. Условие
     * общее для всех экранов — [SurveyRepeat].
     */
    val isFocused: Boolean get() = SurveyRepeat.isFocused(repeatType, isFocusedFlag)

    val isCompleted: Boolean get() = status == SurveyRepository.STATUS_COMPLETED

    /** Опрос начат, но не завершён (сервер: partial). */
    val isPartial: Boolean get() = statusCode == "partial"

    /** Опрос заброшен (сервер: abandoned). */
    val isAbandoned: Boolean get() = statusCode == "abandoned"

    /** Срок прохождения в миллисекундах: из БД или конец дня опроса. */
    fun effectiveDeadline(): Long? =
        deadlineAt ?: com.example.healthdiary.core.util.DateFormats
            .endOfDayMillis(date)

    fun toDto(): SurveyInstanceDto = SurveyInstanceDto(
        id = id,
        date = date,
        status = status,
        questionsTotal = questionsTotal,
        questionsAnswered = questionsAnswered,
        questions = questions,
        surveyType = surveyType,
        category = category,
        statusCode = statusCode,
        startedAt = startedAt,
        templateId = templateId,
        title = title,
        rules = rules,
        repeatType = repeatType,
        isFocused = isFocusedFlag,
        repeatCycleDays = repeatCycleDays
    )
}

/**
 * Строка кэша в виде кандидата для подбора прохождения
 * ([com.example.healthdiary.feature.surveys.domain.pickSurveyInstance]).
 *
 * Нужна в двух местах: «Мои опросы» ищут прохождение по нажатию на
 * карточку, а проверка назначений ([SurveyAssignmentWatcher]) — решает,
 * хватает ли закэшированных определений, чтобы открыть опрос без сети.
 */
fun CachedSurvey.toCandidate(): SurveyInstanceCandidate =
    SurveyInstanceCandidate(
        id = id,
        templateId = templateId,
        category = category,
        questionsTotal = questionsTotal,
        statusCode = statusCode,
        status = status,
        date = date,
        startedAt = startedAt
    )

/**
 * Ответ, который сохраняется в очередь отправки.
 */
data class SavedAnswer(
    val questionId: String,
    val questionText: String,
    val answer: String,
    val answeredAt: Long
)

/**
 * Кэш опросов и ответы пользователя.
 *
 * Источник правды — локальная БД. Сеть лишь пополняет кэш:
 * опросы приходят с запасом на несколько дней (PRELOAD_DAYS),
 * поэтому пропавший интернет не мешает пройти опрос.
 *
 * Прогресс ответов пишется черновиками сразу после каждого
 * выбора: приложение можно закрыть на середине и продолжить
 * с того же места.
 */
class SurveyRepository(
    private val database: AppDatabase,
    private val crypto: CryptoManager,
    private val outboxRepository: OutboxRepository,
    /**
     * Очередь сообщений «прохождение завершено» (v270).
     *
     * Завершение прохождения — отдельное событие для сервера, и оно
     * пишется в ту же транзакцию, что и пометка «завершён» локально:
     * либо в базе есть и статус, и событие, либо ничего.
     */
    private val completionRepository: SurveyCompletionRepository,
    private val api: SurveysApi,
    private val questionImageLoader: QuestionImageLoader,
    private val gson: Gson = Gson(),
    /**
     * Аккаунт, открытый на устройстве. Кэш прохождения содержит
     * медицинские данные (какие опросы назначены, ответы), поэтому
     * репозиторий отдаёт и меняет только данные владельца:
     * чужой `accountId` в вызове — отказ (см. [AccountAccess]).
     */
    private val currentAccountId: () -> String? = { null }
) {

    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Сигнал «список опросов изменился»: прохождение, обновление
     * с сервера, первичное наполнение. Главная подписывается и
     * перечитывает данные, иначе после опроса карточка оставалась
     * бы в состоянии «к прохождению» до перезапуска приложения.
     */
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    private fun notifyChanged() {
        _changes.tryEmit(Unit)
    }

    /**
     * Сообщить экранам, что локальный прогресс прохождения изменился
     * (v289).
     *
     * Пока пациент отвечает, запись идёт в черновики, и дёргать
     * подписчиков на каждый вопрос нельзя: `changes` перечитывает не
     * только Главную и статистику, но и «Мои опросы» — это запрос к
     * серверу. Поэтому сигнал отправляется один раз — когда прохождение
     * закрывают или уходят с экрана незавершённым: карточка на Главной
     * тогда честно показывает «Начат», а статистика — «Отвечено 5 из 8».
     */
    fun progressChanged() {
        notifyChanged()
    }

    /** Данные этого аккаунта можно читать/менять. */
    private fun owns(accountId: String): Boolean =
        AccountAccess.isOwner(accountId, currentAccountId())

    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_COMPLETED = "COMPLETED"

        /**
         * На сколько дней вперёд держим опросы на устройстве.
         */
        const val PRELOAD_DAYS = 3

        /**
         * Префикс зашифрованного `payload_json`.
         *
         * Содержимое прохождения (название опроса, категория, вопросы,
         * правила) — это медицинские данные: по названию анкеты видно
         * диагноз. В базе такие строки лежат AES-GCM-шифротекстом.
         * Префикс начинается с `#`, которого нет в алфавите Base64,
         * поэтому старые (открытые) JSON-строки не спутать с новыми.
         */
        private const val PAYLOAD_ENCRYPTED_PREFIX = "#enc1:"

        private const val DAY_MS = 24 * 60 * 60 * 1000L

        /** Тег журнала: опрос, который не удалось записать в кэш. */
        private const val TAG = "SurveyRepository"

        /**
         * Отказ, когда экран просит данные чужого аккаунта: владелец
         * данных — аккаунт из настроек, а не аргумент вызова
         * ([AccountAccess]). Текст один на все методы, чтобы сообщение
         * в интерфейсе не менялось от того, каким путём его получили.
         */
        private const val FOREIGN_ACCOUNT_TEXT =
            "Этот опрос принадлежит другому аккаунту"

        /**
         * Сколько параметров класть в один `IN (…)`. SQLite по умолчанию
         * принимает не больше 999 параметров на запрос, поэтому пакет id
         * режется на части.
         */
        private const val MAX_SQL_PARAMETERS = 500
    }

    // ── Чтение ──────────────────────────────────────────────────────

    suspend fun cachedSurveys(accountId: String): List<CachedSurvey> =
        withContext(AppDispatchers.io) {

            if (!owns(accountId)) return@withContext emptyList()

            database.readableDatabase.rawQuery(
                "SELECT id, date, status, survey_type, category, " +
                        "questions_total, questions_answered, available_until, " +
                        "payload_json, completed_at, deadline_at " +
                        "FROM ${AppDatabase.TABLE_SURVEYS} " +
                        "WHERE account_id = ? ORDER BY date, id",
                arrayOf(accountId)
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(readSurvey(cursor, accountId))
                    }
                }
            }
        }

    /**
     * Один опрос по идентификатору — без разбора всего кэша.
     * Раньше открытие опроса читало и парсило все строки, что
     * на длинной истории заметно тормозило.
     */
    suspend fun loadSurvey(
        accountId: String,
        surveyId: String
    ): CachedSurvey? = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext null

        database.readableDatabase.rawQuery(
            "SELECT id, date, status, survey_type, category, " +
                    "questions_total, questions_answered, available_until, " +
                    "payload_json, completed_at, deadline_at " +
                    "FROM ${AppDatabase.TABLE_SURVEYS} " +
                    "WHERE id = ? AND account_id = ? LIMIT 1",
            arrayOf(surveyId, accountId)
        ).use { cursor ->
            if (cursor.moveToFirst()) readSurvey(cursor, accountId) else null
        }
    }

    private fun readSurvey(
        cursor: android.database.Cursor,
        accountId: String
    ): CachedSurvey {

        val surveyId = cursor.getString(0).orEmpty()

        val payload = parsePayload(
            stored = cursor.getString(8),
            accountId = accountId,
            surveyId = surveyId
        )

        /*
         * `getString` на старых базах может вернуть null даже для
         * колонок, которые сейчас объявлены NOT NULL. Подставляем
         * пустые значения, чтобы не получить NPE при форматировании.
         */
        return CachedSurvey(
            id = surveyId,
            date = cursor.getString(1).orEmpty(),
            status = cursor.getString(2).orEmpty(),
            surveyType = SurveyType.entries.firstOrNull {
                it.name == cursor.getString(3)
            } ?: SurveyType.daily,
            category = cursor.getString(4).orEmpty(),
            questionsTotal = cursor.getInt(5),
            questionsAnswered = cursor.getInt(6),
            availableUntil = if (cursor.isNull(7)) null else cursor.getLong(7),
            questions = payload?.questions.orEmpty(),
            /*
             * v237: completed_at может отсутствовать в колонке, если
             * прохождение завершено на другом устройстве и пришло
             * только с сервера. Тогда берём момент из payload_json —
             * иначе Home и статистика подменяли дату завершения датой
             * слота.
             */
            completedAt = if (!cursor.isNull(9)) {
                cursor.getLong(9)
            } else {
                payload?.completedAt?.let { DateFormats.epochMillisOfIso(it) }
            },
            deadlineAt = if (cursor.isNull(10)) null else cursor.getLong(10),
            statusCode = payload?.statusCode,
            startedAt = payload?.startedAt,
            templateId = payload?.templateId,
            title = payload?.title,
            /*
             * Gson не вызывает конструктор: у payload из кэша старой
             * версии `rules` будет null, хотя в DTO объявлен пустой
             * список. Нормализуем здесь, чтобы экран прохождения и
             * роутер всегда видели список.
             */
            rules = payload?.rules.orEmpty(),
            /*
             * Поля адаптивного повтора в старом кэше отсутствуют:
             * repeatType остаётся null, флаг — false, и прохождение
             * показывается как полное (бейджа нет).
             */
            repeatType = payload?.repeatType,
            isFocusedFlag = payload?.isFocused == true,
            repeatCycleDays = payload?.repeatCycleDays
        )
    }

    /**
     * Разбирает `payload_json` строки кэша.
     *
     * Новые записи лежат шифротекстом ([PAYLOAD_ENCRYPTED_PREFIX]) —
     * это медицинские данные (название опроса, категория, вопросы).
     * Записи, созданные до версии с шифрованием, — открытый JSON:
     * они читаются как есть, а при следующем обновлении с сервера
     * перезаписываются уже зашифрованными ([upsertSurvey]).
     *
     * Повреждённая или нерасшифровавшаяся строка даёт `null` — карточка
     * опроса остаётся, но без вопросов: это прежнее поведение для
     * битого JSON.
     */
    private fun parsePayload(
        stored: String?,
        accountId: String,
        surveyId: String
    ): SurveyInstanceDto? {

        if (stored.isNullOrBlank()) return null

        val json = if (stored.startsWith(PAYLOAD_ENCRYPTED_PREFIX)) {

            crypto.decryptFor(
                accountId,
                stored.removePrefix(PAYLOAD_ENCRYPTED_PREFIX),
                RecordAad.surveyPayload(accountId, surveyId)
            ) ?: return null

        } else {
            // Запись старого формата: JSON в открытом виде.
            stored
        }

        return runCatching {
            gson.fromJson(json, SurveyInstanceDto::class.java)
        }.getOrNull()
    }

    suspend fun loadDrafts(
        accountId: String,
        surveyId: String
    ): Map<String, String> = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext emptyMap()

        database.readableDatabase.rawQuery(
            "SELECT question_id, answer_encrypted FROM ${AppDatabase.TABLE_ANSWER_DRAFTS} " +
                    "WHERE account_id = ? AND survey_id = ?",
            arrayOf(accountId, surveyId)
        ).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {

                    val questionId = cursor.getString(0)

                    val answer = crypto.decryptFor(
                        accountId,
                        cursor.getString(1),
                        RecordAad.draft(accountId, surveyId, questionId)
                    )

                    if (!answer.isNullOrEmpty()) {
                        put(questionId, answer)
                    }
                }
            }
        }
    }

    /**
     * Сохранённые ответы прохождения — для экрана завершённого опроса.
     *
     * При завершении черновики удаляются, а ответы остаются в очереди
     * отправки (и после успешной отправки тоже, уже со статусом `SENT`),
     * поэтому пройденный опрос открывается и показывается только для
     * чтения. Порядок — порядок ответов пациента, то есть пройденный
     * маршрут, а не порядок вопросов списка.
     *
     * Совпадающее время ответа (`answered_at`) — обычное дело: вся
     * анкета пишется одной транзакцией. Второй ключ сортировки —
     * `rowid`, то есть порядок вставки: `client_id` — случайный UUID,
     * и по нему ответы с одинаковым временем перемешивались.
     *
     * Строки, которые не расшифровываются, пропускаются: остальные
     * ответы должны остаться видимыми.
     */
    suspend fun loadSavedAnswers(
        accountId: String,
        surveyId: String
    ): List<SavedAnswer> = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext emptyList()

        database.readableDatabase.rawQuery(
            "SELECT question_id, question_text_encrypted, answer_encrypted, answered_at " +
                    "FROM ${AppDatabase.TABLE_OUTBOX} " +
                    "WHERE account_id = ? AND survey_id = ? " +
                    "ORDER BY answered_at, rowid",
            arrayOf(accountId, surveyId)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {

                    val questionId = cursor.getString(0)

                    val aad = RecordAad.outbox(accountId, surveyId, questionId)

                    val questionText = crypto.decryptFor(
                        accountId,
                        cursor.getString(1),
                        aad
                    )

                    val answer = crypto.decryptFor(
                        accountId,
                        cursor.getString(2),
                        aad
                    )

                    if (!questionText.isNullOrEmpty() && !answer.isNullOrEmpty()) {
                        add(
                            SavedAnswer(
                                questionId = questionId,
                                questionText = questionText,
                                answer = answer,
                                answeredAt = cursor.getLong(3)
                            )
                        )
                    }
                }
            }
        }
    }

    // ── Ответы для Советчика ────────────────────────────────────────

    /**
     * Ответы пользователя за период — для комплексного анализа
     * в Советчике. Берём очередь отправки: там лежат все ответы
     * (и отправленные, и ещё ожидающие), уже с текстом вопроса.
     */
    suspend fun loadRecentAnswers(
        accountId: String,
        sinceMillis: Long,
        limit: Int = 150
    ): List<RecentAnswer> = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext emptyList()

        database.readableDatabase.rawQuery(
            "SELECT question_text_encrypted, answer_encrypted, answered_at, " +
                    "survey_id, question_id " +
                    "FROM ${AppDatabase.TABLE_OUTBOX} " +
                    "WHERE account_id = ? AND answered_at >= ? " +
                    "ORDER BY answered_at DESC LIMIT ?",
            arrayOf(accountId, sinceMillis.toString(), limit.toString())
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {

                    /*
                     * Текст вопроса и ответ привязаны к своим
                     * идентификаторам (AAD): переставленная строка
                     * не расшифруется и не попадёт в сводку Советчика
                     * под другим вопросом.
                     */
                    val aad = RecordAad.outbox(
                        accountId = accountId,
                        surveyId = cursor.getString(3),
                        questionId = cursor.getString(4)
                    )

                    val question = crypto
                        .decryptFor(accountId, cursor.getString(0), aad)
                        .orEmpty()

                    val answer = crypto
                        .decryptFor(accountId, cursor.getString(1), aad)
                        .orEmpty()

                    if (answer.isNotEmpty()) {
                        add(
                            RecentAnswer(
                                question = question,
                                answer = answer,
                                answeredAt = cursor.getLong(2)
                            )
                        )
                    }
                }
            }
        }
    }

    // ── Обновление из сети ──────────────────────────────────────────

    /**
     * Пробует получить опросы с сервера. Возвращает true, если
     * сеть ответила: тогда кэш пополнен и продлён на PRELOAD_DAYS.
     * Любая ошибка сети — это не ошибка экрана, работаем с кэшем.
     *
     * Запрашивается диапазон «сегодня … +PRELOAD_DAYS», а не только
     * сегодня: сервер разворачивает расписание назначений в
     * прохождения на несколько дней вперёд, и они ложатся в кэш
     * заранее — при пропавшем интернете опросы появятся сами.
     *
     * Запасной путь на старый сервер: если `GET api/surveys` не
     * отвечает (у прежней сборки бэкенда такого эндпоинта нет),
     * пробуем `GET api/surveys/today`, как раньше.
     */
    suspend fun refreshFromServer(accountId: String): Boolean {

        if (!owns(accountId)) return false

        val from = DateFormats.todayIso()
        val to = DateFormats.plusDaysIso(from, PRELOAD_DAYS)

        val remote = runCatching {
            api.getSurveys(from = from, to = to)
        }.onFailure { error ->
            breadcrumbFailure("api/surveys", error)
        }.getOrNull() ?: runCatching {
            api.getTodaySurveys(accountId)
        }.onFailure { error ->
            breadcrumbFailure("api/surveys/today", error)
        }.getOrNull() ?: return false

        Breadcrumbs.event("http:200:api/surveys")

        if (remote.isEmpty()) return true

        val now = System.currentTimeMillis()

        withContext(AppDispatchers.io) {

            /*
             * Состояния существующих строк читаются одним запросом на
             * весь пакет, а не `SELECT` на каждый опрос: обновление
             * десятка прохождений превращалось в десяток отдельных
             * выборок (N+1) и десяток транзакций записи.
             */
            val existingStates = readExistingStates(
                accountId = accountId,
                surveyIds = remote.mapNotNull { it.id }
            )

            val availableUntil = now + PRELOAD_DAYS * DAY_MS

            val db = database.writableDatabase

            /*
             * Одна транзакция на весь пакет. Каждый upsert — это запись
             * с шифрованием payload; без общей транзакции SQLite
             * фиксирует (commit в WAL) каждую строку отдельно, и
             * обновление списка на медленном устройстве заметно
             * тормозит.
             */
            db.beginTransaction()

            try {
                remote.forEach { survey ->

                    /*
                     * Один испорченный опрос не должен отменять записи
                     * остальных: транзакция сохраняет и то, что успело
                     * записаться. Ошибка пишется в журнал — раньше в
                     * этой ветке её не было видно вообще.
                     */
                    val written = runCatching {
                        upsertSurvey(
                            accountId = accountId,
                            survey = survey,
                            availableUntil = availableUntil,
                            existing = survey.id?.let(existingStates::get)
                        )
                    }.onFailure { error ->
                        Log.w(TAG, "Опрос ${survey.id} не записан в кэш", error)
                    }.getOrNull() ?: return@forEach

                    /*
                     * Если сервер прислал один и тот же опрос дважды,
                     * вторая запись должна видеть результат первой —
                     * как при последовательных `SELECT`+`INSERT`.
                     */
                    survey.id?.let { id -> existingStates[id] = written }
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }

            /*
             * Прохождения, которых сервер в окне больше не отдаёт
             * (опрос удалён или архивирован врачом, назначение снято),
             * убираем из кэша: иначе карточка «к прохождению» висела бы
             * на Главной до истечения срока. Осторожные правила —
             * в [SurveyCachePrune].
             */
            runCatching {
                pruneStaleCache(
                    accountId = accountId,
                    fromIso = from,
                    toIso = to,
                    remoteIds = remote.mapNotNull { it.id }.toSet()
                )
            }
        }

        /*
         * Иллюстрации к вопросам подтягиваем заранее: если интернет
         * пропадёт, картинки уже будут на устройстве. Ошибки загрузки
         * не влияют на сами опросы.
         */
        runCatching {
            questionImageLoader.prefetch(
                remote.flatMap { survey ->
                    survey.questions.orEmpty().mapNotNull { it.imageUrl }
                }
            )
        }

        notifyChanged()

        return true
    }

    // ── Каталог и коды доступа ──────────────────────────────────────

    /**
     * Каталог опубликованных опросов. Только сеть, без кэша: список
     * меняется на сервере, а показывать пациенту устаревший каталог
     * опаснее, чем честно сказать «нет связи».
     *
     * @return Result.success со списком либо Result.failure с готовым
     *         текстом ошибки (его можно показать как есть)
     */
    suspend fun catalog(query: String?): Result<List<CatalogItemDto>> =
        remoteResult("Не удалось загрузить каталог опросов", path = "api/surveys/catalog") {
            withContext(AppDispatchers.io) {
                api.getCatalog(query?.trim()?.takeIf { it.isNotEmpty() })
            }
        }

    /**
     * «Взять себе» опрос из каталога.
     *
     * Сервер отвечает назначением (идемпотентно: повтор — то же
     * назначение). После успеха сразу обновляем кэш прохождений,
     * иначе до следующего запуска на Главной не появилась бы
     * карточка нового опроса.
     *
     * @param accountId нужен, чтобы обновить кэш именно этого аккаунта
     */
    suspend fun takeSurvey(accountId: String, templateId: String): Result<Unit> =
        remoteResult("Не удалось взять опрос", path = "api/surveys/take") {

            if (!owns(accountId)) {
                throw IllegalStateException(FOREIGN_ACCOUNT_TEXT)
            }

            withContext(AppDispatchers.io) {
                api.takeSurvey(templateId)
            }

            refreshFromServer(accountId)
            Unit
        }

    // ── Поиск и «Мои опросы» (v178) ─────────────────────────────────

    /**
     * Поиск опросов пациентом: публичные — по названию, автору и
     * точному ID, закрытые — только по точному ID (сервер сам решает,
     * что показывать, перебирать закрытые на клиенте нельзя).
     *
     * Кэша нет намеренно: признак «уже добавлен» и список публичных
     * меняются на сервере, а показывать вчерашний снимок как актуальный
     * в медицинском приложении нельзя.
     *
     * @return Result.success со списком либо Result.failure с готовым
     *         текстом ошибки (его можно показать как есть)
     */
    suspend fun searchSurveys(query: String?): Result<List<SurveySearchItemDto>> =
        remoteResult("Не удалось выполнить поиск", path = "api/surveys/search") {
            withContext(AppDispatchers.io) {
                api.searchSurveys(query?.trim()?.takeIf { it.isNotEmpty() })
            }
        }

    /**
     * Опросы пациента для вкладки «Мои опросы».
     *
     * В отличие от [cachedSurveys] это список **опросов**, а не
     * прохождений: он нужен, чтобы пациент видел всё, что у него есть,
     * включая завершённые и ещё не начатые сегодня. Кэша тоже нет —
     * список короткий, а устаревший статус сбивал бы с толку.
     */
    suspend fun mySurveys(): Result<List<MySurveyItemDto>> =
        remoteResult("Не удалось загрузить мои опросы", path = "api/surveys/mine") {
            withContext(AppDispatchers.io) {
                api.getMySurveys()
            }
        }

    /**
     * Ввод кода доступа. Код работает и для опросов, которые не
     * открыты всем: именно так врач передаёт опрос пациенту.
     */
    suspend fun redeemCode(accountId: String, code: String): Result<Unit> =
        remoteResult("Не удалось получить опрос по коду", path = "api/surveys/redeem") {

            if (!owns(accountId)) {
                throw IllegalStateException(FOREIGN_ACCOUNT_TEXT)
            }

            withContext(AppDispatchers.io) {
                api.redeemCode(RedeemRequestDto(code))
            }

            refreshFromServer(accountId)
            Unit
        }

    // ── Удаление опроса из «Моих опросов» ───────────────────────────

    /**
     * Убрать опрос из «Моих опросов» (`DELETE api/surveys/{templateId}/assignment`).
     *
     * Сначала — сервер: он гасит назначение и его расписание, история
     * прохождений и ответов остаётся у врача. Только после успешного
     * ответа чистится локальный кэш — иначе при обрыве сети опрос
     * исчез бы с экрана, оставаясь назначенным, и сам вернулся бы
     * следующим обновлением («полуудалённое» состояние).
     *
     * Ответ сервера — `204 No Content`, тела нет. Поэтому успех
     * определяется по коду (любой `2xx`), а не по телу: раньше метод
     * `SurveysApi.removeAssignment` возвращал non-null `Unit`, и
     * Retrofit падал с NullPointerException на пустом теле, хотя
     * назначение уже было снято.
     *
     * Удаляются только записи этого шаблона в кэше прохождений и
     * черновики ответов. Очередь отправки (`outbox`) не трогается:
     * уже отвеченное — часть истории пациента, и оно ещё не ушло
     * на сервер.
     *
     * Офлайн — это ошибка, а не очередь: назначение снимает сервер.
     * Поэтому возвращается текст «Нужна сеть…», и пациент спокойно
     * повторит, когда связь появится.
     */
    suspend fun removeMySurvey(
        accountId: String,
        templateId: String
    ): Result<Unit> = remoteResult(
        messageOf = { error -> SurveyRemoval.messageFor(error) },
        path = "api/surveys/assignment"
    ) {

        if (!owns(accountId)) {
            throw IllegalStateException(FOREIGN_ACCOUNT_TEXT)
        }

        withContext(AppDispatchers.io) {

            val response = api.removeAssignment(templateId)

            /*
             * Тело ответа не разбираем: у 204 его нет. Проверяем код —
             * 2xx успех; всё остальное превращаем в HttpException,
             * чтобы тексты ошибок остались те же, что у остальных
             * запросов (`{"error":"..."}` из тела плюс разбор по коду).
             */
            if (!SurveyRemoval.isSuccessful(response.code())) {
                throw HttpException(response)
            }
        }

        purgeSurveyCache(accountId, templateId)

        notifyChanged()
        Unit
    }

    /**
     * Убирает из локального кэша прохождения и черновики удалённого
     * опроса. Сбой чистки не должен отменять успешное удаление на
     * сервере: список «Моих опросов» приходит с сервера и опрос в нём
     * уже не появится.
     */
    private suspend fun purgeSurveyCache(accountId: String, templateId: String) {

        runCatching {

            val surveyIds = cachedSurveys(accountId)
                .filter {
                    it.templateId == templateId || it.id == templateId
                }
                .map { it.id }

            if (surveyIds.isEmpty()) return@runCatching

            withContext(AppDispatchers.io) {

                val db = database.writableDatabase

                db.beginTransaction()

                try {
                    surveyIds.forEach { surveyId ->
                        db.delete(
                            AppDatabase.TABLE_SURVEYS,
                            "id = ? AND account_id = ?",
                            arrayOf(surveyId, accountId)
                        )
                        db.delete(
                            AppDatabase.TABLE_ANSWER_DRAFTS,
                            "account_id = ? AND survey_id = ?",
                            arrayOf(accountId, surveyId)
                        )
                    }

                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
    }

    // ── Ответы ──────────────────────────────────────────────────────

    suspend fun saveDraft(
        accountId: String,
        surveyId: String,
        questionId: String,
        answer: String
    ) = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext

        val db = database.writableDatabase

        db.insertWithOnConflict(
            AppDatabase.TABLE_ANSWER_DRAFTS,
            null,
            ContentValues().apply {
                put("account_id", accountId)
                put("survey_id", surveyId)
                put("question_id", questionId)
                put(
                    "answer_encrypted",
                    crypto.encryptFor(
                        accountId,
                        answer,
                        RecordAad.draft(accountId, surveyId, questionId)
                    )
                )
                put("updated_at", System.currentTimeMillis())
            },
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )

        /*
         * v289: прогресс незавершённого прохождения.
         *
         * Раньше `questions_answered` писало только завершение
         * (`finishSurvey`), поэтому у начатого опроса на устройстве
         * стояло «отвечено 0 из 8», хотя ответы уже лежали в
         * черновиках: статистика показывала «нет данных о вопросах»,
         * карточка на Главной — «К прохождению» вместо «Начат», а
         * пациент, вернувшись к опросу, не видел прежнего прогресса.
         *
         * `MAX` — потому что значение не должно уменьшаться: сервер
         * может прислать меньшее число (опрос новой версии короче, ответы
         * ещё не улетели), а прогресс уже показан пациенту. Запись идёт
         * той же строкой, что читают Главная, «Мои опросы» и статистика,
         * поэтому прогресс переживает перезапуск и синхронизацию
         * (серверное значение сводится тем же `max`, см. `upsertSurvey`).
         */
        runCatching {
            db.execSQL(
                "UPDATE ${AppDatabase.TABLE_SURVEYS} " +
                        "SET questions_answered = MAX(questions_answered, ?) " +
                        "WHERE id = ? AND account_id = ?",
                arrayOf<Any?>(countDrafts(db, accountId, surveyId), surveyId, accountId)
            )
        }

        Unit
    }

    /** Сколько ответов прохождения лежит в черновиках на устройстве. */
    private fun countDrafts(
        db: android.database.sqlite.SQLiteDatabase,
        accountId: String,
        surveyId: String
    ): Int = runCatching {
        db.rawQuery(
            "SELECT COUNT(*) FROM ${AppDatabase.TABLE_ANSWER_DRAFTS} " +
                    "WHERE account_id = ? AND survey_id = ?",
            arrayOf(accountId, surveyId)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
    }.getOrDefault(0)

    /**
     * Завершение опроса: ответы уходят в очередь отправки,
     * опрос помечается пройденным, черновики удаляются, а серверу
     * ставится в очередь отдельное событие «прохождение завершено»
     * (v270, `POST api/surveys/{instanceId}/complete`).
     *
     * Событие не отправляется отсюда: его отправит синхронизация —
     * после того, как ответы этого прохождения уже приняты сервером
     * (порядок держит `SyncCoordinator`). Поэтому завершение работает
     * в офлайне так же, как ответы: пишется на устройство и уходит
     * при появлении сети.
     *
     * Запись атомарная: либо сохранено всё, либо ничего.
     * @return false, если сохранить не удалось (ответы остаются
     *         в черновиках, экран не должен падать)
     */
    suspend fun finishSurvey(
        accountId: String,
        surveyId: String,
        answers: List<SavedAnswer>
    ): Boolean = withContext(AppDispatchers.io) {

        if (!owns(accountId)) return@withContext false

        val db = database.writableDatabase
        val now = System.currentTimeMillis()

        /*
         * v237: завершение идемпотентно. Повторный вызов (двойной тап,
         * гонка после восстановления экрана) не должен второй раз
         * класть ответы в outbox и не должен создавать второе
         * «прохождение» в статистике.
         *
         * Признаков два: локальный статус «завершён» и **уже
         * накопленные ответы этого прохождения в очереди**. Второй
         * важен, когда строка кэша потеряла статус (переустановка,
         * пересозданный кэш, чистка) — без него прохождение отвечалось
         * бы второй раз, и на сервер ушёл бы второй комплект ответов с
         * новыми `client_id` (идемпотентность сервера их не отсечёт).
         */
        val existingStatus = readExisting(accountId, surveyId)?.status
        val queuedAnswers = countOutboxFor(accountId, surveyId)

        if (CompletionGuard.isDuplicate(existingStatus, queuedAnswers)) {

            runCatching {
                if (existingStatus != STATUS_COMPLETED) {
                    // Строка кэша есть, но статус потерян: отмечаем
                    // прохождение завершённым, не дублируя ответы.
                    db.execSQL(
                        "UPDATE ${AppDatabase.TABLE_SURVEYS} " +
                                "SET status = ?, completed_at = COALESCE(completed_at, ?) " +
                                "WHERE id = ? AND account_id = ?",
                        arrayOf<Any?>(STATUS_COMPLETED, now, surveyId, accountId)
                    )
                }

                db.delete(
                    AppDatabase.TABLE_ANSWER_DRAFTS,
                    "account_id = ? AND survey_id = ?",
                    arrayOf(accountId, surveyId)
                )

                /*
                 * v270: событие «прохождение завершено» ставится в
                 * очередь и здесь. Второй раз его не отправят —
                 * `INSERT OR IGNORE` по ключу `(аккаунт, прохождение)`
                 * оставляет уже существующую строку как есть, а
                 * закрытые (`SENT`/`DROPPED`) повторно не берутся
                 * в отправку. Так повторный финиш не создаёт на
                 * сервере второе событие.
                 */
                completionRepository.enqueueInTransaction(
                    db = db,
                    accountId = accountId,
                    surveyId = surveyId,
                    completedAt = now
                )
            }

            notifyChanged()

            return@withContext true
        }

        /*
         * Любая ошибка записи (битая схема, сбой шифрования, нехватка
         * места) не должна ронять приложение: транзакция откатывается,
         * черновики остаются, пользователь может повторить.
         */
        val saved = runCatching {

            db.beginTransaction()

            try {
                answers.forEach { answer ->
                    db.insertOrThrow(
                        AppDatabase.TABLE_OUTBOX,
                        null,
                        ContentValues().apply {
                            put("client_id", UUID.randomUUID().toString())
                            put("account_id", accountId)
                            put("survey_id", surveyId)
                            put("question_id", answer.questionId)
                            put(
                                "question_text_encrypted",
                                crypto.encryptFor(
                                    accountId,
                                    answer.questionText,
                                    RecordAad.outbox(accountId, surveyId, answer.questionId)
                                )
                            )
                            put(
                                "answer_encrypted",
                                crypto.encryptFor(
                                    accountId,
                                    answer.answer,
                                    RecordAad.outbox(accountId, surveyId, answer.questionId)
                                )
                            )
                            put("answered_at", answer.answeredAt)
                            put("state", OutboxRepository.STATE_PENDING)
                            put("retry_count", 0)
                            put("next_attempt_at", now)
                        }
                    )
                }

                db.execSQL(
                    "UPDATE ${AppDatabase.TABLE_SURVEYS} " +
                            "SET status = ?, questions_answered = ?, completed_at = ? " +
                            "WHERE id = ? AND account_id = ?",
                    arrayOf<Any?>(
                        STATUS_COMPLETED,
                        answers.size,
                        now,
                        surveyId,
                        accountId
                    )
                )

                db.delete(
                    AppDatabase.TABLE_ANSWER_DRAFTS,
                    "account_id = ? AND survey_id = ?",
                    arrayOf(accountId, surveyId)
                )

                /*
                 * v270: «прохождение завершено» для сервера.
                 *
                 * В той же транзакции, что и ответы: событие не может
                 * потеряться между «ответы поставлены в очередь» и
                 * «прохождение отмечено завершённым». Отправляет его
                 * синхронизация — и только после того, как ответы уже
                 * приняты сервером (см. `SyncCoordinator`), поэтому
                 * в офлайне событие просто ждёт своей очереди.
                 */
                val queued = completionRepository.enqueueInTransaction(
                    db = db,
                    accountId = accountId,
                    surveyId = surveyId,
                    completedAt = now
                )

                if (queued) {
                    /* Только факт: ни идентификатора, ни названия опроса. */
                    Breadcrumbs.event("complete:queued")
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }.isSuccess

        if (saved) {
            runCatching { outboxRepository.refreshPendingCount(accountId) }
            notifyChanged()
        }

        saved
    }

    /**
     * Досылает событие «прохождение завершено», если прохождение уже
     * завершено на устройстве, а события в очереди нет (v270).
     *
     * Когда так бывает: опрос завершён сборкой до v270 (запись о
     * завершении тогда не создавалась), или очередь завершений
     * почистили. Пациент открывает экран итога — и сервер узнаёт о
     * завершении при следующей синхронизации.
     *
     * Идемпотентно: существующая строка любого состояния не меняется
     * ([SurveyCompletionGuard.shouldEnqueue]), поэтому повторные
     * открытия экрана не создают новые события.
     *
     * @param completedAt момент завершения из локального кэша
     * @return `true`, если событие добавлено
     */
    suspend fun ensureCompletionQueued(
        accountId: String,
        surveyId: String,
        completedAt: Long
    ): Boolean = completionRepository.enqueue(
        accountId = accountId,
        surveyId = surveyId,
        completedAt = completedAt
    )

    // ── Внутреннее ──────────────────────────────────────────────────

    private data class ExistingSurveyState(
        val status: String?,
        val questionsAnswered: Int,
        val completedAt: Long?,
        val availableUntil: Long?,
        val deadlineAt: Long?
    )

    private fun readExisting(
        accountId: String,
        surveyId: String
    ): ExistingSurveyState? =
        database.readableDatabase.rawQuery(
            "SELECT status, questions_answered, completed_at, " +
                    "available_until, deadline_at " +
                    "FROM ${AppDatabase.TABLE_SURVEYS} " +
                    "WHERE id = ? AND account_id = ? LIMIT 1",
            arrayOf(surveyId, accountId)
        ).use { cursor ->
            if (!cursor.moveToFirst()) {
                null
            } else {
                readExistingState(cursor)
            }
        }

    /**
     * Состояния нескольких строк кэша одним запросом.
     *
     * Нужно обновлению с сервера: раньше на каждый опрос выполнялся
     * отдельный `SELECT` ([readExisting]) — классический N+1, к тому же
     * вне общей транзакции записи.
     *
     * Список id режется по [MAX_SQL_PARAMETERS]: SQLite не принимает
     * больше ~1000 параметров в запросе, а предзагрузка теоретически
     * может принести больше прохождений.
     *
     * @return изменяемая карта id → состояние (её же обновляет
     *         [refreshFromServer] после каждой записи)
     */
    private fun readExistingStates(
        accountId: String,
        surveyIds: List<String>
    ): MutableMap<String, ExistingSurveyState> {

        val states = HashMap<String, ExistingSurveyState>(surveyIds.size)

        if (surveyIds.isEmpty()) return states

        val db = database.readableDatabase

        surveyIds.distinct().chunked(MAX_SQL_PARAMETERS).forEach { chunk ->

            val placeholders = chunk.joinToString(", ") { "?" }

            db.rawQuery(
                "SELECT id, status, questions_answered, completed_at, " +
                        "available_until, deadline_at " +
                        "FROM ${AppDatabase.TABLE_SURVEYS} " +
                        "WHERE account_id = ? AND id IN ($placeholders)",
                (listOf(accountId) + chunk).toTypedArray()
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    states[id] = readExistingState(cursor, offset = 1)
                }
            }
        }

        return states
    }

    /**
     * Читает состояние строки кэша из курсора.
     *
     * @param offset сдвиг первой колонки: в [readExisting] это 0,
     *        в [readExistingStates] — 1 (нулевая колонка там id)
     */
    private fun readExistingState(
        cursor: android.database.Cursor,
        offset: Int = 0
    ): ExistingSurveyState = ExistingSurveyState(
        status = cursor.getString(offset).orEmpty(),
        questionsAnswered = cursor.getInt(offset + 1),
        completedAt = if (cursor.isNull(offset + 2)) null else cursor.getLong(offset + 2),
        availableUntil = if (cursor.isNull(offset + 3)) null else cursor.getLong(offset + 3),
        deadlineAt = if (cursor.isNull(offset + 4)) null else cursor.getLong(offset + 4)
    )

    /**
     * Сколько ответов этого прохождения уже лежит в очереди отправки
     * (в любом состоянии). Ненулевое значение означает, что прохождение
     * уже завершали: второй комплект ответов создавать нельзя.
     */
    private fun countOutboxFor(accountId: String, surveyId: String): Int =
        database.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ${AppDatabase.TABLE_OUTBOX} " +
                    "WHERE account_id = ? AND survey_id = ?",
            arrayOf(accountId, surveyId)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }

    /**
     * Убирает из кэша прохождения, которых больше нет в ответе сервера.
     *
     * Решение принимает [SurveyCachePrune] (чистая функция, покрыта
     * тестами): завершённые прохождения и прохождения, по которым у
     * пациента есть неотправленные ответы или черновики, не трогаются,
     * как и даты вне окна обновления.
     */
    private suspend fun pruneStaleCache(
        accountId: String,
        fromIso: String,
        toIso: String,
        remoteIds: Set<String>
    ) {

        /*
         * Только id, дата и статус — без `payload_json`. Раньше здесь
         * читался весь кэш ([cachedSurveys]), то есть на каждое
         * обновление с сервера расшифровывался и разбирался Gson'ом
         * каждый payload, хотя для решения о чистке нужны три колонки:
         * `isCompleted` — это статус строки, а не поле payload.
         */
        val cached = withContext(AppDispatchers.io) {
            readPruneCandidates(accountId)
        }

        if (cached.isEmpty()) return

        /*
         * «Работа пациента» — неотправленные ответы и незавершённые
         * черновики. Ответы со статусом SENT/FAILED тоже означают, что
         * прохождение отвечено; проверяем любое состояние очереди:
         * завершённые строки в кэше всё равно отсекает isCompleted.
         */
        val workedSurveyIds = withContext(AppDispatchers.io) {

            val ids = mutableSetOf<String>()

            database.readableDatabase.rawQuery(
                "SELECT DISTINCT survey_id FROM ${AppDatabase.TABLE_OUTBOX} " +
                        "WHERE account_id = ?",
                arrayOf(accountId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let(ids::add)
                }
            }

            database.readableDatabase.rawQuery(
                "SELECT DISTINCT survey_id FROM ${AppDatabase.TABLE_ANSWER_DRAFTS} " +
                        "WHERE account_id = ?",
                arrayOf(accountId)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    cursor.getString(0)?.let(ids::add)
                }
            }

            ids
        }

        val staleIds = SurveyCachePrune.staleIds(
            entries = cached.map { survey ->
                SurveyCachePrune.Entry(
                    id = survey.id,
                    date = survey.date,
                    isCompleted = survey.isCompleted,
                    hasLocalWork = survey.id in workedSurveyIds
                )
            },
            remoteIds = remoteIds,
            fromIso = fromIso,
            toIso = toIso
        )

        if (staleIds.isEmpty()) return

        withContext(AppDispatchers.io) {

            val db = database.writableDatabase

            db.beginTransaction()

            try {
                staleIds.forEach { surveyId ->
                    db.delete(
                        AppDatabase.TABLE_SURVEYS,
                        "id = ? AND account_id = ?",
                        arrayOf(surveyId, accountId)
                    )
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    /**
     * Строка кэша, нужная чистке устаревших прохождений: три колонки
     * вместо расшифровки всего `payload_json`.
     */
    private data class PruneCandidate(
        val id: String,
        val date: String,
        val isCompleted: Boolean
    )

    /** Колонки, нужные [SurveyCachePrune], — без payload. */
    private fun readPruneCandidates(accountId: String): List<PruneCandidate> =
        database.readableDatabase.rawQuery(
            "SELECT id, date, status FROM ${AppDatabase.TABLE_SURVEYS} " +
                    "WHERE account_id = ?",
            arrayOf(accountId)
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    add(
                        PruneCandidate(
                            id = id,
                            date = cursor.getString(1).orEmpty(),
                            isCompleted = cursor.getString(2) == STATUS_COMPLETED
                        )
                    )
                }
            }
        }

    /**
     * Записывает прохождение в кэш.
     *
     * @param existing состояние строки до записи (`null` — строки ещё
     *        нет); вызывающий может прочитать состояния пакета одним
     *        запросом и передать сюда — тогда на каждый опрос не
     *        выполняется отдельный `SELECT`
     * @return состояние, которое теперь лежит в строке
     */
    private fun upsertSurvey(
        accountId: String,
        survey: SurveyInstanceDto,
        availableUntil: Long,
        existing: ExistingSurveyState? = null
    ): ExistingSurveyState {
        /*
         * Gson создаёт DTO без вызова конструктора, поэтому поля,
         * объявленные non-null, в битом ответе могут оказаться null.
         * Нормализуем их до первого использования: один испорченный
         * опрос не должен ронять весь `refreshFromServer` (NPE на
         * `surveyType.name`/`category`/`questions`), а в кэш пишется
         * уже чистый снимок.
         */
        val normalized = survey.copy(
            id = survey.id.orEmpty(),
            date = survey.date.orEmpty(),
            status = survey.status.orEmpty(),
            category = survey.category.orEmpty(),
            questions = survey.questions.orEmpty(),
            surveyType = survey.surveyType ?: SurveyType.daily,
            rules = survey.rules.orEmpty()
        )

        val existing = existing ?: readExisting(accountId, normalized.id)

        /*
         * Пустой список вопросов от сервера не должен стирать рабочий
         * кэш: `questions_total > 0`, а «Вопросов нет» на экране
         * означает, что пройти опрос нельзя (см. [SurveyPayloadMerge]).
         * Прежний payload читается только в этом случае — расшифровка
         * каждой строки при каждом обновлении не нужна.
         */
        val payload = if (normalized.questions.isEmpty()) {
            normalized.copy(
                questions = SurveyPayloadMerge.questions(
                    existing = readStoredPayload(accountId, normalized.id)
                        ?.questions
                        .orEmpty(),
                    incoming = normalized.questions
                )
            )
        } else {
            normalized
        }

        // Уже пройденный опрос не возвращаем в «ожидает»:
        // сервер мог ещё не знать про отправку с устройства.
        val status = if (existing?.status == STATUS_COMPLETED) {
            STATUS_COMPLETED
        } else {
            normalized.status
        }

        val normalizedDate = DateFormats.normalizeToIso(normalized.date)
        val deadline = DateFormats.endOfDayMillis(normalizedDate)

        /*
         * «Не терять большее» считается здесь, а не в `put`: те же
         * значения возвращаются вызывающему как новое состояние строки.
         */
        val questionsAnswered = maxOf(payload.questionsAnswered, existing?.questionsAnswered ?: 0)
        val availableUntilValue = maxOf(existing?.availableUntil ?: 0L, availableUntil)
        val deadlineAtValue = maxOf(existing?.deadlineAt ?: 0L, deadline ?: 0L).takeIf { it > 0L }

        /*
         * v237: момент завершения с сервера не теряем. Раньше
         * писалось только локальное значение, поэтому прохождение,
         * завершённое на другом устройстве, навсегда оставалось
         * без completed_at.
         */
        val completedAtValue = maxOf(
            existing?.completedAt ?: 0L,
            payload.completedAt
                ?.let { DateFormats.epochMillisOfIso(it) }
                ?: 0L
        ).takeIf { it > 0L }

        val values = ContentValues().apply {
            put("id", payload.id)
            put("account_id", accountId)
            put("date", normalizedDate)
            put("status", status)
            put("survey_type", payload.surveyType.name)
            put("category", payload.category)
            put("questions_total", payload.questionsTotal)
            put("questions_answered", questionsAnswered)
            put("available_until", availableUntilValue)
            put("deadline_at", deadlineAtValue)
            put("payload_json", encryptPayload(accountId, payload.id, payload))
            put("cached_at", System.currentTimeMillis())
            put("completed_at", completedAtValue)
        }

        database.writableDatabase.insertWithOnConflict(
            AppDatabase.TABLE_SURVEYS,
            null,
            values,
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
        )

        return ExistingSurveyState(
            status = status,
            questionsAnswered = questionsAnswered,
            completedAt = completedAtValue,
            availableUntil = availableUntilValue,
            deadlineAt = deadlineAtValue
        )
    }

    /**
     * Разобранный `payload_json` строки кэша (или `null`, если строки
     * нет, он пуст или не расшифровывается).
     */
    private fun readStoredPayload(
        accountId: String,
        surveyId: String
    ): SurveyInstanceDto? =
        database.readableDatabase.rawQuery(
            "SELECT payload_json FROM ${AppDatabase.TABLE_SURVEYS} " +
                    "WHERE id = ? AND account_id = ? LIMIT 1",
            arrayOf(surveyId, accountId)
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                parsePayload(
                    stored = cursor.getString(0),
                    accountId = accountId,
                    surveyId = surveyId
                )
            } else {
                null
            }
        }

    /**
     * Сериализует прохождение и шифрует его для записи в кэш.
     *
     * Название опроса и категория — медицинские данные (по ним виден
     * диагноз), поэтому в `payload_json` лежит шифротекст с привязкой
     * к аккаунту и id прохождения: строку нельзя переставить в другой
     * аккаунт или в другое прохождение.
     */
    private fun encryptPayload(
        accountId: String,
        surveyId: String,
        survey: SurveyInstanceDto
    ): String {

        val json = gson.toJson(survey)

        val encrypted = crypto.encryptFor(
            accountId,
            json,
            RecordAad.surveyPayload(accountId, surveyId)
        )

        return PAYLOAD_ENCRYPTED_PREFIX + encrypted
    }
}

/**
 * Разбор ответа на удаление опроса
 * (`DELETE api/surveys/{templateId}/assignment`).
 *
 * Сервер отвечает `204 No Content`: тела у ответа нет, поэтому успех
 * определяется только кодом, а не телом. Логика вынесена из
 * [SurveyRepository] отдельно, чтобы её можно было проверить
 * unit-тестом — без Android, базы и сети.
 */
internal object SurveyRemoval {

    /** Текст, когда сервер прислал 404: опроса уже нет. */
    private const val NOT_FOUND_TEXT =
        "Опрос не найден на сервере — возможно, он уже удалён. Обновите список"

    /** Запасной текст для остальных отказов. */
    private const val FALLBACK_TEXT = "Не удалось удалить опрос"

    /**
     * Офлайн — отдельная, понятная подсказка: молчаливое «не удалось»
     * не объясняет, что удаление делает сервер и нужна сеть.
     */
    const val OFFLINE_TEXT =
        "Нужна сеть: опрос удаляется на сервере. Проверьте подключение " +
                "к интернету и повторите"

    /**
     * Успех — любой код `2xx`: основной ответ этого эндпоинта — `204
     * No Content`, но `200` сервер тоже может отдать, и это удаление.
     */
    fun isSuccessful(code: Int): Boolean = code in 200..299

    /**
     * Текст ошибки для пациента: показывается прямо в диалоге
     * подтверждения, поэтому говорит, что случилось и что делать.
     *
     * @param error исключение запроса или [HttpException] с кодом ответа
     */
    fun messageFor(error: Throwable): String = when (error) {

        /*
         * Сеть: UnknownHostException, SocketTimeoutException,
         * ConnectException и т. п. — все наследники IOException.
         */
        is IOException -> OFFLINE_TEXT

        is HttpException -> when (error.code()) {

            /*
             * 404 — шаблона больше нет (удалён врачом или опрос уже
             * убран с другого устройства). Общий «Не найдено» здесь
             * не объясняет, что делать, поэтому текст свой; но если
             * сервер прислал разбор `{"error":"..."}`, показываем его.
             */
            404 -> error.serverErrorText() ?: NOT_FOUND_TEXT

            /*
             * 401/403 и остальные коды — общий разбор приложения:
             * «Сессия истекла — войдите заново», «Недостаточно прав
             * для этого действия», «Сервер временно недоступен…».
             */
            else -> error.toUserMessage(FALLBACK_TEXT)
        }

        else -> error.toUserMessage(FALLBACK_TEXT)
    }
}

/**
 * Когда завершение прохождения повторять нельзя.
 *
 * Раньше признаком служил только локальный статус `COMPLETED`. Если
 * строка кэша теряла статус (переустановка приложения, чистка кэша,
 * повторная запись из старого снимка), прохождение можно было
 * «завершить» второй раз: в очередь уходил второй комплект ответов с
 * **новыми** `client_id`, и идемпотентность сервера (она держится на
 * `client_id`) уже не спасала — у пациента и врача появлялись два
 * набора ответов на один опрос.
 *
 * Вынесено из репозитория отдельным объектом: Android и база не нужны,
 * поведение фиксируется JVM-тестом.
 */
internal object CompletionGuard {

    /**
     * @param localStatus статус строки кэша (PENDING/COMPLETED/…)
     * @param queuedAnswers сколько ответов этого прохождения уже в очереди
     */
    fun isDuplicate(localStatus: String?, queuedAnswers: Int): Boolean =
        localStatus == SurveyRepository.STATUS_COMPLETED || queuedAnswers > 0
}

