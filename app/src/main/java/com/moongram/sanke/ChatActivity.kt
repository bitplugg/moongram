package com.moongram.sanke

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.moongram.sanke.databinding.ActivityChatBinding

class ChatActivity : AppCompatActivity() {

    private lateinit var binding: ActivityChatBinding
    private val messageAdapter = MessageAdapter()

    private var chatId: Long = 0L
    private var chatKind: ChatKind = ChatKind.PRIVATE

    /** Системный пикер файлов: фото/видео/документы/аудио. */
    private val pickMedia = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) sendMedia(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityChatBinding.inflate(layoutInflater)
        setContentView(binding.root)

        chatId = intent.getLongExtra(EXTRA_CHAT_ID, 0L)
        chatKind = intent.getStringExtra(EXTRA_CHAT_KIND)
            ?.let { runCatching { ChatKind.valueOf(it) }.getOrNull() }
            ?: ChatKind.PRIVATE

        binding.tvChatTitle.text = intent.getStringExtra(EXTRA_CHAT_TITLE) ?: ""
        binding.btnBack.setOnClickListener { finish() }

        // «Информация о чате» — только для групп и каналов.
        binding.btnChatInfo.visibility = if (isGroupChat) View.VISIBLE else View.GONE
        binding.btnChatInfo.setOnClickListener {
            startActivity(Intent(this, ChatInfoActivity::class.java).apply {
                putExtra(ChatInfoActivity.EXTRA_CHAT_ID, chatId)
                putExtra(ChatInfoActivity.EXTRA_CHAT_TITLE, binding.tvChatTitle.text?.toString().orEmpty())
                putExtra(ChatInfoActivity.EXTRA_CHAT_KIND, chatKind.name)
            })
        }

        binding.rvMessages.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        binding.rvMessages.adapter = messageAdapter

        messageAdapter.onImageClick = { path ->
            startActivity(
                Intent(this, PhotoViewActivity::class.java)
                    .putExtra(PhotoViewActivity.EXTRA_PATH, path)
            )
        }

        binding.btnSend.setOnClickListener { sendMessage() }
        binding.btnAttach.setOnClickListener { pickMedia.launch("*/*") }
        binding.etMessage.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage()
                true
            } else {
                false
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val app = TelegramForkApplication.instance

        // Живые сообщения этого чата: входящие, свои после отправки,
        // подтверждение доставки (UpdateMessageSendSucceeded).
        app.newMessageListener = { message ->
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

        // Скачанный файл — докручиваем картинку в уже открытом чате.
        app.fileUpdateListener = { fileId, path ->
            runOnUiThread { messageAdapter.updateMediaPath(fileId, path) }
        }

        // Перезагружаем при каждом возвращении: так в кэше уже будут
        // пути скачанных файлов и имена авторов.
        loadMessages()
    }

    override fun onStop() {
        super.onStop()
        val app = TelegramForkApplication.instance
        app.newMessageListener = null
        app.fileUpdateListener = null
    }

    private val isGroupChat: Boolean
        get() = chatKind == ChatKind.GROUP ||
            chatKind == ChatKind.SUPERGROUP ||
            chatKind == ChatKind.CHANNEL

    private fun loadMessages() {
        val app = TelegramForkApplication.instance
        app.loadMessages(chatId) { messages ->
            runOnUiThread {
                messageAdapter.submitMessages(messages)
                scrollToBottom()
            }

            // Имена авторов для групп/каналов.
            app.ensureUserNames(messages) {
                runOnUiThread { messageAdapter.notifyDataSetChanged() }
            }

            // Скачиваем превью/фото, которых ещё нет локально.
            messages.forEach { message ->
                val fileId = message.fileId
                if (fileId != null && message.localPath == null) {
                    app.ensureMediaDownload(fileId)
                }
            }
        }
    }

    private fun sendMedia(uri: Uri) {
        TelegramForkApplication.instance.sendMedia(chatId, uri) { ok ->
            if (!ok) {
                runOnUiThread {
                    Toast.makeText(this, R.string.msg_send_failed, Toast.LENGTH_SHORT).show()
                }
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

        /** Имя значения [ChatKind] — чтобы передать тип через Intent. */
        const val EXTRA_CHAT_KIND = "chat_kind"
    }
}
