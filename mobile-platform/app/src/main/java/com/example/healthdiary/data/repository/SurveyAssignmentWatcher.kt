package com.example.healthdiary.data.repository

import com.example.healthdiary.core.diagnostics.AssignmentCheckLog
import com.example.healthdiary.core.diagnostics.AssignmentCheckSource
import com.example.healthdiary.core.notifications.AssignmentReminderScheduler
import com.example.healthdiary.core.storage.PreferencesStore
import com.example.healthdiary.feature.surveys.domain.AssignmentWatch
import com.example.healthdiary.feature.surveys.domain.MySurveyItem
import com.example.healthdiary.feature.surveys.domain.SurveyPrefetch
import com.example.healthdiary.feature.surveys.domain.toItem

/**
 * Результат проверки «Моих опросов» на новые назначения.
 *
 * @param items     весь список как с сервера (экран показывает его);
 * @param fresh     назначения, которых не было в «виденном»: только что
 *                  появились — для уведомления;
 * @param forDialog назначения, для которых диалог «Вам назначен опрос»
 *                  ещё не показан (может включать найденные фоном);
 */
data class AssignmentCheck(
    val items: List<MySurveyItem>,
    val fresh: List<MySurveyItem>,
    val forDialog: List<MySurveyItem>
)

/**
 * Наблюдение за новыми назначениями опросов.
 *
 * Отдельного «потока назначений» сервер не даёт, поэтому проверка —
 * это чтение `GET api/surveys/mine` и сравнение `assignedAt` с
 * сохранённым набором ключей ([AssignmentWatch]). Один и тот же код
 * вызывают экран «Моих опросов» (показывает диалог, когда приложение
 * открыто) и фоновый воркер (показывает уведомление, когда приложение
 * закрыто).
 *
 * <h2>Состояние в prefs</h2>
 *
 *  - «виденные» ключи `шаблон|assignedAt` — чтобы не уведомлять дважды;
 *  - «исходный набор запомнен» — первый успешный ответ запоминается
 *    молча: у пациента могли быть опросы ещё до установки приложения;
 *  - «очередь диалога» — назначения, обнаруженные фоном: диалог
 *    появится при следующем открытии приложения.
 *
 * Всё состояние — на аккаунт: у разных пациентов на одном телефоне
 * разные назначения.
 */
class SurveyAssignmentWatcher(
    private val preferences: PreferencesStore,
    private val surveyRepository: SurveyRepository,
    /**
     * Ежедневные напоминания о необработанном назначении.
     *
     * Необязателен (`null` — напоминания не ставятся): так объект
     * остаётся собираемым в тестах и в любом месте без Android.
     * В приложении передаётся из `AppContainer`.
     */
    private val reminderScheduler: AssignmentReminderScheduler? = null,
    /**
     * Принятие/отклонение назначения (v259): пока пациент не принял
     * опрос, он не показывается в «Моих опросах» и на Главной.
     *
     * Необязателен по той же причине, что и планировщик. Здесь же
     * выполняется одноразовая миграция «всё, что было до обновления, —
     * принято»: проверка назначений — единственное место, через которое
     * проходят и экран, и фоновый воркер.
     */
    private val acceptance: SurveyAcceptanceRepository? = null,
    /**
     * Журнал проверок для экрана «Уведомления и фон».
     *
     * Необязателен, как и остальные необязательные зависимости: так
     * объект остаётся собираемым в тестах. В приложении передаётся из
     * `AppContainer`.
     *
     * Нужен, потому что диагностика показывает **реальные** значения, а
     * запрос к серверу уже прошёл: время, исход и источник проверки
     * нельзя восстановить ни из WorkManager, ни из AlarmManager — там
     * только будущее расписание. Запись делает сам watcher, потому что
     * через него проходят все три пути: экран, воркер и будильник.
     */
    private val checkLog: AssignmentCheckLog? = null
) {

    /**
     * Когда последний раз догружали определения опросов.
     *
     * Проверка назначений вызывается часто (вкладка «Мои опросы»,
     * возврат в приложение, фоновый воркер), а обновление кэша — это
     * ещё один запрос к серверу. Пауза не даёт списку назначений
     * превратиться в поток запросов: подписка экрана на изменения
     * кэша (`SurveyRepository.changes`) сама по себе запускает
     * следующую проверку, и без паузы цикл мог бы не закончиться,
     * если сервер пока не создал прохождение (опрос назначен на
     * будущую дату).
     */
    @Volatile
    private var lastPrefetchAtMs: Long = 0L

    /**
     * Читает список опросов и обновляет состояние «виденного».
     *
     * Заодно догружает определения назначенных опросов
     * ([prefetchDefinitions]): без этого новый опрос, о котором
     * приложение узнало в фоне, открывался бы только при наличии сети.
     *
     * Ошибка сети не трогает сохранённые ключи: иначе неудачный запрос
     * «забыл» бы всё виденное, и следующий успешный показал бы старые
     * назначения как новые.
     *
     * @param source кто проверяет: экран, воркер или будильник. Пишется
     *        в журнал диагностики — по нему видно, какой механизм
     *        доставки реально работал.
     */
    suspend fun check(
        accountId: String,
        /**
         * Помечать ли назначения «виденными» сразу. Фоновый воркер
         * передаёт `false` и вызывает [markSeen] только после того,
         * как уведомление действительно показано; иначе отказ канала
         * или разрешения терял назначение навсегда.
         */
        markSeen: Boolean = true,
        /** Откуда пришла проверка (диагностика). */
        source: AssignmentCheckSource = AssignmentCheckSource.SCREEN
    ): Result<AssignmentCheck> {

        val result = surveyRepository.mySurveys().map { dtos ->

            val check = record(
                accountId = accountId,
                items = dtos.map { it.toItem() },
                markSeen = markSeen
            )

            /*
             * Новое необработанное назначение — ставим цепочку
             * ежедневных напоминаний (5 дней). Делается здесь, а не в
             * воркере: назначение находит и экран, когда приложение
             * открыто, — и тогда напоминания тоже должны быть. Повторная
             * постановка безопасна (одно назначение — одна цепочка).
             */
            if (check.fresh.isNotEmpty()) {
                reminderScheduler?.arm(check.fresh)
            }

            prefetchDefinitions(accountId, check)

            check
        }

        /*
         * Журнал диагностики: одна запись на проверку, без имён и
         * текстов опросов. Пишется здесь, а не у вызывающих: экран,
         * воркер и будильник иначе расходились бы в том, что считать
         * «проверкой».
         */
        result
            .onSuccess { check ->
                checkLog?.recordSuccess(source, check.fresh.size)
            }
            .onFailure { error ->
                checkLog?.recordFailure(
                    source = source,
                    message = error.message ?: "Не удалось проверить назначения"
                )
            }

        return result
    }

    /**
     * Только чтение списка «Моих опросов», без изменения состояния.
     *
     * Нужен воркеру напоминаний: он проверяет, актуально ли ещё
     * назначение, и не должен ни помечать назначения «виденными», ни
     * пополнять очередь диалога — иначе ежедневная проверка «съедала»
     * бы показ диалога при следующем открытии приложения.
     */
    suspend fun peek(): Result<List<MySurveyItem>> =
        surveyRepository.mySurveys().map { dtos -> dtos.map { it.toItem() } }

    /**
     * Догружает прохождения (и вместе с ними вопросы) для назначенных
     * опросов.
     *
     * Два повода: появилось новое назначение либо для активного опроса
     * в кэше нет незавершённого прохождения (см. [SurveyPrefetch]).
     * Ошибка сети/сервера здесь ничего не ломает: список назначений уже
     * прочитан, а следующий запуск попробует снова.
     */
    private suspend fun prefetchDefinitions(
        accountId: String,
        check: AssignmentCheck
    ) {

        val now = System.currentTimeMillis()

        if (now - lastPrefetchAtMs < PREFETCH_INTERVAL_MS) return

        val cached = runCatching {
            surveyRepository.cachedSurveys(accountId).map { it.toCandidate() }
        }.getOrDefault(emptyList())

        /*
         * Пауза отсчитывается и от «проверил — не нужно»: чтение кэша
         * расшифровывает определения всех прохождений, а проверка
         * назначений идёт на каждом показе списка.
         */
        lastPrefetchAtMs = now

        val fresh = check.fresh.isNotEmpty()

        if (!fresh && !SurveyPrefetch.needsRefresh(check.items, cached)) return

        runCatching { surveyRepository.refreshFromServer(accountId) }
    }

    /**
     * Отметить текущий набор назначений «виденным» (уведомление
     * показано). Нужно фоновому воркеру после успешного показа.
     */
    fun markSeen(accountId: String, items: List<MySurveyItem>) {
        preferences.setAssignmentSeenKeys(accountId, AssignmentWatch.keys(items))
    }

    /**
     * Диалог по этому назначению показан (или пациент нажал «Принять» /
     * «Отклонить»): из очереди диалога ключ убирается, уведомления это
     * не касается.
     */
    fun acknowledge(accountId: String, item: MySurveyItem) {

        val key = AssignmentWatch.key(item)
        val pending = preferences.pendingAssignmentDialogKeys(accountId)

        if (key in pending) {
            preferences.setPendingAssignmentDialogKeys(accountId, pending - key)
        }
    }

    private fun record(
        accountId: String,
        items: List<MySurveyItem>,
        markSeen: Boolean
    ): AssignmentCheck {

        val keysNow = AssignmentWatch.keys(items)

        /*
         * v259: одноразовая миграция до любой записи. «Всё, что было до
         * обновления, — принято»: набор «виденного» на этот момент и есть
         * назначения, которые пациент видел раньше. Без миграции у
         * существующих пациентов список «Мои опросы» и Главная опустели бы
         * сразу после обновления приложения.
         */
        acceptance?.ensureMigrated(
            accountId = accountId,
            seenKeys = preferences.assignmentSeenKeys(accountId)
        )

        /*
         * Первый успешный ответ: запоминаем всё молча и считаем это
         * исходным набором. Иначе установка приложения с уже
         * назначенными опросами дала бы диалог и уведомления на каждый
         * из них.
         */
        if (!preferences.isAssignmentBaselineSet(accountId)) {

            preferences.setAssignmentBaselineSet(accountId)
            preferences.setAssignmentSeenKeys(accountId, keysNow)
            preferences.setPendingAssignmentDialogKeys(accountId, emptySet())

            /*
             * Исходный набор — принят: опросы, которые были у пациента до
             * установки/обновления приложения, скрывать не за что.
             */
            acceptance?.acceptAll(accountId, items)

            return AssignmentCheck(items, emptyList(), emptyList())
        }

        /*
         * Сообщаем только о назначениях извне: опрос, который пациент
         * добавил себе сам, — не новость для него. В «виденное» при
         * этом попадают все назначения, иначе своё же добавление
         * всплывало бы диалогом при следующем обновлении.
         */
        val freshAll = AssignmentWatch.fresh(
            seen = preferences.assignmentSeenKeys(accountId),
            items = items
        )

        val fresh = freshAll.filter(AssignmentWatch::shouldNotify)

        /*
         * v259: свой опрос принимается сразу. Пациент только что сам его
         * добавил (поиск, код доступа) и ждёт его в списке — спрашивать
         * «принять ли» бессмысленно, а скрывать добавленное нельзя.
         */
        val own = freshAll.filterNot(AssignmentWatch::shouldNotify)

        if (own.isNotEmpty()) {
            acceptance?.acceptAll(accountId, own)
        }

        /*
         * «Виденное» заменяется текущим набором, а не дополняется:
         * удалённые из «Моих опросов» назначения не должны копиться в
         * prefs вечно. Если опрос удалили и назначили снова, сервер
         * создаст новое назначение с другим `assignedAt` — новый ключ,
         * и уведомление придёт как надо.
         *
         * При markSeen = false оставляем старый набор: воркер отметит
         * его сам, когда уведомление реально покажется.
         */
        if (markSeen) {
            preferences.setAssignmentSeenKeys(accountId, keysNow)
        }

        /*
         * Очередь диалога чистится от назначений, которых в списке уже
         * нет (опрос удалили, пока диалог не показали), и пополняется
         * новыми. Ключи, для которых диалог уже закрыли, сюда не
         * возвращаются: [acknowledge] их убрал.
         */
        val pending = preferences.pendingAssignmentDialogKeys(accountId)

        val pendingNow = pending.intersect(keysNow) + AssignmentWatch.keys(fresh)

        if (pendingNow != pending) {
            preferences.setPendingAssignmentDialogKeys(accountId, pendingNow)
        }

        return AssignmentCheck(
            items = items,
            fresh = fresh,
            forDialog = AssignmentWatch.pending(pendingNow, items)
        )
    }

    private companion object {

        /**
         * Пауза между догрузками определений: чаще раза в 5 минут
         * запрашивать прохождения из-за одной лишь проверки назначений
         * незачем.
         */
        const val PREFETCH_INTERVAL_MS = 5 * 60 * 1000L
    }
}
