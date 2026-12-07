package com.gymusic.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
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
 * 主流音乐 App（网易云、QQ 音乐、Spotify）都是「底部固定 4 个入口 + 悬浮播放条」，
 * 而不是把分类塞在标题栏下面。用户的拇指够得着底部，切页不用抬手。
 *
 * 做成悬浮胶囊而不是贴边横条：底下露出背景色，层级上像浮在内容之上，
 * 和播放页、设置页的全屏卡片是一套语言。
 */
private data class DockItem(val label: String, val icon: ImageVector)

private val dockItems = listOf(
    DockItem("首页", Icons.Rounded.Home),
    DockItem("曲库", Icons.Rounded.LibraryMusic),
    DockItem("搜索", Icons.Rounded.Search),
    DockItem("我的", Icons.Rounded.Person),
)

@Composable
fun BottomDock(page: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xF014141B), Color(0xF00C0C11)),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.07f), RoundedCornerShape(28.dp))
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        dockItems.forEachIndexed { i, item ->
            val on = page == i
            val tint by animateColorAsState(
                if (on) GYPrimary else Color(0xFF6B6B78),
                label = "dockTint",
            )
            val lift by animateDpAsState(if (on) 0.dp else 1.dp, label = "dockLift")

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(i) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    item.icon,
                    contentDescription = item.label,
                    tint = tint,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.height(3.dp + lift))
                Text(
                    item.label,
                    color = tint,
                    fontSize = 10.5.sp,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                )
            }
        }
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
