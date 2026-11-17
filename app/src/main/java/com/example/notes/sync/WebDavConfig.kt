package com.example.notes.sync

import android.content.Context
import android.content.SharedPreferences

/** v12: WebDAV 连接配置 */
data class WebDavConfig(
    val baseUrl: String = "",
    val username: String = "",
    val password: String = ""
) {
    val isConfigured: Boolean get() = baseUrl.isNotBlank()
}

/**
 * WebDAV 配置与同步状态的本地存储。
 *
 * 安全说明: 账号密码仅写入本应用私有 SharedPreferences (非全局可读);
 * 应用锁 / 系统沙箱是主要保护手段。这里不额外引入 EncryptedSharedPreferences,
 * 以免为单个功能增加依赖。
 */
class WebDavSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(): WebDavConfig = WebDavConfig(
        baseUrl = prefs.getString(KEY_URL, "").orEmpty(),
        username = prefs.getString(KEY_USER, "").orEmpty(),
        password = prefs.getString(KEY_PASSWORD, "").orEmpty()
    )

    fun save(config: WebDavConfig) {
        prefs.edit()
            .putString(KEY_URL, config.baseUrl.trim())
            .putString(KEY_USER, config.username.trim())
            .putString(KEY_PASSWORD, config.password)
            .apply()
    }

    var lastSyncAt: Long
        get() = prefs.getLong(KEY_LAST_SYNC, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNC, value).apply()

    var lastResult: String
        get() = prefs.getString(KEY_LAST_RESULT, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_LAST_RESULT, value).apply()

    companion object {
        private const val PREF_NAME = "webdav_sync"
        private const val KEY_URL = "base_url"
        private const val KEY_USER = "username"
        private const val KEY_PASSWORD = "password"
        private const val KEY_LAST_SYNC = "last_sync_at"
        private const val KEY_LAST_RESULT = "last_result"
    }
}
