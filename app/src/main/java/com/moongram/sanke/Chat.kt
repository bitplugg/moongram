package com.moongram.sanke

/** Тип диалога — маппинг из TdApi.ChatType. */
enum class ChatKind {
    /** Личная переписка (в том числе с ботом). */
    PRIVATE,

    /** Секретный чат (E2E, только для приватных). */
    SECRET,

    /** Обычная группа (basic group). */
    GROUP,

    /** Супергруппа. */
    SUPERGROUP,

    /** Канал. */
    CHANNEL,
}

data class Chat(
    val id: Long,
    val title: String,
    val lastMessage: String? = null,
    val timestamp: Long = 0L,
    val kind: ChatKind = ChatKind.PRIVATE,
    /** Число участников для групп/каналов, null для личных чатов. */
    val memberCount: Int? = null,
    /** true, если собеседник — бот (определяется через GetUser). */
    val isBot: Boolean = false,
) {
    /** true, если в чате есть другие участники (показываем список участников). */
    val isGroup: Boolean
        get() = kind == ChatKind.GROUP || kind == ChatKind.SUPERGROUP || kind == ChatKind.CHANNEL
}
