package com.example.healthdiary.core.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Аватар пользователя из зашифрованного файла на устройстве.
 *
 * Декодирование идёт в фоне через переданный загрузчик: файл
 * сначала расшифровывается (AES-GCM), поэтому напрямую
 * BitmapFactory.decodeFile здесь не подходит.
 */
@Composable
fun AvatarImage(
    path: String?,
    loadBitmap: suspend (String) -> Bitmap?,
    modifier: Modifier = Modifier,
    contentDescription: String? = "Фото профиля",
    fallbackIcon: ImageVector = Icons.Default.Person,
    fallbackTint: Color = MaterialTheme.colorScheme.onPrimary,
    fallbackIconSize: Dp = 32.dp
) {

    val bitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = path
    ) {

        value = if (path.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching { loadBitmap(path) }.getOrNull()
            }
        }
    }

    val photo = bitmap

    if (photo != null) {

        Image(
            bitmap = photo.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = ContentScale.Crop
        )

    } else {

        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = fallbackIcon,
                contentDescription = contentDescription,
                tint = fallbackTint,
                modifier = Modifier.size(fallbackIconSize)
            )
        }
    }
}
