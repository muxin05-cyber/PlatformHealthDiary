package com.example.healthdiary.feature.profile.domain.model

/**
 * Медицинский профиль пользователя в том виде, в котором
 * он ходит между экраном и хранилищем.
 */
data class ProfileMedication(
    val name: String = "",
    val dosage: String = "",
    val frequency: String = ""
)

data class UserProfile(
    val firstName: String = "",
    val secondName: String = "",
    val age: String = "",
    val placeOfInhabit: String = "",
    val chronicDiseases: List<String> = emptyList(),
    val allergies: String = "",
    val medications: List<ProfileMedication> = emptyList(),
    val healthNotes: String = "",
    val photoPath: String? = null
)
