package com.gymusic.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 右滑菜单（手指从右往左划出来）。
 *
 * 底部只剩三个入口，插件中心、日志这些不常用的就放进这里，
 * 不再跟导航抢位置。菜单本身按"现在想干什么"排：接着听 → 找歌 → 配置。
 */
@Composable
fun MenuDrawer(
    open: Boolean,
    onClose: () -> Unit,
    nowTitle: String?,
    nowSub: String?,
    nowSeed: Int,
    nowCover: String?,
    playing: Boolean,
    onOpenPlayer: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible = open, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose,
                    ),
            )
        }
        AnimatedVisibility(
            visible = open,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = slideInHorizontally(initialOffsetX = { it }),
            exit = slideOutHorizontally(targetOffsetX = { it }),
        ) {
            Column(
                Modifier
                    .fillMaxHeight()
                    .width(272.dp)
                    .background(
                        Brush.horizontalGradient(listOf(Color(0xFF14141C), Color(0xFF0B0B10))),
                    )
                    .statusBarsPadding()
                    .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("GY Music", color = GYText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text(
                        "收起",
                        color = GYDim,
                        fontSize = 11.5.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.06f))
                            .clickable { onClose() }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
                Spacer(Modifier.height(18.dp))

                // 正在播放：菜单最上面一条，点一下回播放页
                if (nowTitle != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color.White.copy(alpha = 0.045f))
                            .clickable { onClose(); onOpenPlayer() }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverBox(nowTitle, 44, nowSeed, nowCover, radius = 12)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                nowTitle,
                                color = GYText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                            Text(
                                nowSub.orEmpty().ifBlank { if (playing) "正在播放" else "已暂停" },
                                color = GYDim,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                            )
                        }
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(GYPrimary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }

                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DrawerEntry(Icons.Rounded.Search, "搜索", "本地曲库 + 网络音源") { onClose(); onOpenSearch() }
                    DrawerEntry(Icons.Rounded.QueueMusic, "我的歌单", "收藏与自建歌单") { onClose(); onOpenPlaylists() }
                    DrawerEntry(Icons.Rounded.Extension, "插件与音源", "SQMusic、在线搜歌、榜单") { onClose(); onOpenPlugins() }
                    DrawerEntry(Icons.Rounded.Article, "运行日志", "播放与下载出问题时看这里") { onClose(); onOpenLogs() }
                    DrawerEntry(Icons.Rounded.Settings, "设置", "音质、缓存、版本更新") { onClose(); onOpenSettings() }
                }

                Spacer(Modifier.weight(1f))
                Text(
                    "自托管音乐库 · GY Music",
                    color = GYDim.copy(alpha = 0.5f),
                    fontSize = 10.5.sp,
                )
            }
        }
    }
}

@Composable
private fun DrawerEntry(
    icon: ImageVector,
    title: String,
    sub: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(GYPrimary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = GYPrimary, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.Center) {
            Text(title, color = GYText, fontSize = 13.5.sp)
            Text(sub, color = GYDim.copy(alpha = 0.85f), fontSize = 10.sp)
        }
    }
}
