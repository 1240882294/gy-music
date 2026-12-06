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
}
