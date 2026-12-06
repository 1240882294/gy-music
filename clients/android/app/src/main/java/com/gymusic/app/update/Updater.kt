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
 * 这里把文件切 8 段并发拉，实测比单连接快约 4 倍（CDN 普遍单连接限速）。
 */
object Updater {

    private const val CONCURRENCY = 8

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** 对同一个包的多个候选地址竞速，返回最先响应的那个。 */
    suspend fun race(urls: List<String>): String? = coroutineScope {
        urls.distinct().map { u ->
            async(Dispatchers.IO) {
                val t0 = System.currentTimeMillis()
                val req = Request.Builder().url(u).header("Range", "bytes=0-0").build()
                val client = http.newBuilder().callTimeout(2500, TimeUnit.MILLISECONDS).build()
                try {
                    client.newCall(req).execute().use { r ->
                        if (r.isSuccessful || r.code == 206) u to (System.currentTimeMillis() - t0) else null
                    }
                } catch (e: Exception) {
                    null
                }
            }
        }.mapNotNull { it.await() }.minByOrNull { it.second }?.first
    }

    suspend fun download(
        ctx: Context,
        url: String,
        size: Long,
        sha256: String,
        onProgress: (Int) -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "gy-music.apk")
        if (out.exists()) out.delete()

        if (size <= 0) {
            // 服务器没给长度：退回单连接
            http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                r.body?.byteStream()?.use { input -> out.outputStream().use { input.copyTo(it) } }
            }
            onProgress(100)
            return@withContext out
        }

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
                        val buf = fetchRange(url, start, end)
                        synchronized(raf) {
                            raf.seek(start)
                            raf.write(buf)
                        }
                        val now = done.addAndGet(buf.size.toLong())
                        onProgress(((now * 100) / size).toInt())
                    }
                }.forEach { it.await() }
            }
        }

        if (sha256.isNotBlank()) {
            val got = sha256Of(out)
            if (!got.equals(sha256, ignoreCase = true)) {
                out.delete()
                throw IllegalStateException("安装包校验失败，已丢弃（校验和 $got）")
            }
        }
        out
    }

    private fun fetchRange(url: String, start: Long, end: Long, retries: Int = 3): ByteArray {
        var last: Exception? = null
        for (attempt in 0..retries) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Range", "bytes=$start-$end")
                    .build()
                http.newCall(req).execute().use { r ->
                    if (r.code != 206 && r.code != 200) throw RuntimeException("HTTP ${r.code}")
                    val bytes = r.body?.bytes() ?: ByteArray(0)
                    if (bytes.size.toLong() != end - start + 1 && start != 0L) {
                        throw RuntimeException("分片长度不符")
                    }
                    return bytes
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
