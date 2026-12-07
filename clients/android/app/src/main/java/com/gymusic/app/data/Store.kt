package com.gymusic.app.data

import android.content.Context
import android.content.SharedPreferences

/** 本地配置：服务器地址、token、账号。三端字段保持一致。 */
object Store {
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("gymusic", Context.MODE_PRIVATE)
    }

    var server: String
        get() = sp.getString("server", "") ?: ""
        set(v) = sp.edit().putString("server", v).apply()

    var candidates: String
        get() = sp.getString("candidates", "") ?: ""
        set(v) = sp.edit().putString("candidates", v).apply()

    var token: String
        get() = sp.getString("token", "") ?: ""
        set(v) = sp.edit().putString("token", v).apply()

    var user: String
        get() = sp.getString("user", "") ?: ""
        set(v) = sp.edit().putString("user", v).apply()

    var displayName: String
        get() = sp.getString("displayName", "") ?: ""
        set(v) = sp.edit().putString("displayName", v).apply()

    var role: String
        get() = sp.getString("role", "user") ?: "user"
        set(v) = sp.edit().putString("role", v).apply()

    var lastCheckAt: Long
        get() = sp.getLong("lastCheckAt", 0L)
        set(v) = sp.edit().putLong("lastCheckAt", v).apply()

    // ---------------------------------------------------------------- 搜索历史
    // 用 \u0001 分隔：关键词里基本不会出现这个字符，比 JSON 省事。

    fun searchHistory(): List<String> =
        (sp.getString("searchHist", "") ?: "")
            .split("\u0001")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(8)

    fun addSearchHistory(q: String): List<String> {
        val key = q.trim()
        if (key.isEmpty()) return searchHistory()
        val list = searchHistory().filter { !it.equals(key, ignoreCase = true) }
        val next = (listOf(key) + list).take(8)
        sp.edit().putString("searchHist", next.joinToString("\u0001")).apply()
        return next
    }

    fun clearSearchHistory() {
        sp.edit().remove("searchHist").apply()
    }

    // ---------------------------------------------------------------- 歌词偏移

    var lyricOffset: Float
        get() = sp.getFloat("lyricOffset", 0f)
        set(v) = sp.edit().putFloat("lyricOffset", v).apply()
}
