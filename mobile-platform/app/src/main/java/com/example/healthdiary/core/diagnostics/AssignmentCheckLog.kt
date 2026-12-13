package com.example.healthdiary.core.diagnostics

import com.example.healthdiary.core.storage.PreferencesStore

/**
 * Запись о последней проверке назначений.
 *
 * @param at когда проверка закончилась
 * @param ok успешно ли (запрос прошёл и ответ разобран)
 * @param source кто проверял: экран, воркер или будильник
 * @param freshCount сколько новых назначений нашла проверка
 * @param error текст ошибки для человека (`null` при успехе)
 */
data class AssignmentCheckRecord(
    val at: Long,
    val ok: Boolean,
    val source: AssignmentCheckSource?,
    val freshCount: Int,
    val error: String?
)

/**
 * Запись о последнем показанном уведомлении о назначении.
 *
 * @param at когда уведомление ушло системе
 * @param key ключ назначения `шаблон|assignedAt` — по нему видно, о каком
 *        именно назначении шла речь; название опроса не хранится
 */
data class AssignmentNotificationRecord(
    val at: Long,
    val key: String
)

/**
 * Журнал фоновой проверки назначений.
 *
 * Экран «Уведомления и фон» показывает по нему, что происходило на
 * самом деле: когда проверяли, чем закончилось, кто проверял и что
 * ушло в шторку. Без журнала «уведомление не пришло» приходилось
 * разбирать по logcat с телефона, а на Huawei/Honor это отдельная
 * задача.
 *
 * Все значения — только время, счётчики и ключи: ни названий опросов,
 * ни ответов, ни почты. Журнал не привязан к аккаунту: он описывает
 * механизм доставки, а не пациента.
 */
class AssignmentCheckLog(
    private val preferences: PreferencesStore
) {

    /** Последняя проверка; `null` — проверок ещё не было. */
    fun lastCheck(): AssignmentCheckRecord? {

        val at = preferences.assignmentCheckAt

        if (at <= 0L) return null

        val error = preferences.assignmentCheckError

        return AssignmentCheckRecord(
            at = at,
            ok = preferences.assignmentCheckOk,
            source = AssignmentCheckSource.fromStorage(
                preferences.assignmentCheckSource
            ),
            freshCount = preferences.assignmentCheckFresh,
            error = error.takeIf { it.isNotBlank() }
        )
    }

    /** Последнее показанное уведомление; `null` — ещё не показывали. */
    fun lastNotification(): AssignmentNotificationRecord? {

        val at = preferences.assignmentNotificationAt
        val key = preferences.assignmentNotificationKey

        if (at <= 0L || key.isBlank()) return null

        return AssignmentNotificationRecord(at = at, key = key)
    }

    /** Сколько назначений ждёт показа (обнаружены, но диалог не открыт). */
    fun pendingAssignments(accountId: String?): Int =
        if (accountId.isNullOrBlank()) {
            0
        } else {
            preferences.pendingAssignmentDialogKeys(accountId).size
        }

    /** Проверка прошла успешно. */
    fun recordSuccess(
        source: AssignmentCheckSource,
        freshCount: Int,
        at: Long = System.currentTimeMillis()
    ) {
        preferences.assignmentCheckAt = at
        preferences.assignmentCheckOk = true
        preferences.assignmentCheckSource = source.storageValue
        preferences.assignmentCheckFresh = freshCount.coerceAtLeast(0)
        preferences.assignmentCheckError = ""
    }

    /** Проверка не удалась: сети нет, сервер ответил ошибкой. */
    fun recordFailure(
        source: AssignmentCheckSource,
        message: String,
        at: Long = System.currentTimeMillis()
    ) {
        preferences.assignmentCheckAt = at
        preferences.assignmentCheckOk = false
        preferences.assignmentCheckSource = source.storageValue
        preferences.assignmentCheckFresh = 0
        preferences.assignmentCheckError = message
    }

    /** Уведомление действительно ушло системе. */
    fun recordNotification(
        key: String,
        at: Long = System.currentTimeMillis()
    ) {
        if (key.isBlank()) return

        preferences.assignmentNotificationAt = at
        preferences.assignmentNotificationKey = key
    }

    /** Когда ставили немедленную проверку при старте. */
    fun immediateCheckAt(): Long = preferences.assignmentImmediateCheckAt

    fun markImmediateCheck(at: Long) {
        preferences.assignmentImmediateCheckAt = at
    }

    /** Время поставленного будильника проверки (0 — не поставлен). */
    fun scheduledAlarmAt(): Long = preferences.assignmentAlarmAt

    fun setScheduledAlarmAt(at: Long) {
        preferences.assignmentAlarmAt = at
    }

    /** Время поставленного утреннего будильника (0 — не поставлен). */
    fun scheduledMorningAt(): Long = preferences.assignmentMorningAt

    fun setScheduledMorningAt(at: Long) {
        preferences.assignmentMorningAt = at
    }
}
