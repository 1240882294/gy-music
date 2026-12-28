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

    /** 稳定 key：在线歌用 source:id，本地歌用数字 id。与鸿蒙 plKey 一致。 */
    val key: String
        get() = if (online) "on:$onlineSource:$onlineId" else "lo:$id"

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
    /** true = 版本来自直连发布清单（服务端没跟上），下载时跳过服务端代理 */
    val direct: Boolean = false,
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
    /** 非空表示从外部平台导入：qq / kg / kw / wy */
    val origin: String = "",
    val cover: String = "",
    val onlineCount: Int = 0,
)

/** 歌单里的一条在线曲目，与服务端 playlist_online_items 对齐。 */
data class PlaylistOnlineItem(
    val source: String,
    val songId: String,
    val title: String,
    val artist: String,
    val album: String,
    val cover: String,
    val durationMs: Long,
    val quality: String,
) {
    /** id 规则与 OnlineSong.toTrack 一致：负哈希，避免和本地曲库撞号。 */
    fun toTrack(): Track = Track(
        id = -(kotlin.math.abs("$source:$songId".hashCode().toLong()) % 1_000_000_000L) - 1L,
        title = title,
        artist = artist,
        album = album,
        format = "在线",
        durationMs = durationMs.toInt(),
        hasCover = cover.isNotBlank(),
        onlineSource = source,
        onlineId = songId,
        onlineQuality = quality,
        coverUrl = cover,
    )
}

data class PlaylistDetail(
    val playlist: Playlist,
    val items: List<Track>,
    val onlineItems: List<PlaylistOnlineItem>,
)

/** 外部歌单解析结果（预览用） */
data class ExtPlaylistInfo(
    val platform: String,
    val platformName: String,
    val name: String,
    val count: Int,
    val warning: String = "",
)

/** 当前账号对本地曲库的可见性。管理员恒为 true。 */
data class LibraryAccess(
    val allowUserLibrary: Boolean,
    val isAdmin: Boolean,
    val canReadLibrary: Boolean,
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

/**
 * 「猜你想听」的一条。
 *
 * 服务端把本地曲库和在线搜索的结果收敛成同一套字段：localId > 0 是曲库里的歌，
 * 否则用 source + songId 走在线播放。reason 是展示给用户看的依据
 * （「因为你常听 周杰伦」），没有理由的推荐看起来就像随机塞的。
 */
data class GuessSong(
    val kind: String,
    val title: String,
    val artist: String,
    val album: String,
    val reason: String,
    val seed: String,
    val durationMs: Int,
    val localId: Long,
    val format: String,
    val hasCover: Boolean,
    val source: String,
    val songId: String,
    val quality: String,
    val cover: String,
) {
    val local: Boolean get() = localId > 0L

    /** 包成播放器能吃的 Track。在线 id 的算法必须与 OnlineSong 一致，否则队列去重会失效。 */
    fun toTrack(): Track = if (local) {
        Track(
            id = localId,
            title = title,
            artist = artist,
            album = album,
            format = format.ifBlank { "本地" },
            durationMs = durationMs,
            hasCover = hasCover,
        )
    } else {
        Track(
            id = -(kotlin.math.abs("$source:$songId".hashCode().toLong()) % 1_000_000_000L) - 1L,
            title = title,
            artist = artist,
            album = album,
            format = "在线",
            durationMs = durationMs,
            hasCover = cover.isNotBlank(),
            onlineSource = source,
            onlineId = songId,
            onlineQuality = quality,
            coverUrl = cover,
        )
    }
}

/** 画像里权重最高的一批歌手，界面上用来解释「为什么推这些」。 */
data class GuessArtist(val name: String, val weight: Double)

/** 一次「猜你想听」的结果。 */
data class GuessData(
    val items: List<GuessSong>,
    val artists: List<GuessArtist>,
    val updatedAt: String,
    val nextAt: String,
    val refreshed: Boolean,
    val stale: Boolean,
    val warning: String,
    val note: String,
    val localPlays: Int,
    val onlinePlays: Int,
    val favorites: Int,
) {
    val total: Int get() = items.size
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

/** 一次榜单请求的结果。pub 是榜单自身的更新日期，updatedAt 是服务端拉取时间。 */
data class RankData(
    val name: String,
    val pub: String,
    val items: List<OnlineSong>,
    val bangs: List<RankBoard>,
    /** 服务端拉取时间（RFC3339），用来显示「X 天前更新」 */
    val updatedAt: String = "",
    /** 下次自动刷新的时间 */
    val nextAt: String = "",
    /** 本次请求是否强制回源 */
    val refreshed: Boolean = false,
    /** 服务端缓存已过期但回源失败，先给旧数据 */
    val stale: Boolean = false,
    /** 回源失败但给了旧快照时的说明 */
    val warning: String = "",
)

/**
 * 歌曲详情：在 Track 之外补上文件层面的信息。
 *
 * 平均码率用「文件大小 / 时长」算，采样率/位深从音频头读，
 * 本地歌才有；在线歌用 OnlineSong 的码率枚举名代替。
 */
data class TrackDetail(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val format: String,
    val durationMs: Int,
    val sizeBytes: Long,
    val fileName: String,
    val filePath: String,
    val bitrateKbps: Int,
    val sampleRateHz: Int,
    val channels: Int,
    val bitDepth: Int,
    val year: Int,
    val trackNo: Int,
) {
    /** 「44.1 kHz」；采不到就返回空串，界面上整行不显示。 */
    val sampleRateLabel: String
        get() = when {
            sampleRateHz <= 0 -> ""
            sampleRateHz % 1000 == 0 -> "${sampleRateHz / 1000} kHz"
            else -> String.format("%.1f kHz", sampleRateHz / 1000.0)
        }

    val sizeLabel: String
        get() = when {
            sizeBytes <= 0 -> ""
            sizeBytes < 1024 * 1024 -> "${sizeBytes / 1024} KB"
            else -> String.format("%.1f MB", sizeBytes / 1024.0 / 1024.0)
        }
}

/**
 * 在线流的格式与体积。
 *
 * 服务端拿到直链后探一次响应头得出；搜索接口本身不带这些。
 * 探测失败时字段留空，播放页就只显示平台与码率，不影响播放。
 */
data class OnlineMediaInfo(
    val format: String = "",
    val sizeBytes: Long = 0,
    val bitrateKbps: Int = 0,
) {
    val sizeLabel: String
        get() = when {
            sizeBytes <= 0 -> ""
            sizeBytes < 1024 * 1024 -> "${sizeBytes / 1024} KB"
            else -> String.format("%.1f MB", sizeBytes / 1024.0 / 1024.0)
        }
}

