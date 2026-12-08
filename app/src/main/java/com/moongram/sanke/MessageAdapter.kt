package com.moongram.sanke

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MessageAdapter(
    private var messages: List<Message> = emptyList(),
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    /** Тап по изображению — открыть полноэкранный просмотр (путь к файлу). */
    var onImageClick: ((String) -> Unit)? = null

    /** Тап по плееру голосового — воспроизвести/остановить (путь к файлу). */
    var onVoiceClick: ((Message) -> Unit)? = null

    /** Путь сейчас играющего голосового (null — ничего не играет). */
    private var playingVoicePath: String? = null

    fun submitMessages(newMessages: List<Message>) {
        messages = newMessages
        notifyDataSetChanged()
    }

    /**
     * Вставляет или обновляет сообщение по [Message.id].
     * Обновление нужно для подтверждения отправки: временный id
     * (отрицательный) заменяется постоянным серверным.
     */
    fun upsert(message: Message) {
        val index = messages.indexOfFirst { it.id == message.id }
        if (index >= 0) {
            messages = messages.toMutableList().also { it[index] = message }
            notifyItemChanged(index)
            return
        }
        messages = messages + message
        notifyItemInserted(messages.lastIndex)
    }

    fun remove(messageId: Long) {
        val index = messages.indexOfFirst { it.id == messageId }
        if (index < 0) return
        messages = messages.toMutableList().also { it.removeAt(index) }
        notifyItemRemoved(index)
    }

    /**
     * Удаляет оптимистичные копии (id < 0) исходящих сообщений с тем же текстом —
     * их место займёт подтверждённая копия с постоянным id.
     */
    fun removeTempOutgoingWithSameText(confirmed: Message) {
        val stale = messages.filter {
            it.id < 0 && it.isOutgoing && it.text == confirmed.text
        }
        if (stale.isEmpty()) return
        val list = messages.toMutableList()
        stale.forEach { list.remove(it) }
        messages = list
        notifyDataSetChanged()
    }

    /** Проставляет локальный путь во всех сообщениях с этим fileId. */
    fun updateMediaPath(fileId: Int, path: String) {
        val indices = messages.withIndex()
            .filter { it.value.fileId == fileId && it.value.localPath != path }
            .map { it.index }
        if (indices.isEmpty()) return
        messages = messages.toMutableList().also { list ->
            indices.forEach { index -> list[index] = list[index].copy(localPath = path) }
        }
        indices.forEach { notifyItemChanged(it) }
    }

    /**
     * Переключает состояние плеера голосовых: [path] — что играет сейчас
     * (null — остановлено). Перерисовываются только голосовые сообщения.
     */
    fun setPlayingVoice(path: String?) {
        if (playingVoicePath == path) return
        playingVoicePath = path
        messages.forEachIndexed { index, message ->
            if (message.mediaKind == MediaKind.VOICE) notifyItemChanged(index)
        }
    }

    override fun getItemViewType(position: Int): Int =
        if (messages[position].isOutgoing) VIEW_TYPE_OUT else VIEW_TYPE_IN

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_OUT) {
            OutViewHolder(inflater.inflate(R.layout.item_message_out, parent, false))
        } else {
            InViewHolder(inflater.inflate(R.layout.item_message_in, parent, false))
        }
    }

    override fun getItemCount(): Int = messages.size

    abstract class MessageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        protected val text: TextView = itemView.findViewById(R.id.tvMessageText)
        protected val time: TextView = itemView.findViewById(R.id.tvMessageTime)

        /** Есть только во входящих (в группах показываем автора). */
        protected val sender: TextView? = itemView.findViewById(R.id.tvMessageSender)

        protected val mediaFrame: FrameLayout? = itemView.findViewById(R.id.flMedia)
        protected val image: ImageView? = itemView.findViewById(R.id.ivMedia)
        protected val badge: TextView? = itemView.findViewById(R.id.tvMediaBadge)

        /** Плеер голосового: кнопка ▶/⏸ + длительность. */
        protected val voiceRow: LinearLayout? = itemView.findViewById(R.id.llVoice)
        protected val voicePlay: TextView? = itemView.findViewById(R.id.btnVoicePlay)
        protected val voiceDuration: TextView? = itemView.findViewById(R.id.tvVoiceDuration)

        /** Список вариантов опроса. */
        protected val pollContainer: LinearLayout? = itemView.findViewById(R.id.llPollOptions)

        /** Заполняется из адаптера, т.к. нужен контентный колбэк. */
        var onImageClick: ((String) -> Unit)? = null
        var onVoiceClick: ((Message) -> Unit)? = null
        var playingVoicePath: String? = null

        fun bind(message: Message) {
            text.text = message.text
            time.text = TIME_FORMAT.format(Date(message.timestamp))
            bindSender(message)
            bindMedia(message)
            bindVoice(message)
            bindPoll(message)
        }

        private fun bindSender(message: Message) {
            val target = sender ?: return
            val name = message.senderName
            if (!message.isOutgoing && !name.isNullOrEmpty()) {
                target.visibility = View.VISIBLE
                target.text = name
            } else {
                target.visibility = View.GONE
            }
        }

        private fun bindMedia(message: Message) {
            val kind = message.mediaKind
            val path = message.localPath
            val frame = mediaFrame

            // Нет вложения или файл ещё не скачан — показываем только текст
            // (в нём уже есть заглушка вида «📷 Фото» / «📄 имя.pdf»).
            if (kind == null || path == null || !kind.isVisual || frame == null) {
                frame?.visibility = View.GONE
                image?.setOnClickListener(null)
                return
            }

            frame.visibility = View.VISIBLE
            image?.setImageBitmap(decodeSampledBitmap(path, MAX_MEDIA_PX))

            // Плей-бейдж поверх видео/кружка/гифки.
            val showBadge = kind == MediaKind.VIDEO || kind == MediaKind.VIDEO_NOTE
            badge?.visibility = if (showBadge) View.VISIBLE else View.GONE

            image?.setOnClickListener {
                val currentPath = path
                if (currentPath.isNotEmpty()) onImageClick?.invoke(currentPath)
            }
        }

        /** Кнопка воспроизведения голосового + длительность. */
        private fun bindVoice(message: Message) {
            val row = voiceRow ?: return
            if (message.mediaKind != MediaKind.VOICE) {
                row.visibility = View.GONE
                return
            }
            row.visibility = View.VISIBLE

            voiceDuration?.text = formatDuration(message.voiceDuration)

            val path = message.localPath
            val ready = !path.isNullOrEmpty()
            row.alpha = if (ready) 1f else 0.45f
            row.isEnabled = ready

            val isPlaying = ready && playingVoicePath == path
            voicePlay?.text = if (isPlaying) "⏸" else "▶"

            row.setOnClickListener {
                if (ready) onVoiceClick?.invoke(message)
            }
        }

        /** Варианты опроса с процентами (read-only — голосуем только на сервере). */
        private fun bindPoll(message: Message) {
            val container = pollContainer ?: return
            val options = message.pollOptions
            if (message.mediaKind != MediaKind.POLL || options.isNullOrEmpty()) {
                container.visibility = View.GONE
                return
            }

            container.visibility = View.VISIBLE
            container.removeAllViews()
            val inflater = LayoutInflater.from(itemView.context)
            options.forEach { option ->
                val row = inflater.inflate(R.layout.item_poll_option, container, false)
                val label = row.findViewById<TextView>(R.id.tvPollOptionText)
                val percent = row.findViewById<TextView>(R.id.tvPollPercent)
                val bar = row.findViewById<ProgressBar>(R.id.pbPoll)

                label.text = if (option.chosen) "✓ ${option.text}" else option.text
                percent.text = itemView.context.getString(R.string.poll_percent, option.percent)
                bar.progress = option.percent.coerceIn(0, 100)

                container.addView(row)
            }
        }

        companion object {
            private val TIME_FORMAT = SimpleDateFormat("HH:mm", Locale.getDefault())

            /** Максимальный размер стороны картинки в пузыре. */
            private const val MAX_MEDIA_PX = 640

            /** 0:07 / 1:23 / 12:05 */
            fun formatDuration(seconds: Int?): String {
                if (seconds == null || seconds <= 0) return "0:00"
                val min = seconds / 60
                val sec = seconds % 60
                return "%d:%02d".format(min, sec)
            }

            /** Декодирует с inSampleSize, чтобы не получить OOM на фото с камеры. */
            fun decodeSampledBitmap(path: String, maxPx: Int): Bitmap? = try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    BitmapFactory.decodeFile(path)
                } else {
                    var sampleSize = 1
                    while (bounds.outWidth / (sampleSize * 2) >= maxPx &&
                        bounds.outHeight / (sampleSize * 2) >= maxPx
                    ) {
                        sampleSize *= 2
                    }
                    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sampleSize })
                }
            } catch (t: Throwable) {
                null
            }
        }
    }

    class InViewHolder(itemView: View) : MessageViewHolder(itemView)

    class OutViewHolder(itemView: View) : MessageViewHolder(itemView)

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val message = messages[position]
        when (holder) {
            is InViewHolder -> {
                holder.onImageClick = onImageClick
                holder.onVoiceClick = onVoiceClick
                holder.playingVoicePath = playingVoicePath
                holder.bind(message)
            }
            is OutViewHolder -> {
                holder.onImageClick = onImageClick
                holder.onVoiceClick = onVoiceClick
                holder.playingVoicePath = playingVoicePath
                holder.bind(message)
            }
        }
    }

    companion object {
        private const val VIEW_TYPE_IN = 0
        private const val VIEW_TYPE_OUT = 1
    }
}
