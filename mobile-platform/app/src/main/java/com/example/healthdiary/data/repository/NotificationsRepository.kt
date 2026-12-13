package com.example.healthdiary.data.repository

import com.example.healthdiary.core.storage.NotificationsStateStore
import com.example.healthdiary.data.remote.api.NotificationsApi
import com.example.healthdiary.feature.surveys.domain.SurveyStopNotice
import com.example.healthdiary.feature.surveys.domain.SurveyStops
import com.example.healthdiary.core.util.AppDispatchers
import kotlinx.coroutines.withContext

/**
 * Уведомления пациенту от сервера.
 *
 * Первое (и пока единственное) — «врач остановил опрос»: пациент должен
 * понять, почему назначение пропало из «Моих опросов», и увидеть
 * причину. Ошибки сети здесь **не превращаются в сообщение об ошибке**:
 * уведомление не критично для работы экрана, поэтому неудачный запрос
 * тихо оставляет очередь пустой, и попытка повторится при следующем
 * запуске или открытии Главной.
 *
 * <h2>Состояние</h2>
 *
 * Список последних полученных уведомлений — в памяти (повторный показ
 * следующего сообщения не требует сети). «Показано» и «ждёт отметки» —
 * в [NotificationsStateStore] (на аккаунт, переживает перезапуск):
 *
 *  • сервер продолжает отдавать уведомление непрочитанным, пока не
 *    получит `POST .../read`; набор «показано» не даёт одному
 *    сообщению всплывать при каждом запуске;
 *  • если `POST .../read` не удался (нет сети), id остаётся в «ждёт
 *    отметки» и повторяется в [retryPendingReads] — очередь показа от
 *    этого не ломается, следующее сообщение показывается как обычно.
 */
class NotificationsRepository(
    private val api: NotificationsApi,
    private val state: NotificationsStateStore,
    /** Есть ли серверная сессия: без токена запрос всё равно получит 401. */
    private val hasServerToken: () -> Boolean
) {

    /** Последние полученные с сервера уведомления по аккаунтам. */
    private val lastFetched =
        java.util.concurrent.ConcurrentHashMap<String, List<SurveyStopNotice>>()

    /** Сколько уведомлений запрашивать за раз. */
    private val limit: Int = DEFAULT_LIMIT

    /**
     * Загружает непрочитанные уведомления (не чаще одного раза на
     * открытие Главной).
     *
     * Сначала повторяет неотправленные отметки «прочитано» с прошлого
     * запуска. Затем читает `unreadOnly=true`. При ошибке сети или
     * сервера возвращает то, что уже загружено в этом процессе, — и
     * **ничего не помечает показанным**: неудачный запрос не должен
     * «съесть» уведомление навсегда.
     *
     * @return список уведомлений (возможно, пустой)
     */
    suspend fun refresh(accountId: String): List<SurveyStopNotice> =
        withContext(AppDispatchers.io) {

            retryPendingReads(accountId)

            if (!hasServerToken()) return@withContext cached(accountId)

            val response = runCatching {
                api.getNotifications(limit = limit, unreadOnly = true)
            }.getOrNull() ?: return@withContext cached(accountId)

            /*
             * Элементы разбираются по одному: одна урезанная запись не
             * должна лишить пациента остальных уведомлений.
             */
            val notices = SurveyStops.ofAll(response.items)

            lastFetched[accountId] = notices

            notices
        }

    /** Уже загруженные в этом процессе уведомления аккаунта. */
    fun cached(accountId: String): List<SurveyStopNotice> =
        lastFetched[accountId].orEmpty()

    /** Очередь к показу: ещё не показанные, свежие первыми. */
    fun queue(accountId: String): List<SurveyStopNotice> =
        SurveyStops.queue(
            shownKeys = state.notificationsShownIds(accountId),
            notices = cached(accountId)
        )

    /** Следующее сообщение к показу или null, если очередь пуста. */
    fun next(accountId: String): SurveyStopNotice? = queue(accountId).firstOrNull()

    /**
     * Помечает сообщение показанным.
     *
     * Вызывается в момент, когда диалог попал на экран: так одно и то
     * же уведомление не всплывает при каждом запуске, даже если
     * приложение закрыли, не нажав «Понятно». Отметка «прочитано» на
     * сервере этим не ставится — она уходит отдельно в [acknowledge].
     */
    fun markShown(accountId: String, notice: SurveyStopNotice) {
        state.setNotificationsShownIds(
            accountId,
            SurveyStops.afterShown(state.notificationsShownIds(accountId), notice)
        )
    }

    /**
     * «Понятно»: ставит отметку «прочитано» на сервере.
     *
     * Сначала id попадает в «ждёт отметки» — до запроса, а не после.
     * Иначе при обрыве сети между нажатием и ответом отметка потерялась
     * бы, и уведомление осталось бы непрочитанным на сервере навсегда.
     * При неуспехе ключ остаётся в наборе: [retryPendingReads] повторит
     * его при следующем запуске.
     *
     * @return true, если сервер подтвердил прочтение
     */
    suspend fun acknowledge(
        accountId: String,
        notice: SurveyStopNotice
    ): Boolean = withContext(AppDispatchers.io) {

        val pending = SurveyStops.afterRead(
            state.notificationsPendingReadIds(accountId),
            notice
        )

        state.setNotificationsPendingReadIds(accountId, pending)

        if (!hasServerToken()) return@withContext false

        val confirmed = runCatching {
            api.markRead(notice.id).isSuccessful
        }.getOrDefault(false)

        if (confirmed) {
            state.setNotificationsPendingReadIds(
                accountId,
                SurveyStops.afterReadConfirmed(pending, notice)
            )
        }

        confirmed
    }

    /**
     * Повторяет отметки «прочитано», которые не дошли до сервера.
     *
     * Каждое уведомление отмечается отдельным `POST`; ошибка одного не
     * мешает остальным. Если ни одна отметка не прошла, делается одна
     * попытка `POST api/notifications/read-all`: endpoint необязательный
     * и может ответить `404` — это не ошибка, набор «ждёт отметки»
     * останется до следующего запуска.
     *
     * @return сколько отметок удалось подтвердить
     */
    suspend fun retryPendingReads(accountId: String): Int =
        withContext(AppDispatchers.io) {

            val pending = state.notificationsPendingReadIds(accountId)

            if (pending.isEmpty()) return@withContext 0

            if (!hasServerToken()) return@withContext 0

            var confirmed = 0
            val remaining = mutableSetOf<String>()

            pending.forEach { key ->

                val id = key.toLongOrNull()

                if (id == null || id <= 0L) return@forEach

                val ok = runCatching {
                    api.markRead(id).isSuccessful
                }.getOrDefault(false)

                if (ok) {
                    confirmed++
                } else {
                    remaining += key
                }
            }

            if (remaining.isEmpty()) {
                state.setNotificationsPendingReadIds(accountId, emptySet())
                return@withContext confirmed
            }

            /*
             * Ни одна отметка не прошла — возможно, сервер знает только
             * «прочитать всё». Ответ 404 означает, что и этого метода
             * нет; тогда просто ждём следующего запуска, ничего не
             * ломая.
             */
            val allOk = runCatching { api.markAllRead().isSuccessful }
                .getOrDefault(false)

            if (allOk) {
                state.setNotificationsPendingReadIds(accountId, emptySet())
                confirmed += remaining.size
            } else {
                state.setNotificationsPendingReadIds(accountId, remaining)
            }

            confirmed
        }

    private companion object {
        /**
         * Двадцать уведомлений — столько же, сколько в контракте
         * `limit=20`: пациент видит сообщения по одному, и больше за
         * одно открытие Главной не нужно.
         */
        const val DEFAULT_LIMIT = 20
    }
}
