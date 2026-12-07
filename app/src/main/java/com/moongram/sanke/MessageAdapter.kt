package com.moongram.sanke

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MessageAdapter(
    private var messages: List<Message> = emptyList(),
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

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

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is InViewHolder -> holder.bind(messages[position])
            is OutViewHolder -> holder.bind(messages[position])
        }
    }

    override fun getItemCount(): Int = messages.size

    abstract class MessageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        protected val text: TextView = itemView.findViewById(R.id.tvMessageText)
        protected val time: TextView = itemView.findViewById(R.id.tvMessageTime)

        fun bind(message: Message) {
            text.text = message.text
            time.text = TIME_FORMAT.format(Date(message.timestamp))
        }

        companion object {
            private val TIME_FORMAT = SimpleDateFormat("HH:mm", Locale.getDefault())
        }
    }

    class InViewHolder(itemView: View) : MessageViewHolder(itemView)

    class OutViewHolder(itemView: View) : MessageViewHolder(itemView)

    companion object {
        private const val VIEW_TYPE_IN = 0
        private const val VIEW_TYPE_OUT = 1
    }
}
