package com.gymusic.app.data

import android.content.Context
import android.content.SharedPreferences

/**
 * 出厂内置的服务器地址。
 *
 * 装完就能用，不必先问用户「服务器地址是多少」；用户改过之后以本地保存的为准，
 * 所以这里只是「没填过时的兜底」，不是写死的唯一入口。
 */
const val DEFAULT_SERVER = "https://gy.jypp.top:6433"

/** 本地配置：服务器地址、token、账号。三端字段保持一致。 */
object Store {
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("gymusic", Context.MODE_PRIVATE)
    }

    var server: String
        // 老装机、用户手动清空，都会落到默认地址，不会变成"未连接"
        get() = (sp.getString("server", "") ?: "").ifBlank { DEFAULT_SERVER }
        set(v) = sp.edit().putString("server", v).apply()

    var candidates: String
        get() = (sp.getString("candidates", "") ?: "").ifBlank { DEFAULT_SERVER }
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

    // ---------------------------------------------------------------- 缓存策略
    // 缓存上限，单位 MB。0 = 不缓存，对存储紧张的手机友好。
    // 默认 2048（2GB），足够存三四十首无损，又不至于把手机塞满。

    var cacheLimitMb: Int
        get() = sp.getInt("cacheLimitMb", 2048)
        set(v) = sp.edit().putInt("cacheLimitMb", v).apply()

    /** 边听边存：播放时顺手把整首拉下来，下次秒开、断网可听。 */
    var cacheAuto: Boolean
        get() = sp.getBoolean("cacheAuto", true)
        set(v) = sp.edit().putBoolean("cacheAuto", v).apply()

    // ---------------------------------------------------------------- 在线音质
    // auto 交给服务端挑最高码率；standard / high / lossless 是用户在设置里选的偏好。
    // 只影响在线试听与在线歌下载，本地文件不动。

    var onlineQuality: String
        get() = sp.getString("onlineQuality", "auto") ?: "auto"
        set(v) = sp.edit().putString("onlineQuality", v).apply()

    /** 榜单上次手动刷新的时间，用于首页显示「刚刚更新」。 */
    var rankRefreshedAt: Long
        get() = sp.getLong("rankRefreshedAt", 0L)
        set(v) = sp.edit().putLong("rankRefreshedAt", v).apply()

    /** 上次看的榜单（kw:16 / qq:26 / kg:8888 …），下次打开还停在这个榜。 */
    var rankBang: String
        get() = sp.getString("rankBang", "kw:16")?.ifBlank { null } ?: "kw:16"
        set(v) = sp.edit().putString("rankBang", v).apply()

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

    /** 动效歌词主题：yunjie（云阶）/ xinxiang（心象），默认云阶 */
    var fxTheme: String
        get() = sp.getString("fxTheme", "yunjie") ?: "yunjie"
        set(v) = sp.edit().putString("fxTheme", v).apply()

    // ---------------------------------------------------------------- 断点续播
    // 退出时记下"放到哪首、放到第几秒"，下次打开接回去。
    // 存成一行文本而不是 JSON：字段固定，省掉一个序列化依赖。
    // 用 \u0001 分隔，曲名/歌手里的普通字符不会撞上。

    fun saveLast(t: Track, posMs: Long) {
        val line = listOf(
            t.id.toString(),
            t.title,
            t.artist,
            t.album,
            t.format,
            t.durationMs.toString(),
            if (t.hasCover) "1" else "0",
            // 第 8 段起是在线歌的信息。老数据只有 7 段，读的时候按长度判断。
            t.onlineSource,
            t.onlineId,
            t.onlineQuality,
            t.coverUrl,
        ).joinToString("\u0001")
        sp.edit().putString("lastTrack", line).putLong("lastPos", posMs).apply()
    }

    /** 读回上次的曲目与位置；没记录或数据损坏时返回 null。 */
    fun loadLast(): Pair<Track, Long>? {
        val line = sp.getString("lastTrack", "") ?: ""
        if (line.isBlank()) return null
        val f = line.split("\u0001")
        if (f.size < 7) return null
        return runCatching {
            Track(
                id = f[0].toLong(),
                title = f[1],
                artist = f[2],
                album = f[3],
                format = f[4],
                durationMs = f[5].toInt(),
                hasCover = f[6] == "1",
                onlineSource = f.getOrNull(7) ?: "",
                onlineId = f.getOrNull(8) ?: "",
                onlineQuality = f.getOrNull(9) ?: "",
                coverUrl = f.getOrNull(10) ?: "",
            ) to sp.getLong("lastPos", 0L)
        }.getOrNull()
    }

    fun clearLast() {
        sp.edit().remove("lastTrack").remove("lastPos").remove("queue").apply()
    }

    // ---------------------------------------------------------------- 播放队列
    // 只记「当前哪一首」是不够的：重启后队列里只剩一首，上一首/下一首就死了。
    // 整条队列存成 JSON（100 首约几十 KB），切歌时写一次，不影响播放。
    // 上限 300 首：再长的队列也没人真按上一首翻回去，反而拖慢启动。

    fun saveQueue(list: List<Track>) {
        if (list.isEmpty()) return
        sp.edit().putString("queue", TrackCodec.encodeList(list.take(300))).apply()
    }

    fun loadQueue(): List<Track> =
        TrackCodec.decodeList(sp.getString("queue", "")) ?: emptyList()

    fun clearQueue() {
        sp.edit().remove("queue").apply()
    }

    // ---------------------------------------------------------------- 歌单加入顺序
    // 服务端已把新歌 position 排到最小，但歌单详情是「本地曲目 + 在线曲目」两段拼的，
    // 在线新歌会掉到本地那段后面。这里记一份「刚加进来的歌」（最新在前），打开歌单
    // 时据此把这几首顶到最前，和鸿蒙端一致。key = 曲目的 stable key。
    // 每个歌单一行：前缀 "plo:<playlistId>"，值用 \u0001 分隔，最新在最前。

    private fun plOrderKey(playlistId: Long) = "plo:$playlistId"

    fun playlistOrder(playlistId: Long): List<String> =
        (sp.getString(plOrderKey(playlistId), "") ?: "")
            .split("\u0001")
            .filter { it.isNotEmpty() }

    /** 记一次加入：最新排最前，去重。 */
    fun notePlaylistAdd(playlistId: Long, trackKey: String) {
        val next = (listOf(trackKey) + playlistOrder(playlistId).filter { it != trackKey }).take(300)
        sp.edit().putString(plOrderKey(playlistId), next.joinToString("\u0001")).apply()
    }

    fun notePlaylistRemove(playlistId: Long, trackKey: String) {
        val next = playlistOrder(playlistId).filter { it != trackKey }
        sp.edit().putString(plOrderKey(playlistId), next.joinToString("\u0001")).apply()
    }

    fun dropPlaylist(playlistId: Long) {
        sp.edit().remove(plOrderKey(playlistId)).apply()
    }
}
