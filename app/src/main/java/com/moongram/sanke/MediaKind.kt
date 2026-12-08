package com.moongram.sanke

/**
 * Визуальные вложения — те, у которых есть картинка для показа в пузыре
 * (фото целиком или превью видео/документа/игры).
 */
val MediaKind.isVisual: Boolean
    get() = when (this) {
        MediaKind.PHOTO,
        MediaKind.VIDEO,
        MediaKind.STICKER,
        MediaKind.ANIMATION,
        MediaKind.VIDEO_NOTE,
        MediaKind.GAME,
        -> true

        MediaKind.DOCUMENT,
        MediaKind.AUDIO,
        MediaKind.VOICE,
        MediaKind.POLL,
        -> false
    }
