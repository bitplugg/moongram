package com.moongram.sanke

/** Контакт для экрана создания группы. */
data class ContactUser(
    val userId: Long,
    val name: String,
    val username: String? = null,
)

/** Участник группы/канала для экрана «Информация о чате». */
data class GroupMember(
    val userId: Long,
    val name: String,
    /** Человекочитаемая роль: Создатель / Администратор / Участник / ... */
    val role: String,
)

/** Полная информация о чате для ChatInfoActivity. */
data class ChatDetails(
    val chat: Chat,
    /** Число участников (из BasicGroup/Supergroup), null для личных чатов. */
    val memberCount: Int? = null,
    val members: List<GroupMember> = emptyList(),
    /** Описание группы/канала, если есть. */
    val description: String? = null,
)
