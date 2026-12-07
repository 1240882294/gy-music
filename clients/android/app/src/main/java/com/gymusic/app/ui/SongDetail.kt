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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gymusic.app.data.Api
import com.gymusic.app.data.Track
import com.gymusic.app.data.TrackDetail

/**
 * 歌曲详情。
 *
 * 从列表点一首歌先进这里，而不是直接开播——歌词、码率、文件在哪，
 * 这些"想看一眼"的信息有地方放了。要听就按那颗最大的「现在播放」。
 * 点封面进详细介绍（文件层面的信息）。
 */
@Composable
fun SongDetailScreen(
    api: Api,
    track: Track,
    fav: Boolean,
    isCurrent: Boolean,
    playing: Boolean,
    coverUrl: String?,
    onBack: () -> Unit,
    onPlayNow: () -> Unit,
    onPlayNext: () -> Unit,
    onAddQueue: () -> Unit,
    onAddPlaylist: () -> Unit,
    onFav: () -> Unit,
    onOpenInfo: () -> Unit,
) {
    val scroll = rememberScrollState()
    val hue = Math.floorMod(track.id * 37, 360L).toFloat()
    val bg = Brush.verticalGradient(
        listOf(Color.hsl(hue, 0.35f, 0.14f), GYBackground, GYBackground),
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(bg)
            .statusBarsPadding()
            .verticalScroll(scroll),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "返回",
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(26.dp),
                )
            }
            Text("歌曲信息", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onFav) {
                Icon(
                    if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (fav) "取消喜欢" else "喜欢",
                    tint = if (fav) Color(0xFFF472B6) else Color.White.copy(alpha = 0.5f),
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // 封面 + 基本信息卡片
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(Color.White.copy(alpha = 0.04f))
                .padding(horizontal = 18.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .clickable { onOpenInfo() },
            ) {
                CoverBox(track.title, 168, track.id.toInt(), coverUrl, radius = 20)
            }
            Spacer(Modifier.height(16.dp))
            Text(
                track.title,
                color = GYText,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (track.artist.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(track.artist, color = GYText.copy(alpha = 0.78f), fontSize = 13.sp)
            }
            if (track.album.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    track.album,
                    color = GYDim,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "点封面看详细介绍",
                color = Color.White.copy(alpha = 0.28f),
                fontSize = 10.sp,
            )

            Spacer(Modifier.height(20.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brush.linearGradient(listOf(Color(0xFFC4B5FD), Color(0xFF7C5CF5))))
                    .clickable { onPlayNow() },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        isCurrent && playing -> "正在播放"
                        isCurrent -> "继续播放"
                        else -> "现在播放"
                    },
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DetailPill("下一首播放", Icons.Rounded.QueueMusic, Modifier.weight(1f)) { onPlayNext() }
                DetailPill("加入队列", Icons.Rounded.PlaylistAdd, Modifier.weight(1f)) { onAddQueue() }
            }
            Spacer(Modifier.height(10.dp))
            DetailPill("加入歌单", Icons.Rounded.PlaylistAdd, Modifier.fillMaxWidth()) { onAddPlaylist() }
        }

        // 概要信息：跟详细介绍同一套字段，这里只挑最常用的三条
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(GYCard),
        ) {
            InfoRow(Icons.Rounded.MusicNote, "标题", track.title.ifBlank { "—" })
            InfoRow(Icons.Rounded.Person, "艺术家", track.artist.ifBlank { "—" })
            InfoRow(Icons.Rounded.Album, "专辑", track.album.ifBlank { "—" })
            InfoRow(
                Icons.Rounded.Schedule,
                "时长",
                track.durationLabel.ifBlank { "—" },
            )
            InfoRow(
                if (track.online) Icons.Rounded.GraphicEq else Icons.Rounded.Tag,
                if (track.online) "音源" else "文件类型",
                if (track.online) {
                    listOf(track.onlineSource.uppercase(), track.onlineQuality).filter { it.isNotBlank() }
                        .joinToString(" · ").ifBlank { "在线" }
                } else {
                    track.format.uppercase().ifBlank { "—" }
                },
                last = true,
                onClick = onOpenInfo,
            )
        }

        Text(
            "查看详细介绍",
            color = GYPrimary,
            fontSize = 12.5.sp,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(50))
                .clickable { onOpenInfo() }
                .padding(horizontal = 16.dp, vertical = 10.dp),
        )
        Spacer(Modifier.height(24.dp))
        Box(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun DetailPill(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .height(42.dp)
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.06f))
            .clickable { onClick() },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 12.5.sp)
    }
}

/**
 * 详细介绍：文件层面的全部信息。
 *
 * 本地歌从服务端拿 TrackDetail（码率、采样率是现读文件头算的），
 * 在线歌没有文件，就显示音源、码率枚举与时长，不留空行。
 */
@Composable
fun TrackInfoScreen(
    api: Api,
    track: Track,
    coverUrl: String?,
    onBack: () -> Unit,
) {
    var detail by remember(track.id) { mutableStateOf<TrackDetail?>(null) }
    var loading by remember(track.id) { mutableStateOf(!track.online) }

    LaunchedEffect(track.id) {
        if (!track.online) {
            detail = api.trackDetail(track.id)
            loading = false
        }
    }

    val d = detail
    Column(
        Modifier
            .fillMaxSize()
            .background(GYBackground)
            .statusBarsPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "返回",
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(26.dp),
                )
            }
            Text("详细介绍", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverBox(track.title, 84, track.id.toInt(), coverUrl, radius = 16)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    color = GYText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(track.artist.ifBlank { "未知歌手" }, color = GYDim, fontSize = 12.sp)
            }
        }

        if (loading) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = GYPrimary, strokeWidth = 2.dp)
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(GYCard),
        ) {
            InfoRow(Icons.Rounded.MusicNote, "标题", track.title)
            InfoRow(Icons.Rounded.Person, "艺术家", track.artist.ifBlank { "—" })
            InfoRow(Icons.Rounded.Album, "专辑", track.album.ifBlank { "—" })
            if (d != null) {
                InfoRow(Icons.Rounded.Tag, "流派", d.genre.ifBlank { "—" })
                InfoRow(Icons.Rounded.Schedule, "时长", fmtDuration(d.durationMs))
                InfoRow(Icons.Rounded.Tag, "文件类型", d.format.uppercase().ifBlank { "—" })
                InfoRow(
                    Icons.Rounded.Speed,
                    "平均码率",
                    if (d.bitrateKbps > 0) "${d.bitrateKbps} kbps" else "—",
                )
                InfoRow(Icons.Rounded.GraphicEq, "采样率", d.sampleRateLabel.ifBlank { "—" })
                if (d.bitDepth > 0 || d.channels > 0) {
                    InfoRow(
                        Icons.Rounded.GraphicEq,
                        "声道 / 位深",
                        listOfNotNull(
                            if (d.channels > 0) "${d.channels} 声道" else null,
                            if (d.bitDepth > 0) "${d.bitDepth} bit" else null,
                        ).joinToString(" · ").ifBlank { "—" },
                    )
                }
                InfoRow(Icons.Rounded.Folder, "文件路径", d.filePath.ifBlank { d.fileName })
                InfoRow(Icons.Rounded.Tag, "曲目 ID", d.id.toString(), last = true)
            } else if (track.online) {
                InfoRow(Icons.Rounded.GraphicEq, "音源", track.onlineSource.uppercase())
                InfoRow(Icons.Rounded.Speed, "码率", track.onlineQuality.ifBlank { "自动" })
                InfoRow(Icons.Rounded.Schedule, "时长", track.durationLabel.ifBlank { "—" })
                InfoRow(Icons.Rounded.Tag, "音源 ID", track.onlineId, last = true)
            } else {
                InfoRow(Icons.Rounded.Tag, "文件类型", track.format.uppercase().ifBlank { "—" })
                InfoRow(Icons.Rounded.Schedule, "时长", track.durationLabel.ifBlank { "—" })
                InfoRow(Icons.Rounded.Tag, "曲目 ID", track.id.toString(), last = true)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "码率与采样率由服务端读音频文件头得出，可直接用来判断音质",
            color = Color.White.copy(alpha = 0.26f),
            fontSize = 10.5.sp,
            modifier = Modifier.padding(horizontal = 22.dp),
        )
        Spacer(Modifier.height(24.dp))
        Box(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun InfoRow(
    icon: ImageVector,
    label: String,
    value: String,
    last: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.05f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = GYPrimary.copy(alpha = 0.9f), modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(label, color = GYDim, fontSize = 10.5.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    value,
                    color = GYText,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
            if (onClick != null) {
                Text("›", color = GYDim, fontSize = 15.sp, modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (!last) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 58.dp, end = 16.dp)
                    .height(1.dp)
                    .background(Color.White.copy(alpha = 0.05f)),
            )
        }
    }
}

internal fun fmtDuration(ms: Int): String {
    if (ms <= 0) return "—"
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
