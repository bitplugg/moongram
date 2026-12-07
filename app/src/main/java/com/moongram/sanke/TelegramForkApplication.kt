package com.moongram.sanke

import android.app.Application
import android.os.Build
import android.util.Log
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.Client.ExceptionHandler
import org.drinkless.tdlib.Client.LogMessageHandler
import org.drinkless.tdlib.Client.ResultHandler
import org.drinkless.tdlib.TdApi
import java.io.File

class TelegramForkApplication : Application() {

    var currentAuthorizationState: String? = null
        private set

    var isAuthorized: Boolean = false
        private set

    var authStateListener: ((String) -> Unit)? = null
    var chatListListener: ((List<Chat>) -> Unit)? = null

    private var client: Client? = null
    private var isLoadingChats = false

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

        Client.setLogMessageHandler(LOG_VERBOSITY_DEBUG, LogMessageHandler { level: Int, message: String -> })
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
            // TODO: TDLib ещё не готов — отдаём заглушку, чтобы экран не был пустым
            callback(dummyMessages())
            return
        }

        // fromMessageId = 0, offset = 0 — возвращаем последние MESSAGES_LIMIT сообщений
        client.send(TdApi.GetChatHistory(chatId, 0L, 0, MESSAGES_LIMIT, false)) { result ->
            if (result is TdApi.Messages) {
                val messages = result.messages
                    .mapNotNull { msg ->
                        // TODO: поддержать медиа, стикеры, голосовые и прочий не-текстовый контент
                        val text = (msg.content as? TdApi.MessageText)?.text?.text
                            ?: return@mapNotNull null
                        Message(
                            id = msg.id,
                            text = text,
                            isOutgoing = msg.isOutgoing,
                            timestamp = msg.date * 1000L,
                        )
                    }
                    .sortedBy { it.id }
                // TODO: отдавать пустой список, если в чате действительно нет сообщений
                callback(messages.ifEmpty { dummyMessages() })
            } else {
                // TODO: обработать TdApi.Error
                callback(dummyMessages())
            }
        }
    }

    fun sendMessage(chatId: Long, text: String) {
        val client = client ?: return // TODO: сохранить черновик, если TDLib не готов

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
                is TdApi.Message -> Log.i(TAG, "SendMessage: ok id=${result.id}")
                is TdApi.Error -> Log.e(TAG, "SendMessage failed: ${result.code} ${result.message}")
                else -> Log.w(TAG, "SendMessage: unexpected result $result")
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
            // TODO: показать пользователю, что apiId/apiHash не заданы
            return
        }

        // apiId/apiHash уже ушли в TDLib через SetTdlibParameters (см. sendTdlibParameters).
        // AuthSendCode в текущей версии TDLib отсутствует: отправка кода — setAuthenticationPhoneNumber.
        val function = TdApi.SetAuthenticationPhoneNumber(phoneNumber, null)
        client.send(function) { result ->
            when (result) {
                is TdApi.Ok -> Log.i(TAG, "SetAuthenticationPhoneNumber: ok")
                is TdApi.Error -> Log.e(TAG, "SetAuthenticationPhoneNumber failed: ${result.code} ${result.message}")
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
                is TdApi.Error -> Log.e(TAG, "CheckAuthenticationCode failed: ${result.code} ${result.message}")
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
                is TdApi.Error -> Log.e(TAG, "CheckAuthenticationPassword failed: ${result.code} ${result.message}")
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
            is TdApi.UpdateNewChat -> loadChats()
        }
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
                isLoadingChats = false
            }
        }
    }

    private fun fetchChatDetails(chatIds: List<Long>) {
        val client = client ?: return
        val chats = mutableListOf<Chat>()

        if (chatIds.isEmpty()) {
            isLoadingChats = false
            return
        }

        for (chatId in chatIds) {
            client.send(TdApi.GetChat(chatId)) { result ->
                if (result is TdApi.Chat) {
                    val lastMessage = result.lastMessage?.let { msg ->
                        (msg.content as? TdApi.MessageText)?.text?.text
                    }
                    chats.add(Chat(id = result.id, title = result.title, lastMessage = lastMessage))
                    if (chats.size == chatIds.size) {
                        isLoadingChats = false
                        chatListListener?.invoke(chats.sortedByDescending { it.id })
                    }
                }
            }
        }
    }

    private fun dummyMessages(): List<Message> {
        val now = System.currentTimeMillis()
        return listOf(
            Message(id = -3, text = "Привет! Как дела?", isOutgoing = false, timestamp = now - 120_000),
            Message(id = -2, text = "Отправил новую сборку, глянь", isOutgoing = true, timestamp = now - 60_000),
            Message(id = -1, text = "Класс, вечером посмотрю 👍", isOutgoing = false, timestamp = now),
        )
    }

    private fun handleException(e: Throwable) {
        // TODO: логируем / показываем в UI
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
