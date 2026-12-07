package com.moongram.sanke

import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.Toast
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

    override fun onStart() {
        super.onStart()
        // Живые сообщения этого чата: входящие, свои после отправки,
        // подтверждение доставки (UpdateMessageSendSucceeded).
        TelegramForkApplication.instance.newMessageListener = { message ->
            if (message.chatId == chatId) {
                runOnUiThread {
                    if (message.isOutgoing) {
                        // Своё сообщение вернулось с постоянным id —
                        // убираем оптимистичную копию с временным (отрицательным) id.
                        messageAdapter.removeTempOutgoingWithSameText(message)
                    }
                    messageAdapter.upsert(message)
                    scrollToBottom()
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        TelegramForkApplication.instance.newMessageListener = null
    }

    private fun loadMessages() {
        TelegramForkApplication.instance.loadMessages(chatId) { messages ->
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

        // Оптимистичное сообщение с временным отрицательным id —
        // после подтверждения сервера его заменит UpdateMessageSendSucceeded.
        val tempId = -System.currentTimeMillis()
        messageAdapter.upsert(
            Message(
                id = tempId,
                chatId = chatId,
                text = text,
                isOutgoing = true,
                timestamp = System.currentTimeMillis(),
            )
        )
        scrollToBottom()

        TelegramForkApplication.instance.sendMessage(chatId, text) { ok ->
            if (!ok) {
                runOnUiThread {
                    messageAdapter.remove(tempId)
                    binding.etMessage.setText(text)
                    Toast.makeText(this, R.string.msg_send_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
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
