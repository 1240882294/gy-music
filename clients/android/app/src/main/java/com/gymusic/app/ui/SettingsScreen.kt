package com.gymusic.app.ui

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gymusic.app.data.Api
import com.gymusic.app.data.AudioStore
import com.gymusic.app.data.ChangelogEntry
import com.gymusic.app.data.OfflineCache
import com.gymusic.app.data.Store
import com.gymusic.app.data.UpdateInfo
import com.gymusic.app.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 从系统读版本名，避免 BuildConfig（AGP 8 默认不生成）与手动常量对不上。 */
fun appVersionName(ctx: Context): String = runCatching {
    ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0.0.0"
}.getOrDefault("0.0.0")

fun appVersionCode(ctx: Context): Long = runCatching {
    val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
    else @Suppress("DEPRECATION") info.versionCode.toLong()
}.getOrDefault(0L)

/** 内置的更新日志：构建时从 services/server/changelog.json 拷进 assets。 */
private fun bundledChangelog(ctx: Context): List<ChangelogEntry> = runCatching {
    val text = ctx.assets.open("changelog.json").bufferedReader().use { it.readText() }
    val arr = org.json.JSONObject(text).optJSONArray("history") ?: return emptyList()
    buildList {
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val notes = mutableListOf<String>()
            o.optJSONArray("notes")?.let { ns ->
                for (j in 0 until ns.length()) notes.add(ns.getString(j))
            }
            add(
                ChangelogEntry(
                    version = o.optString("version"),
                    date = o.optString("date"),
                    title = o.optString("title"),
                    notes = notes,
                ),
            )
        }
    }
}.getOrDefault(emptyList())

/** 版本号比较：逐段按数字比，段数不同时缺的补 0（0.10.4 与 0.10.40 不能按字符串比）。 */
private fun compareVersions(a: String, b: String): Int {
    val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
    val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
        if (d != 0) return d
    }
    return 0
}

/**
 * 服务端与内置日志合并：按版本去重，同版本以服务端为准（文案可能热修过），
 * 服务端缺的版本用内置那份补齐，最后按版本从新到旧排。
 */
private fun mergeChangelog(
    server: List<ChangelogEntry>,
    local: List<ChangelogEntry>,
): List<ChangelogEntry> {
    if (server.isEmpty()) return local
    if (local.isEmpty()) return server
    val byVersion = LinkedHashMap<String, ChangelogEntry>()
    for (e in local) byVersion[e.version] = e
    for (e in server) byVersion[e.version] = e
    return byVersion.values.sortedWith { x, y -> compareVersions(y.version, x.version) }
}

private fun fmtSize(bytes: Long): String = when {
    bytes <= 0 -> "0 B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
}

/**
 * 设置页。
 *
 * 用户要知道两件事：我装的是哪一版、这一版改了什么。
 * 所以版本号、更新内容、检查更新放在同一屏最上面，连接与账号类信息往下排。
 */
@Composable
fun SettingsScreen(
    api: Api,
    onBack: () -> Unit,
    onLogout: () -> Unit,
    // 播放本地下载的歌：设置页只是入口，点一下回到主界面继续用
    onPlay: (com.gymusic.app.data.Track) -> Unit = {},
    // 插件中心从底部 tab 挪进来了，从这里进二级页
    onOpenPlugins: () -> Unit = {},
    // 歌单：查看/播放/新建，与「从外部链接导入」分开两个入口
    onOpenPlaylists: () -> Unit = {},
    onImportPlaylist: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val version = remember { appVersionName(ctx) }
    val code = remember { appVersionCode(ctx) }

    var checking by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    var history by remember { mutableStateOf<List<ChangelogEntry>>(emptyList()) }
    var showAllHistory by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(-1) }
    var busy by remember { mutableStateOf(false) }
    var openVersion by remember { mutableStateOf(version) }
    var cacheBytes by remember { mutableStateOf(0L) }

    // 音频缓存与本地下载：各自独立计量，清理只碰缓存
    var autoCache by remember { mutableStateOf(Store.cacheAuto) }
    var limitMb by remember { mutableStateOf(Store.cacheLimitMb) }
    var audioCacheBytes by remember { mutableStateOf(0L) }
    var dlBytes by remember { mutableStateOf(0L) }
    var dlCount by remember { mutableStateOf(0) }
    var storeTick by remember { mutableStateOf(0) }
    var localSongs by remember { mutableStateOf<List<AudioStore.LocalSong>>(emptyList()) }
    // 离线数据（接口快照 + 封面）单独计量：它和音频缓存是两套账，清音频时不删
    var offlineBytes by remember { mutableStateOf(0L) }
    var offlineCount by remember { mutableStateOf(0) }
    var serverVer by remember { mutableStateOf("") }
    // 在线音质：auto 交给服务端挑最高；其余按用户选的码率去要
    var quality by remember { mutableStateOf(Store.onlineQuality) }

    suspend fun refresh() {
        checking = true
        msg = ""
        info = runCatching { api.checkUpdate(version) }
            .onFailure { msg = it.message ?: "网络异常" }
            .getOrNull()
        checking = false
    }

    // 手动安装：所有自动通道都失败时，用户从浏览器下好包，在这里选一下就能装。
    // 这是最后一公里——不依赖 GitHub、不依赖加速源，也不依赖服务端有没有带包。
    val pickApk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            msg = "正在读取安装包…"
            try {
                val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
                val out = File(dir, "manual.apk")
                withContext(Dispatchers.IO) {
                    val input = ctx.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("读不到这个文件")
                    input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                }
                if (out.length() < 1024 * 1024) throw IllegalStateException("这不像是安装包")
                msg = "正在打开安装程序"
                Updater.install(ctx, out)
            } catch (e: Exception) {
                msg = e.message ?: "安装失败"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        serverVer = api.serverVersion()
    }

    LaunchedEffect(storeTick) {
        withContext(Dispatchers.IO) {
            audioCacheBytes = AudioStore.cacheBytes()
            dlBytes = AudioStore.downloadBytes()
            dlCount = AudioStore.downloadCount()
            localSongs = AudioStore.localSongs()
            offlineBytes = OfflineCache.bytes()
            offlineCount = OfflineCache.count()
        }
    }

    LaunchedEffect(Unit) {
        cacheBytes = runCatching {
            File(ctx.cacheDir, "updates").walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
        // 更新历史与检查并发，谁先回来先显示，别让用户盯着转圈
        launch {
            // 服务端可能还停在旧版本（自建部署常常只升客户端），条目会比客户端旧。
            // 内置那份是构建时从同一份 changelog.json 拷进来的，两边取并集才不会有断层。
            val local = bundledChangelog(ctx)
            val server = runCatching { api.changelog() }.getOrDefault(emptyList())
            val merged = mergeChangelog(server, local)
            if (merged.isNotEmpty()) history = merged
        }
        refresh()
    }

    fun startUpdate(target: UpdateInfo) {
        val asset = target.assets.firstOrNull { it.platform == "android" } ?: return
        scope.launch {
            busy = true
            progress = 0
            try {
                // 老版本服务端的下载接口仍要求鉴权：只对自家地址附带 token，
                // 加速源 / GitHub 是公开资源，绝不带 token 过去。
                Updater.configure(Store.server, Store.token)
                val urls = buildList {
                    // 顺序就是优先级：自家服务器（局域网）→ 加速源 → 官方
                    add("${Store.server}/api/v1/system/update/download?platform=android&arch=${asset.arch}")
                    add("${Store.server}/api/v1/system/update/apk?version=${target.latest}")
                    if (asset.url.startsWith("http")) {
                        target.sources.forEach { src -> add(src.trimEnd('/') + "/" + asset.url) }
                        add(asset.url)
                    } else if (asset.url.startsWith("/")) {
                        add("${Store.server}${asset.url}")
                    }
                }.distinct()
                msg = "选择最快线路…"
                val cand = Updater.ranked(urls)
                msg = "下载中…"
                val apk = Updater.download(
                    ctx = ctx,
                    urls = cand,
                    size = asset.size,
                    sha256 = asset.sha256,
                    onProgress = { p -> progress = p },
                    onNote = { n -> msg = n },
                )
                msg = "下载完成，正在打开安装程序"
                Updater.install(ctx, apk)
            } catch (e: Exception) {
                msg = e.message ?: "更新失败"
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(GYBackground).statusBarsPadding()) {
        // 顶栏
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 10.dp)) {
                Text("‹", color = GYText, fontSize = 26.sp)
            }
            Text("设置", color = GYText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("GY Music", color = GYDim, fontSize = 12.sp)
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // ---------------- 应用信息 ----------------
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(GYCard)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                Brush.linearGradient(listOf(GYPrimaryDeep, GYPrimary)),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("GY", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text("GY Music", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(3.dp))
                        Text("版本 $version ($code)", color = GYDim, fontSize = 12.5.sp)
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                when {
                                    checking -> Color.White.copy(alpha = 0.08f)
                                    info?.hasUpdate == true -> GYPrimary.copy(alpha = 0.18f)
                                    else -> Color(0xFF1F9D6B).copy(alpha = 0.16f)
                                },
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            when {
                                checking -> "检查中"
                                info?.hasUpdate == true -> "有新版本"
                                info?.latest?.isNotBlank() == true -> "已是最新"
                                else -> "检查失败"
                            },
                            color = when {
                                info?.hasUpdate == true -> GYPrimary
                                checking -> GYDim
                                info?.latest?.isNotBlank() == true -> Color(0xFF4ADE80)
                                else -> Color(0xFFF2657A)
                            },
                            fontSize = 11.sp,
                        )
                    }
                }
            }

            // ---------------- 更新 ----------------
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(GYCard)
                        .padding(16.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("版本更新", color = GYText, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            if (serverVer.isNotBlank()) {
                                val low = cmpVersion(serverVer, MIN_SERVER) < 0
                                Text(
                                    if (low) "服务端 $serverVer · 过低，榜单与在线歌词会缺"
                                    else "服务端 $serverVer",
                                    color = if (low) Color(0xFFF2657A) else Color.White.copy(alpha = 0.30f),
                                    fontSize = 10.5.sp,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            enabled = !checking && !busy,
                            onClick = { scope.launch { msg = ""; refresh() } },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                        ) { Text("检查更新", color = GYPrimary, fontSize = 12.5.sp) }
                    }

                    val u = info
                    when {
                        checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                Modifier.size(14.dp),
                                color = GYPrimary,
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            DimText("正在获取最新版本…", 12)
                        }

                        u == null || u.latest.isBlank() -> Column {
                            DimText("没能从服务器拿到版本信息，可以直接装本地安装包", 12)
                            if (u?.error?.isNotBlank() == true) {
                                Spacer(Modifier.height(6.dp))
                                Text(u.error, color = GYDim, fontSize = 11.sp)
                            } else if (msg.isNotBlank()) {
                                Spacer(Modifier.height(6.dp))
                                Text(msg, color = GYDim, fontSize = 11.sp)
                            }
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = { pickApk.launch(arrayOf("*/*")) },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("选择本地安装包", fontSize = 13.sp) }
                            Spacer(Modifier.height(4.dp))
                            DimText("在浏览器里下好 APK，再回到这里选中它即可安装", 11)
                        }

                        u.hasUpdate -> Column {
                            Text(
                                "发现新版本 ${u.latest}",
                                color = GYPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.height(4.dp))
                            val asset = u.assets.firstOrNull { it.platform == "android" }
                            if (asset != null) {
                                DimText("安装包 ${fmtSize(asset.size)} · 直接覆盖安装，数据不丢", 12)
                            }
                            if (u.notes.isNotBlank()) {
                                Spacer(Modifier.height(8.dp))
                                Text(u.notes, color = GYText.copy(alpha = 0.82f), fontSize = 12.5.sp)
                            }
                            Spacer(Modifier.height(12.dp))
                            if (progress >= 0 && busy) {
                                ProgressLine(progress / 100f, Modifier.fillMaxWidth())
                                Spacer(Modifier.height(6.dp))
                                DimText(if (progress < 100) "下载中 $progress%" else "正在校验安装包…", 11)
                                Spacer(Modifier.height(6.dp))
                            }
                            androidx.compose.material3.Button(
                                onClick = { startUpdate(u) },
                                enabled = !busy && asset != null,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(if (busy) "处理中…" else "下载并安装", fontSize = 13.5.sp) }
                            Spacer(Modifier.height(2.dp))
                            TextButton(
                                onClick = { pickApk.launch(arrayOf("*/*")) },
                                enabled = !busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text("下载不动？改用本地安装包", color = GYDim, fontSize = 12.sp) }
                            if (u.warning.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(u.warning, color = GYDim, fontSize = 10.5.sp)
                            }
                        }

                        else -> DimText("当前已是最新版本", 12)
                    }

                    if (msg.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(msg, color = GYDim, fontSize = 11.5.sp)
                    }
                }
            }

            // ---------------- 更新内容 ----------------
            // 默认只摊开最新一版；往回翻是低频动作，不该一进设置就铺一长溜。
            if (history.isNotEmpty()) {
                item { SectionTitle("更新内容", "${history.size} 个版本") }
                items(if (showAllHistory) history else history.take(1), key = { it.version }) { h ->
                    val open = openVersion == h.version
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(GYCard)
                            .clickable { openVersion = if (open) "" else h.version }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "v${h.version}",
                                color = if (open) GYPrimary else GYText,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(h.title, color = GYText.copy(alpha = 0.86f), fontSize = 12.5.sp)
                            Spacer(Modifier.weight(1f))
                            Text(if (open) "收起" else "展开", color = GYDim, fontSize = 11.sp)
                        }
                        if (open) {
                            Spacer(Modifier.height(8.dp))
                            h.notes.forEach { n ->
                                Row(Modifier.padding(vertical = 2.dp)) {
                                    Text("·", color = GYPrimary, fontSize = 12.sp)
                                    Spacer(Modifier.width(6.dp))
                                    Text(n, color = GYDim, fontSize = 12.sp, lineHeight = 18.sp)
                                }
                            }
                        }
                    }
                }
                if (history.size > 1) {
                    item {
                        TextButton(
                            onClick = { showAllHistory = !showAllHistory },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (showAllHistory) "收起更新记录" else "查看全部 ${history.size} 个版本",
                                color = GYDim,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
            }

            // ---------------- 连接与账号 ----------------
            item { SectionTitle("连接") }
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(GYCard),
                ) {
                    SettingRow("账号", Store.displayName.ifBlank { Store.user.ifBlank { "未登录" } })
                    SettingRow("角色", if (Store.role == "admin") "管理员" else "普通用户")
                }
            }

            // ---------------- 在线音质 ----------------
            item { SectionTitle("在线音质", "只影响在线试听与在线下载") }
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(GYCard)
                        .padding(16.dp),
                ) {
                    Text("试听/下载时向音源要的码率", color = GYText, fontSize = 13.sp)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "「自动」由音源给最高可用；选具体档位后，若音源没有这一档会自动回落到最接近的",
                        color = Color.White.copy(alpha = 0.32f),
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf(
                            "auto" to "自动",
                            "standard" to "标准",
                            "high" to "高品质",
                            "lossless" to "无损",
                        ).forEach { (key, label) ->
                            val on = quality == key
                            Text(
                                label,
                                color = if (on) Color.White else GYDim,
                                fontSize = 11.5.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (on) GYPrimary else Color.White.copy(alpha = 0.05f))
                                    .clickable {
                                        quality = key
                                        Store.onlineQuality = key
                                        msg = "在线音质已切换为「$label」，下一首生效"
                                    }
                                    .padding(vertical = 9.dp),
                            )
                        }
                    }
                }
            }

            // ---------------- 歌单 ----------------
            // 之前歌单只在「我的」里，设置里找不到；导入外部歌单更是要先进歌单再点右上角，
            // 藏得太深。这里给两个直入口，点「导入」直接把粘贴框摊开。
            item { SectionTitle("歌单") }
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(GYCard),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onOpenPlaylists() }
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(GYPrimary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            androidx.compose.material3.Icon(
                                androidx.compose.material.icons.Icons.Rounded.QueueMusic,
                                contentDescription = null,
                                tint = GYPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("我的歌单", color = GYText, fontSize = 13.sp)
                            Text(
                                "查看、播放、新建歌单",
                                color = Color.White.copy(alpha = 0.32f),
                                fontSize = 10.5.sp,
                            )
                        }
                        Text("›", color = GYDim, fontSize = 16.sp)
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 62.dp)
                            .height(1.dp)
                            .background(Color.White.copy(alpha = 0.05f)),
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onImportPlaylist() }
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(GYPrimary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            androidx.compose.material3.Icon(
                                androidx.compose.material.icons.Icons.Rounded.AddLink,
                                contentDescription = null,
                                tint = GYPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("导入外部歌单", color = GYText, fontSize = 13.sp)
                            Text(
                                "QQ音乐 · 酷狗 · 酷我 · 网易云 的分享链接",
                                color = Color.White.copy(alpha = 0.32f),
                                fontSize = 10.5.sp,
                            )
                        }
                        Text("›", color = GYDim, fontSize = 16.sp)
                    }
                }
            }

            // ---------------- 缓存与下载 ----------------
            item { SectionTitle("缓存与下载") }
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(GYCard),
                ) {
                    // 边听边存
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("边听边存", color = GYText, fontSize = 13.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "播放时顺手把整首存下来，下次秒开、断网也能听",
                                color = Color.White.copy(alpha = 0.32f),
                                fontSize = 10.5.sp,
                            )
                        }
                        Switch(
                            checked = autoCache,
                            onCheckedChange = {
                                autoCache = it
                                Store.cacheAuto = it
                            },
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
                    SettingRow("已缓存音频", AudioStore.fmtSize(audioCacheBytes))
                    // 离线数据是另一套账：它是断网时首页还能用的全部依据，
                    // 所以界面上单独列出来，并写明"清音频不会动它"。
                    SettingRow(
                        "离线数据",
                        "${AudioStore.fmtSize(offlineBytes)} · $offlineCount 份快照",
                    )
                    Text(
                        "曲库、榜单、推荐、歌单和封面图的快照。断网时全靠它把界面还原，" +
                            "所以「清空音频缓存」不会删除它。",
                        color = Color.White.copy(alpha = 0.32f),
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    )

                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("缓存上限", color = GYText, fontSize = 13.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "超过上限会先删最久没听过的缓存；手动下载的歌不受影响",
                            color = Color.White.copy(alpha = 0.32f),
                            fontSize = 10.5.sp,
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0 to "关闭", 512 to "512M", 1024 to "1G", 2048 to "2G", 4096 to "4G", 8192 to "8G")
                                .forEach { (mb, label) ->
                                    val on = limitMb == mb
                                    Text(
                                        label,
                                        color = if (on) Color.White else GYDim,
                                        fontSize = 11.sp,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(if (on) GYPrimary else Color.White.copy(alpha = 0.05f))
                                            .clickable {
                                                limitMb = mb
                                                Store.cacheLimitMb = mb
                                                // 调小上限立即生效，不用等下一次写入
                                                scope.launch(Dispatchers.IO) {
                                                    AudioStore.trimCache()
                                                    storeTick += 1
                                                }
                                            }
                                            .padding(vertical = 7.dp),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    )
                                }
                        }
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                scope.launch(Dispatchers.IO) {
                                    AudioStore.clearCache()
                                    storeTick += 1
                                }
                                msg = "音频缓存已清空，离线数据与封面已保留"
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("清空音频缓存", color = GYText, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text(AudioStore.fmtSize(audioCacheBytes), color = GYDim, fontSize = 11.5.sp)
                    }
                    Text(
                        "只删除边听边存下来的音频文件。下载、离线数据、封面缩略图都会保留，" +
                            "清理后断网打开 App 仍有界面和已下载的歌。",
                        color = Color.White.copy(alpha = 0.32f),
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    )
                }
            }

            item { SectionTitle("存储") }
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(GYCard),
                ) {
                    SettingRow("更新包缓存", fmtSize(cacheBytes))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                runCatching { File(ctx.cacheDir, "updates").deleteRecursively() }
                                cacheBytes = 0L
                                msg = "缓存已清理"
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("清理更新包", color = GYText, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text("›", color = GYDim, fontSize = 16.sp)
                    }
                }
            }

            item {
                TextButton(
                    onClick = onLogout,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                ) { Text("退出登录", color = Color(0xFFF2657A), fontSize = 13.sp) }
            }

            item {
                Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("GY Music · 自托管音乐库", color = GYDim.copy(alpha = 0.6f), fontSize = 11.sp)
                    Spacer(Modifier.height(3.dp))
                    Text("版本 $version ($code)", color = GYDim.copy(alpha = 0.45f), fontSize = 10.5.sp)
                }
            }
        }
    }
}

@Composable
private fun SettingRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = GYText, fontSize = 13.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = GYDim, fontSize = 12.5.sp)
    }
}

/** 服务端至少要是这个版本，在线歌词与下载入库才齐全。 */
private const val MIN_SERVER = "0.10.0"

/** 只比三段数字，够用；拿不到就返回 0，别把界面弄成红色。 */
private fun cmpVersion(a: String, b: String): Int {
    fun parts(v: String) = v.trim().removePrefix("v").split(".").map { p ->
        p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
    }
    val x = parts(a)
    val y = parts(b)
    for (i in 0 until 3) {
        val l = x.getOrElse(i) { 0 }
        val r = y.getOrElse(i) { 0 }
        if (l != r) return if (l < r) -1 else 1
    }
    return 0
}
