package com.gymusic.app.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * GY Music 客户端 API。
 *
 * 选路策略与服务端、桌面端一致：
 *   并发探测所有候选地址的 /healthz → 取最快 → 缓存 → 连续失败再重探。
 */
class Api {

    /**
     * 最近一次请求是否因为「连不上服务器」失败。
     *
     * 用 Compose 的 state 而不是普通 Boolean：界面顶部要实时显示
     * 「离线模式」，网络一恢复就得自动消失，不能等用户手动刷新。
     * 只认 IOException（断网、DNS、超时），HTTP 4xx/5xx 不算离线——
     * 那是服务端还活着，只是这次请求有问题。
     */
    var offline by mutableStateOf(false)
        private set

    /**
     * 离线写队列：幂等写操作（收藏/历史/加删歌单曲目等）先落本地，
     * 联网成功后自动补传。用 OfflineCache 持久化，按账号前缀隔离。
     * 服务端这些接口都做了去重，重放不会产生重复数据。
     */
    private data class PendingWrite(
        val key: String,
        val method: String,
        val path: String,
        val body: String, // JSON 字符串，空串表示无 body
        val at: Long,
    )

    private val pendingLock = Any()
    private var pending: MutableList<PendingWrite> = mutableListOf()
    private var pendingLoaded = false
    private var flushing = false

    /** outbox 按账号隔离：换号登录不能把上一个人的待传操作发出去 */
    private fun pendingKey(): String = "pending_writes_${Store.user}"

    private val http = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /**
     * 查发布清单用的客户端：不带用户 token、短超时。
     *
     * 直连的是 jsDelivr / GitHub raw / 加速源这类公开地址，跟自家服务器没关系；
     * 超时压到 4 秒，免得某个被墙的源把「检查更新」拖得转圈半天。
     */
    private val feedHttp = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** 直连发布清单的候选地址（国内优先走 CDN / 加速源，最后才是 GitHub 原站）。 */
    private val feedUrls = listOf(
        "https://cdn.jsdelivr.net/gh/1240882294/gy-music@main/latest.json",
        "https://raw.githubusercontent.com/1240882294/gy-music/main/latest.json",
        "https://gh-proxy.com/https://raw.githubusercontent.com/1240882294/gy-music/main/latest.json",
        "https://ghfast.top/https://raw.githubusercontent.com/1240882294/gy-music/main/latest.json",
        "https://gh-proxy.com/https://github.com/1240882294/gy-music/releases/latest/download/latest.json",
        "https://ghfast.top/https://github.com/1240882294/gy-music/releases/latest/download/latest.json",
        "https://github.com/1240882294/gy-music/releases/latest/download/latest.json",
    )

    /** 直连清单发现新版时，下载走这些加速源（服务端 version 不变时用来拼镜像地址）。 */
    private val feedMirrors = listOf("https://gh-proxy.com", "https://ghfast.top")

    private val feedVerRe = Regex("""(\d+\.\d+\.\d+)""")

    /**
     * 服务器前面套了反向代理认证（Lucky 网页认证、Nginx auth_request）时，
     * 被拦下的请求拿到的是 HTML 登录页，不是我们的 JSON。
     * 不认这一层就会被当成普通 HTTP 错误，音频流更直接被播放器判成「源不可用」。
     */
    private val AUTH_GATE_MSG = "服务器开启了网页认证，需在 Lucky 里放行 /api/ 路径"

    private fun looksLikeAuthGate(code: Int, text: String): Boolean {
        if (code in 300..399) return true
        val t = text.trimStart()
        if (t.length < 5) return false
        val head = t.take(120).lowercase()
        return head.startsWith("<!doctype") || head.startsWith("<html") ||
            head.startsWith("<head") || head.startsWith("<body")
    }

    private val fastHttp = http.newBuilder()
        .callTimeout(1200, TimeUnit.MILLISECONDS)
        .build()

    // ---------------------------------------------------------------- 选路

    /** 探测单条链路，返回毫秒；不可达返回 null。 */
    suspend fun probe(base: String): Long? = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val req = Request.Builder().url(base.trimEnd('/') + "/healthz").get().build()
        try {
            fastHttp.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) System.currentTimeMillis() - start else null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 并发探测，取最快。串行会在慢链路上卡好几秒，用户感知成"App 打不开"。 */
    suspend fun pickServer(candidates: List<String>): Pair<String, Long>? = coroutineScope {
        val jobs = candidates.distinct().filter { it.isNotBlank() }.map { c ->
            async { probe(c)?.let { c.trimEnd('/') to it } }
        }
        jobs.mapNotNull { it.await() }.minByOrNull { it.second }
    }

    /** 解析服务器地址：优先用上一次成功的，失败再重新探测。 */
    suspend fun resolveServer(force: Boolean = false): String {
        if (!force && Store.server.isNotBlank()) return Store.server
        val list = Store.candidates.split("\n").map { it.trim() }.filter { it.isNotBlank() }
        if (list.isEmpty()) return ""
        val hit = pickServer(list) ?: return ""
        Store.server = hit.first
        return hit.first
    }

    // ---------------------------------------------------------------- 请求

    private fun request(
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
        auth: Boolean = true,
        base: String = Store.server,
        /** 大于 0 时用更长的读超时。外部歌单导入要回源到各平台，十几秒很正常 */
        readSec: Int = 0,
    ): String {
        if (base.isBlank()) throw IllegalStateException("还没有配置服务器地址")
        val client = if (readSec > 0) {
            http.newBuilder().readTimeout(readSec.toLong(), TimeUnit.SECONDS).build()
        } else {
            http
        }
        val r = Request.Builder().url(base.trimEnd('/') + path)
        if (auth) {
            if (Store.token.isBlank()) throw IllegalStateException("未登录")
            r.header("Authorization", "Bearer ${Store.token}")
        }
        when (method) {
            "GET" -> r.get()
            else -> r.method(method, (body?.toString() ?: "{}").toRequestBody("application/json".toMediaType()))
        }
        try {
            client.newCall(r.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                // 滑动续期：服务端在 token 过半时静默换发新 token，存下后就不会再过期
                val fresh = resp.header("X-New-Token")
                if (!fresh.isNullOrBlank() && fresh != Store.token) Store.token = fresh
                // 反代认证要先认：OkHttp 默认跟随重定向，302 会变成 200 + 登录页 HTML
                if (looksLikeAuthGate(resp.code, text)) {
                    Logs.add("http", "$method $path → 被网页认证拦下")
                    throw RuntimeException(AUTH_GATE_MSG)
                }
                if (!resp.isSuccessful) {
                    val msg = runCatching { JSONObject(text).optString("message") }
                        .getOrDefault("HTTP ${resp.code}")
                    Logs.add("http", "$method $path → ${resp.code} ${msg.take(120)}")
                    throw RuntimeException(msg.ifBlank { "HTTP ${resp.code}" })
                }
                // 能收到响应就说明链路是通的
                offline = false
                return text
            }
        } catch (e: RuntimeException) {
            throw e
        } catch (e: Exception) {
            // 网络层异常（超时、DNS、连接被拒）最容易在日志里看出原因
            if (e is java.io.IOException) offline = true
            Logs.add("http", "$method $path 失败：${e.javaClass.simpleName} ${e.message ?: ""}".trim())
            throw e
        }
    }

    /* ------------------------------------------------------------ 离线写队列 */

    private fun loadPending() {
        if (pendingLoaded) return
        pendingLoaded = true
        val raw = OfflineCache.get(pendingKey()) ?: return
        try {
            val arr = JSONArray(raw)
            val list = mutableListOf<PendingWrite>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(PendingWrite(
                    o.optString("key"), o.optString("method"), o.optString("path"),
                    o.optString("body"), o.optLong("at"),
                ))
            }
            pending = list
        } catch (e: Exception) {
            pending = mutableListOf()
        }
    }

    private fun savePending() {
        try {
            val arr = JSONArray()
            synchronized(pendingLock) {
                for (w in pending) {
                    arr.put(JSONObject()
                        .put("key", w.key).put("method", w.method)
                        .put("path", w.path).put("body", w.body).put("at", w.at))
                }
            }
            OfflineCache.put(pendingKey(), arr.toString())
        } catch (e: Exception) { /* 落盘失败不影响内存队列 */ }
    }

    /** 待补传条数 */
    fun pendingCount(): Int {
        loadPending()
        return synchronized(pendingLock) { pending.size }
    }

    /** 入队一条写操作，同 key 只保留最新一条 */
    private suspend fun enqueue(key: String, method: String, path: String, body: String) {
        loadPending()
        synchronized(pendingLock) {
            pending.removeAll { it.key == key }
            pending.add(PendingWrite(key, method, path, body, System.currentTimeMillis()))
        }
        savePending()
        flushPending()
    }

    /**
     * 补传所有待办。串行发送，成功的划掉，失败的保留等下次。
     * 返回本次成功条数。flushing 防并发重复发送。
     */
    suspend fun flushPending(): Int = withContext(Dispatchers.IO) {
        loadPending()
        if (flushing) return@withContext 0
        if (Store.server.isBlank() || Store.token.isBlank()) return@withContext 0
        flushing = true
        var sent = 0
        try {
            val remain = mutableListOf<PendingWrite>()
            val snapshot = synchronized(pendingLock) { pending.toList() }
            for (w in snapshot) {
                try {
                    val bodyObj = if (w.body.isEmpty()) null else JSONObject(w.body)
                    request(w.path, w.method, bodyObj)
                    sent++
                } catch (e: Exception) {
                    // 网络/业务错误都保留：幂等接口重试安全，
                    // 反代网关拦截尤其要留着，放行 /api/ 后能自动补上。
                    remain.add(w)
                }
            }
            synchronized(pendingLock) { pending = remain }
            savePending()
        } finally {
            flushing = false
        }
        sent
    }

    /**
     * 幂等写操作统一入口：先入队落本地，再尝试发送。断网不抛错。
     * fallback 是入队失败（如本地存储不可用）时才返回的兜底值。
     */
    private suspend fun write(key: String, method: String, path: String,
        body: String = "", fallback: Boolean = true): Boolean {
        return try {
            enqueue(key, method, path, body)
            fallback
        } catch (e: Exception) {
            fallback
        }
    }

    /**
     * 播放失败时判断是不是被反代认证网关拦了。
     * 只发一个 Range: bytes=0-0 的 GET，看响应码和 Content-Type 就够——
     * 绝不整段读音频，否则一次诊断就把一首歌拖下来。
     * 返回给用户看的提示；不是认证问题返回 null。
     */
    fun diagnoseStream(url: String): String? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        return runCatching {
            val req = Request.Builder().url(url).header("Range", "bytes=0-0").get().build()
            val client = http.newBuilder().callTimeout(6, TimeUnit.SECONDS).build()
            client.newCall(req).execute().use { resp ->
                val ct = resp.header("Content-Type").orEmpty()
                if (resp.code in 300..399 || ct.contains("text/html", true)) AUTH_GATE_MSG else null
            }
        }.getOrNull()
    }

    // ---------------------------------------------------------------- 离线快照
    // 每个 key 用账号前缀隔离：同一台手机换个账号登录，断网时不能看到上一个人的曲库。
    // 只有网络层失败才回退到快照；401/404 这类服务端明确的错误照常抛给调用方。

    private fun ckey(name: String): String {
        val who = Store.user.ifBlank { "anon" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return "${who}__$name"
    }

    private fun cachePut(name: String, text: String) = OfflineCache.put(ckey(name), text)

    private fun cacheGet(name: String): String? = OfflineCache.get(ckey(name))

    /** 快照写入时间（毫秒），0 表示没有快照。 */
    fun cachedAt(name: String): Long = OfflineCache.savedAt(ckey(name))

    private fun trackSnapshot(name: String): List<Track>? =
        TrackCodec.decodeList(cacheGet(name))

    // ---------------------------------------------------------------- 首屏预铺
    // 打开 App 时先同步读磁盘快照把界面填满，再去请求网络。
    // 完全断网时不会白屏，也不会先等 3 秒连接超时才出内容。

    fun offlineTracks(): List<Track>? = trackSnapshot("tracks")

    fun offlineFavorites(): List<Track>? {
        val local = trackSnapshot("favorites")
        val online = offlineOnlineFavs()?.map { it.toTrack() }
        if (local == null && online == null) return null
        return local.orEmpty() + online.orEmpty()
    }

    fun offlineOnlineFavs(): List<OnlineSong>? =
        cacheGet("online_favs")?.let { runCatching { parseOnlineFavs(it) }.getOrNull() }

    fun offlineHistory(): List<Track>? = trackSnapshot("history")

    fun offlineDaily(): List<Track>? = trackSnapshot("daily")

    fun offlinePlaylists(): List<Playlist>? =
        cacheGet("playlists")?.let { runCatching { parsePlaylists(it) }.getOrNull() }

    fun offlineRank(bang: String): RankData? =
        cacheGet("rank_$bang")?.let { runCatching { parseRank(it) }.getOrNull() }

    fun offlineGuess(): GuessData? =
        cacheGet("guess")?.let { runCatching { parseGuess(it) }.getOrNull() }

    /** 收藏快照里的 id 集合：离线时爱心也得是点亮的。 */
    fun offlineFavIds(): Set<Long> {
        val local = trackSnapshot("favorites").orEmpty().map { it.id }
        val online = offlineOnlineFavs().orEmpty().map { it.toTrack().id }
        return (local + online).toSet()
    }

    /**
     * 快照里出现过的全部曲目：曲库、每个榜单、收藏、历史、推荐、猜你想听。
     *
     * 用途是给本地缓存文件补元数据。0.10.4 之前的边听边存不写索引，
     * 文件名又只有 id，光看磁盘根本还原不出歌名。这些快照里恰好都带着
     * 标题和歌手，拿 id 对一遍就能补上，而且不用联网。
     */
    fun offlineKnownTracks(): List<Track> {
        val out = ArrayList<Track>()
        for (name in OfflineCache.names(ckey(""))) {
            when {
                name in setOf("tracks", "favorites", "history", "daily") ->
                    trackSnapshot(name)?.let { out.addAll(it) }
                name == "guess" ->
                    cacheGet(name)?.let { runCatching { parseGuess(it) }.getOrNull() }
                        ?.items?.forEach { out.add(it.toTrack()) }
                name == "online_favs" ->
                    cacheGet(name)?.let { runCatching { parseOnlineFavs(it) }.getOrNull() }
                        ?.forEach { out.add(it.toTrack()) }
                name.startsWith("rank_") ->
                    cacheGet(name)?.let { runCatching { parseRank(it) }.getOrNull() }
                        ?.items?.forEach { out.add(it.toTrack()) }
            }
        }
        return out
    }

    /**
     * 服务端版本。设置页把它显示出来，用户一眼能判断"到底是 App 旧还是服务端旧"。
     * 在线歌词这类新接口只存在于新版服务端，缺了它只能显示一句没有歌词。
     */
    suspend fun serverVersion(): String = withContext(Dispatchers.IO) {
        runCatching {
            JSONObject(request("/api/v1/system/info", auth = false)).optString("version")
        }.getOrDefault("")
    }

    suspend fun login(username: String, password: String): JSONObject = withContext(Dispatchers.IO) {
        val base = resolveServer(force = true).ifBlank { Store.server }
        val body = JSONObject().put("username", username).put("password", password)
        val text = request("/api/v1/auth/login", "POST", body, auth = false, base = base)
        val o = JSONObject(text)
        Store.token = o.optString("token")
        Store.user = o.optString("user")
        Store.displayName = o.optString("displayName")
        Store.role = o.optString("role", "user")
        Logs.add("auth", "登录成功：${Store.user} @ $base")
        o
    }

    suspend fun tracks(limit: Int = 100): List<Track> = withContext(Dispatchers.IO) {
        val text = request("/api/v1/library/tracks?limit=$limit")
        val list = parseTracks(text)
        Logs.add("library", "曲库返回 ${list.size} 首")
        list
    }

    /**
     * 曲库全量。
     *
     * 服务端单页最多 500 条，默认 100。之前客户端只发一次请求又不带 offset，
     * 于是 380 首的库永远只显示前 100 首——不是扫描少了，是没翻页。
     * 这里按 200 一页翻到底，并用 total 兜底，避免页数算错漏歌。
     */
    suspend fun tracksAll(pageSize: Int = 200): List<Track> = withContext(Dispatchers.IO) {
        val out = ArrayList<Track>()
        var offset = 0
        var total = -1
        try {
            while (true) {
                val text = request("/api/v1/library/tracks?limit=$pageSize&offset=$offset")
                val o = JSONObject(text)
                val batch = parseTracks(text)
                out.addAll(batch)
                total = o.optInt("total", out.size)
                offset += batch.size
                if (batch.isEmpty() || batch.size < pageSize || out.size >= total) break
            }
        } catch (e: Exception) {
            // 翻到一半断网：已经拿到的那些照用，别把整页清空。
            // 但不要写快照——半份曲库覆盖掉完整的那份，下次离线就少歌了。
            if (out.isNotEmpty()) {
                Logs.add("library", "曲库翻页中断，先用已取到的 ${out.size} 首")
                return@withContext out
            }
            if (offline) {
                trackSnapshot("tracks")?.let {
                    Logs.add("offline", "曲库读自离线快照：${it.size} 首")
                    return@withContext it
                }
            }
            throw e
        }
        Logs.add("library", "曲库全量 ${out.size} 首（服务端 $total）")
        cachePut("tracks", TrackCodec.encodeList(out))
        out
    }

    /** 服务端所有列表接口的曲目结构一致，解析逻辑只写一份。 */
    private fun parseTracks(text: String): List<Track> {
        val arr = JSONObject(text).optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val t = arr.getJSONObject(i)
                add(
                    Track(
                        id = t.optLong("id"),
                        title = t.optString("title", "未知曲目"),
                        artist = t.optString("artist", "未知歌手"),
                        album = t.optString("album", ""),
                        format = t.optString("format", ""),
                        // 服务端字段是 durationMs；老版本回退成秒的 duration，避免混版本时显示 0
                        durationMs = t.optInt("durationMs", t.optInt("duration", 0) * 1000),
                        trackNo = t.optInt("trackNo", 0),
                        year = t.optInt("year", 0),
                        hasCover = t.optBoolean("hasCover", false),
                    ),
                )
            }
        }
    }

    // ---------------------------------------------------------------- 收藏 / 历史 / 推荐

    /** 只取 id：进曲库时一次拿到，列表里据此点亮爱心。 */
    suspend fun favoriteIds(): Set<Long> = withContext(Dispatchers.IO) {
        val text = try {
            request("/api/v1/favorites/ids")
        } catch (e: Exception) {
            if (offline) return@withContext offlineFavIds()
            throw e
        }
        val arr = JSONObject(text).optJSONArray("ids") ?: return@withContext emptySet()
        buildSet {
            for (i in 0 until arr.length()) add(arr.getLong(i))
        }
    }

    suspend fun favorites(): List<Track> = withContext(Dispatchers.IO) {
        val list = try {
            parseTracks(request("/api/v1/favorites?limit=500"))
        } catch (e: Exception) {
            if (offline) trackSnapshot("favorites")?.let { return@withContext it }
            throw e
        }
        cachePut("favorites", TrackCodec.encodeList(list))
        list
    }

    suspend fun history(limit: Int = 50): List<Track> = withContext(Dispatchers.IO) {
        val list = try {
            parseTracks(request("/api/v1/history?limit=$limit"))
        } catch (e: Exception) {
            if (offline) trackSnapshot("history")?.let { return@withContext it }
            throw e
        }
        cachePut("history", TrackCodec.encodeList(list))
        list
    }

    suspend fun daily(limit: Int = 30, refresh: Int = 0): List<Track> = withContext(Dispatchers.IO) {
        val extra = if (refresh > 0) "&refresh=$refresh" else ""
        val list = try {
            parseTracks(request("/api/v1/recommend/daily?limit=$limit$extra"))
        } catch (e: Exception) {
            // 换一批失败时给上次那份，总比整块清空好
            if (offline) trackSnapshot("daily")?.let { return@withContext it }
            throw e
        }
        cachePut("daily", TrackCodec.encodeList(list))
        list
    }

    /** 队列播完时补充的歌：同歌手/专辑/流派，排除近 2 小时听过的。 */
    suspend fun similar(id: Long, limit: Int = 20): List<Track> = withContext(Dispatchers.IO) {
        parseTracks(request("/api/v1/recommend/similar?id=$id&limit=$limit"))
    }

    suspend fun setFavorite(id: Long, on: Boolean): Boolean = withContext(Dispatchers.IO) {
        // 离线写队列：本地先记着，联网补传。收藏幂等，重放安全。
        write("fav:$id", if (on) "PUT" else "DELETE", "/api/v1/favorites/$id", fallback = on)
    }

    /** 起播就上报，不等播完——大多数人不会听完每一首。 */
    suspend fun reportPlay(id: Long, positionMs: Int = 0): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("positionMs", positionMs).toString()
        write("hist:$id", "POST", "/api/v1/history/$id", body)
    }

    /** 曲库内搜索：标题、歌手、专辑、流派。 */
    suspend fun search(q: String, limit: Int = 50): List<Track> = withContext(Dispatchers.IO) {
        val text = request("/api/v1/library/search?limit=$limit&q=${java.net.URLEncoder.encode(q, "UTF-8")}")
        parseTracks(text)
    }

    // ---------------------------------------------------------------- 歌单

    suspend fun playlists(): List<Playlist> = withContext(Dispatchers.IO) {
        val text = try {
            request("/api/v1/playlists")
        } catch (e: Exception) {
            if (offline) cacheGet("playlists")?.let { return@withContext parsePlaylists(it) }
            throw e
        }
        cachePut("playlists", text)
        parsePlaylists(text)
    }

    private fun parsePlaylists(text: String): List<Playlist> {
        val arr = JSONObject(text).optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                add(
                    Playlist(
                        id = p.optLong("id"),
                        name = p.optString("name"),
                        trackCount = p.optInt("trackCount"),
                        durationMs = p.optLong("durationMs"),
                        coverTrackId = p.optLong("coverTrackId"),
                        origin = p.optString("origin"),
                        cover = p.optString("cover"),
                        onlineCount = p.optInt("onlineCount"),
                    ),
                )
            }
        }
    }

    suspend fun createPlaylist(name: String): Playlist = withContext(Dispatchers.IO) {
        val body = JSONObject().put("name", name)
        val o = JSONObject(request("/api/v1/playlists", "POST", body))
        Playlist(
            id = o.optLong("id"),
            name = o.optString("name"),
            trackCount = 0,
            durationMs = 0,
        )
    }

    /** 删除歌单。服务端只删这个歌单和它的条目，曲库里的歌不动。 */
    suspend fun deletePlaylist(id: Long): Boolean = withContext(Dispatchers.IO) {
        request("/api/v1/playlists/$id", "DELETE")
        true
    }

    /** 改名。服务端会拒空名和重名，错误信息原样抛给界面。 */
    suspend fun renamePlaylist(id: Long, name: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject().put("name", name)
        val o = JSONObject(request("/api/v1/playlists/$id", "PATCH", body))
        o.optString("name", name)
    }

    /**
     * 在线歌的格式与体积：播放页信息行用。
     *
     * 探测失败返回 null 就够了——这一行是装饰信息，不能因为它挡住播放。
     */
    suspend fun onlineMediaInfo(t: Track): OnlineMediaInfo? = withContext(Dispatchers.IO) {
        val q = "source=" + URLEncoder.encode(t.onlineSource, "UTF-8") +
            "&id=" + URLEncoder.encode(t.onlineId, "UTF-8") +
            "&quality=" + URLEncoder.encode(t.onlineQuality, "UTF-8") +
            "&pref=" + URLEncoder.encode(Store.onlineQuality, "UTF-8") +
            "&duration=${t.durationMs}" +
            "&title=" + URLEncoder.encode(t.title, "UTF-8") +
            "&artist=" + URLEncoder.encode(t.artist, "UTF-8")
        val text = runCatching {
            request("/api/v1/plugins/sqmusic/probe?$q", readSec = 8)
        }.getOrNull() ?: return@withContext null
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return@withContext null
        OnlineMediaInfo(
            format = o.optString("format"),
            sizeBytes = o.optLong("sizeBytes"),
            bitrateKbps = o.optInt("bitrateKbps"),
        )
    }

    /**
     * 没有海报时向服务端要一张。
     *
     * 上游搜索结果经常只给 songId 不给专辑图（酷我尤甚），服务端会按
     * 「歌曲详情 → 同名重搜 → 换源」去捞，查到回直链；查不到返回空串，
     * 客户端继续用首字占位。
     */
    suspend fun onlineCover(t: Track): String = withContext(Dispatchers.IO) {
        val q = "source=" + URLEncoder.encode(t.onlineSource, "UTF-8") +
            "&id=" + URLEncoder.encode(t.onlineId, "UTF-8") +
            "&title=" + URLEncoder.encode(t.title, "UTF-8") +
            "&artist=" + URLEncoder.encode(t.artist, "UTF-8")
        val text = runCatching {
            request("/api/v1/plugins/sqmusic/cover?$q", readSec = 10)
        }.getOrNull() ?: return@withContext ""
        runCatching { JSONObject(text).optString("cover") }.getOrDefault("")
    }

    suspend fun addToPlaylist(playlistId: Long, trackId: Long): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("trackId", trackId).toString()
        write("plitem:$playlistId:$trackId", "POST", "/api/v1/playlists/$playlistId/items", body)
    }

    // ---------------------------------------------------------------- 歌单详情 / 导入

    private fun parsePlaylist(p: JSONObject): Playlist = Playlist(
        id = p.optLong("id"),
        name = p.optString("name"),
        trackCount = p.optInt("trackCount"),
        durationMs = p.optLong("durationMs"),
        coverTrackId = p.optLong("coverTrackId"),
        origin = p.optString("origin"),
        cover = p.optString("cover"),
        onlineCount = p.optInt("onlineCount"),
    )

    /** 歌单详情：本地曲目与在线曲目分两组，客户端自己拼列表 */
    suspend fun playlistDetail(id: Long): PlaylistDetail = withContext(Dispatchers.IO) {
        val text = request("/api/v1/playlists/$id")
        val o = JSONObject(text)
        val pl = o.optJSONObject("playlist")?.let { parsePlaylist(it) }
            ?: Playlist(id, "歌单", 0, 0)
        val online = buildList {
            val arr = o.optJSONArray("onlineItems")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val t = arr.getJSONObject(i)
                    add(
                        PlaylistOnlineItem(
                            source = t.optString("source"),
                            songId = t.optString("songId"),
                            title = t.optString("title"),
                            artist = t.optString("artist"),
                            album = t.optString("album"),
                            cover = t.optString("cover"),
                            durationMs = t.optLong("durationMs"),
                            quality = t.optString("quality"),
                        ),
                    )
                }
            }
        }
        PlaylistDetail(pl, parseTracks(text), online)
    }

    suspend fun addOnlineToPlaylist(playlistId: Long, it: PlaylistOnlineItem): Boolean =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("source", it.source)
                .put("songId", it.songId)
                .put("title", it.title)
                .put("artist", it.artist)
                .put("album", it.album)
                .put("cover", it.cover)
                .put("durationMs", it.durationMs)
                .put("quality", it.quality).toString()
            write("plonline:$playlistId:${it.source}:${it.songId}", "POST",
                "/api/v1/playlists/$playlistId/online-items", body)
        }

    /** 外部歌单预览。回源各平台可能十几秒，读超时单独放宽 */
    suspend fun importPreview(url: String): ExtPlaylistInfo = withContext(Dispatchers.IO) {
        val body = JSONObject().put("url", url)
        val o = JSONObject(request("/api/v1/import/preview", "POST", body, readSec = 30))
        ExtPlaylistInfo(
            platform = o.optString("platform"),
            platformName = o.optString("platformName"),
            name = o.optString("name"),
            count = o.optInt("count"),
            warning = o.optString("warning"),
        )
    }

    /** 导入并落库，返回 (歌单, 实际导入首数) */
    suspend fun importPlaylist(url: String, name: String = ""): Pair<Playlist, Int> =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("url", url)
            if (name.isNotBlank()) body.put("name", name)
            val o = JSONObject(request("/api/v1/import/playlist", "POST", body, readSec = 40))
            val pl = o.optJSONObject("playlist")?.let { parsePlaylist(it) }
                ?: Playlist(0, "歌单", 0, 0)
            pl to o.optInt("imported")
        }

    suspend fun libraryAccess(): LibraryAccess = withContext(Dispatchers.IO) {
        val o = JSONObject(request("/api/v1/system/library-access"))
        LibraryAccess(
            allowUserLibrary = o.optBoolean("allowUserLibrary"),
            isAdmin = o.optBoolean("isAdmin"),
            canReadLibrary = o.optBoolean("canReadLibrary"),
        )
    }

    suspend fun lyrics(id: Long): List<LyricLine> = withContext(Dispatchers.IO) {
        parseLyricLines(request("/api/v1/lyrics/$id"))
    }

    /**
     * 歌词统一入口：本地歌走曲库，网络歌走插件代理。
     *
     * 网络歌没有曲库 id（是负数），直接取会 404；而上游本来就有歌词接口，
     * 让服务端转一道，客户端拿到的仍是同一份 {timeMs,text}。
     */
    suspend fun lyricsFor(t: Track): LyricBundle = withContext(Dispatchers.IO) {
        if (!t.online) return@withContext LyricBundle(lyrics(t.id))
        // 歌名歌手一起带上：服务端在查 id 失败时靠它们重搜、换音源，
        // 只传 id 的话很多音源查不到词。
        val q = "source=" + URLEncoder.encode(t.onlineSource, "UTF-8") +
            "&id=" + URLEncoder.encode(t.onlineId, "UTF-8") +
            "&title=" + URLEncoder.encode(t.title, "UTF-8") +
            "&artist=" + URLEncoder.encode(t.artist, "UTF-8")
        parseLyricBundle(request("/api/v1/plugins/sqmusic/lyric?$q"))
    }

    private fun parseLyricBundle(text: String): LyricBundle {
        val o = JSONObject(text)
        return LyricBundle(parseLines(o), o.optString("hint"))
    }

    private fun parseLyricLines(text: String): List<LyricLine> =
        parseLines(JSONObject(text))

    private fun parseLines(o: JSONObject): List<LyricLine> {
        val arr = o.optJSONArray("lines") ?: return emptyList()
        val all = buildList {
            for (i in 0 until arr.length()) {
                val x = arr.getJSONObject(i)
                add(LyricLine(x.optInt("timeMs", -1), x.optString("text")))
            }
        }
        // 在线歌词常在正文前塞元信息行（词/曲/编曲/OP/版权声明，timeMs=-1）。
        // 有带时间轴的行时把这些 -1 行剔掉：它们不该当歌词显示，
        // 还会把第一句挤到屏幕下缘。整份都没有时间轴（纯文本词）时保留原样。
        val timed = all.any { it.timeMs >= 0 }
        return if (timed) all.filter { it.timeMs >= 0 } else all
    }

    // ---------------------------------------------------------------- 插件 / 歌词索引

    /** 插件列表：目前只有 SQMusic 一个，服务端返回的密码已打码。 */
    suspend fun plugins(): List<PluginInfo> = withContext(Dispatchers.IO) {
        val arr = JSONObject(request("/api/v1/plugins")).optJSONArray("items")
            ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val sources = mutableListOf<PluginSource>()
                o.optJSONArray("sources")?.let { ss ->
                    for (j in 0 until ss.length()) {
                        val s = ss.getJSONObject(j)
                        sources.add(
                            PluginSource(
                                id = s.optString("id"),
                                label = s.optString("label"),
                                enabled = s.optBoolean("enabled", false),
                            ),
                        )
                    }
                }
                add(
                    PluginInfo(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        baseUrl = o.optString("baseUrl"),
                        enabled = o.optBoolean("enabled", false),
                        sources = sources,
                        lastTestOk = o.optBoolean("lastTestOk", false),
                        lastError = o.optString("lastError"),
                    ),
                )
            }
        }
    }

    /** 在线搜歌。第二个返回值是上游给的提示，非空时界面直接显示。 */
    suspend fun onlineSearch(
        q: String,
        source: String = "",
        limit: Int = 20,
    ): Pair<List<OnlineSong>, String> = withContext(Dispatchers.IO) {
        val sb = StringBuilder("/api/v1/plugins/sqmusic/search?q=")
            .append(URLEncoder.encode(q, "UTF-8"))
        if (source.isNotBlank()) sb.append("&source=").append(URLEncoder.encode(source, "UTF-8"))
        sb.append("&limit=").append(limit)

        val o = JSONObject(request(sb.toString()))
        val note = o.optString("note")
        val arr = o.optJSONArray("items") ?: return@withContext emptyList<OnlineSong>() to note
        val list = buildList {
            for (i in 0 until arr.length()) {
                val x = arr.getJSONObject(i)
                val qualities = mutableListOf<String>()
                x.optJSONArray("qualities")?.let { qs ->
                    for (j in 0 until qs.length()) qualities.add(qs.optString(j))
                }
                add(
                    OnlineSong(
                        id = x.optString("id"),
                        source = x.optString("source"),
                        title = x.optString("title"),
                        artist = x.optString("artist"),
                        album = x.optString("album"),
                        durationMs = x.optInt("durationMs"),
                        cover = x.optString("cover"),
                        qualities = qualities,
                        quality = x.optString("quality"),
                        owned = x.optBoolean("owned"),
                        localId = x.optLong("localId"),
                    ),
                )
            }
        }
        Logs.add("plugin", "在线搜索「$q」→ ${list.size} 首")
        list to note
    }

    /**
     * 酷我榜单：16 热歌 / 17 新歌 / 93 飙升 / 26 经典。
     *
     * 服务端默认一周才回源一次；refresh=true 是首页那颗「立即刷新」，
     * 点了就立刻向酷我要一次新的，平时不用管。
     */
    suspend fun onlineRank(
        bang: String = "16",
        limit: Int = 30,
        refresh: Boolean = false,
    ): RankData = withContext(Dispatchers.IO) {
        val q = "/api/v1/plugins/sqmusic/rank?bang=$bang&limit=$limit" +
            if (refresh) "&refresh=1" else ""
        val text = try {
            request(q).also { cachePut("rank_$bang", it) }
        } catch (e: Exception) {
            // 断网时把上次这份榜单原样拿回来，点歌仍能播缓存过的
            if (offline) {
                cacheGet("rank_$bang")?.let { return@withContext parseRank(it) }
            }
            throw e
        }
        parseRank(text)
    }

    private fun parseRank(text: String): RankData {
        val o = JSONObject(text)
        val items = mutableListOf<OnlineSong>()
        o.optJSONArray("items")?.let { arr ->
            for (i in 0 until arr.length()) items.add(parseOnlineSong(arr.getJSONObject(i)))
        }
        val bangs = mutableListOf<RankBoard>()
        o.optJSONArray("bangs")?.let { arr ->
            for (i in 0 until arr.length()) {
                val x = arr.getJSONObject(i)
                bangs.add(RankBoard(x.optString("id"), x.optString("name")))
            }
        }
        return RankData(
            name = o.optString("name"),
            pub = o.optString("pub"),
            items = items,
            bangs = bangs,
            updatedAt = o.optString("updatedAt"),
            nextAt = o.optString("nextAt"),
            refreshed = o.optBoolean("refreshed"),
            stale = o.optBoolean("stale"),
            warning = o.optString("warning"),
        )
    }

    /**
     * 「猜你想听」：服务端按本地曲库收听/收藏 + 在线收听/收藏算出的混合推荐。
     *
     * 服务端一周才重算一次；refresh=true 对应首页那颗「换一批」，
     * 会忽略缓存立刻重算（要现搜 SQMusic，慢一些）。
     */
    suspend fun guess(limit: Int = 40, refresh: Boolean = false): GuessData = withContext(Dispatchers.IO) {
        val q = "/api/v1/recommend/guess?limit=$limit" + if (refresh) "&refresh=1" else ""
        val text = try {
            request(q).also { cachePut("guess", it) }
        } catch (e: Exception) {
            if (offline) cacheGet("guess")?.let { return@withContext parseGuess(it) }
            throw e
        }
        parseGuess(text)
    }

    private fun parseGuess(text: String): GuessData {
        val o = JSONObject(text)
        val items = mutableListOf<GuessSong>()
        o.optJSONArray("items")?.let { arr ->
            for (i in 0 until arr.length()) {
                val x = arr.getJSONObject(i)
                items.add(
                    GuessSong(
                        kind = x.optString("kind", "local"),
                        title = x.optString("title"),
                        artist = x.optString("artist"),
                        album = x.optString("album"),
                        reason = x.optString("reason"),
                        seed = x.optString("seed"),
                        durationMs = x.optInt("durationMs"),
                        localId = x.optLong("localId"),
                        format = x.optString("format"),
                        hasCover = x.optBoolean("hasCover"),
                        source = x.optString("source"),
                        songId = x.optString("songId"),
                        quality = x.optString("quality"),
                        cover = x.optString("cover"),
                    ),
                )
            }
        }
        val artists = mutableListOf<GuessArtist>()
        o.optJSONArray("artists")?.let { arr ->
            for (i in 0 until arr.length()) {
                val x = arr.getJSONObject(i)
                artists.add(GuessArtist(x.optString("name"), x.optDouble("weight", 0.0)))
            }
        }
        val based = o.optJSONObject("basedOn")
        return GuessData(
            items = items,
            artists = artists,
            updatedAt = o.optString("updatedAt"),
            nextAt = o.optString("nextAt"),
            refreshed = o.optBoolean("refreshed"),
            stale = o.optBoolean("stale"),
            warning = o.optString("warning"),
            note = o.optString("note"),
            localPlays = based?.optInt("localPlays") ?: 0,
            onlinePlays = based?.optInt("onlinePlays") ?: 0,
            favorites = based?.optInt("favorites") ?: 0,
        )
    }

    /**
     * 上报一次在线起播。
     *
     * 在线歌没有曲库 id，/history/{id} 收不了；但「猜你想听」要靠它知道
     * 用户在外面听了什么，否则永远只按本地曲库推。
     */
    suspend fun reportOnlinePlay(t: Track): Boolean = withContext(Dispatchers.IO) {
        if (t.onlineId.isBlank()) return@withContext false
        val body = JSONObject()
            .put("source", t.onlineSource)
            .put("songId", t.onlineId)
            .put("title", t.title)
            .put("artist", t.artist)
            .put("album", t.album)
            .put("cover", t.coverUrl)
            .put("durationMs", t.durationMs).toString()
        write("ohist:${t.onlineSource}:${t.onlineId}", "POST", "/api/v1/history/online", body)
    }

    /** 歌曲详情：文件类型、平均码率、采样率、真实路径。 */
    suspend fun trackDetail(id: Long): TrackDetail? = withContext(Dispatchers.IO) {        val text = runCatching { request("/api/v1/library/tracks/$id") }.getOrNull()
            ?: return@withContext null
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return@withContext null
        if (o.has("error")) return@withContext null
        TrackDetail(
            id = o.optLong("id"),
            title = o.optString("title"),
            artist = o.optString("artist"),
            album = o.optString("album"),
            genre = o.optString("genre"),
            format = o.optString("format"),
            durationMs = o.optInt("durationMs"),
            sizeBytes = o.optLong("sizeBytes"),
            fileName = o.optString("fileName"),
            filePath = o.optString("filePath"),
            bitrateKbps = o.optInt("bitrateKbps"),
            sampleRateHz = o.optInt("sampleRateHz"),
            channels = o.optInt("channels"),
            bitDepth = o.optInt("bitDepth"),
            year = o.optInt("year"),
            trackNo = o.optInt("trackNo"),
        )
    }

    /** 网络歌曲收藏列表。 */
    suspend fun onlineFavs(): List<OnlineSong> = withContext(Dispatchers.IO) {
        val text = try {
            request("/api/v1/favorites/online?limit=500").also { cachePut("online_favs", it) }
        } catch (e: Exception) {
            if (offline) cacheGet("online_favs")?.let { return@withContext parseOnlineFavs(it) }
            throw e
        }
        parseOnlineFavs(text)
    }

    private fun parseOnlineFavs(text: String): List<OnlineSong> {
        val o = JSONObject(text)
        val arr = o.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val x = arr.getJSONObject(i)
                add(
                    OnlineSong(
                        id = x.optString("songId"),
                        source = x.optString("source"),
                        title = x.optString("title"),
                        artist = x.optString("artist"),
                        album = x.optString("album"),
                        durationMs = x.optInt("durationMs"),
                        cover = x.optString("cover"),
                        qualities = emptyList(),
                        quality = x.optString("quality"),
                    ),
                )
            }
        }
    }

    suspend fun onlineFavAdd(t: Track) = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("source", t.onlineSource)
            .put("songId", t.onlineId)
            .put("title", t.title)
            .put("artist", t.artist)
            .put("album", t.album)
            .put("cover", t.coverUrl)
            .put("durationMs", t.durationMs)
            .put("quality", t.onlineQuality).toString()
        write("onfav:${t.onlineSource}:${t.onlineId}", "POST", "/api/v1/favorites/online", body)
        Logs.add("favorite", "已收藏网络歌：${t.title}")
    }

    suspend fun onlineFavRemove(source: String, id: String) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("source", source).put("songId", id).toString()
        // 与 onlineFavAdd 共用 key，断网期间反复收藏/取消只保留最终状态
        write("onfav:$source:$id", "POST", "/api/v1/favorites/online/remove", body)
    }

    private fun parseOnlineSong(x: JSONObject): OnlineSong {
        val qualities = mutableListOf<String>()
        x.optJSONArray("qualities")?.let { qs ->
            for (j in 0 until qs.length()) qualities.add(qs.optString(j))
        }
        return OnlineSong(
            id = x.optString("id"),
            source = x.optString("source"),
            title = x.optString("title"),
            artist = x.optString("artist"),
            album = x.optString("album"),
            durationMs = x.optInt("durationMs"),
            cover = x.optString("cover"),
            qualities = qualities,
            quality = x.optString("quality"),
            owned = x.optBoolean("owned"),
            localId = x.optLong("localId"),
        )
    }

    /** 建一条下载任务，返回实际使用的码率。 */
    suspend fun onlineDownload(s: OnlineSong): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("source", s.source)
            .put("id", s.id)
            .put("title", s.title)
            .put("artist", s.artist)
            .put("album", s.album)
            .put("quality", s.quality)
            .put("qualities", JSONArray(s.qualities))
            .put("pref", Store.onlineQuality)
        val o = JSONObject(request("/api/v1/plugins/sqmusic/download", "POST", body))
        val q = o.optString("quality", s.quality)
        Logs.add("plugin", "已加入下载：${s.title}（$q）")
        q
    }

    /** 下载任务列表。上游挂了也返回空表，不让插件页整页报错。 */
    suspend fun downloads(): List<DownloadTask> = withContext(Dispatchers.IO) {
        val o = JSONObject(request("/api/v1/downloads"))
        val arr = o.optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val x = arr.getJSONObject(i)
                add(
                    DownloadTask(
                        id = x.optInt("id"),
                        title = x.optString("title"),
                        artist = x.optString("artist"),
                        quality = x.optString("quality"),
                        status = x.optString("status"),
                        statusText = x.optString("statusText"),
                        ok = x.optBoolean("ok", false),
                        failed = x.optBoolean("failed", false),
                        message = x.optString("message"),
                        file = x.optString("file"),
                    ),
                )
            }
        }
    }

    /**
     * 删一首歌。
     *
     * deleteFile=true 表示连服务器上的音频文件一起删，仅管理员可用；
     * 服务端会再校验一次角色，客户端传了也没用。
     */
    suspend fun deleteTrack(id: Long, deleteFile: Boolean): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val q = if (deleteFile) "?file=1" else ""
            val text = request("/api/v1/library/tracks/$id$q", "DELETE")
            val o = JSONObject(text)
            Logs.add("library", "删除曲目 #$id 删文件=$deleteFile")
            (o.optBoolean("fileDeleted", false)) to o.optString("fileError", "")
        }

    /** 服务器磁盘上各挂载目录的真实曲目数，用来对照"为什么库里少了"。 */
    suspend fun libraryDisk(force: Boolean = false): DiskReport = withContext(Dispatchers.IO) {
        val q = if (force) "?force=1" else ""
        val o = JSONObject(request("/api/v1/library/disk$q"))
        val roots = mutableListOf<DiskRoot>()
        o.optJSONArray("roots")?.let { arr ->
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                roots.add(
                    DiskRoot(
                        path = r.optString("path"),
                        files = r.optInt("files"),
                        bytes = r.optLong("bytes"),
                        inDb = r.optInt("inDb"),
                    ),
                )
            }
        }
        DiskReport(
            root = o.optString("root"),
            files = o.optInt("files"),
            bytes = o.optLong("bytes"),
            inDb = o.optInt("inDb"),
            missing = o.optInt("missing"),
            roots = roots,
        )
    }

    /** 让服务端重扫一次曲库（下载完的歌要扫过才进本地列表）。 */
    suspend fun scanLibrary(): Boolean = withContext(Dispatchers.IO) {
        runCatching { request("/api/v1/library/scan", "POST", JSONObject()) }.isSuccess
    }

    /** 测一次在线音源连通性，返回（是否成功，给用户看的一句话）。 */
    suspend fun testPlugin(id: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val o = JSONObject(request("/api/v1/plugins/$id/test", "POST", JSONObject()))
        val ok = o.optBoolean("ok", false)
        val msg = if (ok) {
            "连接正常 · ${o.optLong("latencyMs")}ms"
        } else {
            o.optString("error").ifBlank { "连接失败" }
        }
        ok to msg
    }

    /**
     * 歌词索引状态；rebuild = true 时强制重建。
     * 返回一句话给界面显示，失败抛异常由调用方兜底。
     */
    suspend fun lyricIndex(rebuild: Boolean = false): String = withContext(Dispatchers.IO) {
        val text = if (rebuild) {
            request("/api/v1/system/lyrics/rebuild", "POST", JSONObject())
        } else {
            request("/api/v1/system/lyrics")
        }
        val o = JSONObject(text)
        val files = o.optInt("files", 0)
        val roots = o.optJSONArray("roots")?.length() ?: 0
        if (files == 0) "还没有索引到 .lrc 文件（扫描 $roots 个目录）" else "已索引 $files 个歌词文件"
    }

    /** 服务端最近日志，仅管理员可读；普通账号会拿到 403，界面按失败处理。 */
    suspend fun serverLogs(limit: Int = 300): List<ServerLog> = withContext(Dispatchers.IO) {        val text = request("/api/v1/system/logs?limit=$limit")
        val arr = JSONObject(text).optJSONArray("items") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(ServerLog(o.optString("time"), o.optString("level"), o.optString("msg")))
            }
        }
    }

    /**
     * 检查更新。
     *
     * current 必须传客户端自己的 versionName：服务端要拿它和清单比，
     * 否则会把自己的版本当成客户端版本，永远回"已是最新"。
     *
     * 同时直连仓库根的 latest.json 兜底：自建服务器常常停在旧镜像，
     * 它内置的平台版本表（platformLatest）比实际发布进度落后，
     * 只问服务端就会出现「明明有新包却一直显示已是最新」。
     * 两路都查，谁给出的版本更高就以谁为准。
     */
    suspend fun checkUpdate(current: String): UpdateInfo = withContext(Dispatchers.IO) {
        var srv: UpdateInfo? = null
        var srvErr = ""
        try {
            val text = request("/api/v1/system/update/check?current=$current&platform=android")
            srv = parseUpdateInfo(text)
        } catch (e: Exception) {
            srvErr = e.message ?: "网络错误"
            Logs.add("update", "服务端检查更新失败：$srvErr")
        }
        val direct = fetchDirectUpdate(current)
        Store.lastCheckAt = System.currentTimeMillis()

        // 直连清单只有版本确实更高时才用（或服务端那路挂了）
        if (direct != null && (srv == null || !srv.hasUpdate || compareVersion(direct.latest, srv.latest) > 0)) {
            return@withContext if (srv != null && srv.sources.isNotEmpty()) {
                // 服务端下发的加速源也带上（各家镜像不同，多几条更稳）
                direct.copy(sources = (direct.sources + srv.sources).distinct())
            } else direct
        }
        if (srv != null) return@withContext srv
        // 两路都失败：带回错误原因，界面里有本地安装包入口兜底
        UpdateInfo(
            current = current,
            latest = "",
            hasUpdate = false,
            mandatory = false,
            notes = "",
            assets = emptyList(),
            sources = emptyList(),
            warning = "",
            error = srvErr,
        )
    }

    /** 解析服务端 /update/check 返回的 JSON。 */
    private fun parseUpdateInfo(text: String): UpdateInfo {
        val o = JSONObject(text)
        val assets = mutableListOf<UpdateAsset>()
        o.optJSONArray("assets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                assets.add(
                    UpdateAsset(
                        platform = a.optString("platform"),
                        arch = a.optString("arch"),
                        name = a.optString("name"),
                        url = a.optString("url"),
                        size = a.optLong("size"),
                        sha256 = a.optString("sha256"),
                    ),
                )
            }
        }
        val sources = mutableListOf<String>()
        o.optJSONArray("sources")?.let { arr ->
            for (i in 0 until arr.length()) sources.add(arr.getString(i))
        }
        return UpdateInfo(
            current = o.optString("current"),
            latest = o.optString("latest"),
            hasUpdate = o.optBoolean("hasUpdate"),
            mandatory = o.optBoolean("mandatory"),
            notes = o.optString("notes"),
            assets = assets,
            sources = sources,
            warning = o.optString("warning"),
            error = o.optString("error"),
        )
    }

    /**
     * 并行请求各条直连源，取最先回来的有效结果。
     *
     * 某个源被墙或返回 HTML 都会很快失败，由下一个源顶上；
     * 全部失败返回 null，不影响服务端那一路的判断。
     */
    private suspend fun fetchDirectUpdate(current: String): UpdateInfo? = coroutineScope {
        val ch = Channel<UpdateInfo?>(Channel.UNLIMITED)
        feedUrls.forEach { u ->
            launch(Dispatchers.IO) {
                val r = runCatching {
                    val req = Request.Builder().url(u).header("Cache-Control", "no-cache").get().build()
                    feedHttp.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val body = resp.body?.string().orEmpty()
                        if (!body.trimStart().startsWith("{")) return@use null
                        parseFeedUpdate(current, body)
                    }
                }.getOrNull()
                ch.send(r)
            }
        }
        var found: UpdateInfo? = null
        var left = feedUrls.size
        while (left > 0) {
            val r = ch.receive()
            left -= 1
            if (r != null) {
                found = r
                break
            }
        }
        coroutineContext.cancelChildren()
        found
    }

    /** 从发布清单里抠出安卓那一项，版本比当前高才算有效。 */
    private fun parseFeedUpdate(current: String, text: String): UpdateInfo? {
        val o = JSONObject(text)
        val arr = o.optJSONArray("assets") ?: return null
        var hit: JSONObject? = null
        for (i in 0 until arr.length()) {
            val a = arr.getJSONObject(i)
            if (a.optString("platform") == "android") {
                hit = a
                break
            }
        }
        val a = hit ?: return null
        val name = a.optString("name")
        val url = a.optString("url")
        val ver = feedVerRe.find(name)?.groupValues?.get(1)
            ?: feedVerRe.find(url)?.groupValues?.get(1)
            ?: return null
        if (compareVersion(ver, current) <= 0) return null
        val asset = UpdateAsset(
            platform = "android",
            arch = a.optString("arch").ifBlank { "arm64-v8a" },
            name = name.ifBlank { "gy-music-$ver.apk" },
            url = url,
            size = a.optLong("size"),
            sha256 = a.optString("sha256"),
        )
        return UpdateInfo(
            current = current,
            latest = ver,
            hasUpdate = true,
            mandatory = false,
            notes = o.optString("notes"),
            assets = listOf(asset),
            sources = feedMirrors,
            warning = "",
            error = "",
            direct = true,
        )
    }

    /** 版本号逐段按数字比，段数不同时缺的补 0（0.10.4 与 0.10.40 不能按字符串比）。 */
    private fun compareVersion(a: String, b: String): Int {
        val pa = a.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        return 0
    }

    /** 版本更新历史。设置页用它渲染"更新内容"，失败时返回空表由本地兜底。 */
    suspend fun changelog(): List<ChangelogEntry> = withContext(Dispatchers.IO) {
        val text = request("/api/v1/system/changelog")
        val arr = JSONObject(text).optJSONArray("history") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val notes = mutableListOf<String>()
                o.optJSONArray("notes")?.let { ns ->
                    for (j in 0 until ns.length()) notes.add(ns.getString(j))
                }
                add(
                    ChangelogEntry(
                        version = o.optString("version"),
                        date = o.optString("date"),
                        title = o.optString("title"),
                        notes = notes,
                    ),
                )
            }
        }
    }

    /**
     * 流式地址。
     *
     * 正常情况下靠 PlaybackService 的拦截器带 Authorization 头；
     * 这里额外拼上 ?token= 作为兜底——有些反向代理会丢掉 Authorization，
     * 服务端对 /api/v1/stream/ 与 /api/v1/cover/ 两个路径也接受 query token。
     */
    /**
     * 封面地址。和 streamUrl 同理要带 query token——
     * Coil 走的是自己的 OkHttp，拿不到播放服务里的拦截器。
     */
    fun coverUrl(id: Long): String {
        val base = Store.server.trimEnd('/')
        val t = Store.token
        return if (t.isBlank()) "$base/api/v1/cover/$id" else "$base/api/v1/cover/$id?token=$t"
    }

    /** 在线试听走服务端代理：直链有防盗链，客户端直连会 403。 */
    /**
     * 播放页的「下载」用在网络歌上：把它提交给服务器入库。
     * 这样别的设备、网页端也能搜到这首；手机本地那份另外存。
     */
    suspend fun onlineDownloadFromTrack(t: Track): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("source", t.onlineSource)
            .put("id", t.onlineId)
            .put("title", t.title)
            .put("artist", t.artist)
            .put("album", t.album)
            .put("quality", t.onlineQuality)
            .put("qualities", JSONArray())
            .put("pref", Store.onlineQuality)
        val o = JSONObject(request("/api/v1/plugins/sqmusic/download", "POST", body))
        val q = o.optString("quality", t.onlineQuality)
        Logs.add("download", "已提交服务器入库：${t.title}（$q）")
        q
    }

    fun onlineStreamUrl(t: Track): String {
        val base = Store.server.trimEnd('/')
        // title/artist 一定要带上：榜单只给了酷我的 rid，服务端在直链失败时
        // 靠这两个字段重搜一个音源认的 id，否则榜单里的歌永远点不动。
        val q = "source=" + URLEncoder.encode(t.onlineSource, "UTF-8") +
            "&id=" + URLEncoder.encode(t.onlineId, "UTF-8") +
            "&quality=" + URLEncoder.encode(t.onlineQuality, "UTF-8") +
            "&pref=" + URLEncoder.encode(Store.onlineQuality, "UTF-8") +
            "&title=" + URLEncoder.encode(t.title, "UTF-8") +
            "&artist=" + URLEncoder.encode(t.artist, "UTF-8")
        val tok = Store.token
        return if (tok.isBlank()) "$base/api/v1/plugins/sqmusic/stream?$q"
        else "$base/api/v1/plugins/sqmusic/stream?$q&token=$tok"
    }

    /** 播放地址：本地歌走 /stream/{id}，在线歌走插件代理。 */
    fun streamUrl(t: Track): String =
        if (t.online) onlineStreamUrl(t) else streamUrl(t.id)

    /** 封面地址：在线结果带的是外部 URL，本地歌才走 /cover/{id}。 */
    fun coverOf(t: Track): String? = when {
        t.coverUrl.isNotBlank() -> t.coverUrl
        t.hasCover -> coverUrl(t.id)
        else -> null
    }

    fun streamUrl(id: Long): String {
        val base = Store.server.trimEnd('/')
        val t = Store.token
        return if (t.isBlank()) "$base/api/v1/stream/$id" else "$base/api/v1/stream/$id?token=$t"
    }
}
