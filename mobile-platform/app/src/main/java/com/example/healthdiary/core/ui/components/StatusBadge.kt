package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.healthdiary.core.ui.theme.badgeCompletedContainer
import com.example.healthdiary.core.ui.theme.badgeCompletedContent
import com.example.healthdiary.core.ui.theme.badgeOverdueContainer
import com.example.healthdiary.core.ui.theme.badgeOverdueContent
import com.example.healthdiary.core.ui.theme.badgePendingContainer
import com.example.healthdiary.core.ui.theme.badgePendingContent

/**
 * Смысл плашки состояния.
 *
 * Раньше «статуса» в карточках либо не было вовсе (Главная), либо цвет
 * брался из `primaryContainer`/`surfaceVariant` (Мои опросы), и
 * «в работе» и «завершён» отличались оттенком серого. Теперь тон — это
 * ограниченный набор ролей с проверенным контрастом.
 */
enum class StatusBadgeTone {

    /** Опрос ещё надо пройти: насыщенный зелёный. */
    Pending,

    /** Опрос пройден: спокойный приглушённый зелёный. */
    Completed,

    /** Просрочен, пропущен или остановлен врачом: терракота. */
    Overdue,

    /** Нейтральная подпись (нет данных, «нет прохождений»). */
    Neutral
}

/**
 * Плашка состояния опроса — одна на всё приложение.
 *
 * Зачем отдельный компонент: одна и та же подпись «В работе» встречается
 * в карточке на Главной, в «Моих опросах» и в деталях опроса. Когда
 * каждая карточка красила её по-своему, «в работе» на Главной было
 * зелёным, а в списке — бежевым.
 *
 * Контраст. Цвета берутся из семантических пар темы (см. `AppColors`):
 *  • [Pending] — тёмно-зелёная заливка и белый текст (6.4:1), в тёмной
 *    теме — светлая заливка и тёмный текст (8:1);
 *  • [Completed] — светлая зелёная заливка и тёмно-зелёный текст
 *    (5.9:1), в тёмной теме — тёмная заливка и светлый текст (8:1);
 *  • [Overdue] — пастельная терракота и её тёмный вариант (5.7:1).
 * Всё выше WCAG AA (4.5:1) для текста 13 sp.
 *
 * @param text подпись («К прохождению», «Пройден», «Просрочен»)
 */
@Composable
fun StatusBadge(
    text: String,
    tone: StatusBadgeTone,
    modifier: Modifier = Modifier
) {

    val container: Color = when (tone) {
        StatusBadgeTone.Pending -> badgePendingContainer()
        StatusBadgeTone.Completed -> badgeCompletedContainer()
        StatusBadgeTone.Overdue -> badgeOverdueContainer()
        StatusBadgeTone.Neutral -> MaterialTheme.colorScheme.surfaceVariant
    }

    val content: Color = when (tone) {
        StatusBadgeTone.Pending -> badgePendingContent()
        StatusBadgeTone.Completed -> badgeCompletedContent()
        StatusBadgeTone.Overdue -> badgeOverdueContent()
        StatusBadgeTone.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        color = container
    ) {

        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = content,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}
