package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.healthdiary.BuildConfig

/**
 * Отметка тестовой сборки (v254).
 *
 * Маленький чип «Тестовая сборка · v1.22» на экранах, где его видит
 * человек: приветствие/вход и «Настройки → О приложении». Он отвечает
 * на конкретный вопрос тестировщика — «какой APK у меня в руках»: APK
 * передают в мессенджере, и по иконке в трее или списку приложений
 * версию не отличить от магазинной.
 *
 * Чип появляется только когда в сборке включён `BuildConfig.TEST_BUILD`
 * (по умолчанию включён и в debug, и в release; выключается
 * `-PtestBuild=false`). Ни аккаунта, ни идентификатора устройства в
 * пометке нет — только слова и `versionName` из сборки.
 *
 * Значение вычисляется из [BuildConfig] на этапе компиляции, поэтому
 * в release чип ничего не «читает» в рантайме и не создаёт побочных
 * эффектов.
 */
@Composable
fun TestBuildBadge(
    modifier: Modifier = Modifier
) {

    if (!BuildConfig.TEST_BUILD) return

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {

        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            Icon(
                imageVector = Icons.Outlined.Science,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(13.dp)
            )

            Spacer(modifier = Modifier.width(5.dp))

            Text(
                /*
                 * Одна строка без переноса: чип не должен становиться
                 * двухстрочной плашкой на узком экране. В подписи
                 * только слова и версия — персональных данных нет.
                 */
                text = "Тестовая сборка · v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}
