package com.moongram.sanke

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.moongram.sanke.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val chatListAdapter = ChatListAdapter(emptyList())

    /** Разрешение на показ уведомлений (Android 13+). */
    private val askNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* no-op */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.rvChats.layoutManager = LinearLayoutManager(this)
        binding.rvChats.adapter = chatListAdapter
        showEmptyState(true)

        requestNotificationPermission()

        chatListAdapter.onChatClick = { chat ->
            val intent = Intent(this, ChatActivity::class.java)
            intent.putExtra(ChatActivity.EXTRA_CHAT_ID, chat.id)
            intent.putExtra(ChatActivity.EXTRA_CHAT_TITLE, chat.title)
            intent.putExtra(ChatActivity.EXTRA_CHAT_KIND, chat.kind.name)
            startActivity(intent)
        }

        binding.fabCreateGroup.setOnClickListener { showCreateGroupDialog() }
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

    /**
     * На Android 13+ показ уведомлений требует явного разрешения —
     * без него пуши приходят, но не отображаются.
     */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // ------------------------------------------------------------------
    // Создание группы
    // ------------------------------------------------------------------

    private fun showCreateGroupDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.group_title_hint)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.group_create)
            .setView(container)
            .setPositiveButton(R.string.btn_next) { _, _ ->
                val title = input.text.toString().trim()
                if (title.isEmpty()) {
                    Toast.makeText(this, R.string.group_title_empty, Toast.LENGTH_SHORT).show()
                } else {
                    pickMembers(title)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Шаг 2: мультивыбор участников из контактов. */
    private fun pickMembers(title: String) {
        TelegramForkApplication.instance.loadContacts { contacts ->
            runOnUiThread {
                if (contacts.isEmpty()) {
                    // Контактов нет — создаём супергруппу в одиночку.
                    createGroup(title, longArrayOf())
                    return@runOnUiThread
                }

                val names = contacts.map { it.name }.toTypedArray()
                val checked = BooleanArray(contacts.size)

                AlertDialog.Builder(this)
                    .setTitle(R.string.group_pick_members)
                    .setMultiChoiceItems(names, checked) { _, index, isChecked ->
                        checked[index] = isChecked
                    }
                    .setPositiveButton(R.string.group_create) { _, _ ->
                        val userIds = contacts
                            .filterIndexed { index, _ -> checked[index] }
                            .map { it.userId }
                            .toLongArray()
                        createGroup(title, userIds)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun createGroup(title: String, userIds: LongArray) {
        // С участниками — обычная группа, без — супергруппа (см. createGroup в Application).
        val kind = if (userIds.isEmpty()) ChatKind.SUPERGROUP else ChatKind.GROUP

        TelegramForkApplication.instance.createGroup(title, userIds) { chatId ->
            runOnUiThread {
                if (chatId != null) {
                    Toast.makeText(this, R.string.msg_group_created, Toast.LENGTH_SHORT).show()
                    startActivity(Intent(this, ChatActivity::class.java).apply {
                        putExtra(ChatActivity.EXTRA_CHAT_ID, chatId)
                        putExtra(ChatActivity.EXTRA_CHAT_TITLE, title)
                        putExtra(ChatActivity.EXTRA_CHAT_KIND, kind.name)
                    })
                } else {
                    Toast.makeText(this, R.string.msg_group_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
