package com.gymusic.app.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.GraphicEq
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 底部导航。
 *
 * 结构对齐主流音乐 App（QQ 音乐、酷狗）：
 *   首页 / 曲库 /【正在播放】/ 插件中心 / 我的
 *
 * 中间那颗圆形封面就是播放器本身——点它直接进歌词页，
 * 所以不再单独占一条迷你播放条，页面能多出一行内容的空间。
 * 圆环是当前曲目的播放进度，一眼知道放到哪了。
 */
private data class DockItem(val label: String, val icon: ImageVector)

private val leftItems = listOf(
    DockItem("首页", Icons.Rounded.Home),
    DockItem("曲库", Icons.Rounded.LibraryMusic),
)
private val rightItems = listOf(
    DockItem("插件", Icons.Rounded.Extension),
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
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 8.dp)
            .height(90.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .clip(RoundedCornerShape(30.dp))
                .background(
                    Brush.verticalGradient(listOf(Color(0xFF18181F), Color(0xFF0B0B10))),
                )
                .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(30.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leftItems.forEachIndexed { i, item -> DockCell(item, page == i) { onSelect(i) } }
            // 中间给圆钮让位，宽度刚好是一颗按钮加两侧留白
            Spacer(Modifier.width(78.dp))
            rightItems.forEachIndexed { i, item ->
                val idx = i + 2
                DockCell(item, page == idx) { onSelect(idx) }
            }
        }

        // 中间的播放圆钮：覆盖在导航条上，向上探出一截
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = 12.dp)
                .size(66.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (nowTitle != null) {
                CircularProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxSize(),
                    color = GYPrimary,
                    strokeWidth = 2.dp,
                    trackColor = Color.White.copy(alpha = 0.10f),
                )
            }
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(listOf(Color(0xFFC4B5FD), Color(0xFF7C5CF5))),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onOpenNow,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (nowTitle != null) {
                    CoverBox(
                        title = nowTitle,
                        size = 54,
                        hueSeed = nowSeed,
                        coverUrl = nowCover,
                        radius = 27,
                    )
                    // 半透明遮罩上放状态图标：封面还在，但一眼看出在不在播
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = if (playing) 0.18f else 0.38f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.MusicNote,
                            contentDescription = if (playing) "正在播放" else "打开播放页",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp),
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
            .clip(RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 6.dp),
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
            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

/** 页面顶部的大标题：左边主标题 + 副标题，右边放操作。 */
@Composable
fun PageHeader(
    title: String,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
