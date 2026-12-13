package com.example.healthdiary.feature.helper.presentation.helper

import com.example.healthdiary.feature.helper.domain.model.ChatMessage

data class HelperUiState(
    val messages: List<ChatMessage> = emptyList(),
    val inputText : String = "",
    val isPrinting: Boolean = false,                 // Печатает ли советчик ответ

    /*
     * Разрешил ли пользователь передачу данных в GigaChat.
     * Читается из PreferencesStore в init и живёт до перезапуска
     * приложения; по умолчанию — false, пока не нажато «Согласен».
     */
    val consentAccepted: Boolean = false,

    /*
     * Открыт ли диалог согласия. Показывается не сам по себе (экран
     * Советчика может быть скомпонован за пределами видимой вкладки),
     * а по попытке отправить сообщение или готовый запрос без согласия.
     */
    val consentDialogVisible: Boolean = false
)
