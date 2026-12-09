package com.gymusic.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import coil.compose.AsyncImage
import kotlin.math.cos
import kotlin.math.sin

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

/**
 * 黑胶唱片：播放页封面。
 *
 * 盘面 = 彩色盘体（整圈彩虹环）+ 边缘压暗 + 11 圈沟槽 + 斜向扫光；
 * 有海报就把海报裁圆贴中央，没有就留一块黑色圆标，盘面照样是彩色的。
 *
 * 旋转用 Animatable 而不是 infiniteTransition：后者停不下来，
 * 暂停时得停在当前角度，恢复播放从原处接着转，和记录机一个手感。
 */
@Composable
fun VinylDisc(
    title: String,
    sizeDp: Dp,
    coverUrl: String?,
    playing: Boolean,
    modifier: Modifier = Modifier,
) {
    val rot = remember { Animatable(0f) }
    LaunchedEffect(playing) {
        if (playing) {
            // 9 秒一圈：一次跑 3600°（10 圈）再重复，比例和 9 秒/圈一致
            rot.animateTo(
                targetValue = rot.value + 3600f,
                animationSpec = infiniteRepeatable(tween(90000, easing = LinearEasing)),
            )
        } else {
            rot.stop()
        }
    }
    // 唱臂：暂停退到最外圈，播放落到中间
    val arm by animateFloatAsState(
        targetValue = if (playing) 136f else 104f,
        animationSpec = tween(420),
    )

    Box(modifier.size(sizeDp)) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { rotationZ = rot.value % 360f },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                val c = center
                // 彩色盘体：低明度高饱和的整圈色环，转起来是流动的彩虹黑胶
                drawCircle(
                    Brush.sweepGradient(
                        listOf(
                            Color(0xFF8B1E37), Color(0xFF8B471E), Color(0xFF8B7E1E),
                            Color(0xFF428B1E), Color(0xFF1E8B50), Color(0xFF1E8B85),
                            Color(0xFF1E548B), Color(0xFF321E8B), Color(0xFF6E1E8B),
                            Color(0xFF8B1E68), Color(0xFF8B1E37),
                        ),
                        center = c,
                    ),
                    radius = r,
                    center = c,
                )
                // 边缘压暗 + 中心微亮：让彩色像真黑胶，而不是一张色卡
                drawCircle(
                    Brush.radialGradient(
                        0.00f to Color(0x26FFFFFF),
                        0.30f to Color(0x0DFFFFFF),
                        0.38f to Color(0x00000000),
                        0.62f to Color(0x4D000000),
                        0.78f to Color(0x8C000000),
                        0.88f to Color(0xCC000000),
                        0.96f to Color(0xF0000000),
                        1.00f to Color(0xFA000000),
                        center = c,
                        radius = r,
                    ),
                    radius = r,
                    center = c,
                )
                for (p in listOf(0.96f, 0.92f, 0.88f, 0.84f, 0.80f, 0.76f, 0.72f, 0.68f, 0.64f, 0.60f, 0.56f)) {
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.22f),
                        radius = r * p,
                        center = c,
                        style = Stroke(width = 1.2f),
                    )
                }
                drawCircle(
                    Brush.linearGradient(
                        listOf(
                            Color.Transparent, Color(0x1FFFFFFF), Color.Transparent,
                            Color(0x18FFFFFF), Color.Transparent,
                        ),
                        start = Offset(0f, 0f),
                        end = Offset(size.width, size.height),
                    ),
                    radius = r,
                    center = c,
                )
            }
            if (coverUrl != null) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(sizeDp * 0.47f).clip(CircleShape),
                )
            } else {
                // 没海报：中央保留黑色圆标，盘面仍然是彩色的
                Box(
                    Modifier
                        .size(sizeDp * 0.47f)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF17171F), Color(0xFF08080C), Color(0xFF020204)),
                            )
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape),
                )
            }
            Box(
                Modifier
                    .size(sizeDp * 0.042f)
                    .clip(CircleShape)
                    .background(Color(0xFF17171D))
                    .border(0.5.dp, Color.White.copy(alpha = 0.24f), CircleShape),
            )
        }

        // 唱臂：不跟着唱片转
        Canvas(Modifier.fillMaxSize()) {
            val s = size.minDimension
            val pivot = Offset(s * 0.948f, s * 0.108f)
            val len = s * 0.355f
            val rad = Math.toRadians(arm.toDouble())
            val tip = Offset(
                pivot.x + (len * cos(rad)).toFloat(),
                pivot.y + (len * sin(rad)).toFloat(),
            )
            drawCircle(Color(0xFF26262E), radius = s * 0.0375f, center = Offset(s * 0.945f, s * 0.115f))
            drawCircle(Color(0xFF3A3A46), radius = s * 0.029f, center = Offset(s * 0.945f, s * 0.115f))
            drawLine(
                color = Color(0xFFCFCFDC),
                start = pivot,
                end = tip,
                strokeWidth = s * 0.010f,
                cap = StrokeCap.Round,
            )
            drawCircle(Color(0xFF3A3A46), radius = s * 0.026f, center = tip)
            drawCircle(Color(0xFF8E8E9C), radius = s * 0.013f, center = tip)
        }
    }
}

@Composable
fun SectionTitle(text: String, trailing: String? = null) {    Row(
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
