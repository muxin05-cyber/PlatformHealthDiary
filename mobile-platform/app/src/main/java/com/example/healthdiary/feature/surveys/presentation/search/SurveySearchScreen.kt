package com.example.healthdiary.feature.surveys.presentation.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.HealthCard
import com.example.healthdiary.core.ui.components.ScreenHeader
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.feature.home.presentation.components.RedeemCodeDialog
import com.example.healthdiary.feature.surveys.domain.SurveyFormatting
import com.example.healthdiary.feature.surveys.domain.SurveySearchItem
import com.example.healthdiary.feature.surveys.presentation.components.NoticeTone
import com.example.healthdiary.feature.surveys.presentation.components.SurveyNoticeCard

/**
 * «Найти опрос» — оверлей поверх вкладок, как экран прохождения.
 *
 * Поиск идёт по названию, имени врача-создателя и точному 6-значному
 * ID. Публичный опрос добавляется кнопкой «Добавить опрос»
 * (`POST api/surveys/{id}/take`), закрытый приходит карточкой с замком
 * и текстом «Закрытый опрос — нужен код»: его можно получить только
 * кодом доступа (`POST api/surveys/redeem`), который врач передаёт
 * пациенту.
 *
 * Чужие закрытые опросы в результатах не появляются — их отсекает
 * сервер, а карточка без `codeRequired` и с `access = closed` в
 * интерфейсе всё равно уходит в ветку «нужен код».
 */
@Composable
fun SurveySearchScreen(
    accountId: String,
    surveyRepository: SurveyRepository,
    onClose: () -> Unit,
    viewModel: SurveySearchViewModel = viewModel(
        key = "survey_search_$accountId",
        factory = viewModelFactory {
            SurveySearchViewModel(
                accountId = accountId,
                surveyRepository = surveyRepository
            )
        }
    )
) {

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    /* Каждый показ оверлея — свежий список с сервера. */
    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    var showCodeDialog by rememberSaveable { mutableStateOf(false) }

    AppBackground(modifier = Modifier.fillMaxSize()) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {

            ScreenHeader(
                modifier = Modifier.padding(
                    start = Dimens.screenPadding,
                    end = Dimens.screenPaddingSmall,
                    top = Dimens.screenPaddingSmall,
                    bottom = Dimens.screenPaddingSmall
                ),
                title = "Найти опрос",
                subtitle = "Поиск по названию или коду",
                actions = {

                    IconButton(onClick = onClose) {

                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Закрыть поиск",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )

            OutlinedTextField(
                value = uiState.query,
                onValueChange = viewModel::onQueryChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.screenPadding),
                placeholder = {
                    Text(
                        text = "Название, врач или ID",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = if (uiState.query.isEmpty()) {
                    null
                } else {
                    {
                        IconButton(onClick = { viewModel.onQueryChanged("") }) {

                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Очистить запрос",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(Dimens.inputRadius),
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = Color.Transparent,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                    focusedTextColor = MaterialTheme.colorScheme.onSurface
                )
            )

            if (uiState.actionError != null) {

                Spacer(modifier = Modifier.height(10.dp))

                Box(modifier = Modifier.padding(horizontal = Dimens.screenPadding)) {

                    SurveyNoticeCard(
                        text = uiState.actionError.orEmpty(),
                        onDismiss = viewModel::dismissActionError
                    )
                }
            }

            if (uiState.message != null) {

                Spacer(modifier = Modifier.height(10.dp))

                Box(modifier = Modifier.padding(horizontal = Dimens.screenPadding)) {

                    SurveyNoticeCard(
                        text = uiState.message.orEmpty(),
                        tone = NoticeTone.SUCCESS,
                        onDismiss = viewModel::dismissMessage
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {

                when {

                    uiState.isLoading && !uiState.isLoaded -> {

                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    uiState.error != null -> {

                        MessageCard(
                            text = uiState.error.orEmpty(),
                            actionText = "Повторить",
                            onAction = viewModel::retry
                        )
                    }

                    uiState.items.isEmpty() -> {

                        MessageCard(
                            text = SurveyFormatting.searchEmptyText(uiState.query)
                        )
                    }

                    else -> {

                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = Dimens.screenPadding,
                                end = Dimens.screenPadding,
                                bottom = Dimens.screenPadding
                            ),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {

                            items(uiState.items, key = { it.id }) { item ->

                                if (item.needsCode) {

                                    ClosedSurveyCard(
                                        item = item,
                                        onEnterCode = { showCodeDialog = true }
                                    )
                                } else {

                                    PublicSurveyCard(
                                        item = item,
                                        isAdding = uiState.addingId == item.id,
                                        onAdd = { viewModel.add(item) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCodeDialog) {

        RedeemCodeDialog(
            accountId = accountId,
            surveyRepository = surveyRepository,
            onDismiss = { showCodeDialog = false },
            onRedeemed = {
                showCodeDialog = false
                viewModel.onCodeRedeemed()
            }
        )
    }
}

/**
 * Публичный опрос: добавить себе одной кнопкой.
 * Уже добавленный показывает «Уже в моих опросах» вместо кнопки.
 */
@Composable
private fun PublicSurveyCard(
    item: SurveySearchItem,
    isAdding: Boolean,
    onAdd: () -> Unit
) {

    HealthCard {

        Text(
            text = SurveyFormatting.titleLabel(item.title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        SurveyFormatting.authorLabel(item.authorName)
            .takeIf { it.isNotEmpty() }
            ?.let { author ->

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

        if (!item.description.isNullOrBlank()) {

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = item.description.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = listOf(
                SurveyFormatting.publicIdLabel(item.publicId),
                SurveyFormatting.categoryLabel(item.category),
                SurveyFormatting.questionsLabel(item.questions)
            ).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {

            if (item.alreadyAdded) {

                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )

                Spacer(modifier = Modifier.width(6.dp))

                Text(
                    text = "Уже в моих опросах",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {

                Button(
                    onClick = onAdd,
                    enabled = !isAdding,
                    shape = RoundedCornerShape(14.dp)
                ) {

                    if (isAdding) {

                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {

                        Text("Добавить опрос")
                    }
                }
            }
        }
    }
}

/**
 * Закрытый опрос: виден только по точному ID и только карточкой.
 * Вопросов до ввода кода нет — сервер их не отдаёт.
 */
@Composable
private fun ClosedSurveyCard(
    item: SurveySearchItem,
    onEnterCode: () -> Unit
) {

    HealthCard {

        Row(verticalAlignment = Alignment.CenterVertically) {

            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = SurveyFormatting.titleLabel(item.title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        SurveyFormatting.authorLabel(item.authorName)
            .takeIf { it.isNotEmpty() }
            ?.let { author ->

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

        if (!item.description.isNullOrBlank()) {

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = item.description.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = listOf(
                SurveyFormatting.publicIdLabel(item.publicId),
                SurveyFormatting.accessLabel(item.access),
                SurveyFormatting.questionsLabel(item.questions)
            ).filter { it.isNotEmpty() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Закрытый опрос — нужен код",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary
        )

        Spacer(modifier = Modifier.height(10.dp))

        Button(
            onClick = onEnterCode,
            shape = RoundedCornerShape(14.dp)
        ) {

            Icon(
                imageVector = Icons.Outlined.Key,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )

            Spacer(modifier = Modifier.width(6.dp))

            Text("Ввести код")
        }
    }
}

/** Карточка-сообщение: пустой результат, ошибка сети. */
@Composable
private fun MessageCard(
    text: String,
    actionText: String? = null,
    onAction: (() -> Unit)? = null
) {

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Dimens.screenPadding)
    ) {

        HealthCard {

            Row(verticalAlignment = Alignment.CenterVertically) {

                Icon(
                    imageVector = Icons.Outlined.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }

            if (actionText != null && onAction != null) {

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(actionText)
                }
            }
        }
    }
}
