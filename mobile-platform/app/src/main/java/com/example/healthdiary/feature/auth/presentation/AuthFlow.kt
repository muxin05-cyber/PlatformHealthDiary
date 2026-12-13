package com.example.healthdiary.feature.auth.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.healthdiary.core.session.AccountAlert
import com.example.healthdiary.core.ui.components.DeletionNotConfirmedCard
import com.example.healthdiary.core.ui.components.PendingActionLostCard
import com.example.healthdiary.di.AppContainer
import com.example.healthdiary.feature.auth.presentation.login.LoginScreen
import com.example.healthdiary.feature.auth.presentation.register.RegisterScreen
import com.example.healthdiary.feature.auth.presentation.welcome.WelcomeScreen

private enum class AuthScreen { Welcome, Login, Register }

/**
 * Ветка приложения для незалогиненного пользователя.
 *
 * switch между тремя экранами держим локально: отдельный
 * NavHost здесь избыточен, а возврат по системной кнопке
 * «Назад» ведёт себя ожидаемо (экран входа → приветствие).
 *
 * Здесь же показываются предупреждения, относящиеся к уже
 * удалённому аккаунту: «удаление на сервере не подтверждено»
 * и «отложенное действие не применилось» (запись очереди не
 * расшифровалась). Аккаунт на устройстве уже удалён, поэтому
 * Главная недоступна, а пользователь должен узнать о проблеме
 * при следующем запуске. Плашки не мешают входу — их можно скрыть.
 */
@Composable
fun AuthFlow(
    container: AppContainer
) {
    var currentScreen by rememberSaveable {
        mutableStateOf(AuthScreen.Welcome)
    }

    val alerts by container.accountAlerts.alerts.collectAsStateWithLifecycle()

    val deletionUnconfirmed =
        AccountAlert.SERVER_DELETION_UNCONFIRMED in alerts

    val pendingActionLost =
        AccountAlert.PENDING_ACTION_NOT_COMPLETED in alerts

    Box(modifier = Modifier.fillMaxSize()) {

        when (currentScreen) {

            AuthScreen.Welcome -> WelcomeScreen(
                onSignIn = { currentScreen = AuthScreen.Login },
                onCreateAccount = { currentScreen = AuthScreen.Register }
            )

            AuthScreen.Login -> LoginScreen(
                authRepository = container.authRepository,
                sessionManager = container.sessionManager,
                onSignedIn = container::restoreProfileAfterSignIn,
                onBack = { currentScreen = AuthScreen.Welcome },
                onCreateAccount = { currentScreen = AuthScreen.Register }
            )

            AuthScreen.Register -> RegisterScreen(
                authRepository = container.authRepository,
                onBack = { currentScreen = AuthScreen.Welcome },
                onSignIn = { currentScreen = AuthScreen.Login }
            )
        }

        if (deletionUnconfirmed || pendingActionLost) {

            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {

                if (deletionUnconfirmed) {

                    DeletionNotConfirmedCard(
                        onDismiss = {
                            container.accountAlerts.dismiss(
                                AccountAlert.SERVER_DELETION_UNCONFIRMED
                            )
                        }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                }

                if (pendingActionLost) {

                    PendingActionLostCard(
                        onDismiss = {
                            container.accountAlerts.dismiss(
                                AccountAlert.PENDING_ACTION_NOT_COMPLETED
                            )
                        }
                    )
                }
            }
        }
    }
}
