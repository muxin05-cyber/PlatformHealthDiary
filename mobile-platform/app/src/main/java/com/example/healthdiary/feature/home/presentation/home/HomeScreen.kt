package com.example.healthdiary.feature.home.presentation.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.EventNote
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.healthdiary.core.ui.components.AppBackground
import com.example.healthdiary.core.ui.components.DeletionNotConfirmedCard
import com.example.healthdiary.core.ui.components.PasswordNotChangedCard
import com.example.healthdiary.core.ui.components.PendingActionLostCard
import com.example.healthdiary.core.ui.components.ProfileUpdatedElsewhereCard
import com.example.healthdiary.core.ui.components.ScreenHeader
import com.example.healthdiary.core.ui.components.SessionExpiredCard
import com.example.healthdiary.core.session.AccountAlerts
import com.example.healthdiary.data.repository.NotificationsRepository
import com.example.healthdiary.data.repository.OutboxRepository
import com.example.healthdiary.data.repository.SurveyAcceptanceRepository
import com.example.healthdiary.data.repository.SurveyRepository
import com.example.healthdiary.data.sync.NetworkStatus
import com.example.healthdiary.data.sync.SessionExpiryGateway
import com.example.healthdiary.data.sync.SyncCoordinator
import com.example.healthdiary.core.ui.viewModelFactory
import com.example.healthdiary.core.ui.theme.Dimens
import com.example.healthdiary.core.ui.theme.overdueAccent
import com.example.healthdiary.core.ui.theme.successAccent
import com.example.healthdiary.core.ui.theme.SunYellow
import com.example.healthdiary.feature.home.presentation.components.OfflineStatusCard
import com.example.healthdiary.feature.home.presentation.components.SurveyCard
import com.example.healthdiary.feature.home.presentation.components.SurveyEmptyCard
import com.example.healthdiary.feature.home.presentation.components.WellnessHeroCard
import com.example.healthdiary.feature.profile.presentation.profile.ProfileViewModel
import com.example.healthdiary.feature.surveys.presentation.components.SurveyStopDialog

@Composable
fun HomeScreen(
    accountId: String,
    surveyRepository: SurveyRepository,
    outboxRepository: OutboxRepository,
    networkMonitor: NetworkStatus,
    syncCoordinator: SyncCoordinator,
    accountAlerts: AccountAlerts,
    sessionExpiry: SessionExpiryGateway,
    /**
     * Уведомления пациенту: «врач остановил опрос». Запрашиваются
     * после загрузки списка и показываются диалогом по одному.
     */
    notificationsRepository: NotificationsRepository,
    /**
     * Принятие/отклонение назначений (v259): прохождения непринятых
     * опросов на Главной не показываются.
     */
    surveyAcceptanceRepository: SurveyAcceptanceRepository,
    onSurveyClick: (String) -> Unit,
    /** «Сессия истекла»: выйти и открыть экран входа. */
    onReauthenticate: () -> Unit,
    /**
     * Карточка «Ваше самочувствие» открывает статистику: там видно,
     * как менялось состояние по дням. На макете у карточки есть
     * стрелка, и она должна что-то открывать, а не быть украшением.
     */
    onOpenWellness: () -> Unit = {},
    profileViewModel: ProfileViewModel,
    viewModel: HomeViewModel = viewModel(
        // Ключ по аккаунту: после выхода и входа другим пользователем
        // ViewModel не должна переиспользоваться со старыми данными.
        key = "home_$accountId",
        factory = viewModelFactory {
            HomeViewModel(
                accountId = accountId,
                surveyRepository = surveyRepository,
                outboxRepository = outboxRepository,
                network = networkMonitor,
                syncCoordinator = syncCoordinator,
                sessionExpiry = sessionExpiry,
                accountAlerts = accountAlerts,
                notifications = notificationsRepository,
                acceptance = surveyAcceptanceRepository
            )
        }
    )
) {
    val uiState by viewModel.uiState
        .collectAsStateWithLifecycle()

    val profileState by profileViewModel.uiState
        .collectAsStateWithLifecycle()

    val firstName =
        profileState.firstName
            .trim()
            .ifBlank {
                "пользователь"
            }

    AppBackground(
        modifier = Modifier.fillMaxSize()
    ) {

        /*
         * Список, а не Column с прокруткой: главный экран открывается
         * мгновенно, а карточки опросов создаются по мере появления.
         * Это заметно снижает нагрузку при свайпах между вкладками.
         */
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            /*
             * v236: отступ от краёв экрана удвоен (16 dp вместо 8):
             * карточка уже, не прилипает к стеклу, а служебные блоки
             * выровнены с ней.
             */
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = Dimens.screenPadding,
                bottom = Dimens.screenPadding
            )
        ) {

            item {

                ScreenHeader(
                    title = "Главная",
                    actions = {

                        /*
                         * Солнышко: насыщенный жёлтый плюс мягкое
                         * свечение вокруг — так оно читается как
                         * «хорошего дня», а не как бледная иконка.
                         */
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .background(
                                    color = SunYellow.copy(alpha = 0.18f),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.WbSunny,
                                contentDescription = "Хорошего дня",
                                tint = SunYellow,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                )
            }

            item {

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Добрый день, $firstName!",
                    /*
                     * Приветствие — засечками и крупнее подписи:
                     * на макете это вторая по важности строка экрана,
                     * сразу под названием.
                     */
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = 21.sp,
                        lineHeight = 27.sp
                    ),
                    fontWeight = FontWeight.Medium,
                    /*
                     * В тёмной теме константа SageGreenDark (#466957)
                     * на фоне #17231D давала контраст около 1.8:1:
                     * «Добрый день» было почти не видно. `secondary`
                     * разрешается в тёмно-зелёный для светлой темы и
                     * в светло-зелёный для тёмной.
                     */
                    color = MaterialTheme.colorScheme.secondary
                )

                Spacer(modifier = Modifier.height(16.dp))
            }

            /*
             * Кнопки «Найти опрос» и «Ввести код» переехали на вкладку
             * «Мои опросы» (v178): там список того, что у пациента
             * уже есть, и оба входа рядом с ним. На Главной осталось
             * только «сегодня / просрочено» — дублировать входы на
             * двух экранах пациент читал как разные действия.
             */

            /*
             * Плашки состояния аккаунта на сервере.
             *
             * Истёкшая сессия раньше выглядела как «осталось в очереди
             * N» без объяснения; теперь видно, что нужно войти заново.
             * Предупреждения о пароле и удалении переживают перезапуск:
             * пользователь должен узнать о них при следующем открытии,
             * даже если не заходил на Главную в момент ошибки.
             */
            item {

                val showAccountAlerts = uiState.sessionExpired ||
                        uiState.serverPasswordUnconfirmed ||
                        uiState.serverDeletionUnconfirmed ||
                        uiState.profileUpdatedElsewhere ||
                        uiState.pendingActionLost

                AnimatedVisibility(
                    visible = showAccountAlerts,
                    enter = fadeIn(
                        animationSpec = tween(durationMillis = 200)
                    ) + expandVertically(
                        animationSpec = tween(durationMillis = 220)
                    ),
                    exit = fadeOut(
                        animationSpec = tween(durationMillis = 140)
                    ) + shrinkVertically(
                        animationSpec = tween(durationMillis = 180)
                    )
                ) {

                    Column {

                        if (uiState.sessionExpired) {

                            SessionExpiredCard(
                                onReauthenticate = onReauthenticate
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        if (uiState.serverPasswordUnconfirmed) {

                            PasswordNotChangedCard(
                                onDismiss = viewModel::onDismissPasswordAlert
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        if (uiState.serverDeletionUnconfirmed) {

                            DeletionNotConfirmedCard(
                                onDismiss = viewModel::onDismissDeletionAlert
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        if (uiState.profileUpdatedElsewhere) {

                            ProfileUpdatedElsewhereCard(
                                onDismiss = viewModel::onDismissProfileConflictAlert
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        if (uiState.pendingActionLost) {

                            PendingActionLostCard(
                                onDismiss = viewModel::onDismissPendingActionAlert
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                        }
                    }
                }
            }

            /*
             * Состояние сети и очереди отправки видны сразу:
             * пользователь должен понимать, что ответы не потеряны.
             * Карточка появляется и исчезает плавно, а не прыжком —
             * связь пропадает и возвращается регулярно.
             */
            item {

                val showStatus = !uiState.isOnline ||
                        uiState.pendingAnswers > 0 ||
                        uiState.rejectedAnswers > 0

                AnimatedVisibility(
                    visible = showStatus,
                    enter = fadeIn(
                        animationSpec = tween(durationMillis = 200)
                    ) + expandVertically(
                        animationSpec = tween(durationMillis = 220)
                    ),
                    exit = fadeOut(
                        animationSpec = tween(durationMillis = 140)
                    ) + shrinkVertically(
                        animationSpec = tween(durationMillis = 180)
                    )
                ) {

                    Column {

                        OfflineStatusCard(
                            isOnline = uiState.isOnline,
                            pendingAnswers = uiState.pendingAnswers,
                            rejectedAnswers = uiState.rejectedAnswers,
                            /*
                             * Есть ли что показывать без сети: от этого
                             * зависит текст плашки — сохранённые опросы
                             * или честное пустое состояние.
                             */
                            hasSavedSurveys = uiState.allSurveys.isNotEmpty(),
                            isSyncing = uiState.isSyncing,
                            statusMessage = uiState.statusMessage,
                            onRetryRejected = viewModel::onRequeueRejected
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }
            }

            item {

                /*
                 * v230: карточка самочувствия стала крупной — заголовок
                 * засечками, кольцо прогресса по сегодняшним опросам и
                 * ссылка «Открыть». Прежняя «пилюля» с аватаром на
                 * экране терялась: главный вход в статистику выглядел
                 * как ещё одна строка списка.
                 */
                WellnessHeroCard(
                    streakDays = uiState.streakDays,
                    onClick = onOpenWellness,
                )

                Spacer(modifier = Modifier.height(Dimens.sectionSpacing))
            }

            item {

                Text(
                    text = "Сегодня",
                    /*
                     * v192: раздел — titleLarge (18 sp), а не
                     * headlineLarge: «Сегодня» и «Просроченные» — это
                     * заголовки разделов, а не названия экрана.
                     */
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    /*
                     * v230: «Сегодня» — зелёным, как на макете: раздел
                     * с делами на день ведёт, а не просто называет
                     * список. Графитовый заголовок рядом с терракотовым
                     * «Просроченные» читался как отключённый.
                     */
                    color = MaterialTheme.colorScheme.secondary
                )

                Spacer(modifier = Modifier.height(12.dp))
            }

            if (uiState.isLoading) {

                item {

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

            } else {

                if (uiState.todaySurveys.isEmpty()) {

                    item {

                        /*
                         * v238: пустое состояние — та же карточка, что
                         * и обычный опрос ([SurveyEmptyCard]), а не
                         * отдельная низкая плашка.
                         */
                        SurveyEmptyCard(
                            icon = Icons.Outlined.EventNote,
                            text = "На сегодня опросов нет",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                } else {

                    items(uiState.todaySurveys, key = { it.id }) { survey ->

                        SurveyCard(
                            survey = survey,
                            isOverdue = false,
                            onSurveyClick = onSurveyClick,
                            /*
                             * Появление и сдвиг карточек плавные: после
                             * прохождения опроса список перестраивается,
                             * и резкий скачок читался бы как ошибка.
                             */
                            modifier = Modifier.animateItem()
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }

                item {

                    Spacer(modifier = Modifier.height(18.dp))

                    Text(
                        text = "Просроченные",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        /*
                         * Терракота из палитры на тёмном фоне читалась
                         * плохо (≈2.5:1). Акцент берём из темы: тот же
                         * оттенок, но светлее в тёмной теме.
                         */
                        color = overdueAccent()
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (uiState.missedSurveys.isEmpty()) {

                    item {

                        SurveyEmptyCard(
                            icon = Icons.Outlined.Schedule,
                            text = "Просроченных опросов нет",
                            tint = overdueAccent()
                        )
                    }

                } else {

                    items(uiState.missedSurveys, key = { it.id }) { survey ->

                        SurveyCard(
                            survey = survey,
                            isOverdue = true,
                            onSurveyClick = onSurveyClick,
                            modifier = Modifier.animateItem()
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }

                /*
                 * «Пройденные» — третья категория Главной (v228):
                 * опросы, завершённые сегодня. Раньше они до конца
                 * срока висели в «Сегодня» и читались как несделанные.
                 * Вчерашние прохождения здесь не показываются — для
                 * истории есть «Мои опросы» и «Статистика».
                 */
                item {

                    Spacer(modifier = Modifier.height(18.dp))

                    Text(
                        text = "Пройденные",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = successAccent()
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                }

                if (uiState.completedSurveys.isEmpty()) {

                    item {

                        SurveyEmptyCard(
                            icon = Icons.Outlined.CheckCircle,
                            text = "Сегодня ещё ничего не пройдено",
                            tint = successAccent()
                        )
                    }

                } else {

                    items(uiState.completedSurveys, key = { it.id }) { survey ->

                        SurveyCard(
                            survey = survey,
                            isOverdue = false,
                            onSurveyClick = onSurveyClick,
                            modifier = Modifier.animateItem()
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                    }
                }
            }

            item {

                Spacer(modifier = Modifier.height(90.dp))
            }
        }
    }

    /*
     * «Врач остановил опрос» — поверх Главной, одним сообщением за
     * раз. Следующее уведомление появится после «Понятно».
     *
     * Диалог не блокирует экран: пока он открыт, фон под ним уже
     * отрисован, а ошибка сети при отметке «прочитано» его не
     * возвращает.
     */
    val stopNotice = uiState.surveyStopNotice

    if (stopNotice != null) {

        SurveyStopDialog(
            notice = stopNotice,
            onAcknowledge = viewModel::onSurveyStopAcknowledged
        )
    }
}
