package com.gymusic.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 底部导航。
 *
 * 版式：正在播的圆钮独立站最左边、比胶囊略大；首页 / 我的 收进右边一颗胶囊。
 * 曲库不再占 tab（从「我的」的曲库数字格仍然能进）。
 *
 * 圆钮里是正在播的封面，播放时像唱片一样慢慢转、暂停就停住当前角度：
 * 一眼就能分辨"在响"和"按了暂停"，不用再找一个三角形图标。
 */
private data class DockItem(val label: String, val icon: ImageVector, val page: Int)

// page 沿用原来的编号：0 首页 / 1 曲库 / 2 我的。
// 曲库页只是不占 dock 了，编号不动，免得把一堆 page = 1/2 的跳转全改一遍。
private val dockItems = listOf(
    DockItem("首页", Icons.Rounded.Home, 0),
    DockItem("我的", Icons.Rounded.Person, 2),
)

@Composable
fun BottomDock(
    page: Int,
    onSelect: (Int) -> Unit,
    nowTitle: String?,
    nowSeed: Int,
    nowCover: String?,
    playing: Boolean,
    progress: Float,
    onOpenNow: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp)
            .height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 播放钮单独站最左边，比胶囊高一截，视觉上"浮"在旁边
        PlayOrb(
            title = nowTitle,
            seed = nowSeed,
            cover = nowCover,
            playing = playing,
            progress = progress,
            onClick = onOpenNow,
        )
        Spacer(Modifier.width(10.dp))
        Row(
            modifier = Modifier
                .weight(1f)
                .height(58.dp)
                .clip(RoundedCornerShape(29.dp))
                .background(
                    Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFFBFAF7))),
                )
                .border(1.dp, GYLine, RoundedCornerShape(29.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val home = dockItems[0]
            val mine = dockItems[1]
            DockCell(home, page == home.page) { onSelect(home.page) }
            DockCell(mine, page == mine.page) { onSelect(mine.page) }
        }
    }
}

/**
 * 最左边那颗播放钮：黑胶盘底 + 封面 + 进度环。
 *
 * 唱片的转动用 Animatable 而不是无限动画：暂停时组合里的 LaunchedEffect 被取消，
 * 角度就停在最后那一帧，再按播放从原处接着转——不是"暂停就归零重来"。
 * 换歌时 remember(seed) 换了一颗新的 Animatable，等于换一张唱片从头开始。
 */
@Composable
private fun PlayOrb(
    title: String?,
    seed: Int,
    cover: String?,
    playing: Boolean,
    progress: Float,
    onClick: () -> Unit,
) {
    val spin = remember(seed) { Animatable(0f) }
    LaunchedEffect(spin, playing) {
        if (!playing) return@LaunchedEffect
        spin.animateTo(
            targetValue = spin.value + 360f,
            animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing)),
        )
    }
    val scale by animateFloatAsState(if (playing) 1f else 0.96f, label = "orbScale")
    Box(
        modifier = Modifier.size(64.dp).scale(scale),
        contentAlignment = Alignment.Center,
    ) {
        // 盘底：64dp，比 58dp 的胶囊高出一截，看起来是"站"在左边而不是嵌进一格
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(if (title != null) GYCard else GYText)
                .border(1.dp, GYLine, CircleShape),
        )
        if (title != null) {
            CircularProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.size(64.dp),
                color = if (playing) GYPrimary else GYPrimary.copy(alpha = 0.42f),
                strokeWidth = 2.4.dp,
                trackColor = GYLine,
            )
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .graphicsLayer { rotationZ = spin.value }
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                CoverBox(title, 52, seed, cover, radius = 26)
                // 一圈很淡的反光：圆形封面本身是对称的，光靠它转很难看出来，
                // 拖一条高光随着转，肉眼才抓得住"它在转 / 它停住了"。
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.sweepGradient(
                                0.00f to Color.White.copy(alpha = 0.20f),
                                0.30f to Color.Transparent,
                                0.72f to Color.Transparent,
                                0.90f to Color.Black.copy(alpha = 0.24f),
                                1.00f to Color.White.copy(alpha = 0.20f),
                            ),
                        ),
                )
            }
        } else {
            Icon(
                Icons.Rounded.MusicNote,
                contentDescription = "打开播放页",
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun RowScope.DockCell(item: DockItem, on: Boolean, onClick: () -> Unit) {
    val tint by animateColorAsState(
        if (on) GYText else GYDim,
        label = "dockTint",
    )
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxSize()
            .clip(RoundedCornerShape(24.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            item.icon,
            contentDescription = item.label,
            tint = tint,
            modifier = Modifier.size(21.dp),
        )
        Spacer(Modifier.height(3.dp))
        Text(
            item.label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** 页面顶部的大标题：左边主标题 + 副标题，右边放操作。 */
@Composable
fun PageHeader(
    title: String,
    subtitle: String? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(6.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = GYText,
                fontSize = 27.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Serif,
            )
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = GYDim, fontSize = 11.5.sp)
            }
        }
        trailing?.invoke()
    }
}

/** 小圆点红点，挂在图标右上角。 */
@Composable
fun DotBadge(show: Boolean, modifier: Modifier = Modifier) {
    if (!show) return
    Box(
        modifier
            .size(6.dp)
            .clip(RoundedCornerShape(50))
            .background(GYPrimary),
    )
}
