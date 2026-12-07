package com.gymusic.app.data

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val format: String,
    val durationMs: Int,
    val trackNo: Int = 0,
    val year: Int = 0,
    /** 服务端扫描时从音频文件里提取到内嵌封面 */
    val hasCover: Boolean = false,
) {
    /** 列表右侧显示的时长。解析不出时长时返回空串，不显示 "--:--" 这种噪音。 */
    val durationLabel: String
        get() {
            if (durationMs <= 0) return ""
            val total = durationMs / 1000
            return "%d:%02d".format(total / 60, total % 60)
        }
}

data class UpdateAsset(
    val platform: String,
    val arch: String,
    val name: String,
    val url: String,
    val size: Long,
    val sha256: String,
)

data class UpdateInfo(
    val current: String,
    val latest: String,
    val hasUpdate: Boolean,
    val mandatory: Boolean,
    val notes: String,
    val assets: List<UpdateAsset>,
    val sources: List<String>,
    val error: String,
)

/** 一条版本更新说明，来自服务端 changelog.json。 */
data class ChangelogEntry(
    val version: String,
    val date: String,
    val title: String,
    val notes: List<String>,
)


/** 一行歌词。timeMs 为 -1 表示没有时间轴（纯文本歌词）。 */
data class LyricLine(val timeMs: Int, val text: String)

/** 服务端日志条目。 */
data class ServerLog(val time: String, val level: String, val msg: String)

/** 歌单。服务端只回聚合计数，曲目列表按需再取。 */
data class Playlist(
    val id: Long,
    val name: String,
    val trackCount: Int,
    val durationMs: Long,
    val coverTrackId: Long = 0,
)

/** 插件（在线音源）的一个来源，enabled 表示是否参与搜索。 */
data class PluginSource(val id: String, val label: String, val enabled: Boolean)

/** 插件配置。密码服务端不回传，这里也不需要。 */
data class PluginInfo(
    val id: String,
    val name: String,
    val baseUrl: String,
    val enabled: Boolean,
    val sources: List<PluginSource>,
    val lastTestOk: Boolean,
    val lastError: String,
) {
    val configured: Boolean get() = baseUrl.isNotBlank()
}
