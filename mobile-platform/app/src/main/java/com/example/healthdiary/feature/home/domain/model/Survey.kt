package com.example.healthdiary.feature.home.domain.model

enum class SurveyType(val displayName: String){
    daily("Ежедневный"),
    weekly("Еженедельный"),
    monthly("Ежемесячный")
}

data class Survey(
    val id: String,
    val type: SurveyType,
    val date: String,
    val questionsCount: Int,
    val isCompleted: Boolean
)