package com.gymusic.app.data

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * 客户端本地日志。
 *
 * 手机上没有控制台，用户遇到"点了没反应"时只能靠截图描述。
 * 这里把关键动作（选路、登录、加载、播放错误）留在内存里，
 * 出问题时打开日志页直接复制出来，比来回猜快得多。
 *
 * 只保留最近 300 条：内存日志的意义是"刚刚发生了什么"，
 * 写文件反而要处理权限和清理，不值得。
 */
object Logs {

    private const val MAX = 300
    private val buf = ArrayDeque<String>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun add(tag: String, msg: String) {
        val line = "${timeFmt.format(Date())} [$tag] $msg"
        synchronized(buf) {
            buf.addLast(line)
            while (buf.size > MAX) buf.removeFirst()
        }
    }

    fun snapshot(): List<String> = synchronized(buf) { buf.toList() }

    fun text(): String = snapshot().joinToString("\n")

    fun clear() = synchronized(buf) { buf.clear() }
}
