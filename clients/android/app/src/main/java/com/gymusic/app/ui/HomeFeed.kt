package com.gymusic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gymusic.app.data.Track
import java.util.Calendar

/**
 * 首页。
 *
 * 布局参照主流音乐 App：问候 + 搜索 → 每日推荐大卡（2 列）→ 最近播放横滑 → 快捷入口。
 * 大卡是有意为之：纯列表看久了只剩字，卡片带封面和渐变才有"打开就听"的冲动。
 */
@Composable
fun HomeFeed(
    daily: List<Track>,
    history: List<Track>,
    trackCount: Int,
    favCount: Int,
    coverOf: (Track) -> String?,
    onPlay: (Track, List<Track>) -> Unit,
    onPlayAll: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenPlaylists: () -> Unit,
) {
    val scroll = rememberScrollState()
    val greeting = remember {
        when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
            in 5..10 -> "早上好"
            in 11..13 -> "中午好"
            in 14..17 -> "下午好"
            in 18..22 -> "晚上好"
            else -> "夜深了"
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(scroll),
    ) {
        PageHeader(
            title = greeting,
            subtitle = "曲库 $trackCount 首 · 喜欢 $favCount 首",
        )

        // 搜索胶囊：只做入口，真正输入在搜索页，避免首页被键盘顶起来
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.055f))
                .clickable { onOpenSearch() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = GYDim, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(9.dp))
            Text("搜索曲目、歌手、专辑", color = GYDim, fontSize = 13.sp)
        }

        // ---------------- 每日推荐 ----------------
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("每日推荐", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text("按你的口味重新排过", color = GYDim, fontSize = 11.sp)
            }
            Text(
                "换一批",
                color = GYPrimary,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onRefresh() }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }

        if (daily.isEmpty()) {
            EmptyHint("推荐需要先有曲库\n扫描完成后这里会自动出现")
        } else {
            val head = daily.take(4)
            // 两列网格。最多 4 张，第一张做成通栏大卡，其余三张分两行——
            // 这样页面有节奏，不像等分格子那么呆。
            DailyHero(head[0], coverOf, onPlay = { onPlay(head[0], daily) }, onPlayAll = onPlayAll)
            if (head.size > 1) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    head.drop(1).take(2).forEach { t ->
                        DailyCard(t, coverOf, Modifier.weight(1f)) { onPlay(t, daily) }
                    }
                    if (head.size == 2) Spacer(Modifier.weight(1f))
                }
                if (head.size > 3) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        DailyCard(head[3], coverOf, Modifier.weight(1f)) { onPlay(head[3], daily) }
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // ---------------- 最近播放 ----------------
        if (history.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("最近播放", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(
                    "全部",
                    color = GYDim,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { onOpenLibrary() }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            LazyRow(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(history.take(10), key = { it.id }) { t ->
                    Column(
                        Modifier
                            .width(104.dp)
                            .clickable { onPlay(t, history) },
                    ) {
                        CoverBox(
                            t.title, 104, t.id.toInt(), coverOf(t), radius = 16,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            t.title,
                            color = GYText,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            t.artist,
                            color = GYDim,
                            fontSize = 10.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // ---------------- 快捷入口 ----------------
        Text(
            "我的收藏",
            color = GYText,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 10.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QuickCard("喜欢", "$favCount 首", Icons.Rounded.Favorite, Color(0xFFF472B6), Modifier.weight(1f), onOpenFavorites)
            QuickCard("歌单", "我的歌单", Icons.Rounded.QueueMusic, GYPrimaryDeep, Modifier.weight(1f), onOpenPlaylists)
        }

        Spacer(Modifier.height(20.dp))
    }
}

/** 首推大卡：通栏，带"+ 播放全部"的明确动作。 */
@Composable
private fun DailyHero(
    t: Track,
    coverOf: (Track) -> String?,
    onPlay: () -> Unit,
    onPlayAll: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(150.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(gradientOf(t.id))
            .clickable { onPlay() },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverBox(t.title, 96, t.id.toInt(), coverOf(t), radius = 18)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "今日首推",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    t.title,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    t.artist,
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.2f))
                        .clickable { onPlayAll() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("播放全部", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** 小卡片：封面铺满，底部压一层暗色保证文字可读。 */
@Composable
private fun DailyCard(
    t: Track,
    coverOf: (Track) -> String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(112.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(gradientOf(t.id))
            .clickable(onClick = onClick),
    ) {
        if (coverOf(t) != null) {
            CoverBox(t.title, 112, t.id.toInt(), coverOf(t), radius = 18)
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)),
                        ),
                    ),
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(12.dp),
        ) {
            Text(
                t.title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                t.artist,
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .size(24.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.28f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun QuickCard(
    title: String,
    sub: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.045f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(tint.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = GYText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(sub, color = GYDim, fontSize = 10.5.sp)
        }
    }
}

@Composable
fun EmptyHint(text: String) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = GYDim, fontSize = 12.5.sp, lineHeight = 20.sp)
    }
}

/** 按曲目 id 生成稳定的渐变：同一首歌每次进来颜色一致，不会闪。 */
internal fun gradientOf(seed: Long): Brush {
    // floorMod 兜住负 id（在线歌的 id 是负数），否则 Color.hsl 会抛异常
    val a = Math.floorMod(seed * 37, 360L).toFloat()
    val b = ((a + 46f) % 360f)
    return Brush.linearGradient(
        listOf(
            Color.hsl(a, 0.52f, 0.40f),
            Color.hsl(b, 0.58f, 0.20f),
        ),
    )
}
