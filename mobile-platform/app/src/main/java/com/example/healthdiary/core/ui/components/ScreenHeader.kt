package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Шапка экрана: эмблема «Дневника здоровья» + название.
 *
 * v215: шапка стала единой для всех вкладок — на макете эмблема
 * стоит слева от названия, набранного засечками (Georgia на сайте,
 * Gelasio в приложении, см. `AppSerifFontFamily`). Раньше Главная,
 * «Мои опросы», профиль и настройки собирали эту строку каждая
 * по-своему: где-то с эмблемой, где-то без, с разными отступами.
 *
 * Эмблема — именно приложение «Дневник здоровья»
 * ([ic_brand_emblem]), а не «лист» из Material Icons: на вкладке
 * Советчика раньше стоял `Icons.Default.Spa`, и приложение
 * выглядело как два разных продукта.
 *
 * @param subtitle вторая строка под названием (например, «Ваш
 *        персональный помощник» на вкладке Советчика)
 * @param actions кнопки справа от названия (солнце на Главной,
 *        меню готовых запросов у Советчика)
 * @param titleStyle кегль названия. Обычно `headlineLarge`; вкладка
 *        Советчика просит компактнее — там под шапкой сразу
 *        начинается переписка, и каждая лишняя строка шапки отнимает
 *        место у сообщений.
 */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    emblemSize: Dp = 34.dp,
    titleStyle: TextStyle = MaterialTheme.typography.headlineLarge,
    actions: @Composable RowScope.() -> Unit = {}
) {

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {

        BrandEmblem(
            size = emblemSize,
            /*
             * `secondary`: в светлой теме тёмно-зелёная эмблема,
             * в тёмной — светлая. Константа SageGreenDark на тёмном
             * фоне давала невидимую иконку.
             */
            tint = MaterialTheme.colorScheme.secondary
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {

            Text(
                text = title,
                style = titleStyle,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1
            )

            if (subtitle != null) {

                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2
                )
            }
        }

        Row(content = actions)
    }
}
