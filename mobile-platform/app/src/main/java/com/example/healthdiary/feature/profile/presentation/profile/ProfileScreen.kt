package com.example.healthdiary.feature.profile.presentation.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.ScreenHeader
import com.example.healthdiary.core.ui.components.AppFormDialog
import com.example.healthdiary.core.ui.components.AvatarImage
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.feature.profile.presentation.components.AddDiseaseDialog
import com.example.healthdiary.feature.profile.presentation.components.DiseaseChips
import com.example.healthdiary.feature.profile.presentation.components.ProfileInputField

import androidx.compose.ui.unit.dp


@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel = viewModel(key = "profile_default")
) {

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var showAddDiseaseDialog by remember {
        mutableStateOf(false)
    }

    var showAddMedicationDialog by remember {
        mutableStateOf(false)
    }

    /*
     * Выбранное фото сразу копируется в приватную папку приложения
     * (см. ProfileViewModel.onPhotoSelected). Поэтому разрешение
     * SAF нам нужно только на время одного чтения.
     */
    val photoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri ->

            if (uri != null) {
                viewModel.onPhotoSelected(uri)
            }
        }

    AppBackground(
        modifier = Modifier.fillMaxSize()
    ) {

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                horizontal = 20.dp,
                vertical = 24.dp
            )
        ) {

            item {

            Spacer(
                modifier = Modifier.height(8.dp)
            )

            /*
             * Кнопка редактирования стоит рядом с заголовком:
             * это действие экрана целиком, а не отдельной карточки
             * с аватаром.
             */
            ScreenHeader(
                title = "Профиль",
                subtitle = "Личные и медицинские данные",
                actions = {

                    IconButton(
                        onClick = if (uiState.isEditing) {
                            viewModel::onSaveClick
                        } else {
                            viewModel::onEditClick
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = if (uiState.isEditing) {
                                Icons.Default.Save
                            } else {
                                Icons.Default.Edit
                            },
                            contentDescription = if (uiState.isEditing) {
                                "Сохранить профиль"
                            } else {
                                "Редактировать профиль"
                            },
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            )

            if (uiState.isLoading) {

                Spacer(
                    modifier = Modifier.height(10.dp)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {

                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(
                        text = "Загружаем профиль…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(
                modifier = Modifier.height(22.dp)
            )
            }

            // ========================================================
            // АВАТАР И ИМЯ
            // ========================================================

            item {

            ProfileHeader(
                uiState = uiState,
                loadAvatar = viewModel::loadAvatar,
                onPhotoClick = {

                    photoPickerLauncher.launch(
                        arrayOf(
                            "image/jpeg",
                            "image/png",
                            "image/webp"
                        )
                    )
                }
            )

            Spacer(
                modifier = Modifier.height(16.dp)
            )
            }

            // ========================================================
            // МОИ ДАННЫЕ
            // ========================================================

            item {

            ProfileSectionCard(
                icon = Icons.Default.Person,
                title = "Мои данные"
            ) {

                ProfileInputField(
                    value = uiState.firstName,
                    onValueChange = viewModel::onFirstNameChanged,
                    label = "Имя",
                    enabled = uiState.isEditing
                )

                Spacer(
                    modifier = Modifier.height(10.dp)
                )

                ProfileInputField(
                    value = uiState.secondName,
                    onValueChange = viewModel::onSecondNameChanged,
                    label = "Фамилия",
                    enabled = uiState.isEditing
                )

                Spacer(
                    modifier = Modifier.height(10.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {

                    ProfileInputField(
                        value = uiState.age,
                        onValueChange = viewModel::onAge,
                        label = "Возраст",
                        enabled = uiState.isEditing,
                        modifier = Modifier.weight(0.35f)
                    )

                    ProfileInputField(
                        value = uiState.placeOfInhabit,
                        onValueChange = viewModel::onPlaceOfInhabitChanged,
                        label = "Город",
                        enabled = uiState.isEditing,
                        modifier = Modifier.weight(0.65f)
                    )
                }
            }

            Spacer(
                modifier = Modifier.height(16.dp)
            )
            }

            // ========================================================
            // МЕДИЦИНСКАЯ ИНФОРМАЦИЯ
            // ========================================================

            item {

            ProfileSectionCard(
                icon = Icons.Default.LocalHospital,
                title = "Медицинская информация"
            ) {

                Text(
                    text = "Хронические заболевания",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(
                    modifier = Modifier.height(8.dp)
                )

                DiseaseChips(
                    diseases = uiState.chronicDiseases,
                    onRemoveDisease = viewModel::onRemoveDisease,
                    enabled = uiState.isEditing
                )

                if (uiState.isEditing) {

                    TextButton(
                        onClick = {
                            showAddDiseaseDialog = true
                        }
                    ) {

                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null
                        )

                        Spacer(
                            modifier = Modifier.width(4.dp)
                        )

                        Text(
                            text = "Добавить заболевание"
                        )
                    }
                }

                Spacer(
                    modifier = Modifier.height(10.dp)
                )

                ProfileInputField(
                    value = uiState.allergies,
                    onValueChange = viewModel::onAllergiesChanged,
                    label = "Аллергии",
                    enabled = uiState.isEditing,
                    maxLines = 2
                )

                Spacer(
                    modifier = Modifier.height(18.dp)
                )

                // ====================================================
                // ПРЕПАРАТЫ
                // ====================================================

                Row(
                    verticalAlignment = Alignment.CenterVertically
                ) {

                    Icon(
                        imageVector = Icons.Outlined.Medication,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )

                    Spacer(
                        modifier = Modifier.width(8.dp)
                    )

                    Text(
                        text = "Принимаемые препараты",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Spacer(
                    modifier = Modifier.height(10.dp)
                )

                if (uiState.medications.isEmpty()) {

                    Text(
                        text = "Препараты пока не указаны",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                } else {

                    uiState.medications.forEach { medication ->

                        MedicationCard(
                            medication = medication,
                            isEditing = uiState.isEditing,
                            onRemove = {
                                viewModel.removeMedication(
                                    medication
                                )
                            }
                        )

                        Spacer(
                            modifier = Modifier.height(8.dp)
                        )
                    }
                }

                if (uiState.isEditing) {

                    TextButton(
                        onClick = {
                            showAddMedicationDialog = true
                        }
                    ) {

                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null
                        )

                        Spacer(
                            modifier = Modifier.width(4.dp)
                        )

                        Text(
                            text = "Добавить препарат"
                        )
                    }
                }

                Spacer(
                    modifier = Modifier.height(10.dp)
                )

                ProfileInputField(
                    value = uiState.healthNotes,
                    onValueChange = viewModel::onHealthNotesChanged,
                    label = "Дополнительные заметки",
                    enabled = uiState.isEditing,
                    maxLines = 3
                )
            }

            Spacer(
                modifier = Modifier.height(20.dp)
            )
            }

            // ========================================================
            // КНОПКИ
            // ========================================================

            item {

            if (!uiState.isEditing) {

                Button(
                    onClick = viewModel::onEditClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Dimens.buttonHeight),
                    shape = RoundedCornerShape(
                        Dimens.buttonRadius
                    ),
                    colors = ButtonDefaults.buttonColors(
                        containerColor =
                            MaterialTheme.colorScheme.primary
                    )
                ) {

                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null
                    )

                    Spacer(
                        modifier = Modifier.width(8.dp)
                    )

                    Text(
                        text = "Редактировать профиль",
                        style = MaterialTheme.typography.labelLarge
                    )
                }

            } else {

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp)
                ) {

                    OutlinedButton(
                        onClick = viewModel::onCancelClick,
                        modifier = Modifier
                            .weight(1f)
                            .height(Dimens.buttonHeight),
                        shape = RoundedCornerShape(
                            Dimens.buttonRadius
                        )
                    ) {

                        Text(
                            text = "Отмена",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    Button(
                        onClick = viewModel::onSaveClick,
                        modifier = Modifier
                            .weight(1f)
                            .height(Dimens.buttonHeight),
                        shape = RoundedCornerShape(
                            Dimens.buttonRadius
                        )
                    ) {

                        Text(
                            text = "Сохранить",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            Spacer(
                modifier = Modifier.height(90.dp)
            )
            }
        }
    }

    // ================================================================
    // ДОБАВЛЕНИЕ ЗАБОЛЕВАНИЯ
    // ================================================================

    if (showAddDiseaseDialog) {

        AddDiseaseDialog(
            onDismiss = {
                showAddDiseaseDialog = false
            },
            onConfirm = { disease ->

                viewModel.onAddDisease(disease)

                showAddDiseaseDialog = false
            }
        )
    }

    // ================================================================
    // ДОБАВЛЕНИЕ ПРЕПАРАТА
    // ================================================================

    if (showAddMedicationDialog) {

        AddMedicationDialog(
            onDismiss = {
                showAddMedicationDialog = false
            },
            onConfirm = { name, dosage, frequency ->

                viewModel.addMedication(
                    name = name,
                    dosage = dosage,
                    frequency = frequency
                )

                showAddMedicationDialog = false
            }
        )
    }
}


// ====================================================================
// HEADER ПРОФИЛЯ
// ====================================================================

@Composable
private fun ProfileHeader(
    uiState: ProfileUiState,
    loadAvatar: suspend (String) -> android.graphics.Bitmap?,
    onPhotoClick: () -> Unit
) {

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(
                    MaterialTheme.colorScheme.primary
                )
                .clickable(
                    onClick = onPhotoClick
                ),
            contentAlignment = Alignment.Center
        ) {

            if (uiState.profilePhotoUri != null) {

                ProfilePhoto(
                    path = uiState.profilePhotoUri,
                    loadAvatar = loadAvatar
                )

            } else {

                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = "Фото профиля",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(38.dp)
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(25.dp)
                    .clip(CircleShape)
                    .background(
                        MaterialTheme.colorScheme.surface
                    ),
                contentAlignment = Alignment.Center
            ) {

                Icon(
                    imageVector = Icons.Outlined.CameraAlt,
                    contentDescription = "Изменить фото",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        Spacer(
            modifier = Modifier.width(14.dp)
        )

        Column(
            modifier = Modifier.weight(1f)
        ) {

            Text(
                text =
                    "${uiState.firstName} ${uiState.secondName}"
                        .trim()
                        .ifBlank {
                            "Ваш профиль"
                        },
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(
                modifier = Modifier.height(3.dp)
            )

            Text(
                text = "Забота о себе каждый день",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


// ====================================================================
// ФОТО
// ====================================================================

@Composable
private fun ProfilePhoto(
    path: String,
    loadAvatar: suspend (String) -> android.graphics.Bitmap?
) {
    AvatarImage(
        path = path,
        loadBitmap = loadAvatar,
        modifier = Modifier.fillMaxSize(),
        fallbackIconSize = 38.dp
    )
}


// ====================================================================
// КАРТОЧКА ПРЕПАРАТА
// ====================================================================

@Composable
private fun MedicationCard(
    medication: Medication,
    isEditing: Boolean,
    onRemove: () -> Unit
) {

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor =
                MaterialTheme.colorScheme.surfaceVariant
        )
    ) {

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        MaterialTheme.colorScheme.primaryContainer
                    ),
                contentAlignment = Alignment.Center
            ) {

                Icon(
                    imageVector = Icons.Outlined.Medication,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(21.dp)
                )
            }

            Spacer(
                modifier = Modifier.width(12.dp)
            )

            Column(
                modifier = Modifier.weight(1f)
            ) {

                Text(
                    text = medication.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (medication.dosage.isNotBlank()) {

                    Spacer(
                        modifier = Modifier.height(3.dp)
                    )

                    Text(
                        text = "Дозировка: ${medication.dosage}",
                        style = MaterialTheme.typography.bodySmall,
                        color =
                            MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (medication.frequency.isNotBlank()) {

                    Spacer(
                        modifier = Modifier.height(2.dp)
                    )

                    Text(
                        text = "Приём: ${medication.frequency}",
                        style = MaterialTheme.typography.bodySmall,
                        color =
                            MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (isEditing) {

                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Удалить препарат",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .size(22.dp)
                        .clickable(
                            onClick = onRemove
                        )
                )
            }
        }
    }
}


// ====================================================================
// ДОБАВЛЕНИЕ ПРЕПАРАТА
// ====================================================================

/**
 * «Добавить препарат» (v192).
 *
 * Форма в стиле приложения ([AppFormDialog]) вместо системного
 * `AlertDialog`: одна карточка, заголовок с иконкой, подпись, три поля
 * с одинаковыми отступами и кнопки «Отмена / Добавить».
 *
 * Ввод: первое поле в фокусе при открытии; Enter (Ctrl+Enter — с
 * внешней клавиатуры) сохраняет, если название заполнено. Пустое
 * название не сохраняется, ошибка объясняется текстом, а не молчащей
 * кнопкой.
 */
@Composable
private fun AddMedicationDialog(
    onDismiss: () -> Unit,
    onConfirm: (
        name: String,
        dosage: String,
        frequency: String
    ) -> Unit
) {

    var name by remember {
        mutableStateOf("")
    }

    var dosage by remember {
        mutableStateOf("")
    }

    var frequency by remember {
        mutableStateOf("")
    }

    var showError by remember {
        mutableStateOf(false)
    }

    val nameFocus = remember {
        FocusRequester()
    }

    LaunchedEffect(Unit) {
        nameFocus.requestFocus()
    }

    fun submit() {

        val value = name.trim()

        if (value.isEmpty()) {
            showError = true
            return
        }

        onConfirm(
            value,
            dosage.trim(),
            frequency.trim()
        )
    }

    AppFormDialog(
        icon = Icons.Outlined.Medication,
        title = "Добавить препарат",
        description = "Препараты и дозировки хранятся только на устройстве",
        onDismissRequest = onDismiss,
        confirmText = "Добавить",
        onConfirm = { submit() },
        error = if (showError) {
            "Укажите название препарата"
        } else {
            null
        },
        confirmEnabled = name.isNotBlank()
    ) {
        Column {

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    showError = false
                },
                label = {
                    Text("Название препарата")
                },
                placeholder = {
                    Text("Например, магний B6")
                },
                singleLine = true,
                isError = showError,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(nameFocus)
                    .onPreviewKeyEvent { event ->
                        if (
                            event.type == KeyEventType.KeyDown &&
                            event.key == Key.Enter &&
                            event.isCtrlPressed
                        ) {
                            submit()
                            true
                        } else {
                            false
                        }
                    },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Next
                ),
                keyboardActions = KeyboardActions(
                    onNext = {
                        /* Необязательные поля — можно сразу сохранять. */
                    }
                ),
                shape = RoundedCornerShape(Dimens.inputRadius)
            )

            Spacer(
                modifier = Modifier.height(10.dp)
            )

            OutlinedTextField(
                value = dosage,
                onValueChange = {
                    dosage = it
                },
                label = {
                    Text("Дозировка")
                },
                placeholder = {
                    Text("Например, 500 мг")
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Next
                ),
                shape = RoundedCornerShape(Dimens.inputRadius)
            )

            Spacer(
                modifier = Modifier.height(10.dp)
            )

            OutlinedTextField(
                value = frequency,
                onValueChange = {
                    frequency = it
                },
                label = {
                    Text("Частота приёма")
                },
                placeholder = {
                    Text("Например, 2 раза в день")
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { event ->
                        if (
                            event.type == KeyEventType.KeyDown &&
                            event.key == Key.Enter &&
                            event.isCtrlPressed
                        ) {
                            submit()
                            true
                        } else {
                            false
                        }
                    },
                keyboardOptions = KeyboardOptions(
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = { submit() }
                ),
                shape = RoundedCornerShape(Dimens.inputRadius)
            )
        }
    }
}


// ====================================================================
// КАРТОЧКА РАЗДЕЛА
// ====================================================================

@Composable
private fun ProfileSectionCard(
    icon: ImageVector,
    title: String,
    content: @Composable () -> Unit
) {

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor =
                MaterialTheme.colorScheme.surface
        )
    ) {

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp)
        ) {

            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {

                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(23.dp)
                )

                Spacer(
                    modifier = Modifier.width(9.dp)
                )

                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(
                modifier = Modifier.height(14.dp)
            )

            content()
        }
    }
}