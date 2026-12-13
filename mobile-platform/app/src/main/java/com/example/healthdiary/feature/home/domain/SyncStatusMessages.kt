package com.example.healthdiary.feature.home.domain

import com.example.healthdiary.data.sync.SyncResult

/**
 * Тексты о результате отправки ответов на Главной.
 *
 * Раньше эти пятнадцать строк жили двумя копиями внутри
 * `HomeViewModel` — в [com.example.healthdiary.feature.home.presentation.home.HomeViewModel.onSyncNow]
 * и в `onRequeueRejected` — и расходились формулировками при каждой
 * правке. Здесь они тоже чистые функции: видно все варианты сразу, и
 * их можно проверить тестом без Android и без корутин.
 */
object SyncStatusMessages {

    /** Сессия истекла: ответы остаются на устройстве. */
    const val SESSION_EXPIRED =
        "Сессия истекла — войдите заново, ответы останутся на устройстве"

    /** Сети нет: отправка повторится сама. */
    const val OFFLINE =
        "Нет интернета — отправим, как только появится сеть"

    /** Сети нет при повторе отклонённых. */
    const val OFFLINE_REQUEUE =
        "Нет интернета — отправка возобновится автоматически"

    /** Строка [skippedReason] означает «нет сети». */
    const val SKIPPED_OFFLINE = "offline"

    /**
     * Сообщение после обычной отправки («Отправить сейчас»).
     *
     * @param result итог синхронизации
     */
    fun afterSync(result: SyncResult): String = when {
        result.sessionExpired -> SESSION_EXPIRED

        result.skippedReason == SKIPPED_OFFLINE -> OFFLINE

        result.rejected > 0 ->
            "Сервер отклонил ответов: ${result.rejected}. " +
                    "Они помечены как неотправленные"

        result.sent > 0 -> "Отправлено ответов: ${result.sent}"

        result.remaining > 0 -> "Осталось в очереди: ${result.remaining}"

        else -> "Все ответы уже отправлены"
    }

    /**
     * Сообщение после возврата отклонённых в очередь.
     *
     * @param requeued сколько ответов вернулось в очередь
     * @param result итог последовавшей отправки (`null` — отправлять
     *        было нечего)
     */
    fun afterRequeue(requeued: Int, result: SyncResult?): String {

        if (requeued == 0) {
            return "Нечего повторять: отклонённых ответов нет"
        }

        if (result == null) {
            return "Отклонённые ответы снова в очереди"
        }

        return when {
            result.sessionExpired -> SESSION_EXPIRED

            result.skippedReason == SKIPPED_OFFLINE -> OFFLINE_REQUEUE

            result.sent > 0 -> "Отклонённые ответы отправлены: ${result.sent}"

            result.rejected > 0 -> "Сервер снова отклонил ответов: ${result.rejected}"

            else -> "Отклонённые ответы снова в очереди"
        }
    }
}
