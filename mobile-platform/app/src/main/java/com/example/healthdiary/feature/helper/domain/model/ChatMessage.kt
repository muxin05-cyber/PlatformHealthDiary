package com.example.healthdiary.feature.helper.domain.model

enum class MessageSender(){
    USER,
    ASSISTANT
}

data class ChatMessage(
    val id: String,
    val text: String,
    val sender: MessageSender,
    val timestamp: Long
)