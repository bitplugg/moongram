package com.moongram.sanke

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.moongram.sanke.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val chatListAdapter = ChatListAdapter(dummyChats)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.rvChats.layoutManager = LinearLayoutManager(this)
        binding.rvChats.adapter = chatListAdapter

        chatListAdapter.onChatClick = { chat ->
            val intent = Intent(this, ChatActivity::class.java)
            intent.putExtra(ChatActivity.EXTRA_CHAT_ID, chat.id)
            intent.putExtra(ChatActivity.EXTRA_CHAT_TITLE, chat.title)
            startActivity(intent)
        }
    }

    override fun onStart() {
        super.onStart()
        TelegramForkApplication.instance?.chatListListener = { chats ->
            runOnUiThread {
                if (chats.isNotEmpty()) {
                    chatListAdapter.submitChats(chats)
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        TelegramForkApplication.instance?.chatListListener = null
    }

    override fun onResume() {
        super.onResume()
        val app = TelegramForkApplication.instance ?: return

        // Сначала — креды API: без них TDLib не стартует.
        if (!TdConfig.isConfigured()) {
            startActivity(Intent(this, ApiSettingsActivity::class.java))
            finish()
            return
        }

        if (!app.isAuthorized) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }
    }
}

private val dummyChats = listOf(
    Chat(id = 1, title = "Сергей", lastMessage = "Привет! Как дела?"),
    Chat(id = 2, title = "Марина", lastMessage = "Смотри новый мем 😂"),
    Chat(id = 3, title = "Команда Moongram", lastMessage = "Запуск наступил"),
)
