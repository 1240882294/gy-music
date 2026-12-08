package com.gymusic.app.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import coil.compose.AsyncImage

/** GY Music 配色：近黑底 + 紫色主色，与 Web 端、鸿蒙端保持同一套 token。 */
val GYBackground = Color(0xFF07070A)
val GYSurface = Color(0xFF121218)
val GYCard = Color(0xFF16161E)
val GYPrimary = Color(0xFFA78BFA)
val GYPrimaryDeep = Color(0xFF6D5EF0)
val GYText = Color(0xFFECECF1)
val GYDim = Color(0xFF8B8B98)

private val scheme = darkColorScheme(
    primary = GYPrimary,
    onPrimary = Color.White,
    background = GYBackground,
    onBackground = GYText,
    surface = GYSurface,
    onSurface = GYText,
)

@Composable
fun GYTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

/** 封面占位：用歌名首字 + 渐变，和服务端没有封面时的兜底一致。 */
/**
 * 专辑封面。
 *
 * coverUrl 为空或加载失败时保持原来的做法：用曲名首字 + 按 id 生成的渐变色块。
 * 这个兜底很重要——大量文件的标签里根本没有内嵌封面，
 * 如果留白列表会显得支离破碎，有色块反而整齐。
 */
@Composable
fun CoverBox(title: String, size: Int = 48, hueSeed: Int = 0, coverUrl: String? = null, radius: Int = 0) {
    // 必须 floorMod：hueSeed 可能是负数（在线音源的 id 是字符串哈希），
    // 负数进 Color.hsl 会直接抛 IllegalArgumentException，一渲染就闪退。
    val a = Math.floorMod(hueSeed * 37, 360).toFloat()
    val brush = Brush.linearGradient(
        listOf(
            Color.hsl(a, 0.55f, 0.34f),
            Color.hsl((a + 52f) % 360f, 0.6f, 0.2f),
        ),
    )
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape((if (radius > 0) radius else size / 5).dp))
            .background(brush),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title.take(1),
            color = Color.White.copy(alpha = 0.9f),
            fontSize = (size * 0.34).sp,
            fontWeight = FontWeight.Medium,
        )
        if (coverUrl != null) {
            AsyncImage(
                model = coverUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, trailing: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = GYText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (trailing != null) Text(trailing, color = GYDim, fontSize = 12.sp)
    }
}

@Composable
fun HSpacer(h: Int) = Spacer(Modifier.height(h.dp))

@Composable
fun DimText(text: String, size: Int = 12) {
    Text(text, color = GYDim, fontSize = size.sp)
}

@Composable
fun ScreenScaffold(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(GYBackground),
    ) { content() }
}

@Composable
fun CardSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(GYCard)
            .padding(16.dp),
    ) { content() }
}

@Composable
fun ProgressLine(progress: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(Color.White.copy(alpha = 0.08f)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .height(3.dp)
                .background(Brush.horizontalGradient(listOf(GYPrimaryDeep, GYPrimary))),
        )
    }
}

/** 按当前时段取问候语：首页标题和「我的」欢迎卡共用一份，避免两处跑偏。 */
fun greetingText(): String = when (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) {
    in 5..10 -> "早上好"
    in 11..13 -> "中午好"
    in 14..17 -> "下午好"
    in 18..22 -> "晚上好"
    else -> "夜深了"
}
