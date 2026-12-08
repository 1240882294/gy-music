package com.gymusic.app

import android.app.Application
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import com.gymusic.app.data.AudioStore
import com.gymusic.app.data.Logs
import com.gymusic.app.data.OfflineCache
import com.gymusic.app.data.Store
import okhttp3.OkHttpClient
import java.io.File

class GYApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        AudioStore.init(this)
        // 离线快照与封面缓存放 filesDir，和音频缓存彻底分开
        OfflineCache.init(this)
        // 显式安装单例，不依赖 AsyncImage 自己去查 Application 是不是 factory：
        // 这条链路一旦没走通，封面就会落回 cacheDir，断网后全变灰块。
        Coil.setImageLoader(newImageLoader())
        installCrashLog()
    }

    /**
     * 封面磁盘缓存指到 offline/images。
     *
     * Coil 默认放 cacheDir/image_cache —— 那是「可被系统随时清掉」的目录，
     * 手机存储紧张时一清，断网打开首页所有封面全变灰块。放到 filesDir 之后：
     *   - 我们自己的「清空音频缓存」不会碰它
     *   - 系统回收缓存目录也不会带走它
     * respectCacheHeaders(false)：封面是外链，很多源带 no-cache 头，
     * 不忽略的话每张图都要回源，离线时必然加载失败。
     */
    override fun newImageLoader(): ImageLoader {
        // 封面都是各家音源的 CDN 直链，多数带防盗链：没有 Referer / UA
        // 会直接 403，界面上就只剩「首字 + 渐变」的占位块。
        // 榜单页此前偶尔能出图是因为那张恰好缓存过，播放页换个大尺寸重新取就空了。
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host.lowercase()
                val referer = when {
                    host.contains("kuwo") || host.contains("kwcdn") -> "https://www.kuwo.cn/"
                    host.contains("qq.com") || host.contains("gtimg") || host.contains("y.qq") -> "https://y.qq.com/"
                    host.contains("kugou") || host.contains("kgimg") || host.contains("kglink") -> "https://www.kugou.com/"
                    host.contains("126.net") || host.contains("163.com") -> "https://music.163.com/"
                    host.contains("migu") -> "https://music.migu.cn/"
                    else -> ""
                }
                val b = req.newBuilder()
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                            "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36",
                    )
                if (referer.isNotEmpty() && req.header("Referer") == null) b.header("Referer", referer)
                chain.proceed(b.build())
            }
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .diskCache {
                DiskCache.Builder()
                    .directory(File(filesDir, "offline/images"))
                    .maxSizeBytes(256L * 1024 * 1024)
                    .build()
            }
            .respectCacheHeaders(false)
            .build()
    }

    /**
     * 崩溃落盘。
     *
     * 手机上闪退时用户只看到 App 没了，什么原因都拿不到。这里把堆栈写进
     * files/crash.log，下次打开在「我的 → 运行日志」里能直接看到，
     * 不用连电脑抓 logcat。
     */
    private fun installCrashLog() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val f = File(filesDir, "crash.log")
                val body = buildString {
                    append("时间：").append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())).append('\n')
                    append("线程：").append(thread.name).append('\n')
                    append(android.util.Log.getStackTraceString(e)).append("\n\n")
                }
                f.appendText(body)
                // 只留最近 200KB，避免无限长大
                if (f.length() > 200 * 1024) {
                    val keep = f.readText().takeLast(120 * 1024)
                    f.writeText(keep)
                }
                Logs.add("crash", "${e.javaClass.simpleName}: ${e.message ?: ""}")
            }
            prev?.uncaughtException(thread, e)
        }
    }
}
