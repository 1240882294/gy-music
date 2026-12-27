package com.gymusic.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.positionChange
import androidx.activity.compose.BackHandler
import kotlin.math.abs
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.compose.runtime.DisposableEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.gymusic.app.data.Api
import com.gymusic.app.data.AudioStore
import com.gymusic.app.data.DEFAULT_SERVER
import com.gymusic.app.data.GuessData
import com.gymusic.app.data.GuessSong
import com.gymusic.app.data.Logs
import com.gymusic.app.data.LyricLine
import com.gymusic.app.data.OnlineSong
import com.gymusic.app.data.OnlineMediaInfo
import com.gymusic.app.data.Playlist
import com.gymusic.app.data.PlaylistDetail
import com.gymusic.app.data.PlaylistOnlineItem
import com.gymusic.app.data.RankData
import com.gymusic.app.data.ServerLog
import com.gymusic.app.data.Store
import com.gymusic.app.data.Track
import com.gymusic.app.data.TrackDetail
import com.gymusic.app.data.UpdateInfo
import com.gymusic.app.player.PlaybackService
import com.gymusic.app.ui.CoverBox
import com.gymusic.app.ui.DimText
import com.gymusic.app.ui.FxNowPlayingScreen
import com.gymusic.app.ui.FxTheme
import com.gymusic.app.ui.GYBackground
import com.gymusic.app.ui.GYCard
import com.gymusic.app.ui.GYDim
import com.gymusic.app.ui.GYPrimary
import com.gymusic.app.ui.GYPrimaryDeep
import com.gymusic.app.ui.GYText
import com.gymusic.app.ui.GYSurface
import com.gymusic.app.ui.GYLine
import com.gymusic.app.ui.GYInkSoft
import com.gymusic.app.ui.GYTheme
import com.gymusic.app.ui.VinylDisc
import com.gymusic.app.ui.greetingText
import com.gymusic.app.ui.ProgressLine
import com.gymusic.app.ui.SettingsScreen
import com.gymusic.app.ui.appVersionName
import com.gymusic.app.ui.BottomDock
import com.gymusic.app.ui.HomeFeed
import com.gymusic.app.ui.PluginsPage
import com.gymusic.app.ui.MenuDrawer
import com.gymusic.app.ui.SongDetailScreen
import com.gymusic.app.ui.TrackInfoScreen
import com.gymusic.app.ui.PageHeader
import com.gymusic.app.ui.DotBadge
import com.gymusic.app.ui.EmptyHint
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.BarChart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var controller by mutableStateOf<MediaController?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(applicationContext)

        // MediaController 异步连接播放服务；没连上时 UI 依然可用，只是不能播
        val token = SessionToken(this, PlaybackService.COMPONENT)
        val future = MediaController.Builder(this, token).buildAsync()
        future.addListener(
            { runCatching { controller = future.get() } },
            ContextCompat.getMainExecutor(this),
        )

        setContent {
            GYTheme {
                Box(Modifier.fillMaxSize().background(GYBackground)) {
                    Root(controller)
                }
            }
        }
    }

    override fun onDestroy() {
        controller?.release()
        super.onDestroy()
    }
}

/* ---------------------------------------------------------------- 根组件 */

@Composable
private fun Root(controller: MediaController?) {
    val api = remember { Api() }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current

    var loggedIn by remember { mutableStateOf(Store.server.isNotBlank() && Store.token.isNotBlank()) }
    var tracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var current by remember { mutableStateOf<Track?>(null) }
    var playing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var updateAvail by remember { mutableStateOf<UpdateInfo?>(null) }
    var showLogs by remember { mutableStateOf(false) }
    var showNow by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showPlaylists by remember { mutableStateOf(false) }
    // 从设置里点「导入外部歌单」时，直接把粘贴框摊开，省掉再点一次「⤓ 导入」
    var importOnOpen by remember { mutableStateOf(false) }
    // 插件中心从底部 tab 移到了设置里
    var showPlugins by remember { mutableStateOf(false) }
    // 右滑菜单：底部只留三个入口，其余都收在这里
    var showMenu by remember { mutableStateOf(false) }
    // 歌曲详情与详细介绍：列表点歌先进详情，点封面再进详细介绍
    var detailTrack by remember { mutableStateOf<Track?>(null) }
    var detailList by remember { mutableStateOf<List<Track>>(emptyList()) }
    var showTrackInfo by remember { mutableStateOf(false) }
    // 加入歌单的目标曲目：详情页进来的不是"正在播放"那首
    var playlistTarget by remember { mutableStateOf<Track?>(null) }
    // 「我的」页要直接列歌单，所以单独存一份；进这个页才拉，别拖慢首屏
    var myPlaylists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var myPlaylistsLoading by remember { mutableStateOf(false) }
    // 从「我的」点某个歌单：直接把弹窗打开到它的详情，不用先进列表再点一次
    var openPlaylistId by remember { mutableStateOf<Long?>(null) }
    // 歌单弹窗是「浏览」还是「给某首歌加歌单」：浏览时列表可点、没有加入按钮
    var playlistsBrowse by remember { mutableStateOf(false) }

    // 首页热曲榜：服务端每周缓存一份，refresh 才回源
    var rank by remember { mutableStateOf<RankData?>(null) }
    var rankLoading by remember { mutableStateOf(false) }
    var rankRefreshing by remember { mutableStateOf(false) }
    // 默认停在酷我热歌；上次看的是哪个榜就还停在哪个
    var rankBang by remember { mutableStateOf(Store.rankBang) }

    // 猜你想听：服务端按本地曲库 + 在线收听记录算出的混合推荐，
    // 同样一周一份，refresh 才重算（重算要现搜在线音源，慢一些）
    var guess by remember { mutableStateOf<GuessData?>(null) }
    var guessLoading by remember { mutableStateOf(false) }
    var guessRefreshing by remember { mutableStateOf(false) }

    // 播放队列与播放模式：点某一首时把"眼前的列表"整份带进来，
    // 这样上一首/下一首才是用户看到的顺序。
    var queue by remember { mutableStateOf<List<Track>>(emptyList()) }
    // 已经向服务端问过封面的在线歌，避免上一首/下一首来回点时重复打接口
    val coverAsked = remember { mutableSetOf<String>() }
    // 播放模式：0 列表循环 / 1 单曲循环 / 2 随机播放。
    // 以前「随机」和「循环」各占一个键，一行五个按钮挤得很满；
    // 现在合成一个键（点一下换一种），空出来的位置放「当前播放列表」。
    var playMode by remember { mutableStateOf(0) }
    val shuffle = playMode == 2
    var radio by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var extending by remember { mutableStateOf(false) }
    // 系统媒体卡片（灵动岛/锁屏/耳机线控/车机）切歌后，播放器自己已经换了歌。
    // 这里接住那一首，交给下面的 LaunchedEffect 补界面状态与上报，
    // 不能直接重新 setMediaItem，否则会把整条队列冲掉。
    var osSwitch by remember { mutableStateOf<Track?>(null) }

    // 搜索：输入停顿 300ms 再请求，避免每敲一个字打一次后端
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchHist by remember { mutableStateOf(Store.searchHistory()) }
    // 本地没有才去网络找。这里存网络结果与提示语，两者互斥展示。
    var onlineSongs by remember { mutableStateOf<List<OnlineSong>>(emptyList()) }
    var searchNote by remember { mutableStateOf("") }
    // 在线结果的下载状态：key = "source:id"
    var onlineBusy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var onlineDone by remember { mutableStateOf<Set<String>>(emptySet()) }

    // 睡眠定时：sleepUntil 是到点时间戳，sleepTrack 表示「播完当前这首」
    var sleepUntil by remember { mutableStateOf(0L) }
    var sleepTrack by remember { mutableStateOf(false) }
    // 推荐换一批：每次 +1，传给服务端当 salt
    var dailySeq by remember { mutableStateOf(0) }

    // 底部导航：0 首页 / 1 曲库 / 2 我的
    // 插件中心已移到设置与右滑菜单里；搜索同样不占 tab，整页盖上来。
    var page by remember { mutableStateOf(0) }

    // 断点续播：resumePos 是上次落盘的位置，playedMs 用来判断"是不是真的播完了"
    var resumePos by remember { mutableStateOf(0L) }
    // 缓存/下载状态变更时自增，让"已下载""已缓存"这些小标记重新算一遍
    var cacheTick by remember { mutableStateOf(0) }
    // 长按删除：待确认的曲目
    var pendingDelete by remember { mutableStateOf<Track?>(null) }
    // 正在往手机本地下载的曲目 id
    var downloading by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var playedMs by remember { mutableStateOf(0L) }

    // 0 曲库 / 1 喜欢 / 2 最近 / 3 推荐
    var tab by remember { mutableStateOf(0) }
    // 普通用户默认看不到本地曲库：服务端返回 403，这里提前问一次，
    // 免得曲库页先闪一堆「加载失败」再变空。
    var libLocked by remember { mutableStateOf(false) }
    // 权限被管理员改动后（比如刚点「授权」），不必重启 App：
    // 回到前台再问一次，变了就 +1 触发整页重新加载。
    var permTick by remember { mutableStateOf(0) }
    var favIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var favorites by remember { mutableStateOf<List<Track>>(emptyList()) }
    var history by remember { mutableStateOf<List<Track>>(emptyList()) }
    var daily by remember { mutableStateOf<List<Track>>(emptyList()) }
    var tabLoading by remember { mutableStateOf(false) }

    // 把播放器的真实状态和错误接到界面上。
    // 之前没有任何监听，遇到 401/404 时用户只看到"没声音、进度不动"，无从判断。
    DisposableEffect(controller) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                val t = current
                val scheme = controller?.currentMediaItem?.localConfiguration?.uri?.scheme
                // 本地文件放不出来（损坏、被系统清理、编码不支持）时自动回流，
                // 不能把用户卡在一首点了没声的歌上。
                if (t != null && !t.online && scheme == "file") {
                    runCatching { AudioStore.localFile(t)?.delete() }
                    val pos = controller?.currentPosition?.coerceAtLeast(0L) ?: 0L
                    controller?.apply {
                        // 只换掉这一条，队列其余部分要留着，否则系统卡片的
                        // 上一曲 / 下一曲会跟着消失
                        val i = currentMediaItemIndex
                        val item = MediaItem.fromUri(api.streamUrl(t.id))
                        if (i in 0 until mediaItemCount) replaceMediaItem(i, item) else setMediaItem(item)
                        prepare()
                        seekTo(pos)
                        play()
                    }
                    Logs.add("player", "本地文件不可用，已回落在线的《${t.title}》：${e.errorCodeName}")
                    error = "本地文件放不出来，已改走在线播放"
                    return
                }
                error = "播放失败：${e.errorCodeName}（${e.message ?: "无详情"}）"
                Logs.add("player", "${e.errorCodeName} ${e.message ?: ""}".trim())
                playing = false
                // 播放器分不清「音源挂了」和「被反代认证拦了」——再探一次再下结论，
                // 否则用户只看到一句看不懂的 ExoPlaybackException。
                val src = t?.let { api.streamUrl(it) }
                if (src != null) {
                    scope.launch {
                        val hint = withContext(Dispatchers.IO) { api.diagnoseStream(src) }
                        if (hint != null) error = hint
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (current != null) playing = isPlaying
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) ended = true
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId?.toLongOrNull() ?: return
                if (id == current?.id) return
                val t = queue.firstOrNull { it.id == id } ?: return
                osSwitch = t
            }
        }
        controller?.addListener(listener)
        onDispose { controller?.removeListener(listener) }
    }

    /**
     * 播放地址的取法，本地优先：
     *   1. 手动下载的文件（downloads）—— 断网也能听
     *   2. 边听边存的缓存（cache）—— 秒开，不走网络
     *   3. 服务端流（在线歌走 /plugins/sqmusic/stream 代理）
     * 在线歌缓存过之后和本地歌一样直接读文件，不必再为同一首反复回源。
     */
    fun playUrl(t: Track): String {
        AudioStore.localFile(t)?.let { f ->
            if (AudioStore.isPlayable(f)) {
                AudioStore.touch(t)
                return android.net.Uri.fromFile(f).toString()
            }
            // 文件在、长度也够，但头不是音频（下载被打断，或网关把响应拦成了网页）。
            // 留着它只会让这首永远点不动，清掉改走流。
            runCatching { f.delete() }
            Logs.add("player", "本地文件不可用，改走在线播放：${t.title}")
        }
        return api.streamUrl(t)
    }

    /**
     * 把一首歌翻译成播放器的媒体项。
     *
     * 关键不只是「地址」：媒体项里带标题、歌手、封面，系统媒体卡片（灵动岛、
     * 锁屏、车机）才显示得出歌名；而且整个队列都要塞进播放器，系统上的
     * 「上一曲 / 下一曲」才有目标可切——只装一首时，卡片里连下一曲按钮都不出现。
     */
    fun mediaItemOf(t: Track): MediaItem {
        val uri = AudioStore.localFile(t)?.let { android.net.Uri.fromFile(it).toString() }
            ?: api.streamUrl(t)
        val md = MediaMetadata.Builder()
            .setTitle(t.title)
            .setArtist(t.artist.ifBlank { "未知歌手" })
            .setAlbumTitle(t.album.ifBlank { null })
        api.coverOf(t)?.let { md.setArtworkUri(android.net.Uri.parse(it)) }
        return MediaItem.Builder()
            .setMediaId(t.id.toString())
            .setUri(uri)
            .setMediaMetadata(md.build())
            .build()
    }

    /**
     * 在线歌按设置里的「在线音质」定档。
     *
     * 搜索结果的 quality 是这首歌的**最高档**（很多直接是 FLAC/320k），
     * 以前原样发给服务端，于是设置里选了「标准」也照样放 320k，看着像开关失效；
     * 榜单条目不带码率，反倒在服务端按偏好走——同一个开关两套表现。
     * 现在统一在起播前定档：有偏好就按偏好，只有「自动」才交给服务端挑。
     */
    fun prefQualityOf(t: Track): Track {
        if (!t.online) return t
        val codes = qualityCodes(t.onlineSource)
        val want = when (Store.onlineQuality) {
            "standard" -> codes[0]
            "high" -> codes[1]
            "lossless" -> codes[2]
            else -> return t
        }
        return if (t.onlineQuality.equals(want, true)) t else t.copy(onlineQuality = want)
    }

    /**
     * 把当前队列整体装进播放器，从 [t] 这首的 [pos] 处开始。
     *
     * 以前每次只 setMediaItem 一首，播放器里永远只有一个条目，于是系统卡片
     * 只有「上一曲（退回开头）」和「暂停」，没有下一曲，也没法往下切。
     */
    fun loadQueue(t: Track, pos: Long, autoplay: Boolean) {
        val c = controller ?: return
        // 装队列前统一按「在线音质」定档：设置里改了偏好之后，队列里那些
        // 带着旧码率的条目也会跟着换，不至于播到中途又听回 320k。
        val q = queue.ifEmpty { listOf(t) }.map { prefQualityOf(it) }
        if (q != queue) queue = q
        val idx = q.indexOfFirst { it.id == t.id }.coerceAtLeast(0)
        if (idx in q.indices && q[idx] != current) current = q[idx]
        c.setMediaItems(q.map { mediaItemOf(it) }, idx, pos.coerceAtLeast(0L))
        c.prepare()
        if (autoplay) c.play() else c.pause()
    }

    /**
     * 这首歌现在能不能放。
     *
     * 在线时一切都能试（失败了还有服务端兜底）；离线时只有磁盘上有文件的才行——
     * 没缓存的歌硬装进播放器，用户只会看到进度条不走、然后弹一条看不懂的错。
     */
    fun playableNow(t: Track): Boolean =
        AudioStore.localFile(t) != null || !api.offline

    /**
     * 服务端补封面：详情 → 同名重搜 → 换源。
     *
     * 拿到后写回 current 和 queue：dock、列表、播放页读的都是同一份数据，
     * 一处补上处处可见；切回这首歌时也不用再问。查不到就保持首字占位。
     */
    fun fillCover(t: Track) {
        val k = t.onlineSource + ":" + t.onlineId
        if (!coverAsked.add(k)) return
        scope.launch {
            val url = runCatching { api.onlineCover(t) }.getOrNull().orEmpty()
            if (url.isBlank()) return@launch
            fun fixed(x: Track) = x.id == t.id && x.onlineId == t.onlineId
            current = current?.let { if (fixed(it)) it.copy(coverUrl = url, hasCover = true) else it }
            queue = queue.map { if (fixed(it)) it.copy(coverUrl = url, hasCover = true) else it }
            Logs.add("cover", "服务端补到封面：${t.title}")
        }
    }

    /** 真正起播：装队列、落位置、上报历史、边听边存。 */
    fun startPlay(t: Track) {
        // playUrl 会顺手清掉「看着在、其实坏了」的缓存文件，先让它跑一遍
        playUrl(t)
        loadQueue(t, 0L, autoplay = true)
        playing = true
        resumePos = 0L
        playedMs = 0L
        Store.saveLast(t, 0L)
        // 本地有文件的歌：索引里缺元数据就补一笔（老缓存文件没有名字）。
        // 放 IO 线程，索引几十 KB，别卡住起播。
        if (AudioStore.localFile(t) != null) {
            scope.launch(Dispatchers.IO) { runCatching { AudioStore.rememberTrack(t) } }
        }
        // 历史在起播时就上报，之后切歌、退出都不影响这条记录。
        // 本地歌走 /history/{id}；在线歌没有曲库 id，走 /history/online，
        // 「猜你想听」正是靠这张表知道用户在外面听了什么。
        if (t.online) {
            scope.launch { runCatching { api.reportOnlinePlay(t) } }
        } else {
            scope.launch { runCatching { api.reportPlay(t.id) } }
        }

        // 边听边存：边播边把整首拉进缓存目录，下次点同一首直接本地起播。
        // 在线歌也存一份（走服务端代理流），断网时榜单里听过的还能放。
        // 已经在本地/缓存里的不必再拉一遍——推荐里本地歌占一半，重复下载纯浪费流量。
        // 离线时当然也没法存，直接跳过。
        // 单独开 IO 协程，慢网也不会卡住播放。
        if (Store.cacheAuto && !api.offline && AudioStore.localFile(t) == null) {
            scope.launch(Dispatchers.IO) {
                runCatching { AudioStore.cache(api.streamUrl(t), t) }
                cacheTick += 1
            }
        }
        // 没有海报就向服务端要一张。只换图，不重开流——正在听的歌
        // 不能因为补一张封面被打断（切档逻辑就吃过这个亏）。
        if (t.online && t.coverUrl.isBlank()) fillCover(t)
    }

    fun play(t: Track, list: List<Track>? = null) {
        val target = prefQualityOf(t)
        if (!playableNow(target)) {
            error = "离线模式：《${target.title}》还没缓存，联网后即可播放"
            return
        }
        current = target
        when {
            !list.isNullOrEmpty() -> queue = list.map { if (it.id == target.id) target else it }
            // 单点一首在线歌：队列就它自己，但仍然允许「上一首/下一首」在
            // 外部列表里走——榜单点进来时 list 是有值的，不会走到这里。
            target.online -> queue = listOf(target)
            queue.none { it.id == target.id } -> queue = tracks
        }
        startPlay(target)
    }

    /**
     * 把一首歌「插」进当前队列，而不是替换整条队列。
     *
     * 搜索里点在线歌走这条路径。插入位置是**正在播的那首之前**：
     * 点完先听这首，放完自动接回刚才那首——这样不会像以前那样排到队列末尾，
     * 也不会出现「新歌放完就停」。
     */
    fun playAppend(t: Track) {
        val target = prefQualityOf(t)
        if (!playableNow(target)) {
            error = "离线模式：《${target.title}》还没缓存，联网后即可播放"
            return
        }
        val anchor = current
        val rest = queue.filterNot { it.id == target.id }
        val at = if (anchor != null) rest.indexOfFirst { it.id == anchor.id } else -1
        queue = if (at >= 0) rest.toMutableList().apply { add(at, target) } else rest + target
        current = target
        startPlay(target)
    }

    // 系统端切歌（媒体卡片、锁屏、耳机线控、车机）后，把界面和账本对齐。
    // 不重新装队列：播放器已经在那首上了，再 setMediaItems 会打断并重头开始。
    LaunchedEffect(osSwitch) {
        val t = osSwitch ?: return@LaunchedEffect
        osSwitch = null
        current = t
        playing = true
        playedMs = 0L
        resumePos = 0L
        Store.saveLast(t, 0L)
        if (t.online) {
            scope.launch { runCatching { api.reportOnlinePlay(t) } }
        } else {
            scope.launch { runCatching { api.reportPlay(t.id) } }
        }
        if (Store.cacheAuto && !api.offline && AudioStore.localFile(t) == null) {
            scope.launch(Dispatchers.IO) {
                runCatching { AudioStore.cache(api.streamUrl(t), t) }
                cacheTick += 1
            }
        }
        if (t.online && t.coverUrl.isBlank()) fillCover(t)
    }

    /**
     * 在线歌切音质：128k → 320k → 无损 → 128k。
     *
     * 换码率必须重新向服务端要流，而且不能走 [playUrl]——那里会先命中缓存，
     * 拿回的还是旧码率那份文件，切了跟没切一样。
     * 从当前位置接着放，听感不断；服务端没有这一档时会自己降到最接近的。
     */
    fun switchQuality() {
        val t = current ?: return
        if (!t.online) {
            error = "本地文件的音质由源文件决定，无法切换"
            return
        }
        if (api.offline) {
            error = "离线状态，切不了音质"
            return
        }
        val codes = qualityCodes(t.onlineSource)
        val step = (qualityStepOf(t) + 1) % codes.size
        val pos = controller?.currentPosition ?: 0L
        val next = t.copy(onlineQuality = codes[step])
        current = next
        // 队列里同一首要一起换，否则上一首/下一首又回到旧码率
        queue = queue.map { if (it.id == next.id) next else it }
        Store.saveLast(next, pos)
        Logs.add("player", "切音质：${t.title} → ${codes[step]}")
        controller?.apply {
            // 换码率必须绕开缓存，所以这里自己拼媒体项，不走 mediaItemOf 的「本地优先」；
            // 同时只替换队列里的这一条，切歌回来仍按队列走。
            val item = MediaItem.Builder()
                .setMediaId(next.id.toString())
                .setUri(api.onlineStreamUrl(next))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(next.title)
                        .setArtist(next.artist.ifBlank { "未知歌手" })
                        .apply { api.coverOf(next)?.let { setArtworkUri(android.net.Uri.parse(it)) } }
                        .build(),
                )
                .build()
            val i = currentMediaItemIndex
            if (i in 0 until mediaItemCount) replaceMediaItem(i, item) else setMediaItem(item)
            prepare()
            seekTo(pos)
            play()
        }
        playing = true
    }

    /** 每日推荐换一批：salt 递增，服务端按不同盐重排。 */
    fun refreshDaily() {
        scope.launch {
            dailySeq += 1
            runCatching { api.daily(refresh = dailySeq) }
                .onSuccess { daily = it }
                .onFailure {
                    error = "换一批失败：${it.message}"
                    Logs.add("daily", it.message ?: "")
                }
        }
    }

    /** 队列放完时补歌：同歌手/专辑/流派，近两小时听过的不再进来。 */
    fun extendRadio() {
        val cur = current ?: return
        if (extending || !radio) return
        extending = true
        scope.launch {
            // 在线歌没有曲库 id，/similar 查不到东西；改拿在线榜单接力。
            // 只在线听歌、没有曲库权限的账号也能一路放下去，不会放完一首就停。
            val list: List<Track> = if (cur.online) {
                runCatching { api.onlineRank(rankBang.ifBlank { "16" }, limit = 30) }
                    .onFailure { Logs.add("radio", "榜单续播失败：${it.message}") }
                    .getOrNull()?.items.orEmpty().map { it.toTrack() }
            } else {
                runCatching { api.similar(cur.id) }
                    .onFailure { Logs.add("radio", "续播失败：${it.message}") }
                    .getOrNull().orEmpty()
            }
            val known = queue.map { it.id }.toSet()
            val add = list.filter { it.id !in known }
            if (add.isNotEmpty()) {
                val merged = queue + add
                queue = merged
                play(add.first(), merged)
            } else if (!cur.online) {
                // 本地歌没找到相近的：回到队列开头再走一轮，别停在一首上
                queue.firstOrNull()?.let { play(it, queue) }
            }
            extending = false
        }
    }

    fun next(auto: Boolean = false) {
        // 队列就是当前列表：榜单 50 首、搜索结果、曲库都一样。
        // 早先这里对在线歌直接 return，导致榜单里点开第一首之后
        // 「下一首」按了没反应——队列明明有 50 首，却哪也去不了。
        val q = queue.ifEmpty { tracks }
        if (q.isEmpty()) return
        if (shuffle && q.size > 1) {
            val cand = q.filter { it.id != current?.id && playableNow(it) }
            cand.randomOrNull()?.let { play(it, q) }
            return
        }
        val i = q.indexOfFirst { it.id == current?.id }

        // 从当前往后找第一首「现在能放」的。离线时没缓存的那几首直接跳过，
        // 否则连按三次下一曲，三次都弹同一句"还没缓存"。
        if (i >= 0) {
            // 列表循环时自动播完也要绕回队首；其余模式自动播完停在最后一首
            val end = if (auto && playMode != 0) q.lastIndex else i + q.size - 1
            for (k in i + 1..end) {
                val cand = q[k % q.size]
                if (playableNow(cand)) {
                    play(cand, q)
                    return
                }
            }
            // 手动按了下一曲却一首能放的都没有：说清楚，别让人以为是按钮坏了
            if (!auto && api.offline && q.size > 1) {
                error = "离线模式：队列里其余 ${q.size - 1} 首还没缓存"
                return
            }
        }
        // 列表循环：绕一圈没找到下一首（队列只有一首、或别的都不可放），从头再来
        if (auto && playMode == 0) {
            q.firstOrNull { playableNow(it) }?.let { play(it, q); return }
        }
        if (auto && radio && !api.offline) extendRadio()
        // 自动播完且没有续播：停在这里。单曲循环交给播放器的 repeat 模式，
        // 我们不去主动重播，否则「播完下一首」会变成无限重来。
    }

    fun prev() {
        val pos = controller?.currentPosition ?: 0
        if (pos > 3000) {
            controller?.seekTo(0)
            return
        }
        val q = queue.ifEmpty { tracks }
        if (q.isEmpty()) return
        val i = q.indexOfFirst { it.id == current?.id }
        if (i < 0) return
        // 往前找第一首能放的；第一首按上一曲时绕到最后
        for (k in 1 until q.size) {
            val cand = q[Math.floorMod(i - k, q.size)]
            if (playableNow(cand)) {
                play(cand, q)
                return
            }
        }
    }

    /**
     * 收藏要合并两个来源：曲库里的歌在 favorites 表，网络歌在 online_favorites。
     * 只拉前一个的话，重启 App 后网络歌的爱心会全灭。
     */
    suspend fun reloadFavs() = coroutineScope {
        // 三个请求彼此独立，串行等会明显拖慢「喜欢」tab 的进入速度；并行拉取。
        val localD = async(Dispatchers.IO) { runCatching { api.favorites() }.getOrDefault(emptyList()) }
        val onlineD = async(Dispatchers.IO) { runCatching { api.onlineFavs() }.getOrDefault(emptyList()).map { it.toTrack() } }
        val idsD = async(Dispatchers.IO) { runCatching { api.favoriteIds() }.getOrDefault(emptySet()) }
        val local = localD.await()
        val online = onlineD.await()
        val ids = idsD.await()
        favorites = local + online
        favIds = ids + online.map { it.id }
    }

    fun toggleFav(t: Track) {
        val on = !favIds.contains(t.id)
        // 先改本地：心形要立刻响应；服务端失败再回滚
        favIds = if (on) favIds + t.id else favIds - t.id
        favorites = if (on) {
            if (favorites.none { it.id == t.id }) listOf(t) + favorites else favorites
        } else {
            favorites.filter { it.id != t.id }
        }
        scope.launch {
            // 网络歌没有曲库 id，走独立接口；拿负 id 去收藏本地表只会 404
            runCatching {
                if (t.online) {
                    if (on) api.onlineFavAdd(t) else api.onlineFavRemove(t.onlineSource, t.onlineId)
                } else {
                    api.setFavorite(t.id, on)
                }
            }.onFailure { e ->
                favIds = if (on) favIds - t.id else favIds + t.id
                error = "收藏失败：${e.message}"
                Logs.add("favorite", "${t.title} → ${e.message}")
            }
        }
    }

    /** 进歌曲详情。list 是进入时所在的列表，播放时带上，上/下一首才顺。 */
    fun openDetail(t: Track, list: List<Track> = emptyList()) {
        detailTrack = t
        detailList = list
        showTrackInfo = false
    }

    /** 拉榜单。refresh=true 是用户点了「立即刷新」，会强制服务端回源。 */
    fun loadRank(bang: String = rankBang, refresh: Boolean = false) {
        // 先把这个榜的磁盘快照摆上：断网时切榜也能看到上次的内容，
        // 不用等请求失败才回退（那中间的几秒界面是空的）。
        if (!refresh) {
            val cached = api.offlineRank(bang)
            when {
                cached?.items?.isNotEmpty() == true -> rank = cached
                // 离线且这个榜从没拉过：宁可显示"没拉到"，也不要挂上一个榜的歌
                api.offline -> rank = null
            }
        }
        if (refresh) rankRefreshing = true else rankLoading = true
        scope.launch {
            runCatching { api.onlineRank(bang, 50, refresh) }
                .onSuccess {
                    rank = it
                    if (refresh) Store.rankRefreshedAt = System.currentTimeMillis()
                    // 榜单曲目是「边听边存」的主要来源，顺手把缓存文件的
                    // 名称补上，免得设置页里显示成一串负数 id
                    scope.launch(Dispatchers.IO) {
                        AudioStore.rememberKnown(it.items.map { s -> s.toTrack() })
                    }
                }
                .onFailure {
                    // 离线时榜单已经用快照显示出来了，不再弹红条
                    if (!api.offline) error = if (refresh) "榜单刷新失败：${it.message}" else error
                    Logs.add("rank", (it.message ?: "").toString())
                }
            rankLoading = false
            rankRefreshing = false
        }
    }

    /** 换一批：服务端会按新的收听记录重算（要现搜音源，慢几秒）。 */
    fun loadGuess(refresh: Boolean = false) {
        if (!refresh && guess == null) {
            api.offlineGuess()?.let { if (it.items.isNotEmpty()) guess = it }
        }
        if (refresh) guessRefreshing = true else guessLoading = true
        scope.launch {
            runCatching { api.guess(40, refresh) }
                .onSuccess { guess = it }
                .onFailure {
                    // 0.10.2 及更早的服务端没有这个接口，失败不该影响首页其他内容
                    Logs.add("guess", it.message ?: "")
                    if (refresh && !api.offline) error = "重算推荐失败：${it.message}"
                }
            guessLoading = false
            guessRefreshing = false
        }
    }

    /** 网络恢复后手动重试：先把离线写队列补传，再把首屏几块整体拉一遍。 */
    fun retryOnline() {
        error = ""
        scope.launch {
            // 先补传断网期间攒下的写操作，再拉最新数据，
            // 这样 reloadFavs/reloadPlaylists 拿到的就是补传后的状态
            api.flushPending()
            if (!libLocked) {
                runCatching { api.tracksAll() }.onSuccess { tracks = it }
                reloadFavs()
                runCatching { api.daily() }.onSuccess { daily = it }
                runCatching { api.history() }.onSuccess { history = it }
            }
            loadRank(rankBang)
            loadGuess()
        }
    }

    LaunchedEffect(loggedIn, permTick) {
        if (!loggedIn) return@LaunchedEffect
        loading = true
        error = ""

        // 先问权限：普通用户默认只能在线听歌。老服务端没有这个接口时按有权限处理，
        // 保持与升级前一致。
        val access = runCatching { api.libraryAccess() }.getOrNull()
        val libOK = access?.canReadLibrary ?: true
        libLocked = !libOK

        if (!libOK) {
            // 快照可能来自管理员账号，先清掉，别让普通用户看到别人的曲库
            tracks = emptyList()
            favorites = emptyList()
            favIds = emptySet()
            history = emptyList()
            daily = emptyList()
            loading = false
            loadGuess()
            return@LaunchedEffect
        }

        // 先铺磁盘快照：断网时这就是全部内容，联网成功后再被新数据覆盖。
        // 顺序放在请求之前，是为了让"打开 App"第一帧就有东西，不是白屏等超时。
        // 解析几百上千首 JSON 也不该占主线程，统一放 IO。
        withContext(Dispatchers.IO) {
            api.offlineTracks()?.let {
                tracks = it
                loading = false
            }
            api.offlineFavorites()?.let { if (it.isNotEmpty()) favorites = it }
            api.offlineFavIds().let { if (it.isNotEmpty()) favIds = it }
            api.offlineHistory()?.let { if (it.isNotEmpty()) history = it }
            api.offlineDaily()?.let { if (it.isNotEmpty()) daily = it }
            api.offlineGuess()?.let { if (it.items.isNotEmpty()) guess = it }
        }

        // 联网成功后先补传断网期间攒下的写操作，再拉最新数据，
        // 这样下面的 reloadFavs 等拿到的就是补传后的状态。
        api.flushPending()
        runCatching { api.tracksAll() }
            .onSuccess { tracks = it }
            .onFailure {
                // 离线时顶部已经有专门的提示条，不必再堆一条红色错误
                if (api.offline) Logs.add("offline", "曲库未能更新：${it.message}")
                else error = it.message ?: "加载失败"
            }
        reloadFavs()
        loading = false

        // 首页要用推荐和最近播放，不能等用户切到对应 tab 才去取，
        // 否则打开 App 第一屏是空的。
        runCatching { api.daily() }.onSuccess { daily = it }
        runCatching { api.history() }.onSuccess { history = it }
        loadGuess()

        // 0.10.4 之前的边听边存只落音频文件、不写元数据索引，设置页里
        // 只能拿文件名（也就是 id）当歌名。用刚加载到的这些曲目补一次，
        // 剩下的交给 AudioStore 从音频标签里读。
        withContext(Dispatchers.IO) {
            runCatching {
                AudioStore.rememberKnown(
                    tracks + favorites + history + daily +
                        guess?.items.orEmpty().map { it.toTrack() } +
                        api.offlineKnownTracks(),
                )
            }
        }

        // 冷启动没连上：界面已由上面的快照撑住，后台每分钟探一次，
        // 连上就停，用户不用手动点重试。只在这次冷启动里跑，成功后不再循环。
        if (api.offline || error.isNotBlank()) {
            scope.launch {
                var tries = 0
                while (tries < 30) {
                    delay(60_000)
                    tries += 1
                    val ok = runCatching { api.probe(Store.server) }.getOrNull() != null
                    if (ok) {
                        Logs.add("offline", "第 $tries 次重连成功")
                        retryOnline()
                        break
                    }
                }
            }
        }
    }

    // 榜单跟着当前选中的榜走；服务端一周只回源一次，这里几乎不产生外部请求
    LaunchedEffect(rankBang, loggedIn) {
        if (loggedIn) loadRank(rankBang)
    }

    /** 下一首播放 / 加入队列。已经在队列里就不重复塞。 */
    fun enqueue(t: Track, next: Boolean) {
        if (queue.none { it.id == t.id }) {
            queue = if (next) {
                val i = queue.indexOfFirst { it.id == current?.id }
                if (i >= 0) queue.toMutableList().apply { add(i + 1, t) } else listOf(t)
            } else {
                queue + t
            }
        }
        error = if (next) "下一首就放《${t.title}》" else "已加入队列：${t.title}"
    }

    // ---------------- 断点续播 ----------------
    // 上次退出时放到哪首、第几秒，冷启动接回原位。
    // 关键点：必须等 MediaController 真正连上再装媒体项。
    // 原来 controller 还是 null 就把 restored 置真，结果界面上显示着上一首，
    // 播放器里却是空的——一按播放，就顺着推荐逻辑跳到别的歌去了。
    var restored by remember { mutableStateOf(false) }

    LaunchedEffect(loggedIn, controller) {
        val c = controller ?: return@LaunchedEffect
        if (!loggedIn || restored) return@LaunchedEffect
        restored = true
        val saved = Store.loadLast() ?: return@LaunchedEffect
        val (t, pos) = saved
        resumePos = pos
        current = t
        // 队列一起恢复：只记当前这首的话，重启后「上一首/下一首」就没得走了。
        // 用落盘的那条队列，并把其中同一首替换成最新的这份（音质/封面可能是后来改的）。
        val savedQueue = Store.loadQueue()
        queue = if (savedQueue.any { it.id == t.id }) {
            savedQueue.map { if (it.id == t.id) t else it }
        } else {
            listOf(t)
        }
        // 播放服务还活着（从后台切回来）：不要重新 prepare，保留现有进度
        if (c.mediaItemCount > 0) return@LaunchedEffect
        // 断网且这首没缓存：界面上仍显示它，但不往播放器里装必然失败的流
        if (!playableNow(t)) return@LaunchedEffect
        // 整条队列一起装回去，系统卡片的上一曲 / 下一曲重启后照样能切
        loadQueue(t, pos, autoplay = false)
        playing = false    }

    // 队列一变就落盘（切歌、加队列、换列表）。只写一条 JSON，几十 KB，
    // 比每次播放都写省得多——saveLast 那个每 3 秒跑一次的循环不带它。
    LaunchedEffect(queue) {
        if (queue.isNotEmpty()) Store.saveQueue(queue)
    }

    // 播放中每 3 秒记一次位置。间隔太长会丢进度，太短则频繁写盘没有意义。
    LaunchedEffect(current, controller) {
        val t = current ?: return@LaunchedEffect
        while (true) {
            val pos = controller?.currentPosition ?: 0L
            if (pos > 0) {
                if (pos > playedMs) playedMs = pos
                Store.saveLast(t, pos)
            }
            delay(3000)
        }
    }

    // 暂停下来就落盘一次：用户按了暂停直接杀进程，也要能接回原处
    LaunchedEffect(playing) {
        if (playing) return@LaunchedEffect
        val pos = controller?.currentPosition ?: 0L
        if (pos > 0) current?.let { Store.saveLast(it, pos) }
    }

    // 切后台时再存一次。onDestroy 里 controller 可能已经断开，只能靠这里。
    val ctlState = rememberUpdatedState(controller)
    val curState = rememberUpdatedState(current)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) {
                val pos = ctlState.value?.currentPosition ?: 0L
                if (pos > 0) curState.value?.let { Store.saveLast(it, pos) }
            }
            // 回前台重查一次曲库权限：管理员刚授权 / 收回，都能立刻生效
            if (e == Lifecycle.Event.ON_START && loggedIn) {
                scope.launch {
                    val ok = runCatching { api.libraryAccess().canReadLibrary }.getOrNull() ?: return@launch
                    if (ok == libLocked) {
                        libLocked = !ok
                        permTick += 1
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    /**
     * 统一的播放/暂停。
     *
     * 播放器被系统回收过时（mediaItemCount == 0），先按上次位置把当前这首装回去，
     * 而不是交给 next() 去队列里挑——那就是"点播放却换了一首歌"的根源。
     */
    fun togglePlay() {
        val c = controller ?: return
        val t = current
        if (c.mediaItemCount == 0 && t != null) {
            if (!playableNow(t)) {
                error = "离线模式：《${t.title}》还没缓存，联网后即可播放"
                return
            }
            // 优先用本地最近一次落盘的位置；手头没有就用内存里的
            val start = Store.loadLast()
                ?.takeIf { it.first.id == t.id }
                ?.second ?: resumePos
            loadQueue(t, start, autoplay = true)
            playing = true
            return
        }
        if (c.isPlaying) c.pause() else c.play()
    }

    // 启动静默查一次新版本：失败不打扰，设置页还能手动重试
    LaunchedEffect(loggedIn) {
        if (!loggedIn) return@LaunchedEffect
        runCatching { api.checkUpdate(appVersionName(ctx)) }
            .onSuccess { if (it.hasUpdate) updateAvail = it }
    }

    LaunchedEffect(tab, loggedIn) {
        if (!loggedIn) return@LaunchedEffect
        // 切 tab 不挡界面：本地已经有数据就先显示（启动/重试时已铺过磁盘快照），
        // 网络在后台静默刷新，只有本地确实空着才转圈。这样点「喜欢/最近/歌单」秒进，
        // 不会因为一次慢请求就一直转圈。
        val emptyLocal = when (tab) {
            1 -> favorites.isEmpty()
            2 -> history.isEmpty()
            3 -> daily.isEmpty()
            else -> false
        }
        tabLoading = emptyLocal
        val r = when (tab) {
            1 -> runCatching { reloadFavs() }
            2 -> runCatching { api.history() }.onSuccess { history = it }
            3 -> runCatching { api.daily() }.onSuccess { daily = it }
            else -> Result.success(Unit)
        }
        if (tab != 0) {
            r.onFailure {
                // 本地有数据显示时不弹红色错误打断；只有空列表才提示
                if (emptyLocal) error = "加载失败：${it.message}"
                Logs.add("library", "tab=$tab ${it.message}")
            }
        }
        tabLoading = false
    }

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isBlank()) {
            searchResults = emptyList()
            onlineSongs = emptyList()
            searchNote = ""
            return@LaunchedEffect
        }
        delay(300)
        searching = true

        // 离线：直接在曲库快照里过滤。此时 /search 必然失败，
        // 与其弹一条"搜索失败"，不如让用户还能翻自己已经缓存下来的歌。
        if (api.offline) {
            val k = q.lowercase()
            val hit = tracks.filter {
                it.title.lowercase().contains(k) ||
                    it.artist.lowercase().contains(k) ||
                    it.album.lowercase().contains(k)
            }
            searchResults = hit
            onlineSongs = emptyList()
            searchNote = if (hit.isEmpty()) {
                "离线模式：曲库快照里没有「$q」"
            } else {
                "离线模式：只在曲库快照里搜到 ${hit.size} 首"
            }
            searching = false
            return@LaunchedEffect
        }

        // 第一步：本地曲库。命中就直接用，不打扰网络音源。
        val local = runCatching { api.search(q) }
            .onFailure {
                error = "搜索失败：${it.message}"
                Logs.add("search", "$q ${it.message}")
            }
            .getOrDefault(emptyList())
        searchResults = local
        onlineSongs = emptyList()
        searchNote = ""

        // 第二步：本地一首都没有，才联动 SQMusic。
        // 有了还去搜网络，结果会混着两个来源，用户分不清哪首是自己的。
        if (local.isEmpty()) {
            runCatching { api.onlineSearch(q, "") }
                .onSuccess { (list, note) ->
                    onlineSongs = list
                    searchNote = note.ifBlank {
                        if (list.isEmpty()) "本地曲库和网络音源都没有找到「$q」" else ""
                    }
                }
                .onFailure {
                    searchNote = "本地没有，网络音源也没连上：${it.message}"
                    Logs.add("search", "在线兜底失败：${it.message}")
                }
        }
        searching = false
    }

    // 播放结束：单曲循环交给播放器自己，其余情况按队列往下走或补歌
    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        ended = false
        val at = controller?.currentPosition ?: 0L
        when {
            sleepTrack -> {
                // 「播完这首就停」：停在这里，不再自动接歌
                controller?.pause()
                sleepTrack = false
                sleepUntil = 0L
            }
            playMode == 1 -> Unit
            // 位置还停在开头就收到 ENDED，说明是恢复会话时的假信号，
            // 不是真的播完了。此时顺着队列往下走，就会跳到别的歌从头开始。
            at < 2000 -> controller?.pause()
            else -> next(true)
        }
    }
    LaunchedEffect(playMode) {
        controller?.repeatMode = if (playMode == 1) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    // 睡眠定时倒计时：到点暂停并把状态清掉，不留一个永远走不完的定时
    LaunchedEffect(sleepUntil) {
        if (sleepUntil <= 0L) return@LaunchedEffect
        while (true) {
            if (System.currentTimeMillis() >= sleepUntil) {
                controller?.pause()
                sleepUntil = 0L
                break
            }
            delay(500)
        }
    }

    // 「我的」页的歌单：进页面时拉一次，歌单弹窗开合后再刷一次，
    // 新建、导入、删除都能立刻反映到列表上。
    LaunchedEffect(page, showPlaylists, loggedIn) {
        // 曲库页也有「歌单」格（显示数量），所以 1 / 2 两个页面都要拉
        if (!loggedIn || page == 0) return@LaunchedEffect
        myPlaylistsLoading = myPlaylists.isEmpty()
        runCatching { api.playlists() }.onSuccess { myPlaylists = it }
        myPlaylistsLoading = false
    }

    // 返回键逐级退：先收浮层，再退页面，最后才离开 App。
    // 之前没接管返回，一次就把 Activity 干掉回到桌面，正在看的页面和队列全被吞掉。
    // 只有「没有任何可退的东西」时才把事件交回系统（enabled=false）。
    val canBack = showTrackInfo || detailTrack != null || showPlaylists || showSearch ||
        showSettings || showPlugins || showLogs || showNow || showMenu || page != 0
    BackHandler(enabled = canBack) {
        when {
            showTrackInfo -> showTrackInfo = false
            detailTrack != null -> detailTrack = null
            showPlaylists -> {
                showPlaylists = false
                importOnOpen = false
                playlistTarget = null
            }
            showSearch -> showSearch = false
            showSettings -> showSettings = false
            showPlugins -> showPlugins = false
            showLogs -> showLogs = false
            showNow -> showNow = false
            showMenu -> showMenu = false
            page != 0 -> page = 0
        }
    }

    if (!loggedIn) {
        ConnectScreen(api) {
            loggedIn = true
        }
        return
    }
    val baseList = when (tab) {
        1 -> favorites
        2 -> history
        3 -> daily
        else -> tracks
    }
    // 搜索已经是独立整页了，曲库页只显示当前 tab 的列表，
    // 否则搜完返回，曲库里还挂着搜索结果，看着像"歌少了"。
    val shown = baseList

    // 歌曲详情：列表点一首歌先进这里，再点封面看详细介绍
    val dt = detailTrack
    if (dt != null) {
        if (showTrackInfo) {
            TrackInfoScreen(
                api = api,
                track = dt,
                coverUrl = api.coverOf(dt),
                onBack = { showTrackInfo = false },
            )
        } else {
            SongDetailScreen(
                api = api,
                track = dt,
                fav = favIds.contains(dt.id),
                isCurrent = current?.id == dt.id,
                playing = playing,
                coverUrl = api.coverOf(dt),
                onBack = { detailTrack = null },
                onPlayNow = {
                    play(dt, detailList.takeIf { it.isNotEmpty() })
                    detailTrack = null
                },
                onPlayNext = { enqueue(dt, true) },
                onAddQueue = { enqueue(dt, false) },
                onAddPlaylist = { playlistTarget = dt; playlistsBrowse = false; showPlaylists = true },
                onFav = { toggleFav(dt) },
                onOpenInfo = { showTrackInfo = true },
            )
        }
        if (showPlaylists && playlistTarget != null) {
            PlaylistsDialog(api, playlistTarget, autoImport = false, onClose = {
                showPlaylists = false
                playlistTarget = null
            }, onPlay = { t, l -> play(t, l) })
        }
        return
    }

    // 搜索整页：从首页搜索条进来，返回回到原页面
    if (showSearch) {
        SearchPage(
            query = query,
            onQuery = { query = it },
            searching = searching,
            results = searchResults,
            history = searchHist,
            onPickHistory = { h ->
                query = h
                searchHist = Store.addSearchHistory(h)
            },
            onClearHistory = {
                Store.clearSearchHistory()
                searchHist = emptyList()
            },
            onCommit = {
                if (query.isNotBlank()) searchHist = Store.addSearchHistory(query)
            },
            currentId = current?.id,
            favIds = favIds,
            coverOf = { t -> api.coverOf(t) },
            onFav = { toggleFav(it) },
            // 搜索里点本地歌：同样插进当前队列，并直接进播放页
            onPlay = { t ->
                playAppend(t)
                if (current?.id == t.id) {
                    showSearch = false
                    showNow = true
                }
            },
            onOpenDetail = { t -> openDetail(t, searchResults) },
            onBack = { showSearch = false },
            online = onlineSongs,
            note = searchNote,
            busyKeys = onlineBusy,
            doneKeys = onlineDone + onlineSongs.filter { it.owned }
                .map { it.source + ":" + it.id }
                .toSet(),
            // 点搜索结果里的在线歌：插进当前队列（不新建队列）、播起来并直接进播放页。
            onPlayOnline = { song ->
                val t = song.toTrack()
                playAppend(t)
                if (current?.id == t.id) {
                    showSearch = false
                    showNow = true
                }
            },
            onDownloadOnline = { song ->
                val k = song.source + ":" + song.id
                if (k !in onlineBusy && k !in onlineDone) {
                    onlineBusy = onlineBusy + k
                    scope.launch {
                        runCatching { api.onlineDownload(song) }
                            .onSuccess {
                                onlineDone = onlineDone + k
                                searchNote = "《" + song.title + "》已交给服务器下载，落盘后会自动入库，十几秒后再搜就有"
                                // 服务端在下载器完成后会自动扫描；这里等一会儿把曲库拉新，
                                // 用户回到列表就能看到这首，不必手动刷新。
                                scope.launch {
                                    delay(15_000)
                                    runCatching { api.tracksAll() }.onSuccess { tracks = it }
                                }
                            }
                            .onFailure { searchNote = "下载失败：" + it.message }
                        onlineBusy = onlineBusy - k
                    }
                }
            },
        )
        return
    }

    // 设置页：整页接管，返回回到列表
    if (showSettings) {
        SettingsScreen(
            api = api,
            onBack = { showSettings = false },
            onPlay = { t -> play(t, listOf(t)) },
            onOpenPlugins = { showSettings = false; showPlugins = true },
            // 设置页整页接管，歌单弹窗在它后面才渲染，所以先关掉设置再弹
            onOpenPlaylists = {
                importOnOpen = false
                playlistsBrowse = true
                showSettings = false
                showPlaylists = true
            },
            onImportPlaylist = {
                importOnOpen = true
                playlistsBrowse = true
                showSettings = false
                showPlaylists = true
            },
            onLogout = {
                Store.token = ""
                showSettings = false
                loggedIn = false
            },
        )
        return
    }

    // 插件中心：从设置或右滑菜单进来，整页接管
    if (showPlugins) {
        PluginsPage(
            api = api,
            onPlayOnline = { t -> play(t, listOf(t)) },
            onLibraryChanged = {
                // 服务端扫描是异步的，等它跑完再把本地列表拉新
                scope.launch {
                    delay(9000)
                    runCatching { api.tracksAll() }.onSuccess { tracks = it }
                }
            },
            onBack = { showPlugins = false },
        )
        return
    }

    // 全屏播放页：整页替换，不是弹窗——这样进度条、歌词、队列都有足够空间
    if (showNow && current != null) {
        NowPlayingScreen(
            api = api,
            controller = controller,
            track = current!!,
            queue = queue,
            playing = playing,
            fav = favIds.contains(current!!.id),
            playMode = playMode,
            radio = radio,
            onBack = { showNow = false },
            onToggle = { togglePlay() },
            onPrev = { prev() },
            onNext = { next(false) },
            onSeek = { ms -> controller?.seekTo(ms) },
            onQuality = { switchQuality() },
            onFav = { current?.let { toggleFav(it) } },
            onAdd = { playlistTarget = current; playlistsBrowse = false; showPlaylists = true },
            onOpenDetail = {
                val t = current ?: return@NowPlayingScreen
                showNow = false
                openDetail(t, queue)
            },
            onCycleMode = { playMode = (playMode + 1) % 3 },
            onRadio = { radio = !radio },
            onQueuePlay = { t -> play(t, queue) },
            sleepUntil = sleepUntil,
            sleepTrack = sleepTrack,
            onSleep = { mode ->
                when {
                    mode == 0 -> { sleepTrack = false; sleepUntil = 0L }
                    mode < 0 -> { sleepUntil = 0L; sleepTrack = true }
                    else -> {
                        sleepTrack = false
                        sleepUntil = System.currentTimeMillis() + mode * 60_000L
                    }
                }
            },
        )
        if (showPlaylists) {
            PlaylistsDialog(api, current, autoImport = importOnOpen, onClose = {
                showPlaylists = false
                importOnOpen = false
            }, onPlay = { t, l -> play(t, l) })
        }
        return
    }

    // 底部圆钮上的进度环：500ms 刷一次就够，不必每帧读播放器
    var dockPos by remember { mutableStateOf(0L) }
    LaunchedEffect(controller, current?.id) {
        while (true) {
            dockPos = controller?.currentPosition ?: 0L
            delay(500)
        }
    }
    val dockDur = (controller?.duration ?: 0L)
        .takeIf { it > 0 } ?: (current?.durationMs?.toLong() ?: 0L)
    val dockProgress = if (dockDur > 0) (dockPos.toFloat() / dockDur).coerceIn(0f, 1f) else 0f

    Column(Modifier.fillMaxSize()) {
        // 新版本提示条：压在所有页面之上，一眼看得见
        val pending = updateAvail
        if (pending != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(GYPrimary.copy(alpha = 0.12f))
                    .clickable { showSettings = true }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("新版本", color = GYPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                Text(
                    "v${pending.latest} 已发布，点此更新",
                    color = GYText,
                    fontSize = 12.5.sp,
                    modifier = Modifier.weight(1f),
                )
                Text("›", color = GYPrimary, fontSize = 15.sp)
            }
        }

        // 离线提示：不是"出错"，是网络断了。界面上的曲库、榜单、推荐都来自
        // 磁盘快照，已缓存的歌照常能放，所以用琥珀色而不是红色。
        if (api.offline) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFF5B84E).copy(alpha = 0.12f))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("离线", color = Color(0xFFF5B84E), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                Text(
                    "显示上次缓存的内容，已缓存的歌可正常播放",
                    color = GYText.copy(alpha = 0.82f),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "重试",
                    color = Color(0xFFF5B84E),
                    fontSize = 11.5.sp,
                    modifier = Modifier.clickable { retryOnline() },
                )
            }
        }

        // 播放/网络出错时给一条能看见的提示：在线歌放不出来时界面只是没声音，
        // 用户无从判断是网络、版权还是码率问题。
        if (error.isNotBlank()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFF2657A).copy(alpha = 0.12f))
                    .clickable { error = "" }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    error,
                    color = GYPrimary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    maxLines = 3,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text("✕", color = GYPrimary, fontSize = 13.sp)
            }
        }

        Box(Modifier.weight(1f)) {
            // 手指从右往左划，拉出菜单（底部只剩三个入口，其余都收在这里）
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(page, showMenu) {
                        var acc = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { acc = 0f },
                            onHorizontalDrag = { _, drag ->
                                acc += drag
                                if (acc < -90f && !showMenu) {
                                    showMenu = true
                                    acc = 0f
                                }
                            },
                        )
                    },
            ) {
                when (page) {
                    0 -> HomeFeed(
                        daily = daily,
                        history = history,
                        trackCount = tracks.size,
                        favCount = favorites.size,
                        coverOf = { t -> api.coverOf(t) },
                        onPlay = { t, list -> play(t, list) },
                        // 离线时从第一首能放的开始，别一点就弹"还没缓存"
                        onPlayAll = {
                            (daily.firstOrNull { playableNow(it) } ?: daily.firstOrNull())
                                ?.let { play(it, daily) }
                        },
                        onRefresh = { refreshDaily() },
                        onOpenSearch = { showSearch = true },
                        onOpenLibrary = { page = 1; tab = 2 },
                        onOpenFavorites = { page = 1; tab = 1 },
                        onOpenPlaylists = { playlistsBrowse = true; showPlaylists = true },
                        rank = rank,
                        rankLoading = rankLoading,
                        rankRefreshing = rankRefreshing,
                        rankBang = rankBang,
                        onRankBang = {
                            rankBang = it
                            Store.rankBang = it
                        },
                        onRankRefresh = { loadRank(rankBang, refresh = true) },
                        onPlayRank = { song, list ->
                            // 曲库里已经有这首就直接放本地那份，省一次回源
                            val local = if (song.owned && song.localId > 0) {
                                tracks.firstOrNull { it.id == song.localId }
                            } else {
                                null
                            }
                            val picked = local ?: song.toTrack()
                            if (local != null) {
                                play(local, listOf(local))
                            } else {
                                val queueOf = list.map { it.toTrack() }
                                play(picked, queueOf)
                            }
                        },
                        guess = guess,
                        guessLoading = guessLoading,
                        guessRefreshing = guessRefreshing,
                        onGuessRefresh = { loadGuess(refresh = true) },
                        onPlayGuess = { song, list ->
                            // 本地条目用曲库里那份（标题、格式、封面都是全的），
                            // 在线条目直接包成 Track 走代理播放
                            val picked = if (song.local) {
                                tracks.firstOrNull { it.id == song.localId } ?: song.toTrack()
                            } else {
                                song.toTrack()
                            }
                            play(picked, list.map { it.toTrack() })
                        },
                        onOpenMenu = { showMenu = true },
                    )

                    1 -> if (libLocked) {
                        LibraryLockedPage(
                            onSearch = { showSearch = true },
                            onHome = { page = 0 },
                        )
                    } else LibraryPage(
                        tab = tab,
                        onTab = { idx ->
                            // 第 5 格「歌单」不是列表页签：直接摊开歌单目录
                            if (idx == 4) {
                                importOnOpen = false
                                playlistsBrowse = true
                                showPlaylists = true
                            } else {
                                tab = idx
                            }
                        },
                        counts = listOf(
                            "曲库" to tracks.size,
                            "喜欢" to favorites.size,
                            "最近" to history.size,
                            "推荐" to daily.size,
                            "歌单" to myPlaylists.size,
                        ),
                        shown = shown,
                        loading = loading || tabLoading,
                        error = error,
                        currentId = current?.id,
                        favIds = favIds,
                        coverOf = { t -> api.coverOf(t) },
                        onFav = { toggleFav(it) },
                        onPlay = { t, list ->
                            // 点一行就播，并直接进播放页，不再先弹详情；
                            // 队列用「当前筛选后的列表」，播下一首才不会跳回没筛的歌
                            play(t, list)
                            showNow = true
                        },
                        onOpenDetail = { t -> openDetail(t, shown) },
                        onSearch = { showSearch = true },
                        emptyText = when {
                            tab == 1 -> "还没有喜欢的歌\n点右侧心形收藏，换设备也能看到"
                            tab == 2 -> "还没有播放记录\n随便放一首就有了"
                            tab == 3 -> "推荐需要先有曲库\n扫描完成后这里会自动出现"
                            else -> "曲库是空的\n先去管理后台扫描一次"
                        },
                        onExtras = if (tab == 3) ({ refreshDaily() }) else null,
                        onDelete = { pendingDelete = it },
                    )

                    else -> MinePage(
                        // 顶栏显示「服务器里设的显示名」，没设才退回用户名
                        displayName = Store.displayName.ifBlank { Store.user }
                            .ifBlank { "未登录" },
                        trackCount = tracks.size,
                        favCount = favorites.size,
                        histCount = history.size,
                        playlists = myPlaylists,
                        playlistLoading = myPlaylistsLoading,
                        playlistCover = { p ->
                            p.cover
                                .ifBlank { if (p.coverTrackId > 0) api.coverUrl(p.coverTrackId) else "" }
                                .ifBlank { null }
                        },
                        onOpenLibrary = { page = 1; tab = 0 },
                        onOpenFavorites = { page = 1; tab = 1 },
                        onOpenHistory = { page = 1; tab = 2 },
                        onOpenPlaylists = {
                            openPlaylistId = null
                            importOnOpen = false
                            playlistsBrowse = true
                            showPlaylists = true
                        },
                        onImport = {
                            openPlaylistId = null
                            importOnOpen = true
                            playlistsBrowse = true
                            showPlaylists = true
                        },
                        onOpenPlaylist = { p ->
                            importOnOpen = false
                            playlistsBrowse = true
                            openPlaylistId = p.id
                            showPlaylists = true
                        },
                        onPlayPlaylist = { p ->
                            scope.launch {
                                runCatching { api.playlistDetail(p.id) }
                                    .onSuccess { d ->
                                        val merged = orderPlTracks(p.id, d.items + d.onlineItems.map { it.toTrack() })
                                        if (merged.isEmpty()) {
                                            error = "「${p.name}」还没有歌"
                                        } else {
                                            play(merged.first(), merged)
                                        }
                                    }
                                    .onFailure { error = "打开歌单失败：${it.message}" }
                            }
                        },
                        onRenamePlaylist = { p, name ->
                            scope.launch {
                                runCatching { api.renamePlaylist(p.id, name) }
                                    .onSuccess { saved ->
                                        myPlaylists = myPlaylists.map {
                                            if (it.id == p.id) it.copy(name = saved) else it
                                        }
                                        error = "已改名为《$saved》"
                                    }
                                    .onFailure { error = "改名失败：" + (it.message ?: "网络异常") }
                            }
                        },
                        onDeletePlaylist = { p ->
                            scope.launch {
                                runCatching { api.deletePlaylist(p.id) }
                                    .onSuccess {
                                        Store.dropPlaylist(p.id)
                                        myPlaylists = myPlaylists.filterNot { it.id == p.id }
                                        error = "已删除歌单《${p.name}》"
                                    }
                                    .onFailure { error = "删除失败：" + (it.message ?: "网络异常") }
                            }
                        },
                    )
                }
            }

            MenuDrawer(
                open = showMenu,
                onClose = { showMenu = false },
                nowTitle = current?.title,
                nowSub = current?.artist,
                nowSeed = current?.id?.toInt() ?: 0,
                nowCover = current?.let { api.coverOf(it) },
                playing = playing,
                onOpenPlayer = { if (current != null) showNow = true else page = 1 },
                onOpenSearch = { showSearch = true },
                onOpenPlaylists = { playlistsBrowse = true; showPlaylists = true },
                onOpenPlugins = { showPlugins = true },
                onOpenLogs = { showLogs = true },
                onOpenSettings = { showSettings = true },
            )
        }

        // 底部导航：首页 / 我的 分列两端，正在播的圆钮正中间（曲库不再占 tab）
        BottomDock(
            page = page,
            onSelect = { page = it },
            nowTitle = current?.title,
            nowSeed = current?.id?.toInt() ?: 0,
            nowCover = current?.let { api.coverOf(it) },
            playing = playing,
            progress = dockProgress,
            onOpenNow = {
                if (current != null) showNow = true else page = 1
            },
        )
    }

    // 长按删除的确认面板。普通用户只有「删本地」这一条路，
    // 管理员多一条「连服务器一起删」，服务端还会再校验一次角色。
    pendingDelete?.let { del ->
        DeleteTrackDialog(
            track = del,
            hasLocal = AudioStore.isDownloaded(del),
            isAdmin = Store.role == "admin",
            onDismiss = { pendingDelete = null },
            onDeleteLocal = {
                AudioStore.deleteDownload(del)
                pendingDelete = null
                cacheTick += 1
                error = "已删除手机本地文件：" + del.title
            },
            onDeleteBoth = {
                pendingDelete = null
                scope.launch {
                    runCatching { api.deleteTrack(del.id, true) }
                        .onSuccess { (fileDeleted, fileErr) ->
                            AudioStore.deleteDownload(del)
                            tracks = tracks.filterNot { it.id == del.id }
                            favorites = favorites.filterNot { it.id == del.id }
                            favIds = favIds - del.id
                            error = if (fileDeleted) {
                                "已删除服务器文件：" + del.title
                            } else {
                                "记录已删，文件没删掉：" + fileErr
                            }
                        }
                        .onFailure { error = "删除失败：" + it.message }
                    cacheTick += 1
                }
            },
        )
    }

    if (showLogs) {
        LogsDialog(api, onClose = { showLogs = false })
    }
    if (showPlaylists) {
        PlaylistsDialog(
            api,
            current,
            autoImport = importOnOpen,
            initialId = openPlaylistId,
            // 从「我的」进来的都是浏览：正在放歌也不该变成「加歌」模式
            browse = playlistsBrowse,
            onClose = {
                showPlaylists = false
                importOnOpen = false
                openPlaylistId = null
            },
            onPlay = { t, l -> play(t, l) },
            // 歌单里点歌：以这份歌单为队列播起来，并直接进播放页。
            // 歌单是 Dialog（独立窗口，永远盖在播放页之上），得先把它收起来，
            // 否则播放页会被压在下面看不见。
            onPlayOpenNow = { t, l ->
                play(t, l)
                if (current?.id == t.id) {
                    showPlaylists = false
                    importOnOpen = false
                    openPlaylistId = null
                    playlistTarget = null
                    showNow = true
                }
            },
            // 歌单内搜索结果点歌：和首页搜在线歌完全一致——插播进现有队列
            // （播完接回原来那首），不新起队列，播起来就直接进播放页。
            onInsertNow = { t ->
                playAppend(t)
                if (current?.id == t.id) {
                    showPlaylists = false
                    importOnOpen = false
                    openPlaylistId = null
                    playlistTarget = null
                    showNow = true
                }
            },
        )
    }
}

/* ---------------------------------------------------------------- 列表项 */

/**
 * 删歌确认。
 *
 * 两种情况必须分开，不然后果不一样：
 *   只删手机本地 —— 只是腾出空间，别人照常能听
 *   连服务器一起删 —— 所有人的曲库里都会消失，且文件真的没了
 * 后者只给管理员，界面上也不藏在二级菜单里，红字写清楚。
 */
@Composable
private fun DeleteTrackDialog(
    track: Track,
    hasLocal: Boolean,
    isAdmin: Boolean,
    onDismiss: () -> Unit,
    onDeleteLocal: () -> Unit,
    onDeleteBoth: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(GYSurface)
                .padding(20.dp),
        ) {
            Text("删除《${track.title}》", color = GYText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            DimText(track.artist.ifBlank { "未知歌手" }, 11)
            Spacer(Modifier.height(14.dp))

            if (hasLocal) {
                DialogAction(
                    title = "只删除手机本地",
                    desc = "手机上的文件删掉，服务器和其他设备不受影响",
                    color = GYText,
                    onClick = onDeleteLocal,
                )
                Spacer(Modifier.height(8.dp))
                if (isAdmin) {
                    DialogAction(
                        title = "手机和服务器一起删",
                        desc = "服务器上的音频文件会永久删除，所有设备都听不到了",
                        color = Color(0xFFF2657A),
                        onClick = onDeleteBoth,
                    )
                    Spacer(Modifier.height(8.dp))
                }
            } else {
                Text(
                    if (isAdmin) {
                        "这首歌手机上没有下载。是否删除服务器上的文件？删了所有设备都听不到。"
                    } else {
                        "这首歌手机上没有下载，没有可删的本地文件。删除服务器文件需要管理员权限。"
                    },
                    color = GYDim,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(12.dp))
                if (isAdmin) {
                    DialogAction(
                        title = "删除服务器文件",
                        desc = "永久删除，所有设备都听不到",
                        color = Color(0xFFF2657A),
                        onClick = onDeleteBoth,
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }

            Text(
                "取消",
                color = GYDim,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .clickable { onDismiss() }
                    .padding(vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun DialogAction(title: String, desc: String, color: Color, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GYInkSoft)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(title, color = color, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(3.dp))
        Text(desc, color = GYDim, fontSize = 10.5.sp, lineHeight = 15.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrackRow(
    t: Track,
    active: Boolean,
    coverUrl: String?,
    fav: Boolean,
    onFav: () -> Unit,
    onClick: () -> Unit,
    onDetail: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) GYInkSoft else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = { onLongPress?.invoke() })
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverBox(t.title, 48, t.id.toInt(), coverUrl)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                t.title,
                color = if (active) GYPrimary else GYText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Spacer(Modifier.height(2.dp))
            DimText(listOf(t.artist, t.album).filter { it.isNotBlank() }.joinToString(" · "))
        }
        Column(horizontalAlignment = Alignment.End) {
            // 时长比"格式"对用户更有用：一眼知道还有多久。
            // 解析不出时长时退回显示格式，不占一行空白。
            if (t.durationLabel.isNotBlank()) {
                DimText(t.durationLabel, 11)
            } else if (t.format.isNotBlank()) {
                DimText(t.format.uppercase(), 10)
            }
            if (t.durationLabel.isNotBlank() && t.format.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                DimText(t.format.uppercase(), 9)
            }
        }
        // 一行一件事：点行直接播并进播放页；详情（码率/文件信息/加入歌单/删文件）
        // 是低频操作，收进右边这颗 ⓘ 里，长按也还是它。
        IconButton(
            onClick = { (onDetail ?: onClick)() },
            modifier = Modifier.size(34.dp),
        ) {
            Icon(
                Icons.Rounded.Info,
                contentDescription = "详情",
                tint = GYDim,
                modifier = Modifier.size(18.dp),
            )
        }
        // 心形单独可点：点行是详情，点这里是收藏，互不干扰
        TextButton(
            onClick = onFav,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        ) {
            Text(
                if (fav) "♥" else "♡",
                color = if (fav) GYPrimary else GYDim,
                fontSize = 19.sp,
            )
        }
    }
}

/* ---------------------------------------------------------------- 曲库页 */

@Composable
private fun LibraryPage(
    tab: Int,
    onTab: (Int) -> Unit,
    counts: List<Pair<String, Int>>,
    shown: List<Track>,
    loading: Boolean,
    error: String,
    currentId: Long?,
    favIds: Set<Long>,
    coverOf: (Track) -> String?,
    onFav: (Track) -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onOpenDetail: (Track) -> Unit = {},
    onSearch: () -> Unit,
    emptyText: String,
    onExtras: (() -> Unit)?,
    onDelete: ((Track) -> Unit)? = null,
) {
    // 本页筛选：只在当前页签里过滤，不发请求——断网、只剩缓存文件时也能找歌。
    var query by remember { mutableStateOf("") }
    val key = query.trim()
    val hits = remember(shown, key) {
        if (key.isEmpty()) {
            shown
        } else {
            shown.filter {
                it.title.contains(key, ignoreCase = true) ||
                    it.artist.contains(key, ignoreCase = true) ||
                    it.album.contains(key, ignoreCase = true)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("曲库", "${shown.size} 首") {
            IconButton(onClick = onSearch) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = "全局搜索",
                    tint = GYDim,
                    modifier = Modifier.size(21.dp),
                )
            }
        }

        // 筛选框一直摆在页签上面：曲库几百首，找一首不该先进搜索页再退回来
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(50))
                .background(GYCard)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Search,
                contentDescription = null,
                tint = GYDim,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = TextStyle(color = GYText, fontSize = 12.5.sp),
                cursorBrush = SolidColor(GYPrimary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                decorationBox = { inner ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                "在本页搜歌名 / 歌手 / 专辑",
                                color = GYDim,
                                fontSize = 12.5.sp,
                            )
                        }
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                Text(
                    "✕",
                    color = GYDim,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { query = "" }
                        .padding(6.dp),
                )
            }
        }

        // 页签改成可横滑：多出「歌单」那一格后，窄屏上不会再挤掉「换一批」
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            counts.forEachIndexed { i, (label, n) ->
                val on = tab == i
                Text(
                    if (n > 0) "$label $n" else label,
                    color = if (on) GYPrimary else GYDim,
                    fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (on) GYPrimary.copy(alpha = 0.14f) else GYCard,
                        )
                        .clickable { onTab(i) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
            if (onExtras != null) {
                Text(
                    "换一批",
                    color = GYPrimary,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { onExtras() }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
        }

        if (error.isNotBlank()) {
            Text(
                error,
                color = Color(0xFFF2657A),
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }

        if (loading) {
            Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = GYPrimary, strokeWidth = 2.dp)
            }
            return@Column
        }

        if (key.isNotEmpty()) {
            Text(
                if (hits.isEmpty()) "没有匹配的歌" else "${hits.size} 首匹配",
                color = GYDim,
                fontSize = 10.5.sp,
                modifier = Modifier.padding(start = 20.dp, top = 2.dp, bottom = 4.dp),
            )
        }

        if (hits.isEmpty()) {
            EmptyHint(if (key.isNotEmpty()) "「$key」不在这一页里\n换个词，或切到别的页签" else emptyText)
            return@Column
        }

        LazyColumn(Modifier.weight(1f)) {
            items(hits, key = { it.id }) { t ->
                TrackRow(
                    t = t,
                    active = currentId == t.id,
                    coverUrl = coverOf(t),
                    fav = favIds.contains(t.id),
                    onFav = { onFav(t) },
                    onLongPress = { onDelete?.invoke(t) },
                    onDetail = { onOpenDetail(t) },
                    onClick = { onPlay(t, hits) },
                )
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

/* ---------------------------------------------------------------- 搜索页 */

@Composable
private fun SearchPage(
    query: String,
    onQuery: (String) -> Unit,
    searching: Boolean,
    results: List<Track>,
    history: List<String>,
    onPickHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onCommit: () -> Unit,
    currentId: Long?,
    favIds: Set<Long>,
    coverOf: (Track) -> String?,
    onFav: (Track) -> Unit,
    onPlay: (Track) -> Unit,
    onOpenDetail: (Track) -> Unit = {},
    onBack: () -> Unit,
    online: List<OnlineSong>,
    note: String,
    busyKeys: Set<String>,
    doneKeys: Set<String>,
    onPlayOnline: (OnlineSong) -> Unit,
    onDownloadOnline: (OnlineSong) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "返回",
                    tint = GYText,
                    modifier = Modifier.size(24.dp),
                )
            }
            Text("搜索", color = GYText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }

        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            placeholder = { Text("曲目、歌手、专辑", color = GYDim, fontSize = 13.sp) },
            leadingIcon = { Text("⌕", color = GYDim, fontSize = 18.sp) },
            trailingIcon = {
                if (searching) {
                    CircularProgressIndicator(
                        Modifier.height(15.dp).width(15.dp),
                        color = GYPrimary,
                        strokeWidth = 2.dp,
                    )
                } else if (query.isNotBlank()) {
                    TextButton(
                        onClick = { onQuery("") },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text("×", color = GYDim, fontSize = 17.sp) }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(50),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onCommit() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )

        if (query.isBlank()) {
            if (history.isEmpty()) {
                EmptyHint("输入歌名或歌手开始搜索\n先找本地曲库，找不到再联网")
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 14.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("搜索历史", color = GYText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "清空",
                        color = GYDim,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clickable { onClearHistory() }
                            .padding(6.dp),
                    )
                }
                Column(Modifier.padding(horizontal = 16.dp)) {
                    history.chunked(2).forEach { pair ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            pair.forEach { h ->
                                Text(
                                    h,
                                    color = GYText,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GYInkSoft)
                                        .clickable { onPickHistory(h) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            return@Column
        }

        // 结果区：本地命中就只显示本地，本地没有才展示网络音源
        when {
            results.isNotEmpty() -> {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("本地曲库", color = GYText, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(6.dp))
                    Text("${results.size} 首", color = GYDim, fontSize = 11.sp)
                }
                LazyColumn(Modifier.weight(1f).padding(top = 2.dp)) {
                    items(results, key = { it.id }) { t ->
                        TrackRow(
                            t = t,
                            active = currentId == t.id,
                            coverUrl = coverOf(t),
                            fav = favIds.contains(t.id),
                            onFav = { onFav(t) },
                            onDetail = { onOpenDetail(t) },
                            onClick = { onPlay(t) },
                        )
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }

            online.isNotEmpty() -> {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("本地没有", color = GYText, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(6.dp))
                    Text("以下来自网络音源，可直接试听或下载", color = GYDim, fontSize = 10.5.sp)
                }
                if (note.isNotBlank()) {
                    Text(
                        note,
                        color = Color(0xFFB46A1F),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
                LazyColumn(Modifier.weight(1f).padding(top = 2.dp)) {
                    items(online, key = { it.source + ":" + it.id }) { song ->
                        val k = song.source + ":" + song.id
                        OnlineSearchRow(
                            song = song,
                            busy = k in busyKeys,
                            done = k in doneKeys,
                            // 手机本地已经有这首（下载或边听边存），标一下，
                            // 和服务端「已下载」分开显示：本地有≠服务器有
                            cached = AudioStore.localFile(song.toTrack()) != null,
                            onPlay = { onPlayOnline(song) },
                            onDownload = { onDownloadOnline(song) },
                        )
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }

            searching -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = GYPrimary, strokeWidth = 2.dp)
            }

            else -> {
                if (note.isNotBlank()) {
                    EmptyHint(note)
                } else {
                    EmptyHint("没有找到「${query.trim()}」\n本地和网络都试过了")
                }
            }
        }
    }
}

/** 搜索页里的一条网络音源结果：点行试听，右侧下载到服务器。 */
@Composable
private fun OnlineSearchRow(
    song: OnlineSong,
    busy: Boolean,
    done: Boolean,
    cached: Boolean = false,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(GYCard)
            .clickable(onClick = onPlay)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverBox(
            title = song.title,
            size = 42,
            hueSeed = song.id.hashCode(),
            coverUrl = song.cover.ifBlank { null },
            radius = 10,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                color = GYText,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                DimText(song.artist.ifBlank { "未知歌手" }, 11)
                if (song.durationLabel.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    DimText("· ${song.durationLabel}", 10)
                }
                if (song.qualityLabel.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        song.qualityLabel,
                        color = GYPrimary,
                        fontSize = 9.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(GYPrimary.copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
                if (cached && !done) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "本地",
                        color = Color(0xFF1E7A8C),
                        fontSize = 9.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF1E7A8C).copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
        }
        if (done) {
            // 服务器里已有这首：不要再建一条重复下载任务
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1E8E4E).copy(alpha = 0.13f))
                    .clickable(enabled = false, onClick = onDownload)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    tint = Color(0xFF1E8E4E),
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(3.dp))
                Text("已下载", color = Color(0xFF1E8E4E), fontSize = 10.sp)
            }
        } else {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(GYCard)
                    .clickable(enabled = !busy, onClick = onDownload),
                contentAlignment = Alignment.Center,
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        Modifier.size(15.dp),
                        color = GYPrimary,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        Icons.Rounded.Download,
                        contentDescription = "下载到服务器",
                        tint = GYDim,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

/* ---------------------------------------------------------------- 我的 */

/**
 * 「我的」页：只放「我」的东西。
 *
 * 这里刻意不再有设置、插件、日志、退出这些运维入口——它们都在右滑菜单和设置页里，
 * 摆在「我的」只会把歌单挤到看不见的地方。现在的顺序是：
 *   欢迎卡（问候语 + 显示名）→ 四个可点的数字格 → 我创建的歌单。
 * 「我喜欢的音乐」那张大卡去掉了：上面的「喜欢」数字格已经能进同一个地方，
 * 同一件事摆两个入口只会让歌单往下沉。
 * 顶部不显示账号名，也不显示服务器地址：这两样都属于"连接信息"，不是身份。
 */
@Composable
private fun MinePage(
    displayName: String,
    trackCount: Int,
    favCount: Int,
    histCount: Int,
    playlists: List<Playlist>,
    playlistLoading: Boolean,
    playlistCover: (Playlist) -> String?,
    onOpenLibrary: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onImport: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onPlayPlaylist: (Playlist) -> Unit,
    onRenamePlaylist: (Playlist, String) -> Unit,
    onDeletePlaylist: (Playlist) -> Unit,
) {
    val scroll = rememberScrollState()
    val greeting = remember { greetingText() }
    var pendingDel by remember { mutableStateOf<Playlist?>(null) }
    var renaming by remember { mutableStateOf<Playlist?>(null) }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll),
        ) {
            PageHeader("我的")

            // ---------------- 欢迎卡 ----------------
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        Brush.linearGradient(listOf(GYCard, GYSurface)),
                    )
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Brush.linearGradient(listOf(GYPrimaryDeep, GYPrimary))),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        displayName.take(1).uppercase(),
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(greeting, color = GYPrimary, fontSize = 12.sp)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        displayName,
                        color = GYText,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "今天想听点什么？",
                        color = GYDim,
                        fontSize = 10.5.sp,
                    )
                }
            }

            // ---------------- 三个数字格 ----------------
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MineStat(Icons.Rounded.LibraryMusic, trackCount, "曲库", Modifier.weight(1f), onOpenLibrary)
                MineStat(Icons.Rounded.Favorite, favCount, "喜欢", Modifier.weight(1f), onOpenFavorites)
                MineStat(Icons.Rounded.History, histCount, "最近", Modifier.weight(1f), onOpenHistory)
            }

            // ---------------- 我创建的歌单 ----------------
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("我的歌单", color = GYText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (playlists.isEmpty()) "还没有歌单" else "${playlists.size} 个歌单",
                        color = GYDim,
                        fontSize = 10.5.sp,
                    )
                }
                Text(
                    "新建",
                    color = GYDim,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { onOpenPlaylists() }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                )
                Text(
                    "导入",
                    color = GYPrimary,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(GYPrimary.copy(alpha = 0.12f))
                        .clickable { onImport() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }

            when {
                playlistLoading && playlists.isEmpty() -> Box(
                    Modifier.fillMaxWidth().height(90.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = GYPrimary, strokeWidth = 2.dp) }

                playlists.isEmpty() -> Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(GYCard)
                        .padding(vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("还没有歌单", color = GYText.copy(alpha = 0.7f), fontSize = 13.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "点「新建」起一个，或「导入」粘贴 QQ / 酷狗 / 酷我 / 网易云的分享链接",
                        color = GYDim,
                        fontSize = 10.5.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }

                else -> playlists.forEach { p ->
                    PlaylistRow(
                        playlist = p,
                        cover = playlistCover(p),
                        onOpen = { onOpenPlaylist(p) },
                        onPlay = { onPlayPlaylist(p) },
                        onLongPress = { pendingDel = p },
                    )
                }
            }

        }

        Text(
            "GY Music · 自托管音乐库",
            color = GYDim,
            fontSize = 10.sp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
            textAlign = TextAlign.Center,
        )
    }

    // 长按歌单 → 改名或删除。删除只删歌单本身，曲库里的歌和手机上的文件都不动。
    pendingDel?.let { p ->
        AlertDialog(
            onDismissRequest = { pendingDel = null },
            containerColor = GYSurface,
            title = { Text("歌单 · ${p.name}", color = GYText, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "删除后《${p.name}》会从歌单列表里移除，里面的歌和手机上的文件都不会被删。",
                    color = GYText.copy(alpha = 0.78f),
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                )
            },
            confirmButton = {
                // 两个动作放在同一侧：改名在前、删除在后，删除保持红色警示
                Row {
                    TextButton(onClick = {
                        renaming = p
                        pendingDel = null
                    }) {
                        Text("修改名字", color = GYPrimary, fontSize = 13.5.sp)
                    }
                    TextButton(onClick = {
                        onDeletePlaylist(p)
                        pendingDel = null
                    }) {
                        Text("删除", color = GYPrimary, fontSize = 13.5.sp)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDel = null }) {
                    Text("取消", color = GYDim, fontSize = 13.5.sp)
                }
            },
        )
    }

    // 改名的输入框。名字上限和服务端一致（40 个字），空名直接禁用保存。
    renaming?.let { p ->
        var name by remember(p.id) { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            containerColor = GYSurface,
            title = { Text("修改歌单名", color = GYText, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { if (it.length <= 40) name = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "最多 40 个字，重名会提示",
                        color = GYDim,
                        fontSize = 10.5.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val next = name.trim()
                        if (next.isNotEmpty()) onRenamePlaylist(p, next)
                        renaming = null
                    },
                    enabled = name.trim().isNotEmpty() && name.trim() != p.name,
                ) {
                    Text(
                        "保存",
                        color = if (name.trim().isNotEmpty() && name.trim() != p.name) GYPrimary else GYDim,
                        fontSize = 13.5.sp,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) {
                    Text("取消", color = GYDim, fontSize = 13.5.sp)
                }
            },
        )
    }
}

@Composable
private fun MineStat(
    icon: ImageVector,
    n: Int,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(GYInkSoft)
            .clickable { onClick() }
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = GYPrimary.copy(alpha = 0.85f), modifier = Modifier.size(16.dp))
        Spacer(Modifier.height(6.dp))
        Text("$n", color = GYText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(1.dp))
        Text(label, color = GYDim, fontSize = 10.sp)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaylistRow(
    playlist: Playlist,
    cover: String?,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onLongPress: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverBox(playlist.name, 52, playlist.id.toInt(), cover, radius = 13)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                playlist.name,
                color = GYText,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                "${playlist.trackCount} 首" + if (playlist.origin.isNotBlank()) " · 外部导入" else "",
                color = GYDim,
                fontSize = 10.5.sp,
            )
        }
        PlayCircle(onClick = onPlay)
    }
}

@Composable
private fun PlayCircle(onClick: () -> Unit) {
    Box(
        Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(50))
            .background(GYPrimary.copy(alpha = 0.16f))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.PlayArrow,
            contentDescription = "播放",
            tint = GYPrimary,
            modifier = Modifier.size(19.dp),
        )
    }
}

/* ---------------------------------------------------------------- 连接页 */

@Composable
private fun ConnectScreen(api: Api, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    // 地址内置且不展示；账号不预填，避免所有人都从 admin 开始猜
    var user by remember { mutableStateOf(Store.user) }
    var pass by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("GY Music", color = GYText, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        DimText("连接你的自托管音乐库", 13)
        Spacer(Modifier.height(28.dp))

        OutlinedTextField(
            value = user,
            onValueChange = { user = it },
            label = { Text("用户名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = pass,
            onValueChange = { pass = it },
            label = { Text("密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )

        if (msg.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            DimText(msg, 12)
        }

        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                scope.launch {
                    busy = true
                    msg = "探测服务器…"
                    try {
                        // 地址内置且不暴露给用户，直接用保存的/默认的那条
                        val list = listOf(Store.server.ifBlank { DEFAULT_SERVER })
                        val hit = api.pickServer(list) ?: throw IllegalStateException("连不上服务器，请检查网络")
                        Store.server = hit.first
                        msg = "已连接 · ${hit.second}ms，登录中…"
                        api.login(user, pass)
                        onDone()
                    } catch (e: Exception) {
                        msg = e.message ?: "连接失败"
                    } finally {
                        busy = false
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = GYPrimary),
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.height(18.dp).width(18.dp), color = Color.White, strokeWidth = 2.dp)
            } else {
                Text("连接", color = Color.White, fontSize = 15.sp)
            }
        }
    }
}

/* ---------------------------------------------------------------- 全屏播放页 */

/**
 * 全屏播放页。
 *
 * 之前是 Dialog：进度条被压在弹窗里、歌词只有一小块，拖动也不行。
 * 现在整页接管：大封面、可拖动的真实进度、上下曲/随机/循环、
 * 歌词与队列共用一块区域，返回才回到曲库。
 */
@Composable
private fun NowPlayingScreen(
    api: Api,
    controller: MediaController?,
    track: Track,
    queue: List<Track>,
    playing: Boolean,
    fav: Boolean,
    playMode: Int,
    radio: Boolean,
    onBack: () -> Unit,
    onToggle: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onQuality: () -> Unit,
    onFav: () -> Unit,
    onAdd: () -> Unit,
    onOpenDetail: () -> Unit,
    onCycleMode: () -> Unit,
    onRadio: () -> Unit,
    onQueuePlay: (Track) -> Unit,
    sleepUntil: Long,
    sleepTrack: Boolean,
    onSleep: (Int) -> Unit,
) {
    var posMs by remember(track.id) { mutableStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragMs by remember { mutableStateOf(0L) }
    // 0 封面页 / 1 歌词页：左右滑动切换（和鸿蒙端一致）
    var page by remember { mutableStateOf(0) }
    // 动效歌词（方案 D · 云阶 / 心象）测试页：整屏接管，主题存本地
    var fxOpen by remember { mutableStateOf(false) }
    var fxTheme by remember { mutableStateOf(FxTheme.of(Store.fxTheme)) }
    BackHandler(enabled = fxOpen) { fxOpen = false }
    // 系统栏跟随页面：普通页暖纸底 + 深色图标；全屏动效歌词页墨底 + 浅色图标
    val fxView = LocalView.current
    SideEffect {
        val win = (fxView.context as? Activity)?.window ?: return@SideEffect
        val bar = if (fxOpen) 0xFF07090F.toInt() else 0xFFF4F1EB.toInt()
        win.statusBarColor = bar
        win.navigationBarColor = bar
        WindowCompat.getInsetsController(win, fxView).apply {
            isAppearanceLightStatusBars = !fxOpen
            isAppearanceLightNavigationBars = !fxOpen
        }
    }
    var showQueue by remember { mutableStateOf(false) }
    var swipeX by remember { mutableStateOf(0f) }
    // 竖向下拉的位移：在图4 这个封面页往下拖就收起播放页
    var swipeY by remember { mutableStateOf(0f) }
    var lines by remember(track.id) { mutableStateOf<List<LyricLine>>(emptyList()) }
    // 服务端没取到词时给的原因，显示在空态里，免得只能看到一句"没有歌词"
    var lyricHint by remember(track.id) { mutableStateOf("") }
    var loading by remember(track.id) { mutableStateOf(true) }
    // 歌词偏移与睡眠面板：偏移存本地，换歌不丢
    var offset by remember { mutableStateOf(Store.lyricOffset) }
    var showSleep by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    // 手动滑歌词时先交出控制权，松手 2.5 秒后再回到当前句
    var lyricHoldUntil by remember { mutableStateOf(0L) }
    // 进度条下方那行「MP3 · 320 kbps · 44.1 kHz」。
    // 本地歌的技术信息要服务端读一次音频头；在线歌的音源与码率在 Track 里，
    // 格式和体积是服务端探一次直链响应头才有的（见 sqonline/probe）。
    var detail by remember(track.id) { mutableStateOf<TrackDetail?>(null) }
    var onlineInfo by remember(track.id, track.onlineQuality) {
        mutableStateOf<OnlineMediaInfo?>(null)
    }
    LaunchedEffect(track.id) {
        detail = null
        if (!track.online) {
            detail = runCatching { api.trackDetail(track.id) }.getOrNull()
        }
    }
    LaunchedEffect(track.id, track.onlineQuality) {
        onlineInfo = null
        if (track.online) {
            onlineInfo = runCatching { api.onlineMediaInfo(track) }.getOrNull()
        }
    }
    // 在线歌的封面兜底：热榜/歌单条目偶尔只带 songId 不带图。
    // 这里问服务端要一次（详情 → 同名重搜 → 换源），比客户端自己搜一遍更准，
    // 也不会把名字相近的别的歌的专辑图贴上来。
    var coverFix by remember(track.id, track.onlineId) { mutableStateOf("") }
    LaunchedEffect(track.id, track.onlineId, track.coverUrl) {
        coverFix = ""
        if (!track.online || api.coverOf(track) != null) return@LaunchedEffect
        coverFix = runCatching { api.onlineCover(track) }.getOrNull().orEmpty()
        if (coverFix.isNotBlank()) Logs.add("cover", "服务端补到封面：${track.title}")
    }

    // 300ms 足够跟手，也不会每帧读一次 controller
    LaunchedEffect(controller, track.id) {
        while (true) {
            if (!dragging) posMs = controller?.currentPosition ?: 0L
            delay(300)
        }
    }

    LaunchedEffect(track.id) {
        loading = true
        val r = runCatching { api.lyricsFor(track) }
        lines = r.getOrNull()?.lines ?: emptyList()
        lyricHint = r.getOrNull()?.hint.orEmpty()
        r.onFailure {
            Logs.add("lyrics", "加载失败：${it.message}")
            // 404 说明服务端还是旧版，没有这个接口——这句提示能省掉一轮排查
            if (it.message?.contains("404") == true) lyricHint = "服务端版本过低，升级后才能取在线歌词"
        }
        loading = false
    }

    val durMs = (controller?.duration ?: 0L).takeIf { it > 0 } ?: track.durationMs.toLong()
    val showMs = if (dragging) dragMs else posMs
    // 偏移为正 = 歌词延后，比对时用播放时间减去偏移
    val lyrMs = (posMs - (offset * 1000f).toLong()).coerceAtLeast(0L)
    val active = lines.indices.lastOrNull { lines[it].timeMs in 0..lyrMs } ?: -1
    /*
     * 当前句停在正中，而不是贴到列表顶端 / 沉到列表底部。
     *
     * 列表用 contentPadding(vertical = halfH) 在首尾各垫了半个视口，
     * 所以 scrollToItem(active, 0) 会把命中行顶到「上留白的底边」，
     * 也就是视口正中——第一句和最后一句同样能居中。
     *
     * 0.10.72 曾按视口高度再叠加一个 -(vh/2 - rowH/2) 负偏移，
     * 与 contentPadding 双重补偿，把当前句越推越往下，最后被 clamp 到
     * 列表底部（截图里高亮句沉在最下面）。这里去掉负偏移，回到干净居中。
     */
    LaunchedEffect(active, page) {
        if (page != 1 || active < 0) return@LaunchedEffect
        if (System.currentTimeMillis() < lyricHoldUntil) return@LaunchedEffect
        listState.animateScrollToItem(active)
    }

    // 在线歌的 id 是负数，直接取模会得到负色相，Color.hsl 会抛异常
    val hue = Math.floorMod(track.id * 37, 360L).toFloat()
    val bg = Brush.verticalGradient(
        listOf(Color(0xFFF7F4EE), GYBackground, GYBackground),
    )

    // 动效歌词测试页（方案 D · 云阶 / 心象）：整屏接管，收起后回到经典播放页
    if (fxOpen) {
        FxNowPlayingScreen(
            track = track,
            playing = playing,
            fav = fav,
            lines = lines,
            loading = loading,
            lyricHint = lyricHint,
            offsetSec = offset,
            controller = controller,
            posMs = posMs,
            theme = fxTheme,
            onTheme = {
                fxTheme = it
                Store.fxTheme = it.key
            },
            coverUrl = api.coverOf(track) ?: coverFix.ifBlank { null },
            onBack = { fxOpen = false },
            onToggle = onToggle,
            onPrev = onPrev,
            onNext = onNext,
            onFav = onFav,
            onQueue = { showQueue = true },
            onSeek = onSeek,
        )
    } else {
    // 版式（自上而下）：顶栏 → 可滑内容（封面 / 歌词）→ 进度 → 控制
    // 左滑看歌词、右滑回封面；队列单独全屏，不再和歌词挤同一块地方。
    Column(Modifier.fillMaxSize().background(bg).statusBarsPadding().navigationBarsPadding()) {
        // 顶栏：收起 + 歌名/歌手 + 队列入口
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "收起",
                    tint = GYText,
                    modifier = Modifier.size(26.dp),
                )
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    track.title,
                    color = GYText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    track.artist,
                    color = GYDim,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            // 右上角：动效歌词入口（方案 D · 云阶 / 心象），和左侧收起键等宽，歌名保持居中。
            Text(
                "动效",
                color = GYPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .width(44.dp)
                    .clip(RoundedCornerShape(50))
                    .background(GYPrimary.copy(alpha = 0.13f))
                    .clickable { fxOpen = true }
                    .padding(vertical = 6.dp),
            )
        }

        // 内容区：封面页 ↔ 歌词页，横向滑动切换；封面页往下拖则收起播放页。
        // 用一个手势循环自己判方向，不再用两个 detectXxx 互相抢事件——
        // 那样会有一半的拖动被另一只手势吃掉（往下拖没反应）。
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .pointerInput(page) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dx = 0f
                        var dy = 0f
                        // 0 方向未定 / 1 横向翻页 / 2 竖向拖拽
                        var axis = 0
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            dx += ch.positionChange().x
                            dy += ch.positionChange().y
                            if (axis == 0 && (abs(dx) > 18f || abs(dy) > 18f)) {
                                axis = if (abs(dx) > abs(dy)) 1 else 2
                            }
                            if (axis == 1) {
                                swipeX = dx
                                ch.consume()
                            } else if (axis == 2 && page == 0) {
                                // 歌词页往下拖是在翻歌词，这里不能抢事件
                                swipeY = dy
                                ch.consume()
                            }
                        }
                        when (axis) {
                            1 -> if (swipeX < -70f) page = 1 else if (swipeX > 70f) page = 0
                            2 -> if (page == 0 && swipeY > 90f) onBack()
                        }
                        swipeX = 0f
                        swipeY = 0f
                    }
                },
        ) {
            if (page == 0) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val side = if (maxWidth < 380.dp) (maxWidth * 0.74f).coerceAtMost(258.dp) else 266.dp
                        // 黑胶：有海报贴中央圆标，没海报是光谱盘面；暂停停在当前角度
                        VinylDisc(
                            title = track.title,
                            sizeDp = side,
                            coverUrl = api.coverOf(track) ?: coverFix.ifBlank { null },
                            playing = playing,
                            modifier = Modifier.clickable { onOpenDetail() },
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                track.title,
                                color = GYText,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            DimText(
                                listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
                                11,
                            )
                        }
                        // 加入歌单：原来在底部那排胶囊里，挪到收藏旁边更像一组操作
                        IconButton(onClick = onAdd) {
                            Icon(
                                Icons.Rounded.PlaylistAdd,
                                contentDescription = "加入歌单",
                                tint = GYDim,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        IconButton(onClick = onFav) {
                            Icon(
                                if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = if (fav) "取消喜欢" else "喜欢",
                                tint = if (fav) GYPrimary else GYDim,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    // 歌词对不齐时手动挪半秒，存档到本地
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "−0.5s",
                            color = GYDim,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    offset = (offset - 0.5f).coerceIn(-5f, 5f)
                                    Store.lyricOffset = offset
                                }
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                        Text(
                            if (offset == 0f) "偏移 0.0s" else "偏移 ${if (offset > 0) "+" else ""}${"%.1f".format(offset)}s",
                            color = if (offset == 0f) GYDim else GYPrimary,
                            fontSize = 10.sp,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                        Text(
                            "+0.5s",
                            color = GYDim,
                            fontSize = 10.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    offset = (offset + 0.5f).coerceIn(-5f, 5f)
                                    Store.lyricOffset = offset
                                }
                                .padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }

                    when {
                        loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = GYPrimary, strokeWidth = 2.dp)
                        }

                        lines.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    if (track.online) "这首歌暂时没有歌词" else "这首歌还没有匹配到歌词",
                                    color = GYDim,
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    when {
                                        lyricHint.isNotBlank() -> lyricHint
                                        track.online -> "音源没有返回歌词，换一首试试"
                                        else -> "把 .lrc 放到音乐目录的任意位置都行，\n服务端会按歌名在整个曲库里找"
                                    },
                                    color = GYDim,
                                    fontSize = 11.sp,
                                    lineHeight = 17.sp,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }

                        // 用 BoxWithConstraints 拿视口高度，首尾各留半个高度：
                        // 没有这段留白，第一句和最后一句永远滚不到正中。
                        else -> BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                            val halfH = maxHeight / 2
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        // 只观察、不拦截，否则歌词就滑不动了
                                        awaitPointerEventScope {
                                            while (true) {
                                                val ev = awaitPointerEvent(PointerEventPass.Initial)
                                                val down = ev.changes.any { it.pressed }
                                                if (down) {
                                                    lyricHoldUntil = Long.MAX_VALUE
                                                } else if (lyricHoldUntil == Long.MAX_VALUE) {
                                                    lyricHoldUntil = System.currentTimeMillis() + 2500
                                                }
                                            }
                                        }
                                    },
                                contentPadding = PaddingValues(horizontal = 26.dp, vertical = halfH),
                            ) {
                                itemsIndexed(lines) { i, line ->
                                    Text(
                                        line.text.ifBlank { "·" },
                                        color = if (i == active) GYPrimary else GYDim,
                                        fontSize = if (i == active) 16.sp else 13.5.sp,
                                        fontWeight = if (i == active) FontWeight.SemiBold else FontWeight.Normal,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                // 点哪句就把它摆到正中，别等下一句才跟上
                                                lyricHoldUntil = 0L
                                                onSeek(line.timeMs.toLong())
                                            }
                                            .padding(vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                }

            // 页码点：提示这一屏能左右滑
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(0, 1).forEach { i ->
                    Box(
                        Modifier
                            .size(width = if (page == i) 16.dp else 6.dp, height = 6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (page == i) GYPrimary else GYLine)
                            .clickable { page = i },
                    )
                }
            }
        }

        // 技术信息 + 音质切换：唯一要挪到进度条上方的那一行。
        // 用户反馈安卓这行字放大太多、信息显示不全，从 9.5sp 缩回 8.sp。
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 26.dp, end = 22.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                infoLineOf(track, detail, onlineInfo),
                color = GYDim,
                fontSize = 8.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            if (track.online) {
                Text(
                    "音质 ${qualityTextOf(track)}  ⇄",
                    color = GYPrimary,
                    fontSize = 8.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(GYPrimary.copy(alpha = 0.14f))
                        .clickable { onQuality() }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                )
            } else {
                Text(
                    "本地",
                    color = GYDim,
                    fontSize = 9.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(GYInkSoft)
                        .clickable { onOpenDetail() }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }

        // 进度条 + 时间行：只挪了上面那行技术信息到进度条上方，进度条和时间留在原位。
        // 拖动时先只动 UI，松手才 seek，避免一路抖。
        Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 6.dp)) {
            Slider(
                value = showMs.toFloat().coerceIn(0f, durMs.coerceAtLeast(1).toFloat()),
                onValueChange = { dragging = true; dragMs = it.toLong() },
                onValueChangeFinished = {
                    onSeek(dragMs)
                    posMs = dragMs
                    dragging = false
                },
                valueRange = 0f..durMs.coerceAtLeast(1).toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = GYPrimary,
                    activeTrackColor = GYPrimary,
                    inactiveTrackColor = GYLine,
                ),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                DimText(fmtMs(showMs), 10)
                DimText(fmtMs(durMs), 10)
            }
        }

        // 主控制：播放模式 / 上一首 / 播放 / 下一首 / 当前播放列表
        // 模式键三态循环：列表循环 → 单曲循环 → 随机播放，
        // 原来挤在右边的「循环」位置换成了队列入口，右上角那颗去掉了。
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModeIcon(playMode, onClick = onCycleMode)
            CtrlIcon(Icons.Rounded.SkipPrevious, onClick = onPrev)
            Box(
                Modifier
                    .size(62.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brush.linearGradient(listOf(Color(0xFFE2604A), GYPrimary)))
                    .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playing) "暂停" else "播放",
                    tint = Color.White,
                    modifier = Modifier.size(30.dp),
                )
            }
            CtrlIcon(Icons.Rounded.SkipNext, onClick = onNext)
            CtrlIcon(
                Icons.Rounded.QueueMusic,
                active = showQueue,
                onClick = { showQueue = true },
            )
        }

    }
    }

    // 播放队列：整屏展开，和鸿蒙端一致（点条目直接切歌并收起重回播放页）
    if (showQueue) {
        Dialog(
            onDismissRequest = { showQueue = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(GYBackground)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // 打开队列时，正在播的那首直接落在屏幕正中——不用再往下找。
                // 先 scrollToItem 顶到顶部，等一帧拿到真实行高和视口高度，
                // 再按「行中心到视口中心」的差值补一次，长歌名两行也不会偏。
                val queueState = rememberLazyListState()
                val activeIndex = queue.indexOfFirst { it.id == track.id }
                LaunchedEffect(Unit) {
                    if (activeIndex < 0) return@LaunchedEffect
                    queueState.scrollToItem(activeIndex)
                    // 首帧可能还没量完，最多等三帧把这一行等出来，别让定位失效
                    var row = queueState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
                    var tries = 0
                    while (row == null && tries < 3) {
                        withFrameNanos { }
                        row = queueState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIndex }
                        tries++
                    }
                    val vh = queueState.layoutInfo.viewportSize.height
                    if (vh > 0 && row != null) {
                        queueState.scrollBy(row.offset + row.size / 2f - vh / 2f)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(58.dp).padding(start = 4.dp, end = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { showQueue = false }) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "收起",
                            tint = GYText,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text("播放队列", color = GYText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        DimText("${queue.size} 首", 10)
                    }
                    Text(
                        "收起",
                        color = GYDim,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { showQueue = false }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = queueState,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    itemsIndexed(queue) { i, t ->
                        val on = t.id == track.id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (on) GYPrimary.copy(alpha = 0.12f) else Color.Transparent)
                                .clickable {
                                    onQueuePlay(t)
                                    showQueue = false
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (on) "▮▮" else "${i + 1}",
                                color = if (on) GYPrimary else GYDim,
                                fontSize = 10.sp,
                                modifier = Modifier.width(22.dp),
                                textAlign = TextAlign.Center,
                            )
                            CoverBox(t.title, 40, t.id.toInt(), api.coverOf(t), radius = 9)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    t.title,
                                    color = if (on) GYPrimary else GYText,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                                DimText(t.artist, 10)
                            }
                            DimText(t.durationLabel, 10)
                        }
                    }
                }
            }
        }
    }

    if (showSleep) {
        Dialog(onDismissRequest = { showSleep = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(GYSurface)
                    .padding(22.dp),
            ) {
                Text("睡眠定时", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                DimText("到点自动暂停，不丢播放位置，也不清空队列。", 11)
                Spacer(Modifier.height(16.dp))
                listOf(15, 30, 45, 60).forEach { m ->
                    Text(
                        "$m 分钟后暂停",
                        color = GYText,
                        fontSize = 13.5.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(GYInkSoft)
                            .clickable { onSleep(m); showSleep = false }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                }
                Text(
                    "播完当前这首就停",
                    color = GYText,
                    fontSize = 13.5.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(GYInkSoft)
                        .clickable { onSleep(-1); showSleep = false }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "关闭定时",
                    color = GYPrimary,
                    fontSize = 13.5.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .clickable { onSleep(0); showSleep = false }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        }
    }
}

/**
 * 播放模式键：三态合一（列表循环 / 单曲循环 / 随机）。
 * 图标统一垫一层淡紫圆底，切换时骨架不变——比光秃秃一个图标更像「一个键」，
 * 也能和旁边上一首/下一首拉开层次。
 */
@Composable
private fun ModeIcon(mode: Int, onClick: () -> Unit) {
    Box(
        Modifier
            .size(46.dp)
            .clip(RoundedCornerShape(50))
            // 默认的列表循环低调处理，用户主动切到单曲/随机才亮起来
            .background(if (mode == 0) GYCard else GYPrimary.copy(alpha = 0.14f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            when (mode) {
                1 -> Icons.Rounded.RepeatOne
                2 -> Icons.Rounded.Shuffle
                else -> Icons.Rounded.Repeat
            },
            contentDescription = "播放模式",
            tint = if (mode == 0) GYText else GYPrimary,
            modifier = Modifier.size(23.dp),
        )
    }
}

@Composable
private fun CtrlIcon(icon: ImageVector, active: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(46.dp)) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) GYPrimary else GYText,
            modifier = Modifier.size(23.dp),
        )
    }
}

@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (on) GYPrimary.copy(alpha = 0.17f) else GYCard)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (on) {
            Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(Color(0xFF1E8E4E)))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            color = if (on) GYPrimary else GYText.copy(alpha = 0.78f),
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun TabLabel(text: String, on: Boolean, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text,
            color = if (on) GYText else GYDim,
            fontSize = 12.5.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(bottom = 7.dp),
        )
        Box(
            Modifier
                .width(if (on) 18.dp else 0.dp)
                .height(2.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(GYPrimary),
        )
    }
}

private fun fmtMs(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        "%d:%02d:%02d".format(h, m, s)
    } else {
        "%d:%02d".format(m, s)
    }
}

/* ------------------------------------------------------- 在线歌：信息条与音质切换 */

/** 音源代号 → 平台中文名，和鸿蒙端保持同一套叫法。 */
private fun platformName(src: String): String = when (src.lowercase()) {
    "kw", "kuwo" -> "酷我音乐"
    "qq" -> "QQ 音乐"
    "kg", "kugou" -> "酷狗音乐"
    "mg", "migu" -> "咪咕音乐"
    "wy", "netease" -> "网易云音乐"
    else -> if (src.isBlank()) "在线" else src.uppercase()
}

/** 音源对应的三档码率枚举名，顺序即点击顺序：128k → 320k → 无损。 */
private fun qualityCodes(src: String): List<String> {
    val p = src.uppercase().ifBlank { "KW" }
    return listOf("${p}_MP3_128", "${p}_MP3_320", "${p}_FLAC_2000")
}

/** 当前处在第几档：0=128k 1=320k 2=无损。枚举里没有码率时按设置里的偏好猜。 */
private fun qualityStepOf(t: Track): Int {
    val q = t.onlineQuality.uppercase()
    if (q.contains("FLAC") || q.contains("APE")) return 2
    if (q.contains("320")) return 1
    if (q.contains("128")) return 0
    return when (Store.onlineQuality) {
        "lossless", "flac", "flac24bit" -> 2
        "high", "320k" -> 1
        "standard" -> 0
        // 自动：实际档位由服务端挑，这里当最高档，点一下从 128k 开始走循环
        else -> 2
    }
}

private fun qualityTextOf(t: Track): String {
    // 榜单条目常常不带码率，此时显示「自动」比硬说 128k 诚实
    if (t.onlineQuality.isBlank() && Store.onlineQuality == "auto") return "自动"
    return when (qualityStepOf(t)) {
        2 -> "无损"
        1 -> "320k"
        else -> "128k"
    }
}

/**
 * 进度条下面那行技术信息。
 *
 * 在线歌回答「从哪拉的、什么码率、什么格式、多大」；本地歌回答
 * 「什么格式、多少码率、多大」，码率/采样率/位深要服务端读音频头，
 * 读不到就少显示几段，不写「—」占位。
 */
private fun infoLineOf(t: Track, d: TrackDetail?, probe: OnlineMediaInfo? = null): String {
    if (t.online) {
        val parts = mutableListOf(platformName(t.onlineSource), "在线流", qualityTextOf(t))
        // 码率后面接格式和体积，和本地歌的排列顺序保持一致
        probe?.let {
            if (it.format.isNotBlank()) parts += it.format.uppercase()
            if (it.sizeLabel.isNotBlank()) parts += it.sizeLabel
        }
        return parts.joinToString(" · ")
    }
    val parts = mutableListOf<String>()
    if (t.format.isNotBlank()) parts += t.format.uppercase()
    if (d != null) {
        if (d.bitrateKbps > 0) parts += "${d.bitrateKbps} kbps"
        if (d.sampleRateLabel.isNotBlank()) parts += d.sampleRateLabel
        if (d.bitDepth > 0) parts += "${d.bitDepth} bit"
        if (d.sizeLabel.isNotBlank()) parts += d.sizeLabel
    }
    return if (parts.isEmpty()) "本地文件" else parts.joinToString(" · ")
}

/**
 * 把一首歌收进歌单。
 *
 * 在线歌的 id 是负的，走本地条目接口服务端只会回「trackId 必填」，
 * 必须单独存进 playlist_online_items；这也是播放页「加入」一直失败的原因。
 */
private suspend fun addTrackToPlaylist(api: Api, playlistId: Long, t: Track) {
    if (t.online) {
        api.addOnlineToPlaylist(
            playlistId,
            PlaylistOnlineItem(
                source = t.onlineSource,
                songId = t.onlineId,
                title = t.title,
                artist = t.artist,
                album = t.album,
                cover = t.coverUrl,
                durationMs = t.durationMs.toLong(),
                quality = t.onlineQuality,
            ),
        )
    } else {
        api.addToPlaylist(playlistId, t.id)
    }
    // 记住「刚加进这个歌单」，打开歌单时据此把它顶到最前（和鸿蒙端一致）。
    // 服务端 position 已置顶，但详情是本地段+在线段拼的，在线歌会掉段。
    Store.notePlaylistAdd(playlistId, t.key)
}

/**
 * 按客户端记下的加入顺序重排歌单曲目：刚加的在最前，旧的往下叠。
 * 服务端 position 已把每组新歌排第一，但本地/在线两段拼接会让在线新歌掉到本地后面；
 * 这里用「刚加的」记录跨两段统一排序。别的端加的、导入的（本地没记录）保持服务端顺序。
 */
private fun orderPlTracks(playlistId: Long, merged: List<Track>): List<Track> {
    val ord = Store.playlistOrder(playlistId)
    if (ord.isEmpty()) return merged
    val out = mutableListOf<Track>()
    for (k in ord) {
        val hit = merged.firstOrNull { it.key == k }
        if (hit != null && !out.any { it.key == k }) out.add(hit)
    }
    for (t in merged) if (!out.any { it.key == t.key }) out.add(t)
    return out
}

/* ---------------------------------------------------------------- 歌单弹窗 */

/**
 * 歌单放在弹窗里，而不是再加一个底部 tab：
 * 手机上第五个 tab 会把文字挤到换行，而"把当前这首收进歌单"本来就是低频动作。
 */
/**
 * 普通用户被关掉本地曲库时的曲库页。
 *
 * 不显示"空曲库"：那会让人以为是扫描失败或自己没歌，
 * 说清楚"是权限"并给出仍能用的入口（搜索 / 榜单），比一个 403 友好得多。
 */
@Composable
private fun LibraryLockedPage(onSearch: () -> Unit, onHome: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("🔒", fontSize = 34.sp)
        Spacer(Modifier.height(14.dp))
        Text(
            "本地曲库未对本账号开放",
            color = GYText,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "管理员没有给这个账号开放服务器上的音乐文件。你仍然可以在搜索、榜单、猜你想听和导入的歌单里在线听歌，" +
                "歌单、收藏与播放记录都记在你自己的账号下，缓存的歌曲只留在本机。",
            color = GYDim,
            fontSize = 12.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onSearch,
                colors = ButtonDefaults.buttonColors(containerColor = GYPrimary),
            ) {
                Text("去搜歌", color = Color.White, fontSize = 13.sp)
            }
            TextButton(onClick = onHome) {
                Text("回首页看榜单", color = GYPrimary, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun PlaylistsDialog(
    api: Api,
    current: Track?,
    autoImport: Boolean = false,
    // 从「我的」直接点某个歌单进来：一打开就落在它的详情上
    initialId: Long? = null,
    // 只浏览：即使正在放歌也不进「加歌」模式，否则列表点不动
    browse: Boolean = false,
    onClose: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit = { _, _ -> },
    // 歌单里点歌：关掉歌单，直接进播放页
    onPlayOpenNow: ((Track, List<Track>) -> Unit)? = null,
    // 歌单内搜索点歌：插播进现有队列，再进播放页
    onInsertNow: ((Track) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var name by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    // 导入外部歌单：输入区内嵌，不再套一层 Dialog
    var showImport by remember { mutableStateOf(autoImport) }
    var importUrl by remember { mutableStateOf("") }
    var importMsg by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    // 点开某个歌单后，整个面板换成它的曲目
    var detail by remember { mutableStateOf<PlaylistDetail?>(null) }
    var detailLoading by remember { mutableStateOf(false) }
    // 打开中的歌单名：详情还没回来时先用它占个标题，避免先闪一下列表再跳到整屏页
    var openingName by remember { mutableStateOf("") }
    // 是从「我的」直接点歌单进来的：返回该回到「我的」，不是回到歌单列表
    var fromOutside by remember { mutableStateOf(initialId != null) }

    /** 详情页的「返回上一级」：从列表点进来的回列表，从「我的」点进来的直接关掉。 */
    fun backFromDetail() {
        detail = null
        detailLoading = false
        openingName = ""
        if (fromOutside) onClose()
    }

    fun reload() {
        scope.launch {
            loading = true
            runCatching { api.playlists() }
                .onSuccess { list = it }
                .onFailure { msg = it.message ?: "加载失败" }
            loading = false
        }
    }

    fun openDetail(p: Playlist) {
        fromOutside = false
        scope.launch {
            detailLoading = true
            openingName = p.name
            runCatching { api.playlistDetail(p.id) }
                .onSuccess { detail = it }
                .onFailure { msg = it.message ?: "打开歌单失败" }
            detailLoading = false
        }
    }

    LaunchedEffect(Unit) {
        reload()
        if (initialId != null) {
            detailLoading = true
            runCatching { api.playlistDetail(initialId) }
                .onSuccess { detail = it }
                .onFailure { msg = it.message ?: "打开歌单失败" }
            detailLoading = false
        }
    }

    // 歌单详情改成整屏页，不再套在列表弹窗里当二级面板：
    // 333 首的歌单塞进 340dp 的框只能看见五行，找歌基本靠猜。
    val d = detail
    if (d != null || detailLoading) {
        Dialog(
            onDismissRequest = { backFromDetail() },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            if (d != null) {
                PlaylistDetailPage(
                    api = api,
                    detail = d,
                    loading = detailLoading,
                    playingId = current?.id,
                    onBack = { backFromDetail() },
                    onPlay = { t, l -> onPlay(t, l) },
                    onPlayOpen = onPlayOpenNow ?: onPlay,
                    onPlayInsert = onInsertNow,
                )
            } else {
                PlaylistOpeningPage(openingName, onBack = { backFromDetail() })
            }
        }
        return
    }

    // 歌单列表页也做成整屏：半屏弹窗里输入框和列表挤在一起，导入一个链接
    // 还得跟键盘抢地方。整屏之后上下的余量都够了，列表能多露好几行，
    // 收起方式也和队列、歌单详情统一——顶部箭头，或往下拖 / 从边缘侧滑。
    val adding = current != null && !autoImport && !browse
    val listState = rememberLazyListState()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(GYBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .pointerInput(listState) {
                    val w = size.width.toFloat()
                    val edge = w * 0.18f
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var dx = 0f
                        var dy = 0f
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Final)
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            dx += ch.positionChange().x
                            dy = ch.position.y - down.position.y
                        }
                        val inEdge = down.position.x < edge || down.position.x > w - edge
                        val back = (dy > 110f && !listState.canScrollBackward) ||
                            (inEdge && kotlin.math.abs(dx) > 70f)
                        if (back) onClose()
                    }
                },
        ) {
            /* ---------------- 顶栏 ---------------- */
            Row(
                Modifier.fillMaxWidth().height(58.dp).padding(start = 4.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "收起",
                        tint = GYText,
                        modifier = Modifier.size(26.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text("歌单", color = GYText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    DimText(
                        if (adding) "当前歌曲：${current!!.title}"
                        else if (list.isEmpty()) "还没有歌单" else "${list.size} 个歌单",
                        10,
                    )
                }
                // 导入按钮任何时候都在：之前「加歌模式」把它藏起来，正在放歌就找不到入口
                TextButton(onClick = {
                    showImport = !showImport
                    importMsg = ""
                }) { Text(if (showImport) "收起导入" else "⤓ 导入", color = GYPrimary, fontSize = 12.5.sp) }
            }

            /* ---------------- 导入外部歌单 ---------------- */
            if (showImport) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = importUrl,
                        onValueChange = { importUrl = it },
                        placeholder = { Text("粘贴歌单分享链接", color = GYDim, fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = !importing && importUrl.isNotBlank(),
                        onClick = {
                            val link = importUrl.trim()
                            scope.launch {
                                importing = true
                                importMsg = ""
                                runCatching { api.importPlaylist(link) }
                                    .onSuccess { (pl, _) ->
                                        importUrl = ""
                                        showImport = false
                                        reload()
                                        openDetail(pl)
                                    }
                                    .onFailure { importMsg = it.message ?: "导入失败" }
                                importing = false
                            }
                        },
                    ) { Text(if (importing) "…" else "导入", color = GYPrimary, fontSize = 13.sp) }
                }
                if (importMsg.isNotBlank()) {
                    Text(
                        importMsg,
                        color = GYPrimary,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }

            /* ---------------- 新建歌单 ---------------- */
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 4.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("新歌单名", color = GYDim, fontSize = 13.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    enabled = !busy && name.isNotBlank(),
                    onClick = {
                        scope.launch {
                            busy = true
                            runCatching { api.createPlaylist(name.trim()) }
                                .onSuccess { created ->
                                    name = ""
                                    // 在「加入歌单」模式里新建，用户的意思就是「收进这个新歌单」，
                                    // 建完顺手把当前这首放进去，不必再点一次「加入」
                                    if (adding) {
                                        current?.let { t ->
                                            runCatching { addTrackToPlaylist(api, created.id, t) }
                                                .onSuccess { msg = "已加入「${created.name}」" }
                                                .onFailure { msg = it.message ?: "加入失败" }
                                        }
                                    }
                                    reload()
                                }
                                .onFailure { msg = it.message ?: "新建失败" }
                            busy = false
                        }
                    },
                ) { Text("新建", color = GYPrimary) }
            }
            if (msg.isNotBlank()) {
                Text(
                    msg,
                    color = GYPrimary,
                    fontSize = 11.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            Spacer(Modifier.height(4.dp))

            /* ---------------- 歌单列表 ---------------- */
            when {
                loading -> Box(
                    Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator(color = GYPrimary) }

                list.isEmpty() -> Box(
                    Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("还没有歌单\n在上面输入名字就能建一个", color = GYDim, fontSize = 13.sp)
                }

                else -> LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    items(list, key = { it.id }) { p ->
                        val coverUrl = p.cover.ifBlank {
                            if (p.coverTrackId > 0) api.coverUrl(p.coverTrackId) else ""
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { if (!adding) openDetail(p) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoverBox(p.name, 46, p.id.toInt(), coverUrl, radius = 12)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        p.name,
                                        color = GYText,
                                        fontSize = 13.5.sp,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (p.origin.isNotBlank()) {
                                        Text("  外部", color = GYPrimary, fontSize = 9.sp)
                                    }
                                }
                                DimText("${p.trackCount} 首", 10)
                            }
                            if (adding) {
                                TextButton(
                                    onClick = {
                                        val t = current ?: return@TextButton
                                        scope.launch {
                                            runCatching { addTrackToPlaylist(api, p.id, t) }
                                                .onSuccess {
                                                    msg = "已加入「${p.name}」"
                                                    reload()
                                                }
                                                .onFailure { msg = it.message ?: "加入失败" }
                                        }
                                    },
                                ) { Text("加入", color = GYPrimary, fontSize = 13.sp) }
                            } else {
                                Icon(
                                    Icons.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = GYDim,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ---------------------------------------------------------------- 歌单详情（整屏） */

/** 详情还在路上时先占满屏，避免「弹窗闪一下再变全屏」的跳变。 */
@Composable
private fun PlaylistOpeningPage(name: String, onBack: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(GYBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().height(58.dp).padding(start = 4.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "收起",
                    tint = GYText,
                    modifier = Modifier.size(26.dp),
                )
            }
            Text(
                name.ifBlank { "歌单" },
                color = GYText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = GYPrimary)
        }
    }
}


/**
 * 歌单详情整屏页。
 *
 * 视觉和播放队列对齐：序号 + 封面 + 歌名/歌手 + 时长，点哪首就从哪首连播。
 * 顶部只留一个收起箭头，不放「返回」「关闭」两个按钮，退出靠手势：
 *   · 列表在顶部时往下拖 → 回上一级
 *   · 从屏幕左/右边缘往中间滑 → 同上
 * 手势用 Final 阶段只读地观察，不消费事件，所以不会和 LazyColumn 的滚动打架。
 */
@Composable
private fun PlaylistDetailPage(
    api: Api,
    detail: PlaylistDetail,
    loading: Boolean,
    playingId: Long?,
    onBack: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    // 歌单里点歌：播起来并直接进播放页
    onPlayOpen: (Track, List<Track>) -> Unit = onPlay,
    // 歌单内搜索结果点歌：插播进现有队列（和首页搜在线歌一致）并进播放页
    onPlayInsert: ((Track) -> Unit)? = null,
) {
    // 刚加进来的歌顶到最前：本地/在线两段拼接后按客户端记录的顺序重排。
    val merged = remember(detail) {
        orderPlTracks(detail.playlist.id, detail.items + detail.onlineItems.map { it.toTrack() })
    }
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val pullPx = with(density) { 110.dp.toPx() }
    val edgePx = with(density) { 80.dp.toPx() }
    // 歌单内搜索：整屏页，不弹小窗；关掉后仍停在这个歌单
    var search by remember(detail.playlist.id) { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(GYBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .pointerInput(listState, merged.size) {
                val w = size.width.toFloat()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var dy = 0f
                    var dx = 0f
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Final)
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        dx += ch.positionChange().x
                        dy = ch.position.y - down.position.y
                    }
                    val atTop = listState.firstVisibleItemIndex == 0 &&
                        listState.firstVisibleItemScrollOffset == 0
                    val fromEdge = down.position.x < w * 0.18f || down.position.x > w * 0.82f
                    if (atTop && dy > pullPx && abs(dx) < pullPx) {
                        onBack()
                    } else if (fromEdge && abs(dx) > edgePx && abs(dx) > abs(dy)) {
                        onBack()
                    }
                }
            },
    ) {
        Row(
            Modifier.fillMaxWidth().height(58.dp).padding(start = 4.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "收起",
                    tint = GYText,
                    modifier = Modifier.size(26.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    detail.playlist.name,
                    color = GYText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                DimText(
                    "${merged.size} 首" +
                        if (detail.playlist.origin.isNotBlank()) " · 外部导入" else "",
                    10,
                )
            }
            // 歌单动辄几百首，靠滚找歌太慢；这里只搜当前歌单，不跳到全局搜索
            IconButton(onClick = { search = true }) {
                Icon(
                    Icons.Rounded.Search,
                    contentDescription = "搜索歌单",
                    tint = GYText,
                    modifier = Modifier.size(21.dp),
                )
            }
        }

        when {
            loading && merged.isEmpty() -> Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = GYPrimary) }

            merged.isEmpty() -> Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) { Text("这个歌单还没有歌", color = GYDim, fontSize = 13.sp) }

            else -> LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                itemsIndexed(merged, key = { _, t -> t.id }) { i, t ->
                    val on = t.id == playingId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (on) GYPrimary.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable { onPlayOpen(t, merged) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (on) "▮▮" else "${i + 1}",
                            color = if (on) GYPrimary else GYDim,
                            fontSize = 10.sp,
                            modifier = Modifier.width(22.dp),
                            textAlign = TextAlign.Center,
                        )
                        CoverBox(t.title, 40, t.id.toInt(), api.coverOf(t), radius = 9)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                t.title,
                                color = if (on) GYPrimary else GYText,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            DimText(t.artist.ifBlank { "未知歌手" }, 10)
                        }
                        DimText(t.durationLabel, 10)
                    }
                }
            }
        }

        // 搜索整屏盖在歌单上：返回时只收搜索，歌单还在原处
        if (search) {
            Dialog(
                onDismissRequest = { search = false },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                PlaylistSearchPage(
                    api = api,
                    playlistName = detail.playlist.name,
                    songs = merged,
                    playingId = playingId,
                    onPlay = { t, _ -> onPlayInsert?.invoke(t) ?: onPlayOpen(t, merged) },
                    onBack = { search = false },
                )
            }
        }
    }
}

/**
 * 歌单内搜索（整屏）。
 *
 * 只过滤传进来的这一个歌单，不发请求：几百首在内存里过一遍比等网络快得多，
 * 断网也能用。点结果和首页搜在线歌一样：插进现有队列（播完接回原来那首），
 * 并直接打开播放页——不新起队列，正在听的上下文不丢。
 */
@Composable
private fun PlaylistSearchPage(
    api: Api,
    playlistName: String,
    songs: List<Track>,
    playingId: Long?,
    onPlay: (Track, List<Track>) -> Unit,
    onBack: () -> Unit,
) {
    var q by remember { mutableStateOf("") }
    val key = q.trim()
    val results = remember(key, songs) {
        if (key.isEmpty()) emptyList()
        else songs.filter {
            it.title.contains(key, ignoreCase = true) ||
                it.artist.contains(key, ignoreCase = true) ||
                it.album.contains(key, ignoreCase = true)
        }
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        // 进来就能打字，不用再点一下输入框；Dialog 挂载稍慢，等一帧再要焦点
        delay(120)
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(GYBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "收起",
                    tint = GYText,
                    modifier = Modifier.size(26.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text("搜索", color = GYText, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                DimText("歌单 · ${playlistName}", 10)
            }
        }

        OutlinedTextField(
            value = q,
            onValueChange = { q = it },
            placeholder = { Text("歌名、歌手、专辑", color = GYDim, fontSize = 13.sp) },
            leadingIcon = { Text("⌕", color = GYDim, fontSize = 18.sp) },
            trailingIcon = {
                if (q.isNotBlank()) {
                    TextButton(
                        onClick = { q = "" },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text("×", color = GYDim, fontSize = 17.sp) }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(50),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .focusRequester(focus),
        )

        when {
            key.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "输入关键词，只搜这个歌单里的 ${songs.size} 首",
                    color = GYDim,
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center,
                )
            }

            results.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("这个歌单里没有匹配的歌", color = GYDim, fontSize = 12.5.sp)
            }

            else -> {
                Text(
                    "${results.size} 首匹配",
                    color = GYDim,
                    fontSize = 10.5.sp,
                    modifier = Modifier.padding(start = 22.dp, top = 8.dp, bottom = 2.dp),
                )
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    itemsIndexed(results, key = { _, t -> t.id }) { i, t ->
                        val on = t.id == playingId
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (on) GYPrimary.copy(alpha = 0.12f) else Color.Transparent)
                                .clickable {
                                    // 点歌就收起键盘，别让它一直压着列表
                                    keyboard?.hide()
                                    onPlay(t, results)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (on) "▮▮" else "${i + 1}",
                                color = if (on) GYPrimary else GYDim,
                                fontSize = 10.sp,
                                modifier = Modifier.width(22.dp),
                                textAlign = TextAlign.Center,
                            )
                            CoverBox(t.title, 40, t.id.toInt(), api.coverOf(t), radius = 9)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    t.title,
                                    color = if (on) GYPrimary else GYText,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                )
                                DimText(t.artist.ifBlank { "未知歌手" }, 10)
                            }
                            DimText(t.durationLabel, 10)
                        }
                    }
                }
            }
        }
    }
}

/* ---------------------------------------------------------------- 日志弹窗 */

/**
 * 本地日志与服务端日志放在同一个面板里：
 * 用户遇到问题时，先看本地（选路/播放失败），再看服务端（扫描/鉴权）。
 */
@Composable
private fun LogsDialog(api: Api, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(0) } // 0 = 本机，1 = 服务端
    var local by remember { mutableStateOf(Logs.snapshot()) }
    var server by remember { mutableStateOf<List<ServerLog>>(emptyList()) }
    var err by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }

    LaunchedEffect(tab) {
        err = ""
        if (tab == 1) {
            loading = true
            runCatching { api.serverLogs() }
                .onSuccess { server = it }
                .onFailure { err = it.message ?: "加载失败" }
            loading = false
        } else {
            local = Logs.snapshot()
        }
    }

    fun copyAll() {
        val text = if (tab == 0) {
            Logs.text()
        } else {
            server.joinToString("\n") { "${it.time} [${it.level}] ${it.msg}" }
        }
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("gy-music-logs", text))
        Logs.add("logs", "已复制 ${if (tab == 0) "本地" else "服务端"}日志")
        local = Logs.snapshot()
    }

    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(22.dp), color = GYCard) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text("运行日志", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                DimText("出问题时把这里的内容复制出来，比描述现象有用", 12)
                Spacer(Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { tab = 0 }) {
                        Text("本机 (${local.size})", color = if (tab == 0) GYPrimary else GYDim, fontSize = 13.sp)
                    }
                    TextButton(onClick = { tab = 1 }) {
                        Text("服务端", color = if (tab == 1) GYPrimary else GYDim, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))

                when {
                    loading -> Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = GYPrimary)
                    }

                    err.isNotBlank() -> Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                        Text("读取失败：$err", color = Color(0xFFF2657A), fontSize = 13.sp)
                    }

                    tab == 0 && local.isEmpty() -> Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                        Text("还没有日志", color = GYDim, fontSize = 13.sp)
                    }

                    tab == 1 && server.isEmpty() -> Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                        Text("服务端没有返回日志（普通账号无权查看）", color = GYDim, fontSize = 13.sp)
                    }

                    else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        if (tab == 0) {
                            items(local.asReversed()) { line ->
                                Text(line, color = GYDim, fontSize = 11.sp, modifier = Modifier.padding(vertical = 3.dp))
                            }
                        } else {
                            items(server.asReversed()) { e ->
                                val c = when (e.level) {
                                    "error" -> Color(0xFFF2657A)
                                    "warn" -> Color(0xFFB46A1F)
                                    else -> GYText
                                }
                                Text("${e.time.takeLast(8)} [${e.level}] ${e.msg}", color = c, fontSize = 11.sp, modifier = Modifier.padding(vertical = 3.dp))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { copyAll() }) { Text("复制", color = GYPrimary) }
                    TextButton(onClick = onClose) { Text("关闭", color = GYDim) }
                }
            }
        }
    }
}
