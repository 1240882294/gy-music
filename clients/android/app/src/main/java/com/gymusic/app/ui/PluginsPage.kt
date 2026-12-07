package com.gymusic.app.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gymusic.app.data.Api
import com.gymusic.app.data.PluginInfo
import kotlinx.coroutines.launch

/**
 * 插件中心。
 *
 * 原来这里是搜索入口，但搜索已经在首页顶上有一条，占一个底部 tab 太浪费。
 * 插件中心放的是"这台服务器还能做什么"：在线音源是否可用、歌词索引覆盖了多少文件。
 * 配置动作仍然在网页管理后台做，手机上只看状态、做测试，不重复造一套表单。
 */
@Composable
fun PluginsPage(api: Api) {
    val scope = rememberCoroutineScope()
    var plugins by remember { mutableStateOf<List<PluginInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var lyricMsg by remember { mutableStateOf("") }
    var lyricBusy by remember { mutableStateOf(false) }

    suspend fun reload() {
        loading = true
        err = ""
        runCatching { api.plugins() }
            .onSuccess { plugins = it }
            .onFailure { err = it.message ?: "加载失败" }
        loading = false
    }

    LaunchedEffect(Unit) {
        reload()
        runCatching { api.lyricIndex() }.onSuccess { lyricMsg = it }
    }

    val p = plugins.firstOrNull()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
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
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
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

        // ---------------- 说明 ----------------
        Text(
            "更多插件（云盘挂载、在线下载）会陆续放到这里。\n当前版本先保证本地曲库、歌词与在线音源的稳定。",
            color = Color(0xFF4A4A55),
            fontSize = 11.sp,
            lineHeight = 17.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 30.dp, vertical = 24.dp),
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
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}
