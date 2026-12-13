package com.example.healthdiary.feature.profile.presentation.profile

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.healthdiary.data.repository.ProfileRepository
import com.example.healthdiary.data.sync.SyncCoordinator
import com.example.healthdiary.feature.profile.domain.model.UserProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Профиль пользователя.
 *
 * Данные читаются из локальной БД при создании ViewModel
 * и сохраняются по кнопке «Сохранить». Фото копируется
 * в файл, поэтому аватар не теряется после перезапуска.
 */
class ProfileViewModel(
    private val accountId: String,
    private val profileRepository: ProfileRepository,
    private val syncCoordinator: SyncCoordinator,
    private val fallbackDisplayName: String = ""
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProfileUiState())

    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    private var savedState: ProfileUiState? = null

    init {
        loadProfile()

        /*
         * Профиль мог обновиться извне — например, после входа
         * на новом устройстве данные пришли с сервера. Тогда
         * перечитываем их, но не затираем правки во время
         * редактирования.
         */
        viewModelScope.launch {
            profileRepository.changes.collect {
                if (!_uiState.value.isEditing) {
                    loadProfile()
                }
            }
        }
    }

    private fun loadProfile() {

        viewModelScope.launch {

            val profile = profileRepository.load(accountId)

            _uiState.update { state ->
                state.copy(
                    firstName = profile.firstName.ifBlank {
                        fallbackDisplayName
                    },
                    secondName = profile.secondName,
                    age = profile.age,
                    placeOfInhabit = profile.placeOfInhabit,
                    chronicDiseases = profile.chronicDiseases,
                    allergies = profile.allergies,
                    medications = profile.medications.map {
                        Medication(
                            name = it.name,
                            dosage = it.dosage,
                            frequency = it.frequency
                        )
                    },
                    healthNotes = profile.healthNotes,
                    profilePhotoUri = profile.photoPath,
                    // Пустые поля больше не вспыхивают: до чтения из БД
                    // экран показывает индикатор.
                    isLoading = false
                )
            }
        }
    }

    /**
     * Декодирование аватара для Compose: файл на диске
     * зашифрован, поэтому читаем его через репозиторий.
     */
    suspend fun loadAvatar(path: String?): android.graphics.Bitmap? =
        profileRepository.loadAvatar(path)

    // ============================================================
    // ОСНОВНЫЕ ДАННЫЕ
    // ============================================================

    fun onFirstNameChanged(value: String) {
        _uiState.update {
            it.copy(firstName = value)
        }
    }

    fun onSecondNameChanged(value: String) {
        _uiState.update {
            it.copy(secondName = value)
        }
    }

    fun onAge(value: String) {
        _uiState.update {
            it.copy(age = value)
        }
    }

    fun onPlaceOfInhabitChanged(value: String) {
        _uiState.update {
            it.copy(placeOfInhabit = value)
        }
    }

    // ============================================================
    // ФОТО ПРОФИЛЯ
    // ============================================================

    /**
     * Выбранное фото копируется в приватную папку приложения
     * и уменьшается; в состоянии остаётся путь к файлу.
     */
    fun onPhotoSelected(uri: Uri) {

        viewModelScope.launch {

            val path = profileRepository.saveAvatar(accountId, uri)

            if (path != null) {
                _uiState.update {
                    it.copy(profilePhotoUri = path)
                }

                // Новое фото — это изменение профиля: отправляем в БД.
                syncCoordinator.syncNow()
            }
        }
    }

    fun removeProfilePhoto() {
        viewModelScope.launch {

            profileRepository.removeAvatar(accountId)

            _uiState.update {
                it.copy(profilePhotoUri = null)
            }

            syncCoordinator.syncNow()
        }
    }

    // ============================================================
    // МЕДИЦИНСКАЯ ИНФОРМАЦИЯ
    // ============================================================

    fun onAllergiesChanged(value: String) {
        _uiState.update {
            it.copy(allergies = value)
        }
    }

    fun onHealthNotesChanged(value: String) {
        _uiState.update {
            it.copy(healthNotes = value)
        }
    }

    // ============================================================
    // ХРОНИЧЕСКИЕ ЗАБОЛЕВАНИЯ
    // ============================================================

    fun onAddDisease(disease: String) {

        val cleanDisease = disease.trim()

        if (cleanDisease.isEmpty()) {
            return
        }

        _uiState.update { state ->

            if (cleanDisease in state.chronicDiseases) {
                state
            } else {
                state.copy(
                    chronicDiseases =
                        state.chronicDiseases + cleanDisease
                )
            }
        }
    }

    fun onRemoveDisease(disease: String) {

        _uiState.update { state ->

            state.copy(
                chronicDiseases =
                    state.chronicDiseases.filter {
                        it != disease
                    }
            )
        }
    }

    // ============================================================
    // ПРЕПАРАТЫ
    // ============================================================

    fun addMedication(
        name: String,
        dosage: String,
        frequency: String
    ) {

        val cleanName = name.trim()

        if (cleanName.isEmpty()) {
            return
        }

        val medication = Medication(
            name = cleanName,
            dosage = dosage.trim(),
            frequency = frequency.trim()
        )

        _uiState.update { state ->

            state.copy(
                medications = state.medications + medication
            )
        }
    }

    fun removeMedication(
        medication: Medication
    ) {

        _uiState.update { state ->

            state.copy(
                medications =
                    state.medications.filter {
                        it != medication
                    }
            )
        }
    }

    fun updateMedication(
        oldMedication: Medication,
        name: String,
        dosage: String,
        frequency: String
    ) {

        val updatedMedication = Medication(
            name = name.trim(),
            dosage = dosage.trim(),
            frequency = frequency.trim()
        )

        _uiState.update { state ->

            state.copy(
                medications = state.medications.map {
                    if (it == oldMedication) {
                        updatedMedication
                    } else {
                        it
                    }
                }
            )
        }
    }

    // ============================================================
    // РЕДАКТИРОВАНИЕ
    // ============================================================

    fun onEditClick() {

        savedState = _uiState.value

        _uiState.update {
            it.copy(isEditing = true)
        }
    }

    /**
     * Сохранение профиля в БД. Запись идёт в фоне,
     * поля шифруются перед вставкой.
     */
    fun onSaveClick() {

        val state = _uiState.value

        savedState = null

        _uiState.update {
            it.copy(
                isEditing = false,
                isSaving = true
            )
        }

        viewModelScope.launch {

            profileRepository.save(
                accountId = accountId,
                profile = state.toProfile()
            )

            _uiState.update {
                it.copy(isSaving = false)
            }

            /*
             * Профиль помечен как изменённый; сразу пробуем
             * отправить его на сервер. Если сети нет — уйдёт
             * при следующей синхронизации.
             */
            syncCoordinator.syncNow()
        }
    }

    fun onCancelClick() {

        val previousState = savedState

        if (previousState != null) {

            _uiState.value =
                previousState.copy(
                    isEditing = false,
                    isSaving = false
                )

        } else {

            _uiState.update {
                it.copy(isEditing = false)
            }
        }

        savedState = null
    }

    // ============================================================
    // PROMPT ДЛЯ СОВЕТЧИКА
    // ============================================================

    fun generateHealthPrompt(): String {

        val state = _uiState.value

        return buildString {

            append(
                "Пациент: ${state.firstName} ${state.secondName}. "
            )

            if (state.age.isNotBlank()) {
                append("${state.age} лет. ")
            }

            if (state.placeOfInhabit.isNotBlank()) {
                append(
                    "Проживает в г. ${state.placeOfInhabit}. "
                )
            }

            if (state.chronicDiseases.isNotEmpty()) {

                append(
                    "Хронические заболевания: " +
                            state.chronicDiseases.joinToString(", ") +
                            ". "
                )
            }

            if (state.allergies.isNotBlank()) {

                append(
                    "Аллергии: ${state.allergies}. "
                )
            }

            if (state.medications.isNotEmpty()) {

                append("Принимаемые препараты: ")

                append(
                    state.medications.joinToString("; ") { medication ->

                        buildString {

                            append(medication.name)

                            if (medication.dosage.isNotBlank()) {
                                append(
                                    ", дозировка: ${medication.dosage}"
                                )
                            }

                            if (medication.frequency.isNotBlank()) {
                                append(
                                    ", частота: ${medication.frequency}"
                                )
                            }
                        }
                    }
                )

                append(". ")
            }

            if (state.healthNotes.isNotBlank()) {

                append(
                    "Дополнительные сведения: " +
                            state.healthNotes
                )
            }
        }
    }
}

/**
 * UiState → доменная модель для записи в БД.
 */
private fun ProfileUiState.toProfile() = UserProfile(
    firstName = firstName,
    secondName = secondName,
    age = age,
    placeOfInhabit = placeOfInhabit,
    chronicDiseases = chronicDiseases,
    allergies = allergies,
    medications = medications.map {
        com.example.healthdiary.feature.profile.domain.model.ProfileMedication(
            name = it.name,
            dosage = it.dosage,
            frequency = it.frequency
        )
    },
    healthNotes = healthNotes,
    photoPath = profilePhotoUri
)
