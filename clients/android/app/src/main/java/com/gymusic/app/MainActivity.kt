package com.gymusic.app

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.runtime.DisposableEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.gymusic.app.data.Api
import com.gymusic.app.data.Logs
import com.gymusic.app.data.LyricLine
import com.gymusic.app.data.Playlist
import com.gymusic.app.data.ServerLog
import com.gymusic.app.data.Store
import com.gymusic.app.data.Track
import com.gymusic.app.player.PlaybackService
import com.gymusic.app.ui.CoverBox
import com.gymusic.app.ui.DimText
import com.gymusic.app.ui.GYBackground
import com.gymusic.app.ui.GYCard
import com.gymusic.app.ui.GYDim
import com.gymusic.app.ui.GYPrimary
import com.gymusic.app.ui.GYText
import com.gymusic.app.ui.GYTheme
import com.gymusic.app.ui.ProgressLine
import com.gymusic.app.update.Updater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

    var loggedIn by remember { mutableStateOf(Store.server.isNotBlank() && Store.token.isNotBlank()) }
    var tracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var current by remember { mutableStateOf<Track?>(null) }
    var playing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var showUpdate by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var showNow by remember { mutableStateOf(false) }
    var showPlaylists by remember { mutableStateOf(false) }

    // 播放队列与播放模式：点某一首时把"眼前的列表"整份带进来，
    // 这样上一首/下一首才是用户看到的顺序。
    var queue by remember { mutableStateOf<List<Track>>(emptyList()) }
    var shuffle by remember { mutableStateOf(false) }
    var repeatOne by remember { mutableStateOf(false) }
    var radio by remember { mutableStateOf(true) }
    var ended by remember { mutableStateOf(false) }
    var extending by remember { mutableStateOf(false) }

    // 搜索：输入停顿 300ms 再请求，避免每敲一个字打一次后端
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<Track>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    // 0 曲库 / 1 喜欢 / 2 最近 / 3 推荐
    var tab by remember { mutableStateOf(0) }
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
                error = "播放失败：${e.errorCodeName}（${e.message ?: "无详情"}）"
                Logs.add("player", "${e.errorCodeName} ${e.message ?: ""}".trim())
                playing = false
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (current != null) playing = isPlaying
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) ended = true
            }
        }
        controller?.addListener(listener)
        onDispose { controller?.removeListener(listener) }
    }

    fun play(t: Track, list: List<Track>? = null) {
        current = t
        if (!list.isNullOrEmpty()) queue = list
        else if (queue.none { it.id == t.id }) queue = tracks
        controller?.apply {
            setMediaItem(MediaItem.fromUri(api.streamUrl(t.id)))
            prepare()
            play()
        }
        playing = true
        // 历史在起播时就上报，之后切歌、退出都不影响这条记录
        scope.launch { runCatching { api.reportPlay(t.id) } }
    }

    /** 队列放完时补歌：同歌手/专辑/流派，近两小时听过的不再进来。 */
    fun extendRadio() {
        val cur = current ?: return
        if (extending || !radio) return
        extending = true
        scope.launch {
            runCatching { api.similar(cur.id) }
                .onSuccess { list ->
                    val known = queue.map { it.id }.toSet()
                    val add = list.filter { it.id !in known }
                    if (add.isNotEmpty()) {
                        val merged = queue + add
                        queue = merged
                        play(add.first(), merged)
                    } else {
                        queue.firstOrNull()?.let { play(it, queue) }
                    }
                }
                .onFailure { Logs.add("radio", "续播失败：${it.message}") }
            extending = false
        }
    }

    fun next(auto: Boolean = false) {
        val q = queue.ifEmpty { tracks }
        if (q.isEmpty()) return
        if (shuffle && q.size > 1) {
            val cand = q.filter { it.id != current?.id }
            cand.randomOrNull()?.let { play(it, q) }
            return
        }
        val i = q.indexOfFirst { it.id == current?.id }
        val nxt = if (i in 0 until q.lastIndex) q[i + 1] else null
        when {
            nxt != null -> play(nxt, q)
            auto && radio -> extendRadio()
            else -> play(q.first(), q)
        }
    }

    fun prev() {
        val pos = controller?.currentPosition ?: 0
        if (pos > 3000) {
            controller?.seekTo(0)
            return
        }
        val q = queue.ifEmpty { tracks }
        val i = q.indexOfFirst { it.id == current?.id }
        if (i > 0) play(q[i - 1], q)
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
            runCatching { api.setFavorite(t.id, on) }
                .onFailure { e ->
                    favIds = if (on) favIds - t.id else favIds + t.id
                    error = "收藏失败：${e.message}"
                    Logs.add("favorite", "${t.title} → ${e.message}")
                }
        }
    }

    LaunchedEffect(loggedIn) {
        if (!loggedIn) return@LaunchedEffect
        loading = true
        error = ""
        runCatching { api.tracks() }
            .onSuccess { tracks = it }
            .onFailure { error = it.message ?: "加载失败" }
        runCatching { api.favoriteIds() }.onSuccess { favIds = it }
        loading = false
    }

    LaunchedEffect(tab, loggedIn) {
        if (!loggedIn) return@LaunchedEffect
        tabLoading = true
        val r = when (tab) {
            1 -> runCatching { api.favorites() }.onSuccess { favorites = it }
            2 -> runCatching { api.history() }.onSuccess { history = it }
            3 -> runCatching { api.daily() }.onSuccess { daily = it }
            else -> Result.success(Unit)
        }
        if (tab != 0) {
            r.onFailure {
                error = "加载失败：${it.message}"
                Logs.add("library", "tab=$tab ${it.message}")
            }
        }
        tabLoading = false
    }

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isBlank()) {
            searchResults = emptyList()
            return@LaunchedEffect
        }
        delay(300)
        searching = true
        runCatching { api.search(q) }
            .onSuccess { searchResults = it }
            .onFailure {
                error = "搜索失败：${it.message}"
                Logs.add("search", "$q ${it.message}")
            }
        searching = false
    }

    // 播放结束：单曲循环交给播放器自己，其余情况按队列往下走或补歌
    LaunchedEffect(ended) {
        if (ended) {
            ended = false
            if (!repeatOne) next(true)
        }
    }
    LaunchedEffect(repeatOne) {
        controller?.repeatMode = if (repeatOne) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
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
    val shown = if (query.isNotBlank()) searchResults else baseList

    // 全屏播放页：整页替换，不是弹窗——这样进度条、歌词、队列都有足够空间
    if (showNow && current != null) {
        NowPlayingScreen(
            api = api,
            controller = controller,
            track = current!!,
            queue = queue,
            playing = playing,
            fav = favIds.contains(current!!.id),
            shuffle = shuffle,
            repeatOne = repeatOne,
            radio = radio,
            onBack = { showNow = false },
            onToggle = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
            onPrev = { prev() },
            onNext = { next(false) },
            onSeek = { ms -> controller?.seekTo(ms) },
            onFav = { current?.let { toggleFav(it) } },
            onAdd = { showPlaylists = true },
            onShuffle = { shuffle = !shuffle },
            onRepeat = { repeatOne = !repeatOne },
            onRadio = { radio = !radio },
            onQueuePlay = { t -> play(t, queue) },
        )
        if (showPlaylists) {
            PlaylistsDialog(api, current, onClose = { showPlaylists = false })
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 18.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("GY Music", color = GYText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                DimText("${tracks.size} 首 · ${Store.server.removePrefix("http://").removePrefix("https://")}")
            }
            TextButton(
                onClick = { showPlaylists = true },
                contentPadding = PaddingValues(horizontal = 7.dp),
            ) { Text("歌单", color = GYDim) }
            TextButton(
                onClick = { showLogs = true },
                contentPadding = PaddingValues(horizontal = 7.dp),
            ) { Text("日志", color = GYDim) }
            TextButton(
                onClick = { showUpdate = true },
                contentPadding = PaddingValues(horizontal = 7.dp),
            ) { Text("更新", color = GYPrimary) }
            TextButton(
                onClick = {
                    Store.token = ""
                    loggedIn = false
                },
                contentPadding = PaddingValues(horizontal = 7.dp),
            ) { Text("退出", color = GYDim) }
        }

        // 四个入口：曲库 / 喜欢 / 最近 / 推荐
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            listOf(
                "曲库" to tracks.size,
                "喜欢" to favorites.size,
                "最近" to history.size,
                "推荐" to daily.size,
            ).forEachIndexed { i, (label, n) ->
                TextButton(onClick = { tab = i }) {
                    Text(
                        if (n > 0) "$label $n" else label,
                        color = if (tab == i) GYPrimary else GYDim,
                        fontSize = 13.sp,
                        fontWeight = if (tab == i) FontWeight.Medium else FontWeight.Normal,
                    )
                }
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜索曲目、歌手、专辑", color = GYDim, fontSize = 13.sp) },
            leadingIcon = { Text("⌕", color = GYDim, fontSize = 17.sp) },
            trailingIcon = {
                if (searching) {
                    CircularProgressIndicator(Modifier.height(16.dp).width(16.dp), color = GYPrimary, strokeWidth = 2.dp)
                } else if (query.isNotBlank()) {
                    TextButton(
                        onClick = { query = "" },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text("×", color = GYDim, fontSize = 16.sp) }
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
        )

        if (loading) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = GYPrimary)
            }
        }
        if (error.isNotBlank()) {
            Text(error, color = Color(0xFFF2657A), fontSize = 13.sp, modifier = Modifier.padding(20.dp))
        }

        LazyColumn(Modifier.weight(1f)) {
            if (shown.isEmpty() && !tabLoading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                        Text(
                            when {
                                query.isNotBlank() -> "没有找到「${query.trim()}」\n换个关键词试试"
                                tab == 1 -> "还没有喜欢的歌\n点右侧心形收藏，换设备也能看到"
                                tab == 2 -> "还没有播放记录\n随便放一首就有了"
                                tab == 3 -> "推荐需要先有曲库\n扫描完成后这里会自动出现"
                                else -> "曲库是空的\n先去管理后台扫描一次"
                            },
                            color = GYDim,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
            items(shown, key = { it.id }) { t ->
                TrackRow(
                    t = t,
                    active = current?.id == t.id,
                    coverUrl = if (t.hasCover) api.coverUrl(t.id) else null,
                    fav = favIds.contains(t.id),
                    onFav = { toggleFav(t) },
                ) { play(t, shown) }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }

        if (current != null) {
            MiniPlayer(
                api = api,
                controller = controller,
                track = current!!,
                playing = playing,
                onOpen = { showNow = true },
                onToggle = {
                    controller?.let { if (it.isPlaying) it.pause() else it.play() }
                },
                onNext = { next(false) },
            )
        }
    }

    if (showUpdate) {
        UpdateDialog(api, onClose = { showUpdate = false })
    }
    if (showLogs) {
        LogsDialog(api, onClose = { showLogs = false })
    }
    if (showPlaylists) {
        PlaylistsDialog(api, current, onClose = { showPlaylists = false })
    }
}

/* ---------------------------------------------------------------- 列表项 */

@Composable
private fun TrackRow(
    t: Track,
    active: Boolean,
    coverUrl: String?,
    fav: Boolean,
    onFav: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) Color.White.copy(alpha = 0.05f) else Color.Transparent)
            .clickable(onClick = onClick)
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
        // 心形单独可点：点行是播放，点这里是收藏，互不干扰
        TextButton(
            onClick = onFav,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        ) {
            Text(
                if (fav) "♥" else "♡",
                color = if (fav) Color(0xFFF472B6) else GYDim,
                fontSize = 19.sp,
            )
        }
    }
}

/* ---------------------------------------------------------------- 迷你播放条 */

/**
 * 迷你条也读真实进度。
 * 之前写死 0.35f，播放时看着像"卡在一半"，用户自然会怀疑没在播。
 */
@Composable
private fun MiniPlayer(
    api: Api,
    controller: MediaController?,
    track: Track,
    playing: Boolean,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    var posMs by remember { mutableStateOf(0L) }
    LaunchedEffect(controller, track.id) {
        while (true) {
            posMs = controller?.currentPosition ?: 0L
            delay(400)
        }
    }
    val durMs = (controller?.duration ?: 0L).takeIf { it > 0 } ?: track.durationMs.toLong()
    val frac = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF1B1B25), GYCard)))
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CoverBox(
                track.title, 40, track.id.toInt(),
                if (track.hasCover) api.coverUrl(track.id) else null,
                radius = 11,
            )
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, color = GYText, fontSize = 13.5.sp, maxLines = 1, fontWeight = FontWeight.Medium)
                DimText(
                    listOf(track.artist, fmtMs(posMs) + " / " + fmtMs(durMs))
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    10,
                )
            }
            IconButton(onClick = onNext) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "下一首", tint = GYDim, modifier = Modifier.size(21.dp))
            }
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brush.linearGradient(listOf(Color(0xFFB49CFF), Color(0xFF7C5CF5))))
                    .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playing) "暂停" else "播放",
                    tint = Color.White,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        ProgressLine(frac)
    }
}

/* ---------------------------------------------------------------- 连接页 */

@Composable
private fun ConnectScreen(api: Api, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(Store.candidates.lineSequence().firstOrNull() ?: "") }
    var user by remember { mutableStateOf(Store.user.ifBlank { "admin" }) }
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
            value = server,
            onValueChange = { server = it },
            label = { Text("服务器地址") },
            placeholder = { Text("http://192.168.1.20:8080") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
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
                        // 允许用户填多个地址（每行一个），并发探测取最快
                        val list = server.split(",", "\n").map { it.trim() }.filter { it.isNotBlank() }
                        Store.candidates = list.joinToString("\n")
                        val hit = api.pickServer(list) ?: throw IllegalStateException("连不上，检查地址与端口")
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

/* ---------------------------------------------------------------- 更新 */

@Composable
private fun UpdateDialog(api: Api, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("检查中…") }
    var assetReady by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        runCatching { api.checkUpdate() }
            .onSuccess { u ->
                text = when {
                    u.error.isNotBlank() -> "无法获取版本信息：${u.error}"
                    u.hasUpdate -> "发现新版本 ${u.latest}（当前 ${u.current}）\n\n${u.notes}"
                    else -> "已是最新版本 ${u.current}"
                }
                assetReady = u.hasUpdate && u.assets.any { it.platform == "android" }
            }
            .onFailure { text = it.message ?: "检查失败" }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("版本与更新") },
        text = {
            Column {
                Text(text, color = GYText, fontSize = 13.sp)
                if (msg.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    DimText(msg)
                }
            }
        },
        confirmButton = {
            if (assetReady) {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                val info = api.checkUpdate()
                                val asset = info.assets.first { it.platform == "android" }
                                val urls = buildList {
                                    add("${Store.server}/api/v1/system/update/download?platform=android&arch=${asset.arch}")
                                    info.sources.forEach { add(it + asset.url) }
                                    add(asset.url)
                                }
                                msg = "选择最快线路…"
                                val best = Updater.race(urls) ?: urls.last()
                                msg = "下载中…"
                                val apk = Updater.download(
                                    ctx,
                                    best,
                                    asset.size,
                                    asset.sha256,
                                ) { p -> msg = "下载中 $p%" }
                                msg = "下载完成，正在安装"
                                Updater.install(ctx, apk)
                            } catch (e: Exception) {
                                msg = e.message ?: "更新失败"
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(if (busy) "处理中…" else "下载并安装", color = GYPrimary) }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("关闭", color = GYDim) } },
    )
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
    shuffle: Boolean,
    repeatOne: Boolean,
    radio: Boolean,
    onBack: () -> Unit,
    onToggle: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onFav: () -> Unit,
    onAdd: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onRadio: () -> Unit,
    onQueuePlay: (Track) -> Unit,
) {
    var posMs by remember(track.id) { mutableStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragMs by remember { mutableStateOf(0L) }
    var tab by remember { mutableStateOf(0) } // 0 歌词 / 1 队列
    var lines by remember(track.id) { mutableStateOf<List<LyricLine>>(emptyList()) }
    var loading by remember(track.id) { mutableStateOf(true) }
    val listState = rememberLazyListState()

    // 300ms 足够跟手，也不会每帧读一次 controller
    LaunchedEffect(controller, track.id) {
        while (true) {
            if (!dragging) posMs = controller?.currentPosition ?: 0L
            delay(300)
        }
    }

    LaunchedEffect(track.id) {
        loading = true
        lines = runCatching { api.lyrics(track.id) }.getOrElse {
            Logs.add("lyrics", "加载失败：${it.message}")
            emptyList()
        }
        loading = false
    }

    val durMs = (controller?.duration ?: 0L).takeIf { it > 0 } ?: track.durationMs.toLong()
    val showMs = if (dragging) dragMs else posMs
    val active = lines.indices.lastOrNull { lines[it].timeMs in 0..posMs } ?: -1
    LaunchedEffect(active, tab) {
        if (tab == 0 && active >= 0) listState.animateScrollToItem(active)
    }

    val hue = ((track.id * 37) % 360).toFloat()
    val bg = Brush.verticalGradient(
        listOf(Color.hsl(hue, 0.42f, 0.17f), GYBackground, GYBackground),
    )

    Column(Modifier.fillMaxSize().background(bg).statusBarsPadding().navigationBarsPadding()) {
        // 顶栏
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "收起",
                    tint = Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(26.dp),
                )
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "正在播放",
                    color = Color.White.copy(alpha = 0.42f),
                    fontSize = 9.5.sp,
                    letterSpacing = 1.5.sp,
                )
                Text(
                    if (tab == 0) "歌词" else "播放队列 · ${queue.size}",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            IconButton(onClick = { tab = 1 }) {
                Icon(
                    Icons.Rounded.QueueMusic,
                    contentDescription = "播放队列",
                    tint = if (tab == 1) GYPrimary else Color.White.copy(alpha = 0.6f),
                    modifier = Modifier.size(23.dp),
                )
            }
        }

        // 封面：按屏幕宽度自适应，矮屏也不会把下面的控制挤没
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val side = if (maxWidth < 380.dp) maxWidth * 0.6f else 252.dp
            CoverBox(
                title = track.title,
                size = side.value.toInt(),
                hueSeed = track.id.toInt(),
                coverUrl = if (track.hasCover) api.coverUrl(track.id) else null,
                radius = (side.value * 0.12f).toInt(),
            )
        }

        // 标题 / 歌手 / 收藏
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    color = GYText,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                DimText(
                    listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
                    12,
                )
            }
            IconButton(onClick = onFav) {
                Icon(
                    if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (fav) "取消喜欢" else "喜欢",
                    tint = if (fav) Color(0xFFF472B6) else Color.White.copy(alpha = 0.45f),
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // 进度：拖动时先只动 UI，松手才 seek，避免一路抖
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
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
                    thumbColor = Color.White,
                    activeTrackColor = GYPrimary,
                    inactiveTrackColor = Color.White.copy(alpha = 0.16f),
                ),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                DimText(fmtMs(showMs), 10)
                DimText(fmtMs(durMs), 10)
            }
        }

        // 主控制
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CtrlIcon(Icons.Rounded.Shuffle, active = shuffle, onClick = onShuffle)
            CtrlIcon(Icons.Rounded.SkipPrevious, onClick = onPrev)
            Box(
                Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brush.linearGradient(listOf(Color(0xFFC4B5FD), Color(0xFF7C5CF5))))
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
                if (repeatOne) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                active = repeatOne,
                onClick = onRepeat,
            )
        }

        // 次要操作
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill("电台续播", on = radio, onClick = onRadio)
            Spacer(Modifier.width(8.dp))
            Pill("加入歌单", on = false, onClick = onAdd)
        }

        // 歌词 / 队列
        Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 6.dp)) {
            TabLabel("歌词", tab == 0) { tab = 0 }
            Spacer(Modifier.width(20.dp))
            TabLabel("播放队列 ${queue.size}", tab == 1) { tab = 1 }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))

        if (tab == 0) {
            when {
                loading -> Box(Modifier.weight(1.15f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = GYPrimary, strokeWidth = 2.dp)
                }

                lines.isEmpty() -> Box(Modifier.weight(1.15f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        "这首歌还没有歌词\n把同名 .lrc 放到歌曲目录即可",
                        color = GYDim,
                        fontSize = 12.5.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1.15f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 26.dp, vertical = 10.dp),
                ) {
                    itemsIndexed(lines) { i, line ->
                        Text(
                            line.text.ifBlank { "·" },
                            color = if (i == active) GYPrimary else Color.White.copy(alpha = 0.34f),
                            fontSize = if (i == active) 16.sp else 14.sp,
                            fontWeight = if (i == active) FontWeight.SemiBold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1.15f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                itemsIndexed(queue) { i, t ->
                    val on = t.id == track.id
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (on) GYPrimary.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable { onQueuePlay(t) }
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
                        CoverBox(
                            t.title, 36, t.id.toInt(),
                            if (t.hasCover) api.coverUrl(t.id) else null,
                            radius = 9,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                t.title,
                                color = if (on) GYPrimary else GYText,
                                fontSize = 13.sp,
                                maxLines = 1,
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

@Composable
private fun CtrlIcon(icon: ImageVector, active: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(46.dp)) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) GYPrimary else Color.White.copy(alpha = 0.72f),
            modifier = Modifier.size(23.dp),
        )
    }
}

@Composable
private fun Pill(label: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (on) GYPrimary.copy(alpha = 0.17f) else Color.White.copy(alpha = 0.06f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (on) {
            Box(Modifier.size(5.dp).clip(RoundedCornerShape(50)).background(Color(0xFF4ADE80)))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            color = if (on) Color(0xFFDDD6FE) else Color.White.copy(alpha = 0.62f),
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun TabLabel(text: String, on: Boolean, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text,
            color = if (on) GYText else Color.White.copy(alpha = 0.42f),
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

/* ---------------------------------------------------------------- 歌单弹窗 */

/**
 * 歌单放在弹窗里，而不是再加一个底部 tab：
 * 手机上第五个 tab 会把文字挤到换行，而"把当前这首收进歌单"本来就是低频动作。
 */
@Composable
private fun PlaylistsDialog(api: Api, current: Track?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    var name by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }

    fun reload() {
        scope.launch {
            loading = true
            runCatching { api.playlists() }
                .onSuccess { list = it }
                .onFailure { msg = it.message ?: "加载失败" }
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    Dialog(onDismissRequest = onClose) {
        Surface(shape = RoundedCornerShape(22.dp), color = GYCard) {
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Text("歌单", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(3.dp))
                DimText(
                    if (current != null) "当前歌曲：${current.title}" else "先播放一首歌，再把它收进歌单",
                    12,
                )
                Spacer(Modifier.height(12.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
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
                                    .onSuccess {
                                        msg = "已新建「${it.name}」"
                                        name = ""
                                        reload()
                                    }
                                    .onFailure { msg = it.message ?: "新建失败" }
                                busy = false
                            }
                        },
                    ) { Text("新建", color = GYPrimary) }
                }

                if (msg.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    DimText(msg, 11)
                }
                Spacer(Modifier.height(8.dp))

                when {
                    loading -> Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = GYPrimary)
                    }

                    list.isEmpty() -> Box(Modifier.fillMaxWidth().height(130.dp), contentAlignment = Alignment.Center) {
                        Text("还没有歌单\n在上面输入名字就能建一个", color = GYDim, fontSize = 13.sp)
                    }

                    else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(list, key = { it.id }) { p ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, color = GYText, fontSize = 14.sp, maxLines = 1)
                                    DimText("${p.trackCount} 首", 11)
                                }
                                if (current != null) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                runCatching { api.addToPlaylist(p.id, current.id) }
                                                    .onSuccess {
                                                        msg = "已加入「${p.name}」"
                                                        reload()
                                                    }
                                                    .onFailure { msg = it.message ?: "加入失败" }
                                            }
                                        },
                                    ) { Text("加入", color = GYPrimary, fontSize = 13.sp) }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("关闭", color = GYDim) }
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
                                    "warn" -> Color(0xFFF0A35E)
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
