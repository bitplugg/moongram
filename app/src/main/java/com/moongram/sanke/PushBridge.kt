package com.moongram.sanke

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging

/**
 * Тонкая обвязка вокруг Firebase Cloud Messaging.
 *
 * Файлы `google-services.json` в репозитории НЕТ (это секреты проекта),
 * поэтому:
 *  - провайдер инициализации Firebase из манифеста удалён (`tools:node="remove"`),
 *    чтобы приложение не падало без конфигурации;
 *  - инициализация выполняется здесь вручную и всегда обёрнута в try/catch:
 *    без `google-services.json` просто вернётся null и пуш-функции
 *    останутся выключенными, а приложение продолжит работать.
 *
 * Как включить пуши: положите свой `google-services.json` в `app/`
 * (см. README → «Пуш-уведомления») — тогда плагин google-services
 * подключится автоматически при следующей сборке.
 */
object PushBridge {

    private const val TAG = "PushBridge"

    /** true, если Firebase сконфигурирован (есть google-services.json). */
    fun isConfigured(context: Context): Boolean {
        if (FirebaseApp.getApps(context).isNotEmpty()) return true
        return try {
            FirebaseApp.initializeApp(context) != null
        } catch (t: Throwable) {
            Log.i(TAG, "Firebase не сконфигурирован (нет google-services.json): $t")
            false
        }
    }

    /**
     * Запрашивает FCM-токен. [onToken] вызывается из UI-потока Firebase;
     * null — пуши недоступны (нет конфигурации/сервисов).
     */
    fun fetchToken(context: Context, onToken: (String?) -> Unit) {
        if (!isConfigured(context)) {
            onToken(null)
            return
        }
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                val token = if (task.isSuccessful) task.result else null
                if (token == null) Log.w(TAG, "FCM token failed: ${task.exception}")
                onToken(token)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "fetchToken failed", t)
            onToken(null)
        }
    }
}
