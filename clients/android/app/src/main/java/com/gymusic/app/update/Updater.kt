package com.gymusic.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 更新下载器。
 *
 * 为什么不用 DownloadManager：它单连接、不能指定多个源、也无法竞速。
 * 这里把文件切 6 段并发拉，实测比单连接快约 4 倍（CDN 普遍单连接限速）。
 *
 * 0.10.20 起的两个改动，都是「下不动」的直接原因：
 *   1. 探测超时从 2.5s 提到 6s。国内连 GitHub 加速源经常 3~5s 才回首个字节，
 *      原来一律判死，最后退回 GitHub 直链，等于必然卡在 0%。
 *   2. 探测失败不再回退「最后一个源」（直链），而是按原顺序逐个试；
 *      某个源下到一半断了，自动换下一个，进度清零重来而不是整个失败。
 *   3. 进度按 64KB 实时回调。原来要等一整个分片（1.7MB）读完才 +12%，
 *      弱网下会长时间停在 0%，看起来就像卡死。
 */
object Updater {

    private const val CONCURRENCY = 6
    private const val CHUNK = 64 * 1024

    // 服务端自家地址需要带 token（老版本服务端下载接口仍要求鉴权）；
    // 加速源 / GitHub 是公开资源，绝不能把 token 发过去。
    // 由调用方在发起更新前用当前账号令牌设置，仅对 ownBase 前缀的请求附带。
    @Volatile
    private var ownBase: String = ""
    @Volatile
    private var token: String = ""

    fun configure(ownBase: String, token: String) {
        this.ownBase = ownBase.trimEnd('/')
        this.token = token
    }

    private fun Request.Builder.maybeAuth(url: String): Request.Builder {
        if (token.isNotBlank() && ownBase.isNotBlank() && url.startsWith(ownBase)) {
            this.header("Authorization", "Bearer $token")
        }
        return this
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * 给候选地址排序：能通的排前面，按首包耗时从快到慢。
     * 全都不通就按原顺序返回，交给下载阶段去试（探测失败不代表下载一定失败，
     * 有些代理不支持只请求 1 字节的 Range）。
     */
    suspend fun ranked(urls: List<String>): List<String> = coroutineScope {
        val distinct = urls.distinct()
        val probed = distinct.map { u ->
            async(Dispatchers.IO) {
                val t0 = System.currentTimeMillis()
                val ok = try {
                    val client = http.newBuilder()
                        .callTimeout(6, TimeUnit.SECONDS)
                        .build()
                    client.newCall(
                        Request.Builder().url(u).header("Range", "bytes=0-0").maybeAuth(u).build(),
                    ).execute().use { r ->
                        // 206 分片；200 也说明能连通（只是不支持 Range）；416 说明 Range 超范围，同样活着
                        r.code == 206 || r.code == 200 || r.code == 416
                    }
                } catch (e: Exception) {
                    false
                }
                if (ok) u to (System.currentTimeMillis() - t0) else null
            }
        }.mapNotNull { it.await() }
        if (probed.isEmpty()) distinct else probed.sortedBy { it.second }.map { it.first }
    }

    /**
     * 依次从候选源下载，谁先成谁算数。
     * 每个源都会从零开始，所以失败过的源不会留下半包污染下一个源。
     */
    suspend fun download(
        ctx: Context,
        urls: List<String>,
        size: Long,
        sha256: String,
        onProgress: (Int) -> Unit = {},
        onNote: (String) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        var last: Exception? = null
        urls.distinct().forEachIndexed { i, u ->
            try {
                if (urls.size > 1) onNote("线路 ${i + 1}/${urls.size} 下载中…")
                return@withContext downloadOne(ctx, u, size, sha256, onProgress)
            } catch (e: Exception) {
                last = e
                onProgress(0)
            }
        }
        throw last ?: IllegalStateException("没有可用的下载线路")
    }

    private suspend fun downloadOne(
        ctx: Context,
        url: String,
        size: Long,
        sha256: String,
        onProgress: (Int) -> Unit,
    ): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "gy-music.apk")
        if (out.exists()) out.delete()

        val rangeOk = supportsRange(url)

        if (!rangeOk || size <= 0) {
            // 不支持分片（或不知道总长）：单连接流式，边读边报进度
            http.newCall(Request.Builder().url(url).maybeAuth(url).build()).execute().use { r ->
                if (!r.isSuccessful) throw RuntimeException("HTTP ${r.code}")
                val total = size.takeIf { it > 0 } ?: (r.body?.contentLength() ?: -1L)
                val done = AtomicLong(0)
                r.body?.byteStream()?.use { ins ->
                    out.outputStream().use { os ->
                        val buf = ByteArray(CHUNK)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            os.write(buf, 0, n)
                            val now = done.addAndGet(n.toLong())
                            if (total > 0) {
                                onProgress(((now * 100) / total).toInt().coerceIn(0, 99))
                            }
                        }
                    }
                }
            }
        } else {
            RandomAccessFile(out, "rw").use { raf ->
                raf.setLength(size)
                val done = AtomicLong(0)
                val chunk = (size + CONCURRENCY - 1) / CONCURRENCY

                coroutineScope {
                    (0 until CONCURRENCY).map { i ->
                        async(Dispatchers.IO) {
                            val start = i * chunk
                            val end = minOf(start + chunk - 1, size - 1)
                            if (start > end) return@async
                            fetchRange(url, raf, start, end, done, size, onProgress)
                        }
                    }.forEach { it.await() }
                }
            }
        }

        onProgress(100)
        if (out.length() <= 0) {
            out.delete()
            throw IllegalStateException("下载到的文件是空的")
        }
        if (sha256.isNotBlank()) {
            val got = sha256Of(out)
            if (!got.equals(sha256, ignoreCase = true)) {
                out.delete()
                throw IllegalStateException("安装包校验失败，已丢弃（校验和 $got）")
            }
        }
        return out
    }

    /** 探一次这个地址吃不吃 Range。多数 CDN 吃，个别代理会把 Range 丢掉返回整包。 */
    private fun supportsRange(url: String): Boolean = try {
        http.newCall(
            Request.Builder().url(url).header("Range", "bytes=0-0").maybeAuth(url).build(),
        ).execute().use { it.code == 206 }
    } catch (e: Exception) {
        false
    }

    /** 拉一个分片，边收边写，每 64KB 报一次总进度。 */
    private fun fetchRange(
        url: String,
        raf: RandomAccessFile,
        start: Long,
        end: Long,
        done: AtomicLong,
        total: Long,
        onProgress: (Int) -> Unit,
        retries: Int = 2,
    ) {
        var last: Exception? = null
        for (attempt in 0..retries) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Range", "bytes=$start-$end")
                    .maybeAuth(url)
                    .build()
                http.newCall(req).execute().use { r ->
                    if (r.code != 206 && r.code != 200) throw RuntimeException("HTTP ${r.code}")
                    val body = r.body ?: throw RuntimeException("空响应")
                    val buf = ByteArray(CHUNK)
                    var pos = start
                    var got = 0L
                    val want = end - start + 1
                    body.byteStream().use { ins ->
                        while (got < want) {
                            val n = ins.read(buf, 0, minOf(CHUNK.toLong(), want - got).toInt())
                            if (n <= 0) break
                            synchronized(raf) {
                                raf.seek(pos)
                                raf.write(buf, 0, n)
                            }
                            pos += n
                            got += n
                            onProgress(((done.addAndGet(n.toLong()) * 100) / total).toInt().coerceIn(0, 99))
                        }
                    }
                    // 半截就断了：这次的字节已经算进 done，退回去再补一遍会把进度算重
                    if (got < want) throw RuntimeException("分片中断（$got/$want）")
                    return
                }
            } catch (e: Exception) {
                last = e
                Thread.sleep(400L * (attempt + 1))
            }
        }
        throw last ?: RuntimeException("下载失败")
    }

    fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 拉起系统安装器。API 26+ 需要 REQUEST_INSTALL_PACKAGES 权限。 */
    fun install(ctx: Context, apk: File) {
        val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
    }
}
