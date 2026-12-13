package com.example.healthdiary.core.diagnostics

/**
 * Откуда пришла проверка новых назначений (`GET api/surveys/mine`).
 *
 * Диагностика уведомлений показывает источник последней проверки: без
 * него «проверка была в 21:40» ничего не объясняет — экран, воркер и
 * будильник запускаются в разных условиях, и «не пришло уведомление»
 * разбирается по тому, кто именно проверял.
 *
 * Значение хранится в prefs строкой ([storageValue]), а не `name`
 * enum'а: переименование константы не должно портить уже записанное
 * состояние. Неизвестная строка читается как `null` — диагностика
 * тогда покажет «источник неизвестен», а не упадёт.
 */
enum class AssignmentCheckSource(
    /** Что лежит в prefs. */
    val storageValue: String,
    /** Как источник называть пациенту. */
    val label: String
) {

    /** Экран «Мои опросы» или старт приложения. */
    SCREEN("screen", "экран"),

    /** Периодическая или одноразовая задача WorkManager. */
    WORKER("worker", "воркер"),

    /** Будильник AlarmManager (проверка каждые 15 минут). */
    ALARM("alarm", "будильник"),

    /** Ежедневный утренний будильник (08:00) — [com.example.healthdiary.core.notifications.DailyCheckAlarm]. */
    MORNING("morning", "утренний будильник"),

    /**
     * Разблокировка телефона (`ACTION_USER_PRESENT`): телефон проснулся
     * и сеть, скорее всего, есть.
     */
    UNLOCK("unlock", "разблокировка телефона");

    companion object {

        /** Разбор значения из prefs; неизвестное — `null`. */
        fun fromStorage(value: String?): AssignmentCheckSource? =
            entries.firstOrNull { source -> source.storageValue == value }
    }
}
