package com.moongram.sanke

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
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

        /** Заполняется из адаптера, т.к. нужен контентный колбэк. */
        var onImageClick: ((String) -> Unit)? = null

        fun bind(message: Message) {
            text.text = message.text
            time.text = TIME_FORMAT.format(Date(message.timestamp))
            bindSender(message)
            bindMedia(message)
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

        companion object {
            private val TIME_FORMAT = SimpleDateFormat("HH:mm", Locale.getDefault())

            /** Максимальный размер стороны картинки в пузыре. */
            private const val MAX_MEDIA_PX = 640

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
                holder.bind(message)
            }
            is OutViewHolder -> {
                holder.onImageClick = onImageClick
                holder.bind(message)
            }
        }
    }

    companion object {
        private const val VIEW_TYPE_IN = 0
        private const val VIEW_TYPE_OUT = 1
    }
}
