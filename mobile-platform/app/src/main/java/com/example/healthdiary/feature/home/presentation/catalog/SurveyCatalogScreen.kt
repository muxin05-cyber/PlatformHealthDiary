package com.example.healthdiary.feature.home.presentation.catalog

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.HealthCard
import com.example.healthdiary.core.ui.components.ScreenHeader
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.data.remote.dto.CatalogItemDto
import com.example.healthdiary.data.repository.SurveyRepository

/**
 * Каталог опросов — оверлей поверх вкладок, как экран опроса.
 *
 * Почему оверлей, а не отдельный маршрут: pager с пятью вкладками
 * не уничтожается, поэтому закрытие каталога не даёт рывка и не
 * сбрасывает прокрутку Главной.
 *
 * Каталог только читает сервер и создаёт назначение («Взять себе»).
 * Само прохождение появится на Главной после обновления кэша —
 * репозиторий присылает сигнал `changes`.
 */
@Composable
fun SurveyCatalogScreen(
    accountId: String,
    surveyRepository: SurveyRepository,
    onClose: () -> Unit,
    viewModel: SurveyCatalogViewModel = viewModel(
        // Ключ по аккаунту: после смены пользователя не должно
        // оставаться чужого каталога и чужого признака «уже ваш».
        key = "catalog_$accountId",
        factory = viewModelFactory {
            SurveyCatalogViewModel(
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

    /*
     * Опрос взят: закрываем каталог. Дальше Главная перечитает кэш
     * сама, а сервер уже создал назначение и прохождение.
     */
    LaunchedEffect(Unit) {
        viewModel.taken.collect {
            onClose()
        }
    }

    AppBackground(modifier = Modifier.fillMaxSize()) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {

            CatalogHeader(onClose = onClose)

            OutlinedTextField(
                value = uiState.query,
                onValueChange = viewModel::onQueryChanged,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        text = "Название или категория",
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

                ActionErrorCard(
                    message = uiState.actionError.orEmpty(),
                    onDismiss = viewModel::dismissActionError
                )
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

                        CatalogMessageCard(
                            text = uiState.error.orEmpty(),
                            actionText = "Повторить",
                            onAction = viewModel::retry
                        )
                    }

                    uiState.items.isEmpty() -> {

                        CatalogMessageCard(
                            text = if (uiState.query.isBlank()) {
                                "В каталоге пока нет опросов, доступных всем. " +
                                        "Если врач выдал код, введите его на Главной."
                            } else {
                                "Ничего не нашлось. Попробуйте другое название " +
                                        "или категорию."
                            }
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

                                CatalogCard(
                                    item = item,
                                    isTaking = uiState.takingId == item.id,
                                    onTake = { viewModel.take(item) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogHeader(onClose: () -> Unit) {

    ScreenHeader(
        modifier = Modifier.padding(
            start = Dimens.screenPadding,
            end = Dimens.screenPaddingSmall,
            top = Dimens.screenPaddingSmall,
            bottom = Dimens.screenPaddingSmall
        ),
        title = "Найти опрос",
        actions = {

            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Закрыть",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    )
}

@Composable
private fun CatalogCard(
    item: CatalogItemDto,
    isTaking: Boolean,
    onTake: () -> Unit
) {

    HealthCard {

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Column(modifier = Modifier.weight(1f)) {

                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                if (!item.description.isNullOrBlank()) {

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = item.description.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = listOfNotNull(
                        item.category?.takeIf { it.isNotBlank() },
                        "${item.questions} " + questionsWord(item.questions)
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            if (item.taken) {

                Row(verticalAlignment = Alignment.CenterVertically) {

                    Icon(
                        imageVector = Icons.Outlined.Description,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )

                    Spacer(modifier = Modifier.width(4.dp))

                    Text(
                        text = "Уже ваш",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            } else {

                Button(
                    onClick = onTake,
                    enabled = !isTaking,
                    shape = RoundedCornerShape(14.dp)
                ) {

                    if (isTaking) {

                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {

                        Text(
                            text = "Взять",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionErrorCard(
    message: String,
    onDismiss: () -> Unit
) {

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer
    ) {

        Row(
            modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )

            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "Скрыть сообщение",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun CatalogMessageCard(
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

            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (actionText != null && onAction != null) {

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedButton(
                    onClick = onAction,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(text = actionText)
                }
            }
        }
    }
}

/** «1 вопрос», «2 вопроса», «5 вопросов». */
private fun questionsWord(count: Int): String {

    val mod100 = count % 100
    val mod10 = count % 10

    return when {
        mod100 in 11..14 -> "вопросов"
        mod10 == 1 -> "вопрос"
        mod10 in 2..4 -> "вопроса"
        else -> "вопросов"
    }
}
