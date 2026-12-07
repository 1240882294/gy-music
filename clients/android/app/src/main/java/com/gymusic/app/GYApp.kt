package com.gymusic.app

import android.app.Application
import com.gymusic.app.data.AudioStore
import com.gymusic.app.data.Logs
import com.gymusic.app.data.Store
import java.io.File

class GYApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        AudioStore.init(this)
        installCrashLog()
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
