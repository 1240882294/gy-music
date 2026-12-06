package com.gymusic.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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

    var loggedIn by remember { mutableStateOf(Store.server.isNotBlank() && Store.token.isNotBlank()) }
    var tracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var current by remember { mutableStateOf<Track?>(null) }
    var playing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var showUpdate by remember { mutableStateOf(false) }

    // 把播放器的真实状态和错误接到界面上。
    // 之前没有任何监听，遇到 401/404 时用户只看到"没声音、进度不动"，无从判断。
    DisposableEffect(controller) {
        val listener = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                error = "播放失败：${e.errorCodeName}（${e.message ?: "无详情"}）"
                playing = false
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (current != null) playing = isPlaying
            }
        }
        controller?.addListener(listener)
        onDispose { controller?.removeListener(listener) }
    }

    LaunchedEffect(loggedIn) {
        if (!loggedIn) return@LaunchedEffect
        loading = true
        error = ""
        runCatching { api.tracks() }
            .onSuccess { tracks = it }
            .onFailure { error = it.message ?: "加载失败" }
        loading = false
    }

    if (!loggedIn) {
        ConnectScreen(api) {
            loggedIn = true
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        // 顶栏
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 18.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("GY Music", color = GYText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                DimText("${tracks.size} 首 · ${Store.server.removePrefix("http://").removePrefix("https://")}")
            }
            TextButton(onClick = { showUpdate = true }) { Text("更新", color = GYPrimary) }
            TextButton(onClick = {
                Store.token = ""
                loggedIn = false
            }) { Text("退出", color = GYDim) }
        }

        if (loading) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = GYPrimary)
            }
        }
        if (error.isNotBlank()) {
            Text(error, color = Color(0xFFF2657A), fontSize = 13.sp, modifier = Modifier.padding(20.dp))
        }

        LazyColumn(Modifier.weight(1f)) {
            items(tracks, key = { it.id }) { t ->
                TrackRow(
                    t = t,
                    active = current?.id == t.id,
                    coverUrl = if (t.hasCover) api.coverUrl(t.id) else null,
                ) {
                    current = t
                    controller?.apply {
                        setMediaItem(MediaItem.fromUri(api.streamUrl(t.id)))
                        prepare()
                        play()
                    }
                    playing = true
                }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }

        if (current != null) {
            MiniPlayer(
                api = api,
                track = current!!,
                playing = playing,
                onToggle = {
                    controller?.let { if (it.isPlaying) it.pause() else it.play() }
                    playing = !playing
                },
                onNext = {
                    val i = tracks.indexOfFirst { it.id == current?.id }
                    val next = tracks.getOrNull(i + 1)
                    if (next != null) {
                        current = next
                        controller?.apply {
                            setMediaItem(MediaItem.fromUri(api.streamUrl(next.id)))
                            prepare()
                            play()
                        }
                        playing = true
                    }
                },
            )
        }
    }

    if (showUpdate) {
        UpdateDialog(api, onClose = { showUpdate = false })
    }
}

/* ---------------------------------------------------------------- 列表项 */

@Composable
private fun TrackRow(t: Track, active: Boolean, coverUrl: String?, onClick: () -> Unit) {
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
    }
}

/* ---------------------------------------------------------------- 迷你播放条 */

@Composable
private fun MiniPlayer(
    api: Api,
    track: Track,
    playing: Boolean,
    onToggle: () -> Unit,
    onNext: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(10.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF1B1B25), GYCard)))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CoverBox(track.title, 40, track.id.toInt(), if (track.hasCover) api.coverUrl(track.id) else null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title, color = GYText, fontSize = 13.5.sp, maxLines = 1)
                DimText(
                    listOf(track.artist, track.durationLabel)
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    11,
                )
            }
            TextButton(onClick = onToggle) {
                Text(if (playing) "暂停" else "播放", color = GYPrimary, fontSize = 13.sp)
            }
            TextButton(onClick = onNext) { Text("下一首", color = GYDim, fontSize = 13.sp) }
        }
        Spacer(Modifier.height(10.dp))
        ProgressLine(if (playing) 0.35f else 0f)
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
