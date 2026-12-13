package com.example.healthdiary.feature.statistics.domain.model

/**
 * Состояние дня в календаре статистики.
 *
 * `MISSED` — не статус прохождения из БД: такого прохождения нет.
 * Так помечаются прошедшие дни, когда опрос был назначен по
 * расписанию, но так и не открывался.
 */
enum class DayStatus {
    COMPLETED,
    PARTIAL,
    MISSED,
    NONE
}

/**
 * День месяца для сетки календаря.
 *
 * @param isoDate дата в ISO (`yyyy-MM-dd`) — по ней день сопоставляется
 *                с ответом сервера
 * @param dayOfMonth число месяца (1…31), которое рисуется в кружке
 * @param status состояние дня
 */
data class DayInfo(
    val isoDate: String,
    val dayOfMonth: Int,
    val status: DayStatus
)

// Еженедельная сводка
data class WeeklySummary(
    val totalDays: Int,           // Всего дней в периоде
    val completedDays: Int,       // Пройдено полностью
    val partialDays: Int,         // Пройдено частично
    val missedDays: List<String>, // Список пропущенных дней ("вторник", "суббота")
    val message: String           // Готовый текст сводки
)
