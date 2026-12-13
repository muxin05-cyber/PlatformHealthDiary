package com.example.healthdiary.feature.profile.presentation.profile

data class Medication(
    val name: String = "",
    val dosage: String = "",
    val frequency: String = ""
)

data class ProfileUiState(
    val firstName: String = "",
    val secondName: String = "",
    val age: String = "",
    val placeOfInhabit: String = "",

    val chronicDiseases: List<String> = emptyList(),

    val allergies: String = "",

    val medications: List<Medication> = emptyList(),

    val healthNotes: String = "",

    val profilePhotoUri: String? = null,

    /** Профиль ещё читается из базы: показываем индикатор вместо пустых полей. */
    val isLoading: Boolean = true,

    val isSaving: Boolean = false,
    val isEditing: Boolean = false
)