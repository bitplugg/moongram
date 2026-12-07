package com.moongram.sanke

import android.app.Application
import android.os.Build
import android.util.Log
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.Client.ExceptionHandler
import org.drinkless.tdlib.Client.LogMessageHandler
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class TelegramForkApplication : Application() {

    var currentAuthorizationState: String? = null
        private set

    @Volatile
    var isAuthorized: Boolean = false
        private set

    /** Вызывается из потока TDLib — слушатель сам обязан перейти в UI-поток. */
    var authStateListener: ((String) -> Unit)? = null

    /** Ошибка авторизации (неверный код/пароль и т.п.) — из потока TDLib. */
    var authErrorListener: ((String) -> Unit)? = null

    /**
     * Новое или подтверждённое сообщение ([Message.chatId] указывает чат).
     * Вызывается из потока TDLib — слушатель сам переходит в UI-поток.
     */
    var newMessageListener: ((Message) -> Unit)? = null

    /**
     * Список чатов. При установке слушателя кэш [cachedChats] отдаётся
     * немедленно, чтобы UI не зависел от порядка загрузки.
     */
    var chatListListener: ((List<Chat>) -> Unit)? = null
        set(value) {
            field = value
            val cached = cachedChats
            if (value != null && cached.isNotEmpty()) value(cached)
        }

    private var client: Client? = null
    private var isLoadingChats = false
    private var chatsDirty = false

    @Volatile
    private var cachedChats: List<Chat> = emptyList()

    override fun onCreate() {
        super.onCreate()

        // Подхватываем креды из SharedPreferences ДО создания клиента —
        // иначе SetTdlibParameters уйдёт с пустыми apiId/apiHash.
        TdConfig.init(this)

        // JitPack AAR (capullo-tech/lib-tdlib-android) не содержит static-блок
        // загрузки в Client.java — грузим вручную. libsslx/libcryptox подтянутся
        // автоматически как DT_NEEDED.
        System.loadLibrary("tdjni")

        client = Client.create(
            { update: TdApi.Object -> handleUpdate(update) },
            ExceptionHandler { e -> handleException(e) },
            ExceptionHandler { e -> handleException(e) }
        )

        Client.setLogMessageHandler(LOG_VERBOSITY_DEBUG, LogMessageHandler { level: Int, message: String ->
            when {
                level >= 3 -> Log.e(TAG, "TDLib: $message")
                level == 2 -> Log.w(TAG, "TDLib: $message")
                else -> Log.d(TAG, "TDLib: $message")
            }
        })
    }

    /**
     * Повторно шлёт SetTdlibParameters — вызывается с [ApiSettingsActivity]
     * после ввода кредов, когда TDLib завис в WaitTdlibParameters.
     */
    fun retryTdlibParameters() {
        sendTdlibParameters()
    }

    fun getClient(): Client? = client

    fun loadMessages(chatId: Long, callback: (List<Message>) -> Unit) {
        val client = client
        if (client == null) {
            callback(emptyList())
            return
        }

        // fromMessageId = 0, offset = 0 — возвращаем последние MESSAGES_LIMIT сообщений
        client.send(TdApi.GetChatHistory(chatId, 0L, 0, MESSAGES_LIMIT, false)) { result ->
            if (result is TdApi.Messages) {
                val messages = result.messages
                    .mapNotNull { toAppMessage(it) }
                    .sortedBy { it.id }
                callback(messages)
            } else {
                Log.w(TAG, "GetChatHistory failed: $result")
                callback(emptyList())
            }
        }
    }

    /**
     * Отправляет текстовое сообщение. [onResult] вызывается из потока TDLib:
     * true — сервер принял сообщение, false — ошибка (см. logcat).
     */
    fun sendMessage(chatId: Long, text: String, onResult: ((Boolean) -> Unit)? = null) {
        val client = client
        if (client == null) {
            onResult?.invoke(false)
            return
        }

        // Сигнатура в JitPack AAR: InputMessageText(FormattedText, LinkPreviewOptions, boolean)
        val content = TdApi.InputMessageText(TdApi.FormattedText(text, null), null, false)

        // В этой сборке MessageSendOptions имеет только no-arg ctor —
        // заполняем поля вручную (5-arg ctor'а здесь нет).
        val options = TdApi.MessageSendOptions().apply {
            disableNotification = false
            fromBackground = false
            protectContent = false
            updateOrderOfInstalledStickerSets = false
            schedulingState = null
        }

        // Сигнатура в этом AAR: SendMessage(long chatId, MessageTopic topicId,
        // InputMessageReplyTo replyTo, MessageSendOptions, ReplyMarkup, InputMessageContent)
        client.send(TdApi.SendMessage(chatId, null, null, options, null, content)) { result ->
            when (result) {
                is TdApi.Message -> {
                    Log.i(TAG, "SendMessage: ok id=${result.id}")
                    onResult?.invoke(true)
                }
                is TdApi.Error -> {
                    Log.e(TAG, "SendMessage failed: ${result.code} ${result.message}")
                    onResult?.invoke(false)
                }
                else -> {
                    Log.w(TAG, "SendMessage: unexpected result $result")
                    onResult?.invoke(false)
                }
            }
        }
    }

    /**
     * Отправляет параметры инициализации TDLib: apiId/apiHash из [TdConfig]
     * и пути к БД/файлам внутри getFilesDir().
     *
     * В современном TDLib apiId/apiHash передаются только здесь — в функции
     * auth.sendCode их больше нет (её в текущей версии TDLib вообще не существует,
     * вместо неё используется setAuthenticationPhoneNumber).
     */
    private fun sendTdlibParameters() {
        val client = client ?: return

        if (!TdConfig.isConfigured()) {
            // Логируем, что apiId/apiHash не заданы: без них TDLib не инициализируется.
            Log.e(TAG, "TDLib не инициализирован: ${TdConfig.describeState()}")
            // TODO: показать пользователю сообщение/экран настройки API-кредов
            return
        }

        // Официальный пример TDLib (Example.java): заполняем поля, databaseEncryptionKey
        // остаётся null — это пустой ключ, т.е. БД без шифрования.
        val parameters = TdApi.SetTdlibParameters().apply {
            useTestDc = false
            databaseDirectory = File(filesDir, "tdlib/database").absolutePath
            filesDirectory = File(filesDir, "tdlib/files").absolutePath
            useFileDatabase = true
            useChatInfoDatabase = true
            useMessageDatabase = true
            useSecretChats = false
            apiId = TdConfig.API_ID
            apiHash = TdConfig.API_HASH
            systemLanguageCode = "en"
            deviceModel = Build.MODEL ?: "Android"
            systemVersion = Build.VERSION.RELEASE ?: ""
            applicationVersion = BuildConfig.VERSION_NAME
        }

        client.send(parameters) { result ->
            when (result) {
                is TdApi.Ok -> Log.i(TAG, "SetTdlibParameters: ok")
                is TdApi.Error -> Log.e(TAG, "SetTdlibParameters failed: ${result.code} ${result.message}")
                else -> Log.w(TAG, "SetTdlibParameters: unexpected result $result")
            }
        }
    }

    fun sendAuthenticationCodeRequest(phoneNumber: String) {
        val client = client ?: return

        if (!TdConfig.isConfigured()) {
            Log.e(TAG, "Запрос кода отклонён: ${TdConfig.describeState()}")
            authErrorListener?.invoke("api_id/api_hash не заданы — откройте настройки API")
            return
        }

        // apiId/apiHash уже ушли в TDLib через SetTdlibParameters (см. sendTdlibParameters).
        // AuthSendCode в текущей версии TDLib отсутствует: отправка кода — setAuthenticationPhoneNumber.
        val function = TdApi.SetAuthenticationPhoneNumber(phoneNumber, null)
        client.send(function) { result ->
            when (result) {
                is TdApi.Ok -> Log.i(TAG, "SetAuthenticationPhoneNumber: ok")
                is TdApi.Error -> {
                    Log.e(TAG, "SetAuthenticationPhoneNumber failed: ${result.code} ${result.message}")
                    authErrorListener?.invoke(result.message)
                }
                else -> Log.w(TAG, "SetAuthenticationPhoneNumber: unexpected result $result")
            }
        }
    }

    fun submitAuthenticationCode(code: String) {
        val client = client ?: return
        // AuthCheckAuthentication в текущей версии TDLib нет — нужен CheckAuthenticationCode(code).
        val function = TdApi.CheckAuthenticationCode(code)
        client.send(function) { result ->
            when (result) {
                is TdApi.Ok -> Log.i(TAG, "CheckAuthenticationCode: ok")
                is TdApi.Error -> {
                    Log.e(TAG, "CheckAuthenticationCode failed: ${result.code} ${result.message}")
                    authErrorListener?.invoke(result.message)
                }
                else -> Log.w(TAG, "CheckAuthenticationCode: unexpected result $result")
            }
        }
    }

    fun submitAuthenticationPassword(password: String) {
        val client = client ?: return
        // AuthSetAuthenticationPassword в текущей версии TDLib нет — нужен CheckAuthenticationPassword(password).
        val function = TdApi.CheckAuthenticationPassword(password)
        client.send(function) { result ->
            when (result) {
                is TdApi.Ok -> Log.i(TAG, "CheckAuthenticationPassword: ok")
                is TdApi.Error -> {
                    Log.e(TAG, "CheckAuthenticationPassword failed: ${result.code} ${result.message}")
                    authErrorListener?.invoke(result.message)
                }
                else -> Log.w(TAG, "CheckAuthenticationPassword: unexpected result $result")
            }
        }
    }

    private fun handleUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> {
                val state = update.authorizationState
                currentAuthorizationState = state.javaClass.simpleName

                when (state) {
                    // Первое состояние TDLib: нужны параметры инициализации (apiId/apiHash).
                    is TdApi.AuthorizationStateWaitTdlibParameters -> {
                        isAuthorized = false
                        sendTdlibParameters()
                    }
                    is TdApi.AuthorizationStateWaitPhoneNumber -> isAuthorized = false
                    is TdApi.AuthorizationStateWaitCode -> isAuthorized = false
                    is TdApi.AuthorizationStateWaitPassword -> isAuthorized = false
                    is TdApi.AuthorizationStateReady -> {
                        isAuthorized = true
                        loadChats()
                    }
                    is TdApi.AuthorizationStateClosed -> isAuthorized = false
                }

                authStateListener?.invoke(currentAuthorizationState ?: "")
            }
            // TdApi.UpdateChats в этой версии TDLib не существует:
            // новые/обновлённые чаты приходят через UpdateNewChat.
            is TdApi.UpdateNewChat -> requestChatListRefresh()

            // Живые обновления списка чатов без полной перезагрузки.
            is TdApi.UpdateChatTitle -> updateChatTitle(update.chatId, update.title)
            is TdApi.UpdateChatLastMessage -> {
                val text = update.lastMessage?.let { toAppMessage(it)?.text }
                updateChatPreview(update.chatId, text, update.lastMessage?.date ?: 0)
            }

            // Новое сообщение (в том числе своё после отправки) — в открытый чат.
            is TdApi.UpdateNewMessage -> {
                val message = toAppMessage(update.message) ?: return
                newMessageListener?.invoke(message)
                updateChatPreview(message.chatId, message.text, (update.message.date))
            }

            // Подтверждение отправки: временный id заменяется на постоянный.
            is TdApi.UpdateMessageSendSucceeded -> {
                val message = toAppMessage(update.message) ?: return
                newMessageListener?.invoke(message)
            }
        }
    }

    /** Запрашивает перезагрузку списка чатов, коалесцируя всплеск UpdateNewChat. */
    private fun requestChatListRefresh() {
        if (isLoadingChats) {
            chatsDirty = true
            return
        }
        loadChats()
    }

    private fun loadChats() {
        val client = client ?: return
        if (isLoadingChats) return // при синке приходит много UpdateNewChat — не затапливаем
        isLoadingChats = true
        // Сигнатура GetChats(ChatList, int) — не (long, long, int).
        client.send(TdApi.GetChats(TdApi.ChatListMain(), CHATS_LIMIT)) { result ->
            if (result is TdApi.Chats) {
                fetchChatDetails(result.chatIds.toList())
            } else {
                Log.w(TAG, "GetChats failed: $result")
                finishChatListLoad(emptyList())
            }
        }
    }

    private fun fetchChatDetails(chatIds: List<Long>) {
        val client = client
        if (client == null || chatIds.isEmpty()) {
            finishChatListLoad(emptyList())
            return
        }

        // Ответы приходят из потоков TDLib, часть GetChat может вернуть Error —
        // считаем оставшиеся ответы, а не размер результата.
        val remaining = AtomicInteger(chatIds.size)
        val fetched = Collections.synchronizedList(mutableListOf<Chat>())

        for (chatId in chatIds) {
            client.send(TdApi.GetChat(chatId)) { result ->
                if (result is TdApi.Chat) {
                    fetched.add(toAppChat(result))
                } else {
                    Log.w(TAG, "GetChat($chatId) failed: $result")
                }
                if (remaining.decrementAndGet() == 0) {
                    finishChatListLoad(fetched.sortedByDescending { it.timestamp })
                }
            }
        }
    }

    private fun finishChatListLoad(chats: List<Chat>) {
        isLoadingChats = false
        cachedChats = chats
        chatListListener?.invoke(chats)
        if (chatsDirty) {
            chatsDirty = false
            requestChatListRefresh()
        }
    }

    private fun updateChatTitle(chatId: Long, title: String) {
        val list = cachedChats
        val index = list.indexOfFirst { it.id == chatId }
        if (index < 0) return
        val updated = list.toMutableList()
        updated[index] = updated[index].copy(title = title)
        cachedChats = updated
        chatListListener?.invoke(updated)
    }

    /** Обновляет превью последнего сообщения и поднимает чат наверх списка. */
    private fun updateChatPreview(chatId: Long, preview: String?, dateSeconds: Int) {
        val list = cachedChats
        val index = list.indexOfFirst { it.id == chatId }
        if (index < 0) {
            // Чата ещё нет в кэше (например, только что создан) — перезагрузим список.
            requestChatListRefresh()
            return
        }
        val updated = list.toMutableList()
        val old = updated.removeAt(index)
        updated.add(
            0,
            old.copy(lastMessage = preview ?: old.lastMessage, timestamp = dateSeconds * 1000L)
        )
        cachedChats = updated
        chatListListener?.invoke(updated)
    }

    private fun toAppChat(chat: TdApi.Chat): Chat {
        val last = chat.lastMessage
        return Chat(
            id = chat.id,
            title = chat.title,
            lastMessage = last?.let { toAppMessage(it)?.text },
            timestamp = (last?.date ?: 0) * 1000L,
        )
    }

    private fun toAppMessage(message: TdApi.Message): Message? {
        val text = contentToText(message.content) ?: return null
        return Message(
            id = message.id,
            chatId = message.chatId,
            text = text,
            isOutgoing = message.isOutgoing,
            timestamp = message.date * 1000L,
        )
    }

    /** Человекочитаемое представление контента: текст целиком, медиа — заглушкой. */
    private fun contentToText(content: TdApi.MessageContent): String? = when (content) {
        is TdApi.MessageText -> content.text.text
        is TdApi.MessagePhoto -> "📷 Фото"
        is TdApi.MessageVideo -> "🎬 Видео"
        is TdApi.MessageSticker -> "🖼 Стикер"
        is TdApi.MessageVoiceNote -> "🎤 Голосовое сообщение"
        is TdApi.MessageVideoNote -> "📹 Видеокружок"
        is TdApi.MessageAudio -> "🎵 Аудио"
        is TdApi.MessageDocument -> "📄 Документ"
        is TdApi.MessageAnimation -> "GIF"
        is TdApi.MessageContact -> "👤 Контакт"
        is TdApi.MessageLocation -> "📍 Геолокация"
        is TdApi.MessagePoll -> "📊 Опрос"
        is TdApi.MessageDice -> "🎲"
        else -> "Сообщение"
    }

    private fun handleException(e: Throwable) {
        Log.e(TAG, "TDLib exception", e)
    }

    companion object {
        private const val TAG = "TelegramForkApp"
        const val LOG_VERBOSITY_DEBUG = 4
        const val CHATS_LIMIT = 20
        const val MESSAGES_LIMIT = 50

        lateinit var instance: TelegramForkApplication
            private set
    }

    init {
        instance = this
    }
}
