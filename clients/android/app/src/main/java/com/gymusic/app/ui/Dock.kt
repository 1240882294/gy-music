package com.gymusic.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 底部导航。
 *
 * 版式按用户的要求改了：中间的圆形播放钮挪到最左边、独立成一颗；
 * 首页 / 曲库 / 我的 三个入口装进一颗胶囊。插件中心不再占 tab，移到设置里。
 *
 * 为什么播放钮单独站左边：它跟"切页面"是两件事——一个是正在响的声音，
 * 一个是去哪看。混在一排里点错率很高，分开之后各按各的，一眼也能看出
 * 现在放的是哪首（圆钮里就是封面，外圈是进度）。
 */
private data class DockItem(val label: String, val icon: ImageVector)

private val dockItems = listOf(
    DockItem("首页", Icons.Rounded.Home),
    DockItem("曲库", Icons.Rounded.LibraryMusic),
    DockItem("我的", Icons.Rounded.Person),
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
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp)
            .height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
                    Brush.verticalGradient(listOf(Color(0xFF1B1B24), Color(0xFF0C0C11))),
                )
                .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(29.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            dockItems.forEachIndexed { i, item ->
                DockCell(item, page == i) { onSelect(i) }
            }
        }
    }
}

/** 左边那颗独立的播放圆钮：封面 + 进度环，点击直接进播放页。 */
@Composable
private fun PlayOrb(
    title: String?,
    seed: Int,
    cover: String?,
    playing: Boolean,
    progress: Float,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(if (playing) 1f else 0.96f, label = "orbScale")
    Box(
        modifier = Modifier.size(64.dp).scale(scale),
        contentAlignment = Alignment.Center,
    ) {
        if (title != null) {
            CircularProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxSize(),
                color = if (playing) GYPrimary else GYPrimary.copy(alpha = 0.42f),
                strokeWidth = 2.4.dp,
                trackColor = Color.White.copy(alpha = 0.09f),
            )
        }
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFFC4B5FD), Color(0xFF7C5CF5))))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (title != null) {
                CoverBox(title, 52, seed, cover, radius = 26)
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
}

@Composable
private fun RowScope.DockCell(item: DockItem, on: Boolean, onClick: () -> Unit) {
    val tint by animateColorAsState(
        if (on) GYPrimary else Color(0xFF6B6B78),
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
            Text(title, color = GYText, fontSize = 23.sp, fontWeight = FontWeight.Bold)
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
