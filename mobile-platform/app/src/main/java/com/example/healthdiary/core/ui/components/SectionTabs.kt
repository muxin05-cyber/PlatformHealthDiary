package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.theme.Dimens

/**
 * Один раздел переключателя.
 *
 * @param title подпись раздела («Мои опросы», «Мои врачи»)
 * @param badge число справа от подписи: сколько запросов ждёт ответа
 *        (0 — не показывать)
 */
data class SectionTab(
    val title: String,
    val badge: Int = 0
)

/**
 * Переключатель разделов внутри одной вкладки (v287).
 *
 * На макете «Опросов» два раздела стоят под шапкой одной строкой:
 * выбранный — тёмно-зелёная «пилюля» с белым текстом, второй — обычный
 * текст на поверхности. Это не `TabRow` из Material 3: у того своя
 * палитра (`secondaryContainer`, `primary`-индикатор), и на тёплом фоне
 * приложения он выглядит как элемент из другого приложения — ровно та
 * проблема, из-за которой `DropdownMenu` и `StatusBadge` уже
 * переопределены здесь.
 *
 * Размеры: высота 44 dp (не меньше области касания 48 dp по высоте в
 * сумме с отступами), радиус 16 dp — как у небольших карточек.
 * Выбранный раздел — заливка `primary` с `onPrimary`: контраст берётся
 * из темы, поэтому в тёмной теме подпись остаётся читаемой.
 *
 * @param tabs разделы слева направо
 * @param selectedIndex выбранный раздел
 * @param onSelect выбор раздела (индекс)
 */
@Composable
fun SectionTabs(
    tabs: List<SectionTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {

    if (tabs.isEmpty()) return

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Dimens.smallCardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outline
        )
    ) {

        Row(
            modifier = Modifier.padding(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {

            tabs.forEachIndexed { index, tab ->

                val selected = index == selectedIndex

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .background(
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                Color.Transparent
                            },
                            shape = RoundedCornerShape(12.dp)
                        )
                        /*
                         * Роль вкладки и признак «выбрана» — для
                         * TalkBack: без них переключатель читается как
                         * две ничего не значащие кнопки.
                         */
                        .semantics {
                            this.selected = selected
                            contentDescription = tab.title
                        }
                        .clickable(
                            enabled = !selected,
                            role = Role.Tab
                        ) { onSelect(index) },
                    contentAlignment = Alignment.Center
                ) {

                    Row(verticalAlignment = Alignment.CenterVertically) {

                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) {
                                FontWeight.SemiBold
                            } else {
                                FontWeight.Medium
                            },
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )

                        if (tab.badge > 0) {

                            Spacer(modifier = Modifier.width(6.dp))

                            BadgeCount(
                                count = tab.badge,
                                selected = selected
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Кружок с числом ожидающих запросов — рядом с подписью раздела. */
@Composable
private fun BadgeCount(count: Int, selected: Boolean) {

    Box(
        modifier = Modifier
            .size(18.dp)
            .background(
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.primary
                },
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {

        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onPrimary
            }
        )
    }
}
