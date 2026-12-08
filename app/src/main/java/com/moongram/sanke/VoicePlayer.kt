package com.moongram.sanke

import android.media.MediaPlayer
import android.util.Log
import java.io.IOException

/**
 * Воспроизведение голосовых сообщений: всегда играет только один файл.
 *
 * [onStateChange] отдаёт путь текущего играющего файла или null, когда
 * воспроизведение остановлено — адаптер перерисовывает кнопку ▶/⏸.
 */
object VoicePlayer {

    private const val TAG = "VoicePlayer"

    /** Путь играющего файла или null. */
    @Volatile
    var playingPath: String? = null
        private set

    private var player: MediaPlayer? = null
    private var listener: ((String?) -> Unit)? = null

    /** Слушатель смены состояния (кладётся экраном переписки). */
    fun setStateListener(onChange: ((String?) -> Unit)?) {
        listener = onChange
    }

    /**
     * Переключает воспроизведение [path]: уже играющий — стоп, новый — старт.
     * Файл должен существовать локально (иначе — no-op).
     */
    fun toggle(path: String) {
        if (playingPath == path) {
            stop()
            return
        }
        stop()

        val mp = MediaPlayer()
        try {
            mp.setDataSource(path)
            mp.setOnCompletionListener { stop() }
            mp.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "MediaPlayer error what=$what extra=$extra")
                stop()
                true
            }
            mp.prepareAsync()
            mp.setOnPreparedListener {
                playingPath = path
                player = mp
                it.start()
                notifyState()
            }
            player = mp
        } catch (t: Throwable) {
            Log.w(TAG, "toggle failed for $path", t)
            runCatching { mp.release() }
            player = null
            notifyState()
        }
    }

    /** Останавливает текущее воспроизведение (если есть). */
    fun stop() {
        val mp = player
        player = null
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        if (playingPath != null) {
            playingPath = null
        }
        notifyState()
    }

    private fun notifyState() {
        val current = playingPath
        try {
            listener?.invoke(current)
        } catch (t: Throwable) {
            Log.w(TAG, "state listener failed", t)
        }
    }
}
