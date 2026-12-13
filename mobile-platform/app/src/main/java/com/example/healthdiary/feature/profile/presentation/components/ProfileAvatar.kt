package com.example.healthdiary.feature.profile.presentation.components

import android.graphics.BitmapFactory
import android.net.Uri

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun ProfileAvatar(
    photoUri: String?,
    enabled: Boolean,
    onPhotoSelected: (String?) -> Unit
) {
    val context = LocalContext.current

    val launcher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent()
        ) { uri: Uri? ->

            uri?.let {
                onPhotoSelected(it.toString())
            }
        }

    val bitmap = photoUri?.let { uriString ->
        runCatching {
            context.contentResolver
                .openInputStream(Uri.parse(uriString))
                ?.use { inputStream ->
                    BitmapFactory.decodeStream(inputStream)
                }
        }.getOrNull()
    }

    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(
                MaterialTheme.colorScheme.primary
            )
            .then(
                if (enabled) {
                    Modifier.clickable {
                        launcher.launch("image/*")
                    }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {

        if (bitmap != null) {

            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Фото профиля",
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape),
                contentScale = ContentScale.Crop
            )

        } else {

            Icon(
                imageVector = Icons.Default.Person,
                contentDescription = "Фото профиля",
                tint =
                    MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(32.dp)
            )
        }

        if (enabled) {

            Box(
                modifier = Modifier
                    .size(25.dp)
                    .align(Alignment.BottomEnd)
                    .clip(CircleShape)
                    .background(
                        MaterialTheme.colorScheme.surface
                    ),
                contentAlignment = Alignment.Center
            ) {

                Icon(
                    imageVector =
                        Icons.Default.AddAPhoto,
                    contentDescription =
                        "Выбрать фотографию",
                    tint =
                        MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}