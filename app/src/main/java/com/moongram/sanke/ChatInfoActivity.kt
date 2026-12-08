package com.moongram.sanke

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.moongram.sanke.databinding.ActivityChatInfoBinding
import org.drinkless.tdlib.TdApi

/**
 * «Информация о чате»: тип, число участников, описание, список участников,
 * добавление участника по @username и ссылка-приглашение.
 */
class ChatInfoActivity : AppCompatActivity() {

    private lateinit var binding: ActivityChatInfoBinding
    private val memberAdapter = GroupMemberAdapter(mutableListOf())

    private var chatId: Long = 0L
    private var chatKind: ChatKind = ChatKind.PRIVATE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityChatInfoBinding.inflate(layoutInflater)
        setContentView(binding.root)

        chatId = intent.getLongExtra(EXTRA_CHAT_ID, 0L)
        chatKind = intent.getStringExtra(EXTRA_CHAT_KIND)
            ?.let { runCatching { ChatKind.valueOf(it) }.getOrNull() }
            ?: ChatKind.PRIVATE

        binding.tvInfoTitle.text = intent.getStringExtra(EXTRA_CHAT_TITLE).orEmpty()
        binding.tvInfoKind.text = kindLabel(chatKind)
        binding.btnBack.setOnClickListener { finish() }

        binding.rvMembers.layoutManager = LinearLayoutManager(this)
        binding.rvMembers.adapter = memberAdapter

        if (isGroupChat) {
            binding.btnAddMember.visibility = View.VISIBLE
            binding.btnInviteLink.visibility = View.VISIBLE
            binding.btnAddMember.setOnClickListener { showAddMemberDialog() }
            binding.btnInviteLink.setOnClickListener { createInviteLink() }
        } else {
            binding.btnAddMember.visibility = View.GONE
            binding.btnInviteLink.visibility = View.GONE
        }

        loadDetails()
    }

    private val isGroupChat: Boolean
        get() = chatKind == ChatKind.GROUP ||
            chatKind == ChatKind.SUPERGROUP ||
            chatKind == ChatKind.CHANNEL

    private fun loadDetails() {
        binding.tvInfoCount.setText(R.string.info_members_loading)

        TelegramForkApplication.instance.loadChatDetails(chatId) { details ->
            runOnUiThread {
                if (details == null) {
                    binding.tvInfoCount.setText(R.string.info_members_none)
                    return@runOnUiThread
                }

                binding.tvInfoTitle.text = details.chat.title

                val count = details.memberCount
                binding.tvInfoCount.text = when {
                    count != null -> getString(R.string.info_member_count, count)
                    isGroupChat -> getString(R.string.info_members_unknown)
                    chatKind == ChatKind.SECRET -> getString(R.string.kind_secret)
                    else -> getString(R.string.kind_private)
                }

                val description = details.description
                if (!description.isNullOrBlank()) {
                    binding.tvInfoDescription.visibility = View.VISIBLE
                    binding.tvInfoDescription.text = description
                } else {
                    binding.tvInfoDescription.visibility = View.GONE
                }

                memberAdapter.submit(details.members)
                binding.tvInfoNoMembers.visibility =
                    if (isGroupChat && details.members.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    /** Добавление участника по @username / ссылке t.me. */
    private fun showAddMemberDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.member_add_hint)
            setSingleLine()
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.member_add)
            .setView(container)
            .setPositiveButton(R.string.btn_add) { _, _ ->
                val query = input.text.toString()
                TelegramForkApplication.instance.addMemberByUsername(chatId, query) { error ->
                    runOnUiThread {
                        if (error == null) {
                            Toast.makeText(this, R.string.member_added, Toast.LENGTH_SHORT).show()
                            loadDetails()
                        } else {
                            Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Создаёт ссылку-приглашение и кладёт её в буфер обмена.
     * TDLib-вынос сделан здесь же, т.к. это разовый UI-шаг.
     */
    private fun createInviteLink() {
        val client = TelegramForkApplication.instance.getClient()
        if (client == null) {
            Toast.makeText(this, R.string.invite_failed, Toast.LENGTH_SHORT).show()
            return
        }

        // (chatId, name, expirationDate, memberLimit, createsJoinRequest)
        client.send(TdApi.CreateChatInviteLink(chatId, null, 0, 0, false)) { result ->
            runOnUiThread {
                when (result) {
                    is TdApi.ChatInviteLink -> {
                        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(
                            ClipData.newPlainText("moongram_invite", result.inviteLink)
                        )
                        Toast.makeText(
                            this,
                            getString(R.string.invite_copied, result.inviteLink),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    is TdApi.Error -> Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    else -> Toast.makeText(this, R.string.invite_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun kindLabel(kind: ChatKind): String = when (kind) {
        ChatKind.PRIVATE -> getString(R.string.kind_private)
        ChatKind.SECRET -> getString(R.string.kind_secret)
        ChatKind.GROUP -> getString(R.string.kind_group)
        ChatKind.SUPERGROUP -> getString(R.string.kind_supergroup)
        ChatKind.CHANNEL -> getString(R.string.kind_channel)
    }

    companion object {
        const val EXTRA_CHAT_ID = "chat_id"
        const val EXTRA_CHAT_TITLE = "chat_title"
        const val EXTRA_CHAT_KIND = "chat_kind"
    }
}
