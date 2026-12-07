package com.moongram.sanke

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.moongram.sanke.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val chatListAdapter = ChatListAdapter(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.rvChats.layoutManager = LinearLayoutManager(this)
        binding.rvChats.adapter = chatListAdapter
        showEmptyState(true)

        chatListAdapter.onChatClick = { chat ->
            val intent = Intent(this, ChatActivity::class.java)
            intent.putExtra(ChatActivity.EXTRA_CHAT_ID, chat.id)
            intent.putExtra(ChatActivity.EXTRA_CHAT_TITLE, chat.title)
            startActivity(intent)
        }
    }

    override fun onStart() {
        super.onStart()
        // Слушатель сам получает кэшированный список при подписке (см. chatListListener).
        TelegramForkApplication.instance.chatListListener = { chats ->
            runOnUiThread {
                chatListAdapter.submitChats(chats)
                showEmptyState(chats.isEmpty())
            }
        }
    }

    override fun onStop() {
        super.onStop()
        TelegramForkApplication.instance.chatListListener = null
    }

    override fun onResume() {
        super.onResume()
        val app = TelegramForkApplication.instance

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

    private fun showEmptyState(empty: Boolean) {
        binding.tvEmptyChats.visibility = if (empty) View.VISIBLE else View.GONE
        binding.rvChats.visibility = if (empty) View.GONE else View.VISIBLE
    }
}
