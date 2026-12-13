package com.example.healthdiary.data.remote.dto

/**
 * Статистика по категории опросов (`GET api/statistics/categories`).
 *
 * `category` — человекочитаемая подпись («Неврология»), её и показываем
 * пациенту. `categoryCode` — машинный код (`neuro`): нужен как
 * стабильный ключ выбора категории, чтобы подпись могла меняться,
 * не ломая выбранную вкладку. У старого сервера кода нет — `null`,
 * тогда ключом служит подпись.
 */
data class CategoryStatsDto(
    val category: String,
    val categoryCode: String? = null,
    val completedDays: Int,
    val partialDays: Int,
    val missedDays: Int,
    val totalDays: Int
)
