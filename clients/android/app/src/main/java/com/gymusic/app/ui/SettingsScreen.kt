package com.gymusic.app.ui

import android.content.Context
import android.content.pm.PackageManager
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
import androidx.compose.material3.CircularProgressIndicator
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
fun SettingsScreen(api: Api, onBack: () -> Unit, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val version = remember { appVersionName(ctx) }
    val code = remember { appVersionCode(ctx) }

    var checking by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    var history by remember { mutableStateOf<List<ChangelogEntry>>(emptyList()) }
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

    suspend fun refresh() {
        checking = true
        info = runCatching { api.checkUpdate(version) }
            .onFailure { msg = "检查失败：${it.message}" }
            .getOrNull()
        checking = false
    }

    LaunchedEffect(storeTick) {
        withContext(Dispatchers.IO) {
            audioCacheBytes = AudioStore.cacheBytes()
            dlBytes = AudioStore.downloadBytes()
            dlCount = AudioStore.downloadCount()
        }
    }

    LaunchedEffect(Unit) {
        cacheBytes = runCatching {
            File(ctx.cacheDir, "updates").walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
        // 更新历史与检查并发，谁先回来先显示，别让用户盯着转圈
        launch {
            history = runCatching { api.changelog() }.getOrDefault(emptyList())
        }
        refresh()
    }

    fun startUpdate(target: UpdateInfo) {
        val asset = target.assets.firstOrNull { it.platform == "android" } ?: return
        scope.launch {
            busy = true
            progress = 0
            try {
                val urls = buildList {
                    add("${Store.server}/api/v1/system/update/download?platform=android&arch=${asset.arch}")
                    target.sources.forEach { add(it + asset.url) }
                    add(asset.url)
                }
                msg = "选择最快线路…"
                val best = Updater.race(urls) ?: urls.last()
                msg = "下载中…"
                val apk = Updater.download(ctx, best, asset.size, asset.sha256) { p -> progress = p }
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
                                info?.error?.isNotBlank() == true -> "检查失败"
                                else -> "已是最新"
                            },
                            color = when {
                                info?.hasUpdate == true -> GYPrimary
                                checking -> GYDim
                                info?.error?.isNotBlank() == true -> Color(0xFFF2657A)
                                else -> Color(0xFF4ADE80)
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
                        Text("版本更新", color = GYText, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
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

                        u == null || u.error.isNotBlank() -> DimText(
                            "暂时无法获取版本信息，稍后再试",
                            12,
                        )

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
            if (history.isNotEmpty()) {
                item { SectionTitle("更新内容", "${history.size} 个版本") }
                items(history, key = { it.version }) { h ->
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
                    SettingRow("服务器", Store.server.ifBlank { "未连接" })
                    SettingRow("账号", Store.displayName.ifBlank { Store.user.ifBlank { "未登录" } })
                    SettingRow("角色", if (Store.role == "admin") "管理员" else "普通用户")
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
                    SettingRow("已下载到本地", "$dlCount 首 · ${AudioStore.fmtSize(dlBytes)}")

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
                                msg = "音频缓存已清空"
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("清空音频缓存", color = GYText, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text(AudioStore.fmtSize(audioCacheBytes), color = GYDim, fontSize = 11.5.sp)
                    }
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
