package com.example.healthdiary.core.util

import android.graphics.Rect
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

/**
 * Открыта ли экранная клавиатура.
 *
 * Слушатель срабатывает на каждый layout-pass, поэтому Rect
 * переиспользуется: иначе один и тот же объект создавался бы
 * десятки раз за анимацию клавиатуры.
 */
@Composable
fun rememberKeyboardState(): State<Boolean> {
    val keyboardState = remember { mutableStateOf(false) }
    val view = LocalView.current

    DisposableEffect(view) {

        val rect = Rect()

        val listener = ViewTreeObserver.OnGlobalLayoutListener {

            view.getWindowVisibleDisplayFrame(rect)

            val screenHeight = view.rootView.height

            if (screenHeight <= 0) return@OnGlobalLayoutListener

            val visibleHeight = rect.bottom - rect.top
            val keypadHeight = screenHeight - visibleHeight

            // Если разница больше 15% экрана — клавиатура открыта.
            keyboardState.value = keypadHeight > screenHeight * 0.15
        }

        view.viewTreeObserver.addOnGlobalLayoutListener(listener)

        onDispose {
            view.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        }
    }

    return keyboardState
}
