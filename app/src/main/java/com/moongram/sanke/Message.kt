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
    /** Опрос: показываем вопрос и варианты, голосование доступно только на сервере. */
    POLL,
    /** Игра бота: обложка + название/описание. */
    GAME,
}

/**
 * Вариант опроса для показа в пузыре.
 * Голосование в этой сборке TDLib недоступно (`SendPollAnswer` отсутствует),
 * поэтому варианты отображаются как read-only.
 */
data class PollOptionUi(
    val id: String,
    val text: String,
    val votes: Int,
    val percent: Int,
    val chosen: Boolean,
)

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
     * превью видео/документа/голосового). null — показываем только текстовую заглушку.
     */
    val fileId: Int? = null,
    /** Локальный путь скачанного файла (заполняется из кэша [TelegramForkApplication]). */
    val localPath: String? = null,
    /** Оригинальное имя файла (для документов/аудио). */
    val fileName: String? = null,

    // --- голосовое сообщение ---
    /** Длительность голосового в секундах (для отображения «🎤 0:12»). */
    val voiceDuration: Int? = null,

    // --- опрос ---
    /** Вопрос опроса; непустой только когда [mediaKind] == [MediaKind.POLL]. */
    val pollQuestion: String? = null,
    /** Варианты опроса с процентами. */
    val pollOptions: List<PollOptionUi>? = null,
    /** Опрос закрыт — результаты финальные. */
    val pollClosed: Boolean = false,
    /** Можно выбрать несколько вариантов. */
    val pollMultiple: Boolean = false,
    /** Число голосов всего. */
    val pollTotalVotes: Int = 0,
)
