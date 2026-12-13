package com.example.healthdiary.data.remote.dto

/**
 * Состояние одного дня для календаря (`GET api/statistics/days`).
 *
 * `status` — `completed | partial | missed | none`:
 * - `completed` — в этот день опрос пройден полностью;
 * - `partial` — начат, но не закончен;
 * - `missed` — день прошёл, опрос был назначен по расписанию, но не
 *   открывался. Это не статус прохождения в БД: такого прохождения
 *   просто нет, его посчитал сервер по расписанию назначения;
 * - `none` — данных нет (ни назначения, ни прохождения).
 *
 * `total` — сколько прохождений приходится на день (у пропущенного
 * дня 0: прохождения не создавались).
 */
data class DayStatsDto(
    /** Дата в ISO (`yyyy-MM-dd`). */
    val date: String,
    val status: String,
    val completed: Int = 0,
    val partial: Int = 0,
    val missed: Int = 0,
    val total: Int = 0
)
