package com.moongram.sanke

data class Chat(
    val id: Long,
    val title: String,
    val lastMessage: String? = null,
    val timestamp: Long = 0L,
)
