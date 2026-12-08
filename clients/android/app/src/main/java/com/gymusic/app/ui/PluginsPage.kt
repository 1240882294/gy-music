package com.gymusic.app.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gymusic.app.data.Api
import com.gymusic.app.data.DiskReport
import com.gymusic.app.data.DownloadTask
import com.gymusic.app.data.OnlineSong
import com.gymusic.app.data.PluginInfo
import com.gymusic.app.data.Store
import com.gymusic.app.data.RankData
import com.gymusic.app.data.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 插件中心。
 *
 * 三块内容：
 *   1. 在线音源状态（SQMusic 通不通、配没配）
 *   2. 在线搜歌 —— 搜到就能直接试听、直接下载。试听走服务端代理，
 *      下载交给 SQMusic 落到音乐目录，完成后自动重扫曲库。
 *   3. 歌词索引覆盖情况
 *
 * 配置动作仍然在网页管理后台做，手机上不重复造表单。
 */
@Composable
fun PluginsPage(
    api: Api,
    onPlayOnline: (Track) -> Unit,
    onLibraryChanged: () -> Unit,
    // 从设置/菜单进来时是整页，需要一条返回；作为 tab 时传 null
    onBack: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    var plugins by remember { mutableStateOf<List<PluginInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var lyricMsg by remember { mutableStateOf("") }
    // 服务器磁盘统计：挂载进来多少首、入库多少首
    var disk by remember { mutableStateOf<DiskReport?>(null) }
    var diskBusy by remember { mutableStateOf(false) }
    var lyricBusy by remember { mutableStateOf(false) }

    // 在线搜歌
    var query by remember { mutableStateOf("") }
    var source by remember { mutableStateOf("") }   // 空串 = 用服务端默认音源
    var searching by remember { mutableStateOf(false) }
    var songs by remember { mutableStateOf<List<OnlineSong>>(emptyList()) }
    var searchMsg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf<Set<String>>(emptySet()) }
    var done by remember { mutableStateOf<Set<String>>(emptySet()) }

    // 酷我榜单
    var rank by remember { mutableStateOf<RankData?>(null) }
    var rankBang by remember { mutableStateOf("16") }
    var rankLoading by remember { mutableStateOf(false) }

    // 下载任务
    var tasks by remember { mutableStateOf<List<DownloadTask>>(emptyList()) }
    var scanned by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var scanMsg by remember { mutableStateOf("") }

    fun songKey(s: OnlineSong) = "${s.source}:${s.id}"

    suspend fun reload() {
        loading = true
        err = ""
        runCatching { api.plugins() }
            .onSuccess { plugins = it }
            .onFailure { err = it.message ?: "加载失败" }
        loading = false
    }

    fun loadRank(bang: String) {
        if (rankLoading) return
        scope.launch {
            rankLoading = true
            runCatching { api.onlineRank(bang) }
                .onSuccess { rank = it }
                .onFailure { searchMsg = "榜单加载失败：" + it.message }
            rankLoading = false
        }
    }

    LaunchedEffect(Unit) { loadRank(rankBang) }

    fun doSearch() {
        val q = query.trim()
        if (q.isBlank() || searching) return
        scope.launch {
            searching = true
            searchMsg = ""
            runCatching { api.onlineSearch(q, source) }
                .onSuccess { (list, note) ->
                    songs = list
                    searchMsg = note.ifBlank {
                        if (list.isEmpty()) "没有找到，换个关键词或音源再试" else ""
                    }
                }
                .onFailure {
                    songs = emptyList()
                    searchMsg = it.message ?: "搜索失败"
                }
            searching = false
        }
    }

    LaunchedEffect(Unit) {
        reload()
        runCatching { api.lyricIndex() }.onSuccess { lyricMsg = it }
        runCatching { api.libraryDisk() }.onSuccess { disk = it }
    }

    // 在插件页期间每 6 秒看一次下载进度；离开页面协程就取消，不会长期空转
    LaunchedEffect(Unit) {
        while (true) {
            runCatching { api.downloads() }.onSuccess { tasks = it }
            delay(6000)
        }
    }

    // 有任务刚变成成功，自动扫一次曲库——否则下载完还得用户手动去后台点扫描
    LaunchedEffect(tasks) {
        val fresh = tasks.filter { it.ok && it.id !in scanned }
        if (fresh.isEmpty()) return@LaunchedEffect
        scanned = scanned + fresh.map { it.id }
        if (api.scanLibrary()) {
            scanMsg = "《${fresh.first().title}》已下载完成，正在重扫曲库，十几秒后出现在曲库页"
            onLibraryChanged()
        }
    }

    val p = plugins.firstOrNull()
    val enabledSources = p?.sources?.filter { it.enabled } ?: emptyList()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (onBack != null) {
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text("‹", color = GYText, fontSize = 26.sp)
                }
                Text("插件与音源", color = GYText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        PageHeader("插件中心", "在线音源与曲库工具")

        if (err.isNotBlank()) {
            Text(
                err,
                color = Color(0xFFF2657A),
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }

        if (loading) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = GYPrimary, strokeWidth = 2.dp)
            }
            return@Column
        }

        // ---------------- 在线音源 ----------------
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(GYCard)
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Brush.linearGradient(listOf(GYPrimaryDeep, GYPrimary))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Extension, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        p?.name?.ifBlank { "SQMusic" } ?: "SQMusic",
                        color = GYText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    DimText(if (p?.configured == true) "在线音源 · 已配置" else "在线音源 · 未配置", 11)
                }
                val (chipText, chipColor) = when {
                    p == null || !p.configured -> "未配置" to GYDim
                    p.enabled -> "已启用" to Color(0xFF4ADE80)
                    else -> "已停用" to Color(0xFFF0A35E)
                }
                StatusChip(chipText, chipColor)
            }

            if (p != null && p.baseUrl.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                KeyVal("接口地址", p.baseUrl)
            }

            if (!p?.sources.isNullOrEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("音源", color = GYDim, fontSize = 11.sp)
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    p!!.sources.take(4).forEach { s ->
                        Text(
                            s.label,
                            color = if (s.enabled) Color(0xFFDDD6FE) else Color(0xFF6B6B78),
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (s.enabled) GYPrimary.copy(alpha = 0.16f)
                                    else Color.White.copy(alpha = 0.05f),
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                if (p!!.sources.size > 4) {
                    Spacer(Modifier.height(4.dp))
                    DimText("另有 ${p!!.sources.size - 4} 个音源，可在网页后台开关", 10)
                }
            }

            if (msg.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(msg, color = GYDim, fontSize = 11.5.sp)
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = !testing && p?.configured == true,
                    onClick = {
                        val id = p?.id ?: "sqmusic"
                        scope.launch {
                            testing = true
                            msg = "正在测试…"
                            runCatching { api.testPlugin(id) }
                                .onSuccess { (ok, text) ->
                                    msg = text
                                    if (!ok) reload()
                                }
                                .onFailure { msg = it.message ?: "测试失败" }
                            testing = false
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    if (testing) {
                        CircularProgressIndicator(
                            Modifier.size(13.dp),
                            color = GYPrimary,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("测试连接", color = if (p?.configured == true) GYPrimary else GYDim, fontSize = 12.5.sp)
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "在网页后台配置",
                    color = GYDim,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        // ---------------- 在线搜歌 / 试听 / 下载 ----------------
        // ---------------- 服务器曲库 ----------------
        SectionTitle("服务器曲库", disk?.let { "磁盘 ${it.files} 首" } ?: "读取中")
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(GYCard)
                .padding(16.dp),
        ) {
            val d = disk
            if (d == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = GYPrimary, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    DimText("正在统计挂载目录…", 12)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("磁盘 ${d.files} 首", color = GYText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(3.dp))
                        DimText("已入库 ${d.inDb} 首 · ${AudioStoreFmt(d.bytes)}", 11)
                    }
                    if (d.missing > 0) {
                        Text(
                            "差 ${d.missing} 首",
                            color = Color(0xFFF0A35E),
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFF0A35E).copy(alpha = 0.12f))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                if (d.missing > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "磁盘上有但没入库的，多半是扫描失败或格式不支持。点「重新扫描」再试。",
                        color = Color.White.copy(alpha = 0.35f),
                        fontSize = 10.5.sp,
                        lineHeight = 16.sp,
                    )
                }
                if (d.roots.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    d.roots.forEach { r ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (r.path == ".") "根目录" else r.path,
                                color = GYText.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            Text("${r.files} 首", color = GYDim, fontSize = 11.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (r.inDb == r.files) "已全部入库" else "入库 ${r.inDb}",
                                color = if (r.inDb == r.files) Color(0xFF4ADE80).copy(alpha = 0.8f) else Color(0xFFF0A35E),
                                fontSize = 10.5.sp,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "重新统计",
                color = if (diskBusy) GYDim else GYPrimary,
                fontSize = 12.5.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(enabled = !diskBusy) {
                        scope.launch {
                            diskBusy = true
                            runCatching { api.libraryDisk(force = true) }
                                .onSuccess { disk = it }
                                .onFailure { searchMsg = "统计失败：" + it.message }
                            diskBusy = false
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            )
        }

        // ---------------- 酷我榜单 ----------------
        // SQMusic 没有榜单接口，服务端直接读酷我的榜单通道，
        // 结果和搜索结果同构，所以点行试听、下载都复用下面那套逻辑。
        SectionTitle(
            "酷我热榜",
            rank?.let { r -> listOf(r.name, r.pub).filter { it.isNotBlank() }.joinToString(" · ") }
                ?: if (rankLoading) "加载中" else "点这里重试",
        )

        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(GYCard)
                .padding(vertical = 8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                (rank?.bangs ?: emptyList()).forEach { b ->
                    val on = b.id == rankBang
                    Text(
                        b.name,
                        color = if (on) Color.White else GYDim,
                        fontSize = 11.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (on) GYPrimary.copy(alpha = 0.22f)
                                else Color.White.copy(alpha = 0.05f),
                            )
                            .clickable(enabled = !rankLoading) {
                                rankBang = b.id
                                loadRank(b.id)
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            when {
                rankLoading && rank == null -> Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = GYPrimary, strokeWidth = 2.dp)
                }

                rank == null -> Text(
                    "榜单没拉到，检查服务端能不能连外网（酷我榜单直连，不走 SQMusic）",
                    color = Color.White.copy(alpha = 0.34f),
                    fontSize = 11.5.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                )

                else -> rank!!.items.forEachIndexed { idx, song ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPlayOnline(song.toTrack()) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${idx + 1}",
                            color = if (idx < 3) GYPrimary else Color.White.copy(alpha = 0.28f),
                            fontSize = 11.sp,
                            fontWeight = if (idx < 3) FontWeight.Medium else FontWeight.Normal,
                            modifier = Modifier.width(22.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                song.title,
                                color = GYText,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                listOf(song.artist.ifBlank { "未知歌手" }, song.album)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                color = Color.White.copy(alpha = 0.30f),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (song.owned) {
                            Text("已下载", color = Color(0xFF4ADE80), fontSize = 10.sp)
                            Spacer(Modifier.width(6.dp))
                        }
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = "试听",
                            tint = GYDim,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        SectionTitle("在线音乐", "搜到就能听，也能下")

        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(GYCard)
                .padding(horizontal = 14.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("歌名、歌手", color = GYDim, fontSize = 13.sp) },
                    leadingIcon = { Text("⌕", color = GYDim, fontSize = 17.sp) },
                    trailingIcon = {
                        if (searching) {
                            CircularProgressIndicator(
                                Modifier.size(15.dp),
                                color = GYPrimary,
                                strokeWidth = 2.dp,
                            )
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(50),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "搜索",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(GYPrimary)
                        .clickable(enabled = !searching) { doSearch() }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }

            if (enabledSources.size > 1) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("自动" to "").plus(enabledSources.map { it.label to it.id }).take(4).forEach { (label, id) ->
                        val on = source == id
                        Text(
                            label,
                            color = if (on) Color.White else GYDim,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (on) GYPrimary else Color.White.copy(alpha = 0.05f))
                                .clickable { source = id }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            if (searchMsg.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(searchMsg, color = Color(0xFFF0A35E), fontSize = 11.5.sp, lineHeight = 17.sp)
            }

            if (songs.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                songs.forEach { song ->
                    val k = songKey(song)
                    OnlineRow(
                        song = song,
                        downloading = k in busy,
                        downloaded = k in done,
                        // 普通用户只能在线听，不能把音源落盘到服务器曲库
                        canDownload = Store.role == "admin",
                        onPlay = { onPlayOnline(song.toTrack()) },
                        onDownload = {
                            if (k in busy || k in done) return@OnlineRow
                            busy = busy + k
                            scope.launch {
                                runCatching { api.onlineDownload(song) }
                                    .onSuccess {
                                        done = done + k
                                        scanMsg = ""
                                        runCatching { api.downloads() }.onSuccess { tasks = it }
                                    }
                                    .onFailure {
                                        searchMsg = "下载失败：${it.message}"
                                    }
                                busy = busy - k
                            }
                        },
                    )
                }
            }

            if (tasks.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("下载任务", color = GYText, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "刷新曲库",
                        color = GYPrimary,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                scope.launch {
                                    val ok = api.scanLibrary()
                                    if (ok) onLibraryChanged()
                                    scanMsg = if (ok) {
                                        "已开始重新扫描，十几秒后曲库会出现新歌"
                                    } else {
                                        "扫描没启动，可能正在扫，稍后再试"
                                    }
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
                tasks.take(5).forEach { t -> TaskRow(t) }
                if (scanMsg.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(scanMsg, color = GYDim, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }

        // ---------------- 歌词索引 ----------------
        SectionTitle("歌词", "全库匹配")
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(GYCard)
                .padding(16.dp),
        ) {
            Text(
                "服务端会遍历整个音乐目录，把所有 .lrc 建索引。歌词和歌曲不在同一个文件夹也能匹配：按「歌手 - 歌名」、纯歌名、去掉序号后的名字依次尝试。",
                color = GYText.copy(alpha = 0.8f),
                fontSize = 12.sp,
                lineHeight = 19.sp,
            )
            if (lyricMsg.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(lyricMsg, color = GYPrimary, fontSize = 12.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Refresh, null, tint = GYDim, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (lyricBusy) "正在重建索引…" else "重新扫描歌词",
                    color = if (lyricBusy) GYDim else GYPrimary,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = !lyricBusy) {
                            scope.launch {
                                lyricBusy = true
                                runCatching { api.lyricIndex(rebuild = true) }
                                    .onSuccess { lyricMsg = it }
                                    .onFailure { lyricMsg = "刷新失败：${it.message}" }
                                lyricBusy = false
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
        }

        Text(
            "在线试听由服务端转接音源直链，不占手机存储；\n下载落盘后会自动重扫，直接进本地曲库。",
            color = Color(0xFF4A4A55),
            fontSize = 11.sp,
            lineHeight = 17.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 30.dp, vertical = 22.dp),
        )
    }
}

/** 一条在线搜索结果：整行点试听，右侧下载。 */
@Composable
private fun OnlineRow(
    song: OnlineSong,
    downloading: Boolean,
    downloaded: Boolean,
    canDownload: Boolean,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onPlay)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverBox(
            title = song.title,
            size = 44,
            hueSeed = song.id.hashCode(),
            coverUrl = song.cover.ifBlank { null },
            radius = 11,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                color = GYText,
                fontSize = 13.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
                        color = Color(0xFFB9A8FF),
                        fontSize = 9.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(GYPrimary.copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 2.dp),
                    )
                }
            }
        }

        // 试听
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.06f))
                .clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = "试听",
                tint = GYPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
        if (canDownload) {
        Spacer(Modifier.width(6.dp))

        // 下载
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(
                    if (downloaded) Color(0xFF4ADE80).copy(alpha = 0.14f)
                    else Color.White.copy(alpha = 0.06f),
                )
                .clickable(enabled = !downloading && !downloaded, onClick = onDownload),
            contentAlignment = Alignment.Center,
        ) {
            when {
                downloading -> CircularProgressIndicator(
                    Modifier.size(15.dp),
                    color = GYPrimary,
                    strokeWidth = 2.dp,
                )
                downloaded -> Icon(
                    Icons.Rounded.Check,
                    contentDescription = "已加入下载",
                    tint = Color(0xFF4ADE80),
                    modifier = Modifier.size(17.dp),
                )
                else -> Icon(
                    Icons.Rounded.Download,
                    contentDescription = "下载",
                    tint = GYDim,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        }
    }
}

@Composable
private fun TaskRow(t: DownloadTask) {
    val color = when {
        t.ok -> Color(0xFF4ADE80)
        t.failed -> Color(0xFFF2657A)
        else -> Color(0xFFF0A35E)
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(5.dp).clip(CircleShape).background(color),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                t.title,
                color = GYText.copy(alpha = 0.9f),
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (t.failed && t.message.isNotBlank()) {
                Text(t.message, color = Color(0xFFF2657A), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else if (t.artist.isNotBlank()) {
                DimText(t.artist, 10)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            if (t.quality.isNotBlank()) "${t.statusText} · ${t.quality}" else t.statusText,
            color = color,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun StatusChip(text: String, color: Color) {
    Text(
        text,
        color = color,
        fontSize = 10.5.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun KeyVal(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = GYDim, fontSize = 11.5.sp)
        Spacer(Modifier.weight(1f))
        Text(
            value,
            color = GYText.copy(alpha = 0.85f),
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 字节数转人话，插件页只用来显示磁盘占用。 */
private fun AudioStoreFmt(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> "%.0f MB".format(bytes / 1024.0 / 1024)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
