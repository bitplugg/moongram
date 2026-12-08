package com.moongram.sanke

import android.app.Application
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.Client.ExceptionHandler
import org.drinkless.tdlib.Client.LogMessageHandler
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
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

    /**
     * Файл докачался: [fileId] → локальный путь. Вызывается из потока TDLib.
     * Подписывается ChatActivity, чтобы докрутить картинку в уже открытом чате.
     */
    var fileUpdateListener: ((Int, String) -> Unit)? = null

    private var client: Client? = null
    private var isLoadingChats = false
    private var chatsDirty = false

    /** Фоновая подготовка медиа (копирование в кэш, чтение метаданных). */
    private val ioExecutor = Executors.newFixedThreadPool(2)

    @Volatile
    private var cachedChats: List<Chat> = emptyList()

    /** Кэш имён пользователей: userId → «Имя Фамилия» / «@username». */
    private val userNames = ConcurrentHashMap<Long, String>()

    /**
     * id пользователей-ботов, чтобы пометить чат в списке.
     * Collections.newSetFromMap — вместо ConcurrentHashMap.newKeySet (API 24),
     * а у нас minSdk 23.
     */
    private val botIds: MutableSet<Long> = Collections.newSetFromMap(ConcurrentHashMap())

    /** Кэш заголовков чатов: chatId → title (для MessageSenderChat). */
    private val chatTitles = ConcurrentHashMap<Long, String>()

    /** Кэш скачанных файлов: fileId → локальный путь. */
    private val filePaths = ConcurrentHashMap<Int, String>()

    override fun onCreate() {
        super.onCreate()

        // Подхватываем креды из SharedPreferences ДО создания клиента —
        // иначе SetTdlibParameters уйдёт с пустыми apiId/apiHash.
        TdConfig.init(this)

        createNotificationChannel()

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

    /**
     * Канал уведомлений для пушей (FCM). Создаётся на API 26+, ниже —
     * уведомления работают без канала.
     */
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        val channel = android.app.NotificationChannel(
            CHANNEL_MESSAGES,
            getString(R.string.notif_channel_name),
            android.app.NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.notif_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    // ------------------------------------------------------------------
    // Сообщения
    // ------------------------------------------------------------------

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
        client.send(wrapSendMessage(chatId, content), makeResultCallback(onResult))
    }

    /**
     * Отправляет файл/фото/видео/аудио по [uri] (content:// из пикера).
     * Копирует содержимое в кэш (TDLib нужен реальный путь), определяет тип
     * по MIME и строит соответствующий InputMessageContent.
     *
     * [onResult] вызывается из потока TDLib.
     */
    fun sendMedia(chatId: Long, uri: Uri, onResult: ((Boolean) -> Unit)? = null) {
        val client = client
        if (client == null) {
            onResult?.invoke(false)
            return
        }
        // Подготовка файла — тяжёлая операция (копирование + метаданные),
        // поэтому уходим в фоновый поток.
        ioExecutor.execute {
            val content = prepareMedia(uri)
            if (content == null) {
                onResult?.invoke(false)
                return@execute
            }
            client.send(wrapSendMessage(chatId, content), makeResultCallback(onResult))
        }
    }

    /**
     * Отправляет голосовое сообщение (уже записанный файл).
     * [durationSec] — длительность в секундах, [waveform] — 64 байта осциллограммы.
     *
     * [onResult] вызывается из потока TDLib.
     */
    fun sendVoiceNote(
        chatId: Long,
        path: String,
        durationSec: Int,
        waveform: ByteArray,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        val client = client
        if (client == null) {
            onResult?.invoke(false)
            return
        }
        // Сигнатура AAR: InputMessageVoiceNote(InputFile, int, byte[], FormattedText, MessageSelfDestructType)
        val content = TdApi.InputMessageVoiceNote(
            TdApi.InputFileLocal(path),
            durationSec,
            waveform,
            TdApi.FormattedText("", null),
            null,
        )
        client.send(wrapSendMessage(chatId, content), makeResultCallback(onResult))
    }

    /**
     * Регистрирует FCM-токен у TDLib, чтобы приходили пуш-уведомления,
     * когда приложение не активно. Безавторизованный клиент — no-op.
     */
    fun registerPushToken(token: String) {
        val client = client ?: return
        if (!isAuthorized) return
        val deviceToken = TdApi.DeviceTokenFirebaseCloudMessaging()
        deviceToken.token = token
        deviceToken.encrypt = false
        client.send(TdApi.RegisterDevice(deviceToken, LongArray(0))) { result ->
            when (result) {
                is TdApi.PushReceiverId -> Log.i(TAG, "RegisterDevice: ok receiver=${result.id}")
                is TdApi.Error -> Log.w(TAG, "RegisterDevice failed: ${result.code} ${result.message}")
                else -> Log.w(TAG, "RegisterDevice unexpected: $result")
            }
        }
    }

    /**
     * Прокидывает сохранённый или свежий FCM-токен в TDLib после входа.
     * Если Firebase не сконфигурирован (нет google-services.json) — тихо no-op.
     */
    private fun registerSavedPushToken() {
        TdConfig.pushToken(this)?.let { registerPushToken(it) }
        PushBridge.fetchToken(this) { token ->
            if (token.isNullOrEmpty()) return@fetchToken
            TdConfig.savePushToken(this, token)
            registerPushToken(token)
        }
    }

    /** Общая обёртка SendMessage: сигнатура AAR — (chatId, topic, replyTo, options, markup, content). */
    private fun wrapSendMessage(chatId: Long, content: TdApi.InputMessageContent): TdApi.SendMessage {
        // В этой сборке MessageSendOptions имеет только no-arg ctor —
        // заполняем поля вручную (5-arg ctor'а здесь нет).
        val options = TdApi.MessageSendOptions().apply {
            disableNotification = false
            fromBackground = false
            protectContent = false
            updateOrderOfInstalledStickerSets = false
            schedulingState = null
        }
        return TdApi.SendMessage(chatId, null, null, options, null, content)
    }

    private fun makeResultCallback(onResult: ((Boolean) -> Unit)?): (TdApi.Object) -> Unit = { result ->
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

    /**
     * Докачивает файл [fileId], если он ещё не локально. Путь приходит
     * асинхронно через [fileUpdateListener] (или уже есть в кэше [filePaths]).
     */
    fun ensureMediaDownload(fileId: Int) {
        if (filePaths.containsKey(fileId)) return
        val client = client ?: return
        client.send(TdApi.DownloadFile(fileId, DOWNLOAD_PRIORITY, 0, 0, false)) { result ->
            if (result is TdApi.File) {
                val path = result.local?.path
                if (result.local?.isDownloadingCompleted == true && !path.isNullOrEmpty()) {
                    filePaths[fileId] = path
                    fileUpdateListener?.invoke(fileId, path)
                }
            }
        }
    }

    /** Запрашивает имена отправителей сообщений, отсутствующих в кэше. */
    fun ensureUserNames(messages: List<Message>, onDone: () -> Unit) {
        val missing = messages
            .mapNotNull { it.senderUserId }
            .filter { !userNames.containsKey(it) }
            .distinct()
        fetchUserNames(missing, onDone)
    }

    /** Отображаемое имя пользователя из кэша (или null, если ещё не загружено). */
    fun userName(userId: Long): String? = userNames[userId]

    // ------------------------------------------------------------------
    // Группы / каналы / участники
    // ------------------------------------------------------------------

    /** Полная информация о чате: тип, число участников, список, описание. */
    fun loadChatDetails(chatId: Long, callback: (ChatDetails?) -> Unit) {
        val client = client
        if (client == null) {
            callback(null)
            return
        }

        client.send(TdApi.GetChat(chatId)) { result ->
            if (result !is TdApi.Chat) {
                Log.w(TAG, "GetChat($chatId) failed: $result")
                callback(null)
                return@send
            }
            val chat = toAppChat(result)

            when (val type = result.type) {
                // Обычная группа: участники лежат целиком в BasicGroupFullInfo.
                is TdApi.ChatTypeBasicGroup -> {
                    client.send(TdApi.GetBasicGroupFullInfo(type.basicGroupId)) { full ->
                        val info = full as? TdApi.BasicGroupFullInfo
                        client.send(TdApi.GetBasicGroup(type.basicGroupId)) { basic ->
                            val count = (basic as? TdApi.BasicGroup)?.memberCount
                                ?: info?.members?.size
                            val members = info?.members?.map { memberDisplay(it) }.orEmpty()
                            resolveMemberNames(members) {
                                callback(ChatDetails(chat, count, members, info?.description))
                            }
                        }
                    }
                }

                // Супергруппа/канал: общий счётчик + «недавние» участники.
                is TdApi.ChatTypeSupergroup -> {
                    client.send(TdApi.GetSupergroupFullInfo(type.supergroupId)) { full ->
                        val info = full as? TdApi.SupergroupFullInfo
                        client.send(
                            TdApi.GetSupergroupMembers(
                                type.supergroupId,
                                TdApi.SupergroupMembersFilterRecent(),
                                0,
                                MEMBERS_LIMIT,
                            )
                        ) { membersResult ->
                            val members = (membersResult as? TdApi.ChatMembers)?.members
                                ?.map { memberDisplay(it) }
                                .orEmpty()
                            resolveMemberNames(members) {
                                callback(ChatDetails(chat, info?.memberCount, members, info?.description))
                            }
                        }
                    }
                }

                else -> callback(ChatDetails(chat, null, emptyList(), null))
            }
        }
    }

    /** Контакты — для экрана «Создать группу». */
    fun loadContacts(callback: (List<ContactUser>) -> Unit) {
        val client = client
        if (client == null) {
            callback(emptyList())
            return
        }

        client.send(TdApi.GetContacts()) { result ->
            val ids = (result as? TdApi.Users)?.userIds ?: longArrayOf()
            if (ids.isEmpty()) {
                callback(emptyList())
                return@send
            }
            val remaining = AtomicInteger(ids.size)
            val list = Collections.synchronizedList(mutableListOf<ContactUser>())
            for (id in ids) {
                client.send(TdApi.GetUser(id)) { user ->
                    if (user is TdApi.User) {
                        val name = fullName(user)
                        userNames[user.id] = name
                        list.add(ContactUser(user.id, name, user.usernames?.activeUsernames?.firstOrNull()))
                    }
                    if (remaining.decrementAndGet() == 0) {
                        callback(list.sortedBy { it.name.lowercase() })
                    }
                }
            }
        }
    }

    /**
     * Создаёт группу. С участниками — обычная группа (basic group),
     * без — супергруппа (в TDLib пустой basic group не создаётся).
     *
     * [onResult] из потока TDLib: id нового чата или null при ошибке.
     */
    fun createGroup(title: String, userIds: LongArray, onResult: (Long?) -> Unit) {
        val client = client
        if (client == null) {
            onResult(null)
            return
        }

        if (userIds.isNotEmpty()) {
            client.send(TdApi.CreateNewBasicGroupChat(userIds, title, 0)) { result ->
                when (result) {
                    is TdApi.CreatedBasicGroupChat -> {
                        requestChatListRefresh()
                        onResult(result.chatId)
                    }
                    is TdApi.Error -> {
                        Log.e(TAG, "CreateNewBasicGroupChat failed: ${result.code} ${result.message}")
                        onResult(null)
                    }
                    else -> onResult(null)
                }
            }
        } else {
            // (title, isForum, isChannel=false → супергруппа, description, location, autoDelete, forImport)
            client.send(TdApi.CreateNewSupergroupChat(title, false, false, "", null, 0, false)) { result ->
                when (result) {
                    is TdApi.Chat -> {
                        requestChatListRefresh()
                        onResult(result.id)
                    }
                    is TdApi.Error -> {
                        Log.e(TAG, "CreateNewSupergroupChat failed: ${result.code} ${result.message}")
                        onResult(null)
                    }
                    else -> onResult(null)
                }
            }
        }
    }

    /**
     * Добавляет участника по @username / ссылке t.me.
     * [onResult] из потока TDLib: null — успех, иначе текст ошибки для пользователя.
     */
    fun addMemberByUsername(chatId: Long, raw: String, onResult: (String?) -> Unit) {
        val client = client
        if (client == null) {
            onResult("TDLib недоступен")
            return
        }

        val username = normalizeUsername(raw)
        if (username.isEmpty()) {
            onResult("Введите @username или ссылку t.me/…")
            return
        }

        client.send(TdApi.SearchPublicChat(username)) { found ->
            if (found !is TdApi.Chat) {
                onResult("Не найден: @$username")
                return@send
            }
            val userId = when (val t = found.type) {
                is TdApi.ChatTypePrivate -> t.userId
                is TdApi.ChatTypeSecret -> t.userId
                else -> 0L
            }
            if (userId == 0L) {
                onResult("«$username» — это не пользователь (группа или канал)")
                return@send
            }

            client.send(TdApi.AddChatMember(chatId, userId, 0)) { added ->
                when (added) {
                    is TdApi.FailedToAddMembers -> {
                        val failed = added.failedToAddMembers
                        if (failed.isNullOrEmpty()) {
                            userNames[userId]?.let { }
                            onResult(null)
                        } else {
                            onResult("Не удалось добавить: " + failed.joinToString { failedReason(it) })
                        }
                    }
                    is TdApi.Error -> onResult(added.message)
                    else -> onResult(null)
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Инициализация TDLib / авторизация
    // ------------------------------------------------------------------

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

    // ------------------------------------------------------------------
    // Обновления TDLib
    // ------------------------------------------------------------------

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
                        registerSavedPushToken()
                    }
                    is TdApi.AuthorizationStateClosed -> isAuthorized = false
                }

                authStateListener?.invoke(currentAuthorizationState ?: "")
            }

            // TdApi.UpdateChats в этой версии TDLib не существует:
            // новые/обновлённые чаты приходят через UpdateNewChat.
            is TdApi.UpdateNewChat -> requestChatListRefresh()

            // Живые обновления списка чатов без полной перезагрузки.
            is TdApi.UpdateChatTitle -> {
                chatTitles[update.chatId] = update.title
                updateChatTitle(update.chatId, update.title)
            }
            is TdApi.UpdateChatLastMessage -> {
                val text = update.lastMessage?.let { toAppMessage(it)?.text }
                updateChatPreview(update.chatId, text, update.lastMessage?.date ?: 0)
            }

            // Новое сообщение (в том числе своё после отправки) — в открытый чат.
            is TdApi.UpdateNewMessage -> {
                val message = toAppMessage(update.message) ?: return
                requestMedia(message)
                newMessageListener?.invoke(message)
                updateChatPreview(message.chatId, message.text, update.message.date)
            }

            // Подтверждение отправки: временный id заменяется на постоянный.
            is TdApi.UpdateMessageSendSucceeded -> {
                val message = toAppMessage(update.message) ?: return
                requestMedia(message)
                newMessageListener?.invoke(message)
            }

            // Имя/статус пользователя обновились — держим кэш имён свежим.
            is TdApi.UpdateUser -> {
                val user = update.user
                userNames[user.id] = fullName(user)
                if (user.type is TdApi.UserTypeBot) botIds.add(user.id)
            }

            // Файл докачался (или обновился прогресс) — сообщаем UI.
            is TdApi.UpdateFile -> {
                val file = update.file
                val path = file.local?.path
                if (file.local?.isDownloadingCompleted == true && !path.isNullOrEmpty()) {
                    filePaths[file.id] = path
                    fileUpdateListener?.invoke(file.id, path)
                }
            }
        }
    }

    /** Скачивает вложение сообщения, если оно ещё не локально. */
    private fun requestMedia(message: Message) {
        val fileId = message.fileId ?: return
        if (message.localPath == null) ensureMediaDownload(fileId)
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
                    val chats = fetched.sortedByDescending { it.timestamp }
                    finishChatListLoad(chats)
                    prefetchBotFlags(chats)
                }
            }
        }
    }

    /**
     * Для личных чатов узнаём, бот ли собеседник, и помечаем чат в списке.
     * Запрос неблокирующий — список уже отдан UI.
     */
    private fun prefetchBotFlags(chats: List<Chat>) {
        val client = client ?: return
        for (chat in chats) {
            if (chat.kind != ChatKind.PRIVATE || chat.isBot || botIds.contains(chat.id)) continue
            client.send(TdApi.GetUser(chat.id)) { result ->
                if (result is TdApi.User) {
                    userNames[result.id] = fullName(result)
                    if (result.type is TdApi.UserTypeBot) {
                        botIds.add(result.id)
                        markChatBot(chat.id)
                    }
                }
            }
        }
    }

    private fun markChatBot(chatId: Long) {
        val list = cachedChats
        val index = list.indexOfFirst { it.id == chatId }
        if (index < 0) return
        val updated = list.toMutableList()
        updated[index] = updated[index].copy(isBot = true)
        cachedChats = updated
        chatListListener?.invoke(updated)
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

    // ------------------------------------------------------------------
    // Маппинг TdApi → модели приложения
    // ------------------------------------------------------------------

    private fun toAppChat(chat: TdApi.Chat): Chat {
        val last = chat.lastMessage
        val kind = when (val type = chat.type) {
            is TdApi.ChatTypeBasicGroup -> ChatKind.GROUP
            is TdApi.ChatTypeSupergroup -> if (type.isChannel) ChatKind.CHANNEL else ChatKind.SUPERGROUP
            is TdApi.ChatTypeSecret -> ChatKind.SECRET
            else -> ChatKind.PRIVATE
        }
        chatTitles[chat.id] = chat.title
        return Chat(
            id = chat.id,
            title = chat.title,
            lastMessage = last?.let { toAppMessage(it)?.text },
            timestamp = (last?.date ?: 0) * 1000L,
            kind = kind,
            isBot = kind == ChatKind.PRIVATE && botIds.contains(chat.id),
        )
    }

    private fun toAppMessage(message: TdApi.Message): Message? {
        val content = message.content ?: return null
        val media = extractMedia(content)
        val senderUser = (message.senderId as? TdApi.MessageSenderUser)?.userId
        val senderChat = (message.senderId as? TdApi.MessageSenderChat)?.chatId
        val fileId = media?.fileId
        return Message(
            id = message.id,
            chatId = message.chatId,
            text = messageText(content, media),
            isOutgoing = message.isOutgoing,
            timestamp = message.date * 1000L,
            senderUserId = senderUser,
            senderChatId = senderChat,
            senderName = senderUser?.let { userNames[it] } ?: senderChat?.let { chatTitles[it] },
            mediaKind = media?.kind,
            fileId = fileId,
            localPath = fileId?.let { filePaths[it] },
            fileName = media?.fileName,
            voiceDuration = (content as? TdApi.MessageVoiceNote)?.voiceNote?.duration,
            pollQuestion = (content as? TdApi.MessagePoll)?.poll?.question?.text,
            pollOptions = extractPollOptions(content),
            pollClosed = (content as? TdApi.MessagePoll)?.poll?.isClosed == true,
            pollMultiple = (content as? TdApi.MessagePoll)?.poll?.allowsMultipleAnswers == true,
            pollTotalVotes = (content as? TdApi.MessagePoll)?.poll?.totalVoterCount ?: 0,
        )
    }

    /** Варианты опроса с процентами; null — сообщение не является опросом. */
    private fun extractPollOptions(content: TdApi.MessageContent): List<PollOptionUi>? {
        val poll = (content as? TdApi.MessagePoll)?.poll ?: return null
        return poll.options.orEmpty().map { option ->
            PollOptionUi(
                id = option.id.orEmpty(),
                text = option.text?.text.orEmpty(),
                votes = option.voterCount,
                percent = option.votePercentage,
                chosen = option.isChosen,
            )
        }
    }

    /** Текст сообщения: текст, потом подпись к медиа, потом человекочитаемая заглушка. */
    private fun messageText(content: TdApi.MessageContent, media: MediaInfo?): String {
        if (content is TdApi.MessageText) return content.text?.text.orEmpty()

        // Опрос: вопрос + краткая сводка (голосование в этой сборке TDLib read-only).
        if (content is TdApi.MessagePoll) {
            val poll = content.poll ?: return "📊 Опрос"
            val question = poll.question?.text.orEmpty()
            val votes = poll.totalVoterCount
            val suffix = when {
                poll.isClosed -> " · завершён"
                votes > 0 -> " · голосов: $votes"
                else -> ""
            }
            return if (question.isEmpty()) "📊 Опрос$suffix" else "$question$suffix"
        }

        // Игра бота: название + описание.
        if (content is TdApi.MessageGame) {
            val game = content.game ?: return "🎮 Игра"
            val title = game.title.orEmpty()
            val description = game.description.orEmpty()
            return listOf("🎮 $title", description)
                .filter { it.isNotBlank() && it != "🎮" }
                .joinToString("\n")
                .ifBlank { "🎮 Игра" }
        }

        val caption = when (content) {
            is TdApi.MessagePhoto -> content.caption?.text
            is TdApi.MessageVideo -> content.caption?.text
            is TdApi.MessageDocument -> content.caption?.text
            is TdApi.MessageAudio -> content.caption?.text
            is TdApi.MessageVoiceNote -> content.caption?.text
            is TdApi.MessageAnimation -> content.caption?.text
            else -> null
        }
        if (!caption.isNullOrBlank()) return caption

        return media?.label ?: contentToText(content) ?: "Сообщение"
    }

    /** Вложение: что показать и какой файл скачать. */
    private data class MediaInfo(
        val kind: MediaKind,
        val fileId: Int?,
        val fileName: String?,
        val label: String,
    )

    /**
     * Для фото берём самый крупный размер, для видео/документов/GIF — превью
     * (thumbnail), чтобы в списке не качать мультимегабайтные файлы.
     */
    private fun extractMedia(content: TdApi.MessageContent): MediaInfo? = when (content) {
        is TdApi.MessagePhoto -> {
            val file = content.photo?.sizes?.maxByOrNull { it.photo?.size ?: 0L }?.photo
            MediaInfo(MediaKind.PHOTO, file?.id, null, "📷 Фото")
        }
        is TdApi.MessageVideo -> {
            val video = content.video
            val name = video?.fileName?.takeIf { it.isNotEmpty() }
            MediaInfo(MediaKind.VIDEO, video?.thumbnail?.file?.id ?: video?.video?.id, name, "🎬 ${name ?: "Видео"}")
        }
        is TdApi.MessageDocument -> {
            val doc = content.document
            val name = doc?.fileName?.takeIf { it.isNotEmpty() }
            MediaInfo(MediaKind.DOCUMENT, doc?.thumbnail?.file?.id, name, "📄 ${name ?: "Документ"}")
        }
        is TdApi.MessageAudio -> {
            val audio = content.audio
            val title = audio?.title?.takeIf { it.isNotEmpty() } ?: audio?.fileName?.takeIf { it.isNotEmpty() }
            MediaInfo(MediaKind.AUDIO, audio?.albumCoverThumbnail?.file?.id, audio?.fileName, "🎵 ${title ?: "Аудио"}")
        }
        is TdApi.MessageVoiceNote -> {
            val note = content.voiceNote
            MediaInfo(MediaKind.VOICE, note?.voice?.id, null, "🎤 Голосовое сообщение")
        }
        is TdApi.MessageAnimation -> {
            val animation = content.animation
            MediaInfo(
                MediaKind.ANIMATION,
                animation?.thumbnail?.file?.id ?: animation?.animation?.id,
                animation?.fileName,
                "GIF",
            )
        }
        is TdApi.MessageSticker -> {
            val sticker = content.sticker
            MediaInfo(MediaKind.STICKER, sticker?.thumbnail?.file?.id ?: sticker?.sticker?.id, null, "🖼 ${sticker?.emoji ?: "Стикер"}")
        }
        is TdApi.MessageVideoNote -> {
            val note = content.videoNote
            MediaInfo(MediaKind.VIDEO_NOTE, note?.thumbnail?.file?.id ?: note?.video?.id, null, "📹 Видеокружок")
        }
        is TdApi.MessagePoll -> MediaInfo(MediaKind.POLL, null, null, "📊 Опрос")
        is TdApi.MessageGame -> {
            // Обложка игры качается как обычное фото (самый крупный размер).
            val photo = content.game?.photo
            val file = photo?.sizes?.maxByOrNull { it.photo?.size ?: 0L }?.photo
            MediaInfo(MediaKind.GAME, file?.id, null, "🎮 ${content.game?.title ?: "Игра"}")
        }
        else -> null
    }

    /** Человекочитаемое представление контента: текст целиком, медиа — заглушкой. */
    private fun contentToText(content: TdApi.MessageContent): String? = when (content) {
        is TdApi.MessageText -> content.text?.text
        is TdApi.MessagePhoto -> "📷 Фото"
        is TdApi.MessageVideo -> "🎬 Видео"
        is TdApi.MessageSticker -> "🖼 Стикер"
        is TdApi.MessageVoiceNote -> "🎤 Голосовое сообщение"
        is TdApi.MessageVideoNote -> "📹 Видеокружок"
        is TdApi.MessageAudio -> "🎵 Аудио"
        is TdApi.MessageDocument -> "📄 Документ"
        is TdApi.MessageAnimation -> "GIF"
        is TdApi.MessagePoll -> "📊 Опрос"
        is TdApi.MessageDice -> "🎲"
        // Контакт: имя + номер телефона.
        is TdApi.MessageContact -> {
            val contact = content.contact
            val name = listOfNotNull(
                contact?.firstName,
                contact?.lastName,
            ).joinToString(" ").ifBlank { null }
            val phone = contact?.phoneNumber.orEmpty()
            listOfNotNull(
                name?.let { "👤 $it" },
                phone.takeIf { it.isNotEmpty() }?.let { "📱 $it" },
            ).joinToString("\n").ifBlank { "👤 Контакт" }
        }
        // Место: название + адрес (карта пока не отображается).
        is TdApi.MessageVenue -> {
            val venue = content.venue
            val title = venue?.title.orEmpty()
            val address = venue?.address.orEmpty()
            listOfNotNull(
                title.takeIf { it.isNotEmpty() }?.let { "📍 $it" },
                address.takeIf { it.isNotEmpty() },
            ).joinToString("\n").ifBlank { "📍 Место" }
        }
        // Геолокация: координаты (можно открыть в любом карто-приложении).
        is TdApi.MessageLocation -> {
            val location = content.location
            if (location == null) {
                "📍 Геолокация"
            } else {
                "📍 %.5f, %.5f".format(location.latitude, location.longitude)
            }
        }
        // Покупка/выставление счёта: название товара и сумма.
        is TdApi.MessageInvoice -> {
            val invoice = content
            val title = invoice.productInfo?.title.orEmpty()
            val amount = invoice.totalAmount
            val currency = invoice.currency.orEmpty()
            val sum = if (amount > 0 && currency.isNotEmpty()) {
                // Сумма приходит в минорных единицах (копейки/центы).
                "💳 %s %.2f".format(currency, amount / 100.0)
            } else {
                null
            }
            listOfNotNull(
                title.takeIf { it.isNotEmpty() }?.let { "🧾 $it" },
                sum,
            ).joinToString("\n").ifBlank { "🧾 Товар" }
        }
        is TdApi.MessageGame -> "🎮 Игра"
        else -> "Сообщение"
    }

    // ------------------------------------------------------------------
    // Медиа: подготовка исходящих файлов
    // ------------------------------------------------------------------

    /** Копирует content:// в кэш — TDLib работает только с реальными путями. */
    private fun copyToCache(uri: Uri): File? {
        return try {
            var name = "send_${System.currentTimeMillis()}"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0) {
                        cursor.getString(column)?.takeIf { it.isNotEmpty() }?.let { name = it }
                    }
                }
            }
            // Путь не должен содержать опасных символов.
            val safeName = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val out = File(cacheDir, safeName)
            val input = contentResolver.openInputStream(uri) ?: return null
            input.use { source ->
                out.outputStream().use { target -> source.copyTo(target) }
            }
            out
        } catch (t: Throwable) {
            Log.e(TAG, "copyToCache failed", t)
            null
        }
    }

    /** Строит InputMessageContent по MIME-типу исходного uri. */
    private fun prepareMedia(uri: Uri): TdApi.InputMessageContent? {
        return try {
            val mime = contentResolver.getType(uri).orEmpty()
            val file = copyToCache(uri) ?: return null
            val path = file.absolutePath
            val caption = TdApi.FormattedText("", null)
            val inputFile = TdApi.InputFileLocal(path)

            when {
                mime.startsWith("image/") -> {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(path, bounds)
                    val width = if (bounds.outWidth > 0) bounds.outWidth else 1024
                    val height = if (bounds.outHeight > 0) bounds.outHeight else 1024
                    TdApi.InputMessagePhoto(inputFile, null, null, IntArray(0), width, height, caption, false, null, false)
                }

                mime.startsWith("video/") -> {
                    var durationSec = 0
                    var width = 0
                    var height = 0
                    try {
                        val retriever = MediaMetadataRetriever()
                        retriever.setDataSource(path)
                        durationSec = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) ?: "0")
                            .toLongOrNull()?.div(1000)?.toInt() ?: 0
                        width = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH) ?: "0").toIntOrNull() ?: 0
                        height = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT) ?: "0").toIntOrNull() ?: 0
                        retriever.release()
                    } catch (t: Throwable) {
                        Log.w(TAG, "video metadata: $t")
                    }
                    TdApi.InputMessageVideo(
                        inputFile, null, null, 0, IntArray(0), durationSec, width, height, true, caption, false, null, false,
                    )
                }

                mime.startsWith("audio/") -> {
                    val title = file.nameWithoutExtension
                    TdApi.InputMessageAudio(inputFile, null, 0, title, "", caption)
                }

                else -> TdApi.InputMessageDocument(inputFile, null, false, caption)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "prepareMedia failed", t)
            null
        }
    }

    // ------------------------------------------------------------------
    // Утилиты
    // ------------------------------------------------------------------

    /** «Имя Фамилия», иначе @username, иначе «Пользователь N». */
    private fun fullName(user: TdApi.User): String {
        val name = listOfNotNull(user.firstName, user.lastName)
            .joinToString(" ")
            .trim()
        if (name.isNotEmpty()) return name
        val username = user.usernames?.activeUsernames?.firstOrNull()
        return if (username != null) "@$username" else "Пользователь ${user.id}"
    }

    /** Запрашивает недостающие имена и вызывает [onDone] из потока TDLib. */
    private fun fetchUserNames(userIds: List<Long>, onDone: () -> Unit) {
        val client = client
        if (client == null || userIds.isEmpty()) {
            onDone()
            return
        }
        val remaining = AtomicInteger(userIds.size)
        for (id in userIds) {
            client.send(TdApi.GetUser(id)) { result ->
                if (result is TdApi.User) {
                    userNames[result.id] = fullName(result)
                    if (result.type is TdApi.UserTypeBot) botIds.add(result.id)
                }
                if (remaining.decrementAndGet() == 0) onDone()
            }
        }
    }

    private fun resolveMemberNames(members: List<GroupMember>, onDone: () -> Unit) {
        val missing = members
            .filter { it.userId > 0L && !userNames.containsKey(it.userId) }
            .map { it.userId }
            .distinct()
        fetchUserNames(missing, onDone)
    }

    /** Человекочитаемое имя участника из ChatMember. */
    private fun memberDisplay(member: TdApi.ChatMember): GroupMember {
        val role = memberRole(member.status)
        val sender = member.memberId
        return when (sender) {
            is TdApi.MessageSenderUser -> GroupMember(
                userId = sender.userId,
                name = userNames[sender.userId] ?: "Загрузка…",
                role = role,
            )
            is TdApi.MessageSenderChat -> GroupMember(
                userId = 0L,
                name = chatTitles[sender.chatId] ?: "Анонимный админ",
                role = role,
            )
            else -> GroupMember(userId = 0L, name = "Неизвестный", role = role)
        }
    }

    private fun memberRole(status: TdApi.ChatMemberStatus?): String = when (status) {
        is TdApi.ChatMemberStatusCreator -> "Создатель"
        is TdApi.ChatMemberStatusAdministrator -> "Администратор"
        is TdApi.ChatMemberStatusMember -> "Участник"
        is TdApi.ChatMemberStatusRestricted -> "Ограничен"
        is TdApi.ChatMemberStatusBanned -> "Заблокирован"
        is TdApi.ChatMemberStatusLeft -> "Покинул"
        else -> "Участник"
    }

    private fun failedReason(member: TdApi.FailedToAddMember): String = when {
        member.premiumRequiredToSendMessages -> "нужен Premium для отправки сообщений"
        member.premiumWouldAllowInvite -> "нужен Premium для приглашения"
        else -> "ошибка доступа"
    }

    /** Приводит ввод к чистому username: «https://t.me/user» → «user». */
    private fun normalizeUsername(raw: String): String {
        var s = raw.trim().lowercase()
        s = s.replace(Regex("^https?://"), "")
        s = s.replace(Regex("^(www\\.)?t\\.me/"), "")
        s = s.substringAfterLast('/')
        return s.removePrefix("@").trim()
    }

    private fun handleException(e: Throwable) {
        Log.e(TAG, "TDLib exception", e)
    }

    companion object {
        private const val TAG = "TelegramForkApp"
        const val LOG_VERBOSITY_DEBUG = 4
        const val CHATS_LIMIT = 50
        const val MESSAGES_LIMIT = 50

        /** Сколько участников максимум запрашиваем в списке группы. */
        const val MEMBERS_LIMIT = 200

        /** Приоритет скачивания файлов (1-32, чем выше — тем важнее). */
        const val DOWNLOAD_PRIORITY = 16

        /** Канал уведомлений для пуш-сообщений. */
        const val CHANNEL_MESSAGES = "messages"

        lateinit var instance: TelegramForkApplication
            private set
    }

    init {
        instance = this
    }
}
