package com.gymusic.app.data

import android.content.Context
import okhttp3.OkHttpClient
import org.json.JSONObject
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 手机本地的音频仓库，分两个互不干扰的部分：
 *
 *   downloads/  用户主动「下载到本地」的歌，永久保留，容量到了也不删
 *   cache/      边听边存下来的，超过上限按最近使用时间淘汰
 *
 * 为什么不合成一个目录：用户手动下的 300MB 无损，不能在缓存清理时被顺手删掉。
 * 两个目录各自算账，清理只碰 cache。
 */
object AudioStore {

    private lateinit var appCtx: Context
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    lateinit var downloadsDir: File
        private set
    lateinit var cacheDir: File
        private set

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        downloadsDir = File(appCtx.filesDir, "downloads").apply { mkdirs() }
        cacheDir = File(appCtx.filesDir, "audio_cache").apply { mkdirs() }
    }

    // ---------------------------------------------------------------- 路径

    /** 扩展名只用来让播放器认格式，取不到就按 mp3 兜底 */
    private fun extOf(t: Track): String {
        val f = t.format.lowercase().trim()
        // 在线歌没有本地格式，按音源给的码率枚举猜一个（KW_FLAC_2000 / QQ_MP3_320）。
        // 猜错也不影响播放，ExoPlayer 是按内容嗅探的，扩展名只影响可读性。
        val src = if (f.isBlank() || f == "在线") t.onlineQuality.lowercase() else f
        return when {
            src.isBlank() -> "mp3"
            src.contains("flac") -> "flac"
            src.contains("m4a") || src.contains("mp4") || src.contains("aac") -> "m4a"
            src.contains("ogg") -> "ogg"
            src.contains("wav") -> "wav"
            src.contains("ape") -> "ape"
            else -> "mp3"
        }
    }

    private fun nameOf(t: Track) = "${t.id}.${extOf(t)}"

    fun downloadedFile(t: Track): File? =
        File(downloadsDir, nameOf(t)).takeIf { it.isFile && it.length() > 0 }

    fun cachedFile(t: Track): File? =
        File(cacheDir, nameOf(t)).takeIf { it.isFile && it.length() > 0 }

    /** 播放用的本地文件：主动下载优先，其次缓存。都没有返回 null。 */
    fun localFile(t: Track): File? = downloadedFile(t) ?: cachedFile(t)

    /**
     * 文件头像不像音频。
     *
     * 只判 length > 0 是不够的：下载被网关拦成 HTML、或者服务端返回一段错误 JSON，
     * 文件同样非空，会被当成「已下载」，点播放却一声不响。
     * 这里读前 12 字节认魔数，认不出就当坏文件，交给调用方回落到在线播放。
     */
    fun isPlayable(f: File): Boolean {
        if (!f.isFile || f.length() < 512) return false
        return runCatching {
            val head = ByteArray(12)
            f.inputStream().use { it.read(head) }
            fun at(i: Int) = head[i].toInt() and 0xFF
            when {
                // ID3（带标签的 mp3）
                at(0) == 0x49 && at(1) == 0x44 && at(2) == 0x33 -> true
                // fLaC
                at(0) == 0x66 && at(1) == 0x4C && at(2) == 0x61 && at(3) == 0x43 -> true
                // OggS
                at(0) == 0x4F && at(1) == 0x67 && at(2) == 0x67 && at(3) == 0x53 -> true
                // m4a / mp4：前 4 字节是长度，紧跟 ftyp
                at(4) == 0x66 && at(5) == 0x74 && at(6) == 0x79 && at(7) == 0x70 -> true
                // RIFF（wav）
                at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 -> true
                // MAC （ape）
                at(0) == 0x4D && at(1) == 0x41 && at(2) == 0x43 && at(3) == 0x20 -> true
                // 裸 mp3 帧同步
                at(0) == 0xFF && (at(1) and 0xE0) == 0xE0 -> true
                else -> false
            }
        }.getOrDefault(false)
    }

    fun isDownloaded(t: Track): Boolean = downloadedFile(t) != null
    fun isCached(t: Track): Boolean = cachedFile(t) != null

    // ---------------------------------------------------------------- 容量

    fun dirSize(d: File): Long {
        if (!d.isDirectory) return 0L
        var sum = 0L
        d.listFiles()?.forEach { f ->
            if (f.isFile) sum += f.length() else sum += dirSize(f)
        }
        return sum
    }

    fun cacheBytes(): Long = dirSize(cacheDir)
    fun downloadBytes(): Long = dirSize(downloadsDir)

    // 文件名是 {id}.{ext}，索引文件不能算进歌曲数
    private fun isAudio(f: File): Boolean = f.isFile && f.name != INDEX && f.length() > 0

    fun downloadCount(): Int = downloadsDir.listFiles()?.count { isAudio(it) } ?: 0

    // ---------------------------------------------------------------- 元数据索引

    /**
     * 下载目录里只有音频文件本身，没有标题歌手。设置页要列出"我下过哪些歌"，
     * 就得有个 id -> 元数据的索引；只存一份 JSON，几十 KB，比给每个文件写标签可靠。
     */
    private const val INDEX = "_index.json"

    data class LocalSong(
        val track: Track,
        val file: File,
        val size: Long,
        /** true 表示来自 cache 目录（边听边存的），false 是用户主动下载的 */
        val cached: Boolean = false,
    )

    private fun indexFile() = File(downloadsDir, INDEX)

    private fun readIndex(): MutableMap<String, JSONObject> {
        val f = indexFile()
        if (!f.isFile) return mutableMapOf()
        return runCatching {
            val o = JSONObject(f.readText())
            val m = mutableMapOf<String, JSONObject>()
            o.keys().forEach { k -> o.optJSONObject(k)?.let { m[k] = it } }
            m
        }.getOrDefault(mutableMapOf())
    }

    private fun writeIndex(m: Map<String, JSONObject>) {
        runCatching {
            val o = JSONObject()
            m.forEach { (k, v) -> o.put(k, v) }
            indexFile().writeText(o.toString())
        }
    }

    /**
     * 下载/缓存成功时记一笔，之后本地歌曲列表才有名字可显示。
     * 在线歌额外记住来源：缓存被清掉之后还得能回线上接着放。
     */
    private fun rememberMeta(t: Track) {
        synchronized(this) {
            val m = readIndex()
            m[t.id.toString()] = JSONObject()
                .put("title", t.title)
                .put("artist", t.artist)
                .put("album", t.album)
                .put("format", t.format)
                .put("durationMs", t.durationMs)
                .put("onlineSource", t.onlineSource)
                .put("onlineId", t.onlineId)
                .put("onlineQuality", t.onlineQuality)
                .put("coverUrl", t.coverUrl)
            writeIndex(m)
        }
    }

    private fun trackOf(f: File, idx: Map<String, JSONObject>): Track? {
        val id = f.name.substringBefore('.').toLongOrNull() ?: return null
        val meta = idx[id.toString()]
        return Track(
            id = id,
            title = meta?.optString("title")?.ifBlank { null } ?: f.name.substringBefore('.'),
            artist = meta?.optString("artist").orEmpty(),
            album = meta?.optString("album").orEmpty(),
            format = meta?.optString("format").orEmpty(),
            durationMs = meta?.optInt("durationMs") ?: 0,
            hasCover = true,
            onlineSource = meta?.optString("onlineSource").orEmpty(),
            onlineId = meta?.optString("onlineId").orEmpty(),
            onlineQuality = meta?.optString("onlineQuality").orEmpty(),
            coverUrl = meta?.optString("coverUrl").orEmpty(),
        )
    }

    /**
     * 本地能离线播的全部歌曲：下载的 + 边听边存的。
     *
     * 两个目录合并成一份列表，同一个 id 只留一条（下载优先，它不会被清理）。
     * 之前只扫 downloads，在线歌听了一整张榜，「我的下载」里却看不见。
     */
    fun localSongs(): List<LocalSong> {
        val idx = readIndex()
        val out = mutableListOf<LocalSong>()
        val seen = mutableSetOf<Long>()

        fun scan(dir: File, cached: Boolean) {
            dir.listFiles()?.forEach { f ->
                if (!isAudio(f)) return@forEach
                // 坏文件不进列表，顺手清掉：留着只会让人以为已经下好了
                if (!isPlayable(f)) {
                    f.delete()
                    return@forEach
                }
                val t = trackOf(f, idx) ?: return@forEach
                if (!seen.add(t.id)) return@forEach
                out.add(LocalSong(t, f, f.length(), cached))
            }
        }
        scan(downloadsDir, false)
        scan(cacheDir, true)
        return out.sortedBy { it.track.title }
    }

    fun deleteFile(f: File): Boolean = f.delete()

    /** 上限（字节）。0 表示不缓存。 */
    fun cacheLimitBytes(): Long = Store.cacheLimitMb * 1024L * 1024L

    /**
     * 按最近访问时间淘汰，直到降到上限的 85%。
     *
     * 留 15% 余量：不然每次写入都会触发一轮淘汰，频繁删文件又频繁写，
     * 播放时的 IO 抖动很明显。只动 cache 目录，下载目录一个字节都不碰。
     */
    fun trimCache() {
        val limit = cacheLimitBytes()
        if (limit <= 0) {
            cacheDir.listFiles()?.forEach { it.delete() }
            return
        }
        var total = cacheBytes()
        if (total <= limit) return
        val target = (limit * 0.85).toLong()
        val files = cacheDir.listFiles()?.filter { it.isFile } ?: return
        // 最久没碰过的先删
        files.sortedBy { it.lastModified() }.forEach { f ->
            if (total <= target) return
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    // ---------------------------------------------------------------- 写入

    private fun tmpFor(dir: File, t: Track) = File(dir, nameOf(t) + ".part")

    /**
     * 把整首拉下来存到指定目录。
     *
     * 先写 .part 再改名：中途断网/杀进程会留下半截文件，直接当成品会在
     * 下次播放时得到一段"放到一半就停"的音频，比没有更糟。
     */
    private fun fetch(url: String, dir: File, t: Track): File {
        val tmp = tmpFor(dir, t)
        if (tmp.exists()) tmp.delete()
        val req = Request.Builder().url(url).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("下载失败 HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("下载失败：响应为空")
            tmp.outputStream().use { out -> body.byteStream().copyTo(out) }
        }
        if (tmp.length() <= 0) {
            tmp.delete()
            throw IOException("下载失败：文件为空")
        }
        val dst = File(dir, nameOf(t))
        if (dst.exists()) dst.delete()
        if (!tmp.renameTo(dst)) {
            tmp.copyTo(dst, overwrite = true)
            tmp.delete()
        }
        dst.setLastModified(System.currentTimeMillis())
        return dst
    }

    // 下载与缓存各用一把锁：缓存正在拉一首 30MB 无损时，
    // 用户点「下载」不该被堵在那里干等。
    private val dlLock = Any()
    private val cacheLock = Any()

    // 同一时间只跑一个缓存任务。用户连着切歌时，排队下载只会把带宽占满，
    // 反而让当前这首卡顿——宁可漏存几首，也不要影响正在听的。
    private val caching = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 用户主动下载。落 downloads 目录，永久保留。 */
    fun download(url: String, t: Track): File = synchronized(dlLock) {
        val f = fetch(url, downloadsDir, t)
        rememberMeta(t)
        Logs.add("download", "已下载到本地：${t.title} ${f.length() / 1024}KB")
        f
    }

    /**
     * 边听边存。已经在缓存里、或者用户已下载过，都不再重复拉。
     * 上限设为 0（用户关掉缓存）时直接跳过。
     */
    fun cache(url: String, t: Track) {
        if (cacheLimitBytes() <= 0) return
        if (cachedFile(t) != null || downloadedFile(t) != null) return
        // 已经有一首在存了，这首跳过——不排队，避免越积越多
        if (!caching.compareAndSet(false, true)) return
        try {
            synchronized(cacheLock) {
                runCatching {
                    // 缓存失败不该影响播放，静默记一行日志即可
                    val f = fetch(url, cacheDir, t)
                    // 元数据也要记：离线时"我的下载与缓存"里靠它显示歌名，
                    // 不记的话缓存文件会以 id 当标题出现在列表里。
                    rememberMeta(t)
                    Logs.add("cache", "已缓存：${t.title} ${f.length() / 1024}KB")
                    trimCache()
                }.onFailure { Logs.add("cache", "缓存失败：${t.title} ${it.message}") }
            }
        } finally {
            caching.set(false)
        }
    }

    /** 播放时碰一下文件时间，让 LRU 认得出"这首最近还在听" */
    fun touch(t: Track) {
        cachedFile(t)?.setLastModified(System.currentTimeMillis())
    }

    fun deleteDownload(t: Track): Boolean = downloadedFile(t)?.delete() ?: false

    fun clearCache(): Int {
        var n = 0
        cacheDir.listFiles()?.forEach { if (it.delete()) n++ }
        return n
    }

    fun clearDownloads(): Int {
        var n = 0
        // 索引文件不是歌曲，留着：缓存目录里的歌名还靠它显示
        downloadsDir.listFiles()?.forEach {
            if (it.name != INDEX && it.delete()) n++
        }
        return n
    }

    fun fmtSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024L * 1024 -> "%.0f MB".format(bytes / 1024.0 / 1024)
        bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}
