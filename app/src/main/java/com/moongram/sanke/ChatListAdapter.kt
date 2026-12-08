package com.moongram.sanke

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

class ChatListAdapter(
    private var chats: List<Chat>,
) : RecyclerView.Adapter<ChatListAdapter.ChatViewHolder>() {

    var onChatClick: ((Chat) -> Unit)? = null

    fun submitChats(newChats: List<Chat>) {
        chats = newChats
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_chat, parent, false)
        return ChatViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChatViewHolder, position: Int) {
        val chat = chats[position]
        val context = holder.itemView.context

        holder.title.text = chat.title
        holder.lastMessage.text = chat.lastMessage ?: ""

        // Буквенный аватар, окрашенный по типу диалога.
        val initial = chat.title.trim().take(1).uppercase()
        holder.avatar.text = if (initial.isBlank()) "?" else initial
        val background = ContextCompat.getDrawable(context, R.drawable.bg_avatar)?.mutate()
        if (background is GradientDrawable) {
            background.setColor(ContextCompat.getColor(context, colorRes(chat)))
            holder.avatar.background = background
        }

        // Значок типа диалога рядом с заголовком.
        val badge = when {
            chat.isBot -> "🤖"
            chat.kind == ChatKind.CHANNEL -> "📢"
            chat.kind == ChatKind.GROUP || chat.kind == ChatKind.SUPERGROUP -> "👥"
            chat.kind == ChatKind.SECRET -> "🔒"
            else -> ""
        }
        holder.kindBadge.text = badge
        holder.kindBadge.visibility = if (badge.isEmpty()) View.GONE else View.VISIBLE

        holder.itemView.setOnClickListener { onChatClick?.invoke(chat) }
    }

    private fun colorRes(chat: Chat): Int = when {
        chat.isBot -> R.color.avatar_bot
        chat.kind == ChatKind.CHANNEL -> R.color.avatar_channel
        chat.kind == ChatKind.GROUP || chat.kind == ChatKind.SUPERGROUP -> R.color.avatar_group
        chat.kind == ChatKind.SECRET -> R.color.avatar_secret
        else -> R.color.avatar_private
    }

    override fun getItemCount(): Int = chats.size

    class ChatViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val avatar: TextView = itemView.findViewById(R.id.tvChatAvatar)
        val title: TextView = itemView.findViewById(R.id.tvChatTitle)
        val lastMessage: TextView = itemView.findViewById(R.id.tvChatLastMessage)
        val kindBadge: TextView = itemView.findViewById(R.id.tvChatKind)
    }
}
