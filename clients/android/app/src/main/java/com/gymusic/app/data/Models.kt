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
    /**
     * 在线试听用的三个字段。为空的才是本地曲库里的歌。
     * 留存 id 而不是直链：直链有时效，每次播放都由服务端现取。
     */
    val onlineSource: String = "",
    val onlineId: String = "",
    val onlineQuality: String = "",
    /** 在线结果的封面是外部 URL，本地歌仍然是 /cover/{id} */
    val coverUrl: String = "",
) {
    val online: Boolean get() = onlineId.isNotBlank()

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
    /** 降级提示：版本号可用，但清单来自内置兜底而非外网 */
    val warning: String,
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

/**
 * 一次取词的结果。
 *
 * hint 是服务端在取不到词时给的原因（音源没词 / 接口报错），
 * 直接显示在空歌词区域，比统一说一句"没有歌词"有用得多。
 */
data class LyricBundle(val lines: List<LyricLine>, val hint: String = "")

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

/** 在线搜索到的一首歌，来自插件中心（SQMusic）。 */
data class OnlineSong(
    val id: String,
    val source: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Int,
    val cover: String,
    val qualities: List<String>,
    val quality: String,
    /** 服务器曲库里已经有这首，搜索页直接显示「已下载」 */
    val owned: Boolean = false,
    val localId: Long = 0L,
) {
    val durationLabel: String
        get() {
            if (durationMs <= 0) return ""
            val total = durationMs / 1000
            return "%d:%02d".format(total / 60, total % 60)
        }

    /** 包成播放器能吃的 Track。id 取负数，避免和本地曲库撞号。 */
    fun toTrack(): Track = Track(
        id = -(kotlin.math.abs("$source:$id".hashCode().toLong()) % 1_000_000_000L) - 1L,
        title = title,
        artist = artist,
        album = album,
        format = "在线",
        durationMs = durationMs,
        hasCover = cover.isNotBlank(),
        onlineSource = source,
        onlineId = id,
        onlineQuality = quality,
        coverUrl = cover,
    )

    /** 码率枚举名太技术了，界面上给个人话：FLAC 2000kbps -> FLAC */
    val qualityLabel: String
        get() = when {
            quality.contains("FLAC", true) -> "FLAC"
            quality.contains("APE", true) -> "APE"
            quality.contains("MP3", true) -> "MP3"
            quality.contains("M4A", true) -> "M4A"
            quality.isBlank() -> ""
            else -> quality
        }
}

/** SQMusic 的下载任务，服务端已经收敛过字段。 */
data class DownloadTask(
    val id: Int,
    val title: String,
    val artist: String,
    val quality: String,
    val status: String,
    val statusText: String,
    val ok: Boolean,
    val failed: Boolean,
    val message: String,
    val file: String,
)

/** 服务器磁盘上某个挂载目录的曲目统计。 */
data class DiskRoot(
    val path: String,
    val files: Int,
    val bytes: Long,
    val inDb: Int,
)

/** 整个音乐目录的统计：磁盘上有多少、库里多少、差多少。 */
data class DiskReport(
    val root: String,
    val files: Int,
    val bytes: Long,
    val inDb: Int,
    val missing: Int,
    val roots: List<DiskRoot>,
)

/** 榜单条目：id 用于切换，name 是展示名。 */
data class RankBoard(val id: String, val name: String)

/** 一次榜单请求的结果。pub 是榜单更新日期。 */
data class RankData(
    val name: String,
    val pub: String,
    val items: List<OnlineSong>,
    val bangs: List<RankBoard>,
)
