package com.moongram.sanke

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * Приём пуш-уведомлений от Telegram через FCM.
 *
 * TDLib присылает данные-пуш (data-message), поэтому всё берётся из
 * [RemoteMessage.data]; текст и заголовок кладётся в уведомление.
 *
 * Регистрация токена у TDLib — [TelegramForkApplication.registerPushToken],
 * которую вызывает [onNewToken].
 */
class MoongramPushService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        Log.i(TAG, "FCM token refreshed (${token.take(12)}…)")
        // Кладём токен в настройки — зарегистрируем у TDLib, когда клиент будет готов.
        TdConfig.savePushToken(this, token)
        TelegramForkApplication.instance.registerPushToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        if (data.isEmpty()) return

        val title = data["title"]
            ?: message.notification?.title
            ?: getString(R.string.notif_default_title)
        val body = data["body"]
            ?: data["message"]
            ?: message.notification?.body
            ?: return

        showNotification(title, body, data["chat_id"]?.toLongOrNull())
    }

    private fun showNotification(title: String, body: String, chatId: Long?) {
        val intent = if (chatId != null) {
            // Открываем сразу нужный чат.
            Intent(this, ChatActivity::class.java).apply {
                putExtra(ChatActivity.EXTRA_CHAT_ID, chatId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        } else {
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }

        val pending = PendingIntent.getActivity(
            this,
            chatId?.toInt() ?: 0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification: Notification = NotificationCompat.Builder(this, TelegramForkApplication.CHANNEL_MESSAGES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        // POST_NOTIFICATIONS запрашивается на Android 13+ в MainActivity;
        // без разрешения уведомление просто не покажется (падения нет).
        try {
            NotificationManagerCompat.from(this).notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification)
        } catch (t: SecurityException) {
            Log.w(TAG, "notification blocked by permission", t)
        }
    }

    companion object {
        private const val TAG = "MoongramPush"
    }
}
