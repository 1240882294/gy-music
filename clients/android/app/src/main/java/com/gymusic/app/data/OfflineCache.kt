package com.gymusic.app.data

import android.content.Context
import java.io.File

/**
 * 离线内容缓存 —— 和音频缓存严格分开的两套东西。
 *
 * 目录都放在 filesDir 下（不是 cacheDir）：
 *
 *   offline/api/     接口快照：曲库、收藏、历史、每日推荐、榜单、猜你想听、歌单
 *   offline/images/  封面图（Coil 的磁盘缓存指到这里）
 *
 * 为什么要分开：
 *   - 用户点「清空音频缓存」只该腾出空间，不该把榜单、曲库、封面一起删掉，
 *     否则一断网首页立刻变白，等于把离线能力亲手关了。
 *   - 系统在存储紧张时会回收 cacheDir，filesDir 不会被自动清。
 *
 * 写入用 .tmp + rename：写一半被杀进程，下次读到的仍是上一份完整快照，
 * 不会因为一个截断的 JSON 让整个首页解析失败。
 */
object OfflineCache {

    private lateinit var apiDir: File

    /** 封面缓存目录，GYApp 里的 ImageLoader 指到这里。 */
    lateinit var imageDir: File
        private set

    fun init(ctx: Context) {
        val root = File(ctx.applicationContext.filesDir, "offline")
        apiDir = File(root, "api").apply { mkdirs() }
        imageDir = File(root, "images").apply { mkdirs() }
    }

    private fun fileOf(key: String): File? =
        if (::apiDir.isInitialized) File(apiDir, "$key.json") else null

    fun put(key: String, text: String) {
        val dst = fileOf(key) ?: return
        runCatching {
            val tmp = File(apiDir, "$key.tmp")
            tmp.writeText(text)
            if (dst.exists()) dst.delete()
            if (!tmp.renameTo(dst)) {
                tmp.copyTo(dst, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun get(key: String): String? {
        val f = fileOf(key) ?: return null
        if (!f.isFile || f.length() <= 0) return null
        return runCatching { f.readText() }.getOrNull()
    }

    /** 快照写入时间，用来告诉用户「离线数据是几点的」。 */
    fun savedAt(key: String): Long {
        val f = fileOf(key) ?: return 0L
        return if (f.isFile) f.lastModified() else 0L
    }

    fun apiBytes(): Long = dirSize(apiDir)

    fun imageBytes(): Long = dirSize(imageDir)

    /** 离线数据总大小：界面快照 + 封面。 */
    fun bytes(): Long = apiBytes() + imageBytes()

    fun count(): Int = apiDir.listFiles()?.count { it.isFile && it.name.endsWith(".json") } ?: 0

    /**
     * 某个前缀下已有的快照名（去掉前缀与 .json）。
     *
     * 调用方用账号前缀筛出自己的那份：`names("admin__")` 返回 tracks、rank_kw:16…
     * 清理缓存时要保留这里列出的所有内容。
     */
    fun names(prefix: String): List<String> {
        if (!::apiDir.isInitialized) return emptyList()
        return apiDir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(prefix) && it.name.endsWith(".json") }
            ?.map { it.name.removePrefix(prefix).removeSuffix(".json") }
            .orEmpty()
    }

    /**
     * 换账号时整体丢弃。
     *
     * 这不是「清理缓存」：A 的曲库/收藏快照留在盘上，B 登录后断网会看到 A 的数据。
     * 只在登出/切换服务器时调用。
     */
    fun reset() {
        runCatching {
            apiDir.listFiles()?.forEach { it.delete() }
            imageDir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun dirSize(d: File): Long {
        if (!d.isDirectory) return 0L
        var sum = 0L
        d.listFiles()?.forEach { f ->
            sum += if (f.isFile) f.length() else dirSize(f)
        }
        return sum
    }

    fun fmtSize(bytes: Long): String = AudioStore.fmtSize(bytes)
}
