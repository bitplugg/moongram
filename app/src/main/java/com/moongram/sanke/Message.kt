package com.moongram.sanke

/** Вид медиа-вложения внутри сообщения. */
enum class MediaKind {
    PHOTO,
    VIDEO,
    DOCUMENT,
    AUDIO,
    VOICE,
    ANIMATION,
    STICKER,
    VIDEO_NOTE,
}

data class Message(
    val id: Long,
    val chatId: Long,
    val text: String,
    val isOutgoing: Boolean,
    val timestamp: Long,
    /** id отправителя-пользователя (MessageSenderUser), если известен. */
    val senderUserId: Long? = null,
    /** id чата-отправителя (MessageSenderChat, напр. анонимный админ). */
    val senderChatId: Long? = null,
    /** Отображаемое имя отправителя; заполняется из кэша имён. */
    val senderName: String? = null,

    // --- медиа ---
    /** Вид вложения; null — обычное текстовое сообщение. */
    val mediaKind: MediaKind? = null,
    /**
     * id файла, который нужно скачать для отображения (фото целиком или
     * превью видео/документа). null — показываем только текстовую заглушку.
     */
    val fileId: Int? = null,
    /** Локальный путь скачанного файла (заполняется из кэша [TelegramForkApplication]). */
    val localPath: String? = null,
    /** Оригинальное имя файла (для документов/аудио). */
    val fileName: String? = null,
)
