package com.moongram.sanke

import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.moongram.sanke.databinding.ActivityChatBinding

class ChatActivity : AppCompatActivity() {

    private lateinit var binding: ActivityChatBinding
    private val messageAdapter = MessageAdapter()

    private var chatId: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityChatBinding.inflate(layoutInflater)
        setContentView(binding.root)

        chatId = intent.getLongExtra(EXTRA_CHAT_ID, 0L)
        binding.tvChatTitle.text = intent.getStringExtra(EXTRA_CHAT_TITLE) ?: ""
        binding.btnBack.setOnClickListener { finish() }

        binding.rvMessages.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        binding.rvMessages.adapter = messageAdapter

        binding.btnSend.setOnClickListener { sendMessage() }
        binding.etMessage.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage()
                true
            } else {
                false
            }
        }

        loadMessages()
    }

    private fun loadMessages() {
        TelegramForkApplication.instance?.loadMessages(chatId) { messages ->
            runOnUiThread {
                messageAdapter.submitMessages(messages)
                scrollToBottom()
            }
        }
    }

    private fun sendMessage() {
        val text = binding.etMessage.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        binding.etMessage.text?.clear()

        // TODO: заменить на сообщение, подтверждённое сервером (UpdateNewMessage)
        val now = System.currentTimeMillis()
        messageAdapter.addMessage(
            Message(
                id = now,
                text = text,
                isOutgoing = true,
                timestamp = now,
            )
        )
        scrollToBottom()

        TelegramForkApplication.instance?.sendMessage(chatId, text)
    }

    private fun scrollToBottom() {
        val count = messageAdapter.itemCount
        if (count > 0) {
            binding.rvMessages.smoothScrollToPosition(count - 1)
        }
    }

    companion object {
        const val EXTRA_CHAT_ID = "chat_id"
        const val EXTRA_CHAT_TITLE = "chat_title"
    }
}
