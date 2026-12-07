package com.moongram.sanke

data class Message(
    val id: Long,
    val chatId: Long,
    val text: String,
    val isOutgoing: Boolean,
    val timestamp: Long,
)
