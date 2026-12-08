package com.moongram.sanke

import android.content.Context

/**
 * API-креды Telegram (api_id / api_hash), необходимые TDLib для авторизации.
 *
 * Источники (по приоритету):
 *  1. SharedPreferences — вводится пользователем прямо в приложении
 *     (см. [ApiSettingsActivity]) и переживает перезапуск;
 *  2. BuildConfig — собирается из local.properties / gradle-свойств
 *     (см. app/build.gradle и local.properties.example).
 *
 * TODO: получить api_id и api_hash на https://my.telegram.org
 *       (My Telegram → API development tools → Create new application).
 *
 * [init] нужно вызвать до создания TDLib-клиента — иначе креды из
 * SharedPreferences не подхватятся.
 */
object TdConfig {

    private const val PREFS = "moongram_api"
    private const val KEY_API_ID = "api_id"
    private const val KEY_API_HASH = "api_hash"
    private const val KEY_PUSH_TOKEN = "fcm_token"

    /** Заглушка, если api_id нигде не задан. */
    const val STUB_API_ID = 0

    /** Заглушка, если api_hash нигде не задан. */
    const val STUB_API_HASH = ""

    /**
     * api_id приложения. Стартует из BuildConfig, [init] может
     * переопределить значением из SharedPreferences.
     */
    var API_ID: Int = BuildConfig.API_ID.takeIf { it != STUB_API_ID } ?: STUB_API_ID
        private set

    /** api_hash приложения. Аналогично [API_ID]. */
    var API_HASH: String = BuildConfig.API_HASH.ifEmpty { STUB_API_HASH }
        private set

    /** Подхватывает сохранённые пользователем креды. Вызывать в Application.onCreate. */
    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedId = prefs.getInt(KEY_API_ID, STUB_API_ID)
        val savedHash = prefs.getString(KEY_API_HASH, STUB_API_HASH) ?: STUB_API_HASH
        if (savedId != STUB_API_ID) API_ID = savedId
        if (savedHash.isNotEmpty()) API_HASH = savedHash
    }

    /** Сохраняет введённые пользователем креды и делает их активными. */
    fun save(context: Context, apiId: Int, apiHash: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_API_ID, apiId)
            .putString(KEY_API_HASH, apiHash)
            .apply()
        API_ID = apiId
        API_HASH = apiHash
    }

    /** true, если оба креда заданы и авторизацию через TDLib можно запускать. */
    fun isConfigured(): Boolean = API_ID != STUB_API_ID && API_HASH.isNotEmpty()

    // ------------------------------------------------------------------
    // FCM-токен (пуш-уведомления)
    // ------------------------------------------------------------------

    /** Сохраняет FCM-токен, чтобы зарегистрировать его у TDLib после входа. */
    fun savePushToken(context: Context, token: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PUSH_TOKEN, token)
            .apply()
    }

    /** Сохранённый FCM-токен или null, если его ещё не было. */
    fun pushToken(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PUSH_TOKEN, null)
            ?.takeIf { it.isNotEmpty() }

    /** Человекочитаемое описание для логов / ошибок в UI. */
    fun describeState(): String =
        if (isConfigured()) "apiId=$API_ID настроен"
        else "apiId/apiHash не заданы (apiId=$API_ID, apiHash.isEmpty=${API_HASH.isEmpty()}) — " +
            "получите их на https://my.telegram.org и введите в приложении"
}
