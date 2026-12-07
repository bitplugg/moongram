package com.moongram.sanke

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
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
        holder.title.text = chat.title
        holder.lastMessage.text = chat.lastMessage ?: ""
        holder.itemView.setOnClickListener { onChatClick?.invoke(chat) }
    }

    override fun getItemCount(): Int = chats.size

    class ChatViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val title: TextView = itemView.findViewById(R.id.tvChatTitle)
        val lastMessage: TextView = itemView.findViewById(R.id.tvChatLastMessage)
    }
}
