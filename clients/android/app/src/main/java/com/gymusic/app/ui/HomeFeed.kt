package com.gymusic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gymusic.app.data.AudioStore
import com.gymusic.app.data.GuessData
import com.gymusic.app.data.GuessSong
import com.gymusic.app.data.OnlineSong
import com.gymusic.app.data.RankBoard
import com.gymusic.app.data.RankData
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
    // 热歌榜：榜单由服务端每周缓存一次，点「立即刷新」才强制回源
    rank: RankData?,
    rankLoading: Boolean,
    rankRefreshing: Boolean,
    rankBang: String,
    onRankBang: (String) -> Unit,
    onRankRefresh: () -> Unit,
    onPlayRank: (OnlineSong, List<OnlineSong>) -> Unit,
    // 猜你想听：本地曲库 + 在线收听记录一起算，同样是每周一份
    guess: GuessData?,
    guessLoading: Boolean,
    guessRefreshing: Boolean,
    onGuessRefresh: () -> Unit,
    onPlayGuess: (GuessSong, List<GuessSong>) -> Unit,
    onOpenMenu: () -> Unit,
) {
    val scroll = rememberScrollState()
    // 问候语与「我的」页共用一份（Theme.kt 里的 greetingText），别两处各写一遍
    val greeting = remember { greetingText() }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(scroll),
    ) {
        PageHeader(
            title = greeting,
            subtitle = "曲库 $trackCount 首 · 喜欢 $favCount 首",
            leading = {
                Icon(
                    Icons.Rounded.Menu,
                    contentDescription = "菜单",
                    tint = GYDim,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { onOpenMenu() }
                        .padding(6.dp)
                        .size(20.dp),
                )
            },
        )

        // 搜索胶囊：只做入口，真正输入在搜索页，避免首页被键盘顶起来
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(50))
                .background(GYCard)
                .clickable { onOpenSearch() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = GYDim, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(9.dp))
            Text("搜索曲目、歌手、专辑", color = GYDim, fontSize = 13.sp)
        }

        // ---------------- 猜你想听 ----------------
        // 放第一块：这是按「你」算的，也是打开 App 最想知道的东西；
        // 每日推荐和热曲榜排在后面，前者偏本地、后者偏大盘。
        GuessSection(
            guess = guess,
            loading = guessLoading,
            refreshing = guessRefreshing,
            coverOf = { t -> coverOf(t) },
            onRefresh = onGuessRefresh,
            onPlay = onPlayGuess,
        )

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

        // ---------------- 热曲榜 ----------------
        // 只在服务端拉过一次榜单之后才有数据。榜单本身每周更新一次，
        // 想要最新的就点右边「立即刷新」，平时不必反复拉。
        RankSection(
            rank = rank,
            loading = rankLoading,
            refreshing = rankRefreshing,
            bang = rankBang,
            onBang = onRankBang,
            onRefresh = onRankRefresh,
            onPlay = onPlayRank,
        )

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

/** 首推大卡：留白纸白卡，带"+ 播放全部"的明确动作。 */
@Composable
private fun DailyHero(
    t: Track,
    coverOf: (Track) -> String?,
    onPlay: () -> Unit,
    onPlayAll: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(shape)
            .background(GYCard)
            .border(1.dp, GYLine, shape)
            .clickable { onPlay() }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverBox(t.title, 96, t.id.toInt(), coverOf(t), radius = 16)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "今日首推",
                color = GYPrimary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.sp,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                t.title,
                color = GYText,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                t.artist,
                color = GYDim,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(GYPrimary)
                    .clickable { onPlayAll() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(3.dp))
                Text("播放全部", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** 小卡片：有封面时满铺压暗保证文字可读；无封面时用纸白卡 + 墨色字，不再铺深色渐变块。 */
@Composable
private fun DailyCard(
    t: Track,
    coverOf: (Track) -> String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cover = coverOf(t)
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .height(112.dp)
            .clip(shape)
            .then(if (cover != null) Modifier.background(gradientOf(t.id)) else Modifier.background(GYCard).border(1.dp, GYLine, shape))
            .clickable(onClick = onClick),
    ) {
        if (cover != null) {
            CoverBox(t.title, 112, t.id.toInt(), cover, radius = 18)
            Box(
                Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                        ),
                    ),
            )
        } else {
            // 无封面占位：右上角一枚淡墨色音符，撑住卡面的留白
            Text(
                "♪",
                color = GYInkSoft,
                fontSize = 54.sp,
                fontFamily = FontFamily.Serif,
                modifier = Modifier.align(Alignment.Center).padding(bottom = 8.dp),
            )
        }
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(12.dp),
        ) {
            Text(
                t.title,
                color = if (cover != null) Color.White else GYText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                t.artist,
                color = if (cover != null) Color.White.copy(alpha = 0.72f) else GYDim,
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
                .background(if (cover != null) Color.Black.copy(alpha = 0.3f) else GYCard)
                .border(1.dp, if (cover != null) Color.Transparent else GYLine, RoundedCornerShape(50)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.PlayArrow,
                null,
                tint = if (cover != null) Color.White else GYPrimary,
                modifier = Modifier.size(15.dp),
            )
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
            .background(GYCard)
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


/* ---------------------------------------------------------------- 猜你想听 */

/**
 * 「猜你想听」。
 *
 * 和热曲榜的区别：榜单是「大家在听什么」，这里是「根据你在听什么」——
 * 数据来自服务端汇总的本地播放历史 + 在线收听记录，所以每张卡片都能说清
 * 「为什么推它」。卡片混排本地与在线：本地能秒播，在线用来发现新歌。
 */
@Composable
private fun GuessSection(
    guess: GuessData?,
    loading: Boolean,
    refreshing: Boolean,
    coverOf: (Track) -> String?,
    onRefresh: () -> Unit,
    onPlay: (GuessSong, List<GuessSong>) -> Unit,
) {
    val items = guess?.items.orEmpty()
    // 首次加载还没回来、也没有旧数据时整块不占位：首页已有每日推荐和榜单，
    // 没必要先摆一个空壳让屏幕抖一下。
    if (guess == null && !loading) return

    val seeds = guess?.artists.orEmpty().take(3).joinToString("、") { it.name }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 14.dp, top = 24.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("猜你想听", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                if (seeds.isNotBlank()) "常听 $seeds" else "本地曲库和在线收听一起算",
                color = GYDim,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(GYPrimary.copy(alpha = if (refreshing) 0.08f else 0.14f))
                .clickable(enabled = !refreshing) { onRefresh() }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (refreshing) {
                CircularProgressIndicator(Modifier.size(12.dp), color = GYPrimary, strokeWidth = 2.dp)
                Spacer(Modifier.width(5.dp))
                Text("正在重算", color = GYPrimary, fontSize = 11.sp)
            } else {
                Icon(Icons.Rounded.Refresh, null, tint = GYPrimary, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("换一批", color = GYPrimary, fontSize = 11.sp)
            }
        }
    }

    when {
        items.isEmpty() && loading -> Box(
            Modifier.fillMaxWidth().padding(vertical = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("正在按你的口味挑歌…", color = GYDim, fontSize = 12.sp)
        }

        items.isEmpty() -> Text(
            guess?.note?.ifBlank { null } ?: "多听几首，这里就会按你的口味推荐",
            color = GYDim,
            fontSize = 12.sp,
            lineHeight = 19.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
        )

        else -> {
            LazyRow(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items, key = { "${it.kind}:${it.localId}:${it.source}:${it.songId}" }) { song ->
                    GuessCard(song, coverOf, Modifier) { onPlay(song, items) }
                }
            }
            // 重算失败但拿到旧结果时说明一句，别让用户以为「换了没变化」是 bug
            if (guess?.warning?.isNotBlank() == true) {
                Text(
                    guess.warning,
                    color = Color(0xFFF0A35E),
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun GuessCard(
    song: GuessSong,
    coverOf: (Track) -> String?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val track = song.toTrack()
    Column(
        modifier
            .width(128.dp)
            .clickable(onClick = onClick),
    ) {
        Box {
            CoverBox(song.title, 128, song.title.hashCode(), coverOf(track), radius = 18)
            // 来源只标「在线」：本地歌本来就在曲库里，标出来反而是噪音
            if (!song.local) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text("在线", color = Color.White, fontSize = 9.sp)
                }
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            song.title,
            color = GYText,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            song.artist.ifBlank { "未知歌手" },
            color = GYDim,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // 理由单独一行、用主色弱化显示：它是「为什么推这个」，
        // 比歌手名更能让人信服，但抢了主标题就本末倒置了。
        if (song.reason.isNotBlank()) {
            Text(
                song.reason,
                color = GYPrimary.copy(alpha = 0.78f),
                fontSize = 9.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}


/* ---------------------------------------------------------------- 热曲榜 */

/**
 * 首页热曲榜。
 *
 * 数据来自服务端缓存的酷我榜单（每周拉一次），点「立即刷新」才强制回源。
 * 行点击交给在线播放通道：服务端拿歌名+歌手去 SQMusic 取直链，
 * 所以榜单里的歌既能出封面、出歌词，也能真的出声。
 */
@Composable
private fun RankSection(
    rank: RankData?,
    loading: Boolean,
    refreshing: Boolean,
    bang: String,
    onBang: (String) -> Unit,
    onRefresh: () -> Unit,
    onPlay: (OnlineSong, List<OnlineSong>) -> Unit,
) {
    var expand by remember(bang) { mutableStateOf(false) }
    // 服务端一次给全三家的榜单清单；没拿到之前先摆酷我那四个，
    // 至少让人有个能点的东西，不至于空白一片。
    val boards = rank?.bangs?.takeIf { it.isNotEmpty() } ?: listOf(
        RankBoard("kw:16", "酷我 热歌"),
        RankBoard("kw:17", "酷我 新歌"),
        RankBoard("kw:93", "酷我 飙升"),
        RankBoard("kw:26", "酷我 经典"),
    )
    val items = rank?.items.orEmpty()
    val shown = if (expand) items else items.take(8)

    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 14.dp, top = 22.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                rank?.name?.ifBlank { "热曲榜" } ?: "热曲榜",
                color = GYText,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                when {
                    rank == null && loading -> "正在从服务端取榜单…"
                    rank == null -> "榜单还没拉到，点右侧刷新试试"
                    else -> listOf(
                        rank.pub.takeIf { it.isNotBlank() }?.let { "榜单 $it" }.orEmpty(),
                        "每周自动更新",
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                },
                color = GYDim,
                fontSize = 11.sp,
            )
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(GYPrimary.copy(alpha = if (refreshing) 0.08f else 0.14f))
                .clickable(enabled = !refreshing) { onRefresh() }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (refreshing) {
                CircularProgressIndicator(
                    Modifier.size(12.dp),
                    color = GYPrimary,
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(5.dp))
                Text("刷新中", color = GYPrimary, fontSize = 11.sp)
            } else {
                Icon(Icons.Rounded.Refresh, null, tint = GYPrimary, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("立即刷新", color = GYPrimary, fontSize = 11.sp)
            }
        }
    }

    // 榜单切换
    LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 10.dp),
    ) {
        items(boards, key = { it.id }) { b ->
            val on = b.id == bang
            // 三家的榜单挤在一行里，光看名字分不清是谁的，加个品牌色点
            val dot = when {
                b.id.startsWith("qq") -> Color(0xFF31C27C)
                b.id.startsWith("kg") -> Color(0xFF2A8BF2)
                else -> Color(0xFFF2657A)
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (on) GYText else GYCard)
                    .clickable { onBang(b.id) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (on) dot else dot.copy(alpha = 0.55f)),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    b.name,
                    color = if (on) Color.White else GYDim,
                    fontSize = 11.5.sp,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                )
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(GYCard),
    ) {
        when {
            shown.isEmpty() && loading -> Box(
                Modifier.fillMaxWidth().padding(28.dp),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = GYPrimary, strokeWidth = 2.dp) }

            shown.isEmpty() -> Text(
                "还没拿到榜单数据\n服务端连不上音源时这里会是空的，稍后再试",
                color = GYDim,
                fontSize = 12.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(20.dp),
            )

            else -> {
                if (rank?.warning?.isNotBlank() == true) {
                    Text(
                        rank.warning,
                        color = Color(0xFFF0A35E),
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
                shown.forEachIndexed { i, song ->
                    RankRow(i + 1, song, current = false) { onPlay(song, items) }
                }
                if (items.size > 8) {
                    Text(
                        if (expand) "收起" else "查看全部 ${items.size} 首",
                        color = GYPrimary,
                        fontSize = 11.5.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expand = !expand }
                            .padding(vertical = 12.dp),
                    )
                } else {
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun RankRow(index: Int, song: OnlineSong, current: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(start = 10.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$index",
            color = when (index) {
                1 -> Color(0xFFF87171)
                2 -> Color(0xFFFBBF24)
                3 -> Color(0xFFA78BFA)
                else -> GYDim
            },
            fontSize = if (index <= 3) 15.sp else 12.5.sp,
            fontWeight = if (index <= 3) FontWeight.Bold else FontWeight.Normal,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.width(26.dp),
        )
        CoverBox(song.title, 44, song.title.hashCode(), song.cover.ifBlank { null }, radius = 12)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                color = if (current) GYPrimary else GYText,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                song.artist.ifBlank { "未知歌手" },
                color = GYDim,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 「已下载」是服务器曲库里有了（换设备也能听），「本地」只是这台手机存过。
        // 两个都标出来，用户才分得清清缓存会不会把这首弄没。
        // 不用 remember：缓存是播放时异步写进去的，key 不变但它会从无到有，
        // 记住旧值就会一直显示「还没缓存」。
        val localCached = AudioStore.localFile(song.toTrack()) != null
        if (song.owned) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1F9D6B).copy(alpha = 0.16f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    null,
                    tint = Color(0xFF4ADE80),
                    modifier = Modifier.size(11.dp),
                )
                Spacer(Modifier.width(3.dp))
                Text("已下载", color = Color(0xFF4ADE80), fontSize = 9.5.sp)
            }
            Spacer(Modifier.width(6.dp))
        } else if (localCached) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF67E8F9).copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("本地", color = Color(0xFF67E8F9), fontSize = 9.5.sp)
            }
            Spacer(Modifier.width(6.dp))
        }
        val sec = song.durationMs / 1000
        if (sec > 0) {
            Text(
                "%d:%02d".format(sec / 60, sec % 60),
                color = GYDim,
                fontSize = 10.sp,
            )
        }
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
