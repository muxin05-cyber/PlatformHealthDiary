package com.example.healthdiary.data.remote.dto

/**
 * Профиль в том виде, в котором он ходит между приложением
 * и сервером. На сервере данные лежат открытыми (это его зона
 * ответственности: SSL, роли, аудит), на устройстве — зашифрованы.
 */
data class MedicationDto(
    val name: String = "",
    val dosage: String = "",
    val frequency: String = ""
)

data class ProfileDto(
    val accountId: String = "",
    val firstName: String = "",
    val secondName: String = "",
    val age: String = "",
    val placeOfInhabit: String = "",
    val chronicDiseases: List<String> = emptyList(),
    val allergies: String = "",
    val medications: List<MedicationDto> = emptyList(),
    val healthNotes: String = "",

    /**
     * Фото профиля в base64 (JPEG, уже уменьшенный до 1024 px).
     * Нужно, чтобы аватар пережил переустановку приложения.
     */
    val photoBase64: String? = null,

    /**
     * Момент последнего изменения в миллисекундах — для разрешения
     * конфликтов «кто новее» между устройством и сервером.
     */
    val updatedAt: Long = 0L
)
