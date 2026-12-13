package com.example.healthdiary.feature.auth.presentation.welcome

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.healthdiary.R
import com.example.healthdiary.core.ui.components.AuthBackground
import com.example.healthdiary.core.ui.components.TestBuildBadge
import com.example.healthdiary.core.ui.theme.Dimens

/**
 * Первый экран для незалогиненного пользователя.
 *
 * Крупная эмблема «Дневника здоровья» (та же, что в конструкторе
 * опросов), фон с тенями растений и увеличенная типографика:
 * это точка входа в медицинское приложение, читать должно быть
 * легко с первого взгляда.
 */
@Composable
fun WelcomeScreen(
    onSignIn: () -> Unit,
    onCreateAccount: () -> Unit
) {
    AuthBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 26.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Box(
                modifier = Modifier
                    .size(164.dp)
                    .background(
                        /*
                         * Токен темы: в светлой это прежний светлый
                         * круг, в тёмной — приглушённый зелёный.
                         * Светлая константа в тёмной теме давала
                         * яркое пятно на весь экран.
                         */
                        color = MaterialTheme.colorScheme
                            .primaryContainer
                            .copy(alpha = 0.85f),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_brand_emblem),
                    contentDescription = "Дневник здоровья",
                    modifier = Modifier.size(104.dp)
                )
            }

            Spacer(modifier = Modifier.height(30.dp))

            Text(
                text = "Дневник здоровья",
                style = MaterialTheme.typography.headlineLarge.copy(
                    fontSize = 34.sp,
                    lineHeight = 40.sp
                ),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Медицинские опросы, дневник самочувствия " +
                        "и персональные советы — даже без интернета.",
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 17.sp,
                    lineHeight = 24.sp
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(42.dp))

            Button(
                onClick = onCreateAccount,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(Dimens.buttonRadius)
            ) {
                Text(
                    text = "Создать аккаунт",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 17.sp
                    ),
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedButton(
                onClick = onSignIn,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = RoundedCornerShape(Dimens.buttonRadius)
            ) {
                Text(
                    text = "У меня уже есть аккаунт",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 17.sp
                    ),
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(modifier = Modifier.height(28.dp))

            Text(
                text = "Данные на устройстве шифруются и синхронизируются " +
                        "с защищённым сервером — после переустановки " +
                        "приложения они восстановятся.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            /*
             * v254: отметка тестовой сборки. Чип маленький и стоит
             * последним в колонке — он не спорит с кнопками входа
             * и не мешает нажатиям. В обычной сборке (TEST_BUILD =
             * false) компонент не рисует ничего, поэтому отступ под
             * него тоже не нужен.
             */
            Spacer(modifier = Modifier.height(22.dp))

            TestBuildBadge()
        }
    }
}
