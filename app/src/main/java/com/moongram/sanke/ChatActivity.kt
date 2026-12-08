package com.moongram.sanke

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.moongram.sanke.databinding.ActivityChatBinding
import java.io.File

class ChatActivity : AppCompatActivity() {

    private lateinit var binding: ActivityChatBinding
    private val messageAdapter = MessageAdapter()

    private var chatId: Long = 0L
    private var chatKind: ChatKind = ChatKind.PRIVATE

    /** Системный пикер файлов: фото/видео/документы/аудио. */
    private val pickMedia = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) sendMedia(uri)
    }

    /** Разрешение на запись звука (голосовые сообщения). */
    private val askRecordAudio = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startRecording()
        } else {
            Toast.makeText(this, R.string.voice_permission_needed, Toast.LENGTH_LONG).show()
        }
    }

    // --- запись голосового ---
    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var recordStartMs = 0L
    private val amplitudes = mutableListOf<Int>()
    private val recordHandler = Handler(Looper.getMainLooper())
    private var isRecording = false

    private val amplitudeSampler = object : Runnable {
        override fun run() {
            val rec = recorder ?: return
            val value = try {
                rec.maxAmplitude
            } catch (t: Throwable) {
                0
            }
            if (amplitudes.size < MAX_AMPLITUDES) amplitudes.add(value)
            recordHandler.postDelayed(this, AMPLITUDE_INTERVAL_MS)
        }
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

        messageAdapter.onVoiceClick = { message ->
            val path = message.localPath
            if (!path.isNullOrEmpty()) VoicePlayer.toggle(path)
        }

        binding.btnSend.setOnClickListener {
            if (isRecording) stopRecording(send = true) else sendMessage()
        }
        binding.btnAttach.setOnClickListener {
            if (isRecording) {
                stopRecording(send = false)
            } else {
                pickMedia.launch("*/*")
            }
        }
        binding.btnVoice.setOnClickListener { requestVoiceRecording() }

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

        // Скачанный файл — докручиваем картинку/голосовое в уже открытом чате.
        app.fileUpdateListener = { fileId, path ->
            runOnUiThread { messageAdapter.updateMediaPath(fileId, path) }
        }

        // Состояние плеера голосовых (▶/⏸).
        VoicePlayer.setStateListener { path ->
            runOnUiThread { messageAdapter.setPlayingVoice(path) }
        }
        messageAdapter.setPlayingVoice(VoicePlayer.playingPath)

        // Перезагружаем при каждом возвращении: так в кэше уже будут
        // пути скачанных файлов и имена авторов.
        loadMessages()
    }

    override fun onStop() {
        super.onStop()
        val app = TelegramForkApplication.instance
        app.newMessageListener = null
        app.fileUpdateListener = null
        VoicePlayer.setStateListener(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Голосовое не должно играть после закрытия чата.
        VoicePlayer.stop()
        cancelRecordingQuietly()
    }

    override fun onBackPressed() {
        // Сначала останавливаем запись, потом выходим.
        if (isRecording) {
            stopRecording(send = false)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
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

            // Скачиваем превью/фото/голосовые, которых ещё нет локально.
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

    // ------------------------------------------------------------------
    // Запись голосового сообщения
    // ------------------------------------------------------------------

    private fun requestVoiceRecording() {
        if (isRecording) {
            stopRecording(send = true)
            return
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            startRecording()
        } else {
            askRecordAudio.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startRecording() {
        if (isRecording) return

        val file = File(cacheDir, "voice_${System.currentTimeMillis()}.m4a")
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }

        try {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioEncodingBitRate(64_000)
            rec.setAudioSamplingRate(44_100)
            rec.setOutputFile(file.absolutePath)
            rec.prepare()
            rec.start()
        } catch (t: Throwable) {
            Log.w(TAG, "startRecording failed", t)
            runCatching { rec.release() }
            Toast.makeText(this, R.string.voice_failed, Toast.LENGTH_SHORT).show()
            return
        }

        recorder = rec
        recordFile = file
        recordStartMs = System.currentTimeMillis()
        amplitudes.clear()
        isRecording = true
        recordHandler.post(amplitudeSampler)
        showRecordingUi(true)
    }

    /**
     * Останавливает запись. [send] = true — отправляем голосовое,
     * false — просто отменяем и удаляем файл.
     */
    private fun stopRecording(send: Boolean) {
        val rec = recorder ?: return
        val file = recordFile
        val elapsedMs = System.currentTimeMillis() - recordStartMs

        recorder = null
        recordFile = null
        isRecording = false
        recordHandler.removeCallbacks(amplitudeSampler)

        try {
            rec.stop()
        } catch (t: Throwable) {
            // rec.stop() падает, если запись не успела начаться.
            Log.w(TAG, "recorder stop failed", t)
        }
        runCatching { rec.release() }
        showRecordingUi(false)

        if (!send || file == null) {
            file?.delete()
            return
        }

        if (elapsedMs < MIN_VOICE_MS) {
            file.delete()
            Toast.makeText(this, R.string.voice_too_short, Toast.LENGTH_SHORT).show()
            return
        }

        val durationSec = (elapsedMs / 1000).toInt().coerceAtLeast(1)
        val waveform = buildWaveform()

        TelegramForkApplication.instance.sendVoiceNote(chatId, file.absolutePath, durationSec, waveform) { ok ->
            runOnUiThread {
                if (!ok) {
                    Toast.makeText(this, R.string.msg_send_failed, Toast.LENGTH_SHORT).show()
                } else {
                    file.delete()
                }
            }
        }
    }

    /** Тихая остановка при уничтожении экрана (без отправки). */
    private fun cancelRecordingQuietly() {
        if (!isRecording) return
        stopRecording(send = false)
    }

    /** Переключает строку ввода в режим записи/обычного ввода. */
    private fun showRecordingUi(recording: Boolean) {
        if (recording) {
            binding.btnAttach.setImageResource(R.drawable.ic_close)
            binding.btnAttach.contentDescription = getString(R.string.voice_cancel)
            binding.btnSend.setText(R.string.voice_stop)
            binding.etMessage.hint = getString(R.string.voice_recording_hint)
            binding.etMessage.isEnabled = false
        } else {
            binding.btnAttach.setImageResource(R.drawable.ic_attach)
            binding.btnAttach.contentDescription = getString(R.string.chat_attach)
            binding.btnSend.setText(R.string.chat_send)
            binding.etMessage.hint = getString(R.string.chat_hint_message)
            binding.etMessage.isEnabled = true
        }
    }

    /**
     * Сжимает отсчёты амплитуды до 64 байтов0..255 —
     * именно такого размера волну ждёт Telegram.
     */
    private fun buildWaveform(): ByteArray {
        val result = ByteArray(WAVEFORM_BARS)
        if (amplitudes.isEmpty()) return result
        val max = amplitudes.max().coerceAtLeast(1)
        for (i in 0 until WAVEFORM_BARS) {
            val index = i * amplitudes.size / WAVEFORM_BARS
            val value = amplitudes[index.coerceIn(amplitudes.indices)]
            // Нормируем к пику записи, чтобы форма была видна и в тихой речи.
            val normalized = (value * 255 / max).coerceIn(0, 255)
            result[i] = normalized.toByte()
        }
        return result
    }

    private fun scrollToBottom() {
        val count = messageAdapter.itemCount
        if (count > 0) {
            binding.rvMessages.smoothScrollToPosition(count - 1)
        }
    }

    companion object {
        private const val TAG = "ChatActivity"

        const val EXTRA_CHAT_ID = "chat_id"
        const val EXTRA_CHAT_TITLE = "chat_title"

        /** Имя значения [ChatKind] — чтобы передать тип через Intent. */
        const val EXTRA_CHAT_KIND = "chat_kind"

        /** Шаг опроса амплитуды. */
        private const val AMPLITUDE_INTERVAL_MS = 100L

        /** Максимум отсчётов (100 мс × 60 с — дольше голосовое не записываем). */
        private const val MAX_AMPLITUDES = 600

        /** Длина волновой формы в байтах — требование Telegram. */
        private const val WAVEFORM_BARS = 64

        /** Минимальная длительность голосового, короче — отбрасываем. */
        private const val MIN_VOICE_MS = 1000L
    }
}
