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
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import coil.compose.AsyncImage
import kotlin.math.cos
import kotlin.math.sin

/** GY Music 配色：留白（Quiet Paper）—— 暖纸底 + 墨色 + 朱砂点缀，与 Web 端、鸿蒙端同一套 token。 */
val GYBackground = Color(0xFFF4F1EB)
val GYSurface = Color(0xFFFBFAF7)
val GYCard = Color(0xFFFFFFFF)
val GYPrimary = Color(0xFFD2482F)
val GYPrimaryDeep = Color(0xFFB33A23)
val GYText = Color(0xFF17191D)
val GYDim = Color(0xFF8E8C85)
val GYLine = Color(0xFFE5E0D6)
val GYInkSoft = Color(0x1417191D)

private val scheme = lightColorScheme(
    primary = GYPrimary,
    onPrimary = Color.White,
    background = GYBackground,
    onBackground = GYText,
    surface = GYSurface,
    onSurface = GYText,
    surfaceVariant = GYCard,
    onSurfaceVariant = GYDim,
    outline = GYLine,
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
 * 盘面 = 暗色径向底 + 两层斜向彩虹干涉带 + 左上柔光 + 边缘压暗 + 11 圈沟槽 + 斜向扫光。
 * 彩色是全息胶片那种"镀"上去的，不是一圈色轮；整块跟着唱片转，色带会流动。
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

                // 1) 盘体：暗色径向底。颜色不靠它，靠上面两层彩虹带染出来，
                //    底子留暗，彩色才像"镀"在胶片上而不是印在纸板上。
                drawCircle(
                    Brush.radialGradient(
                        0.00f to Color(0xFF2B2B34),
                        0.42f to Color(0xFF14141A),
                        0.66f to Color(0xFF1B1B22),
                        1.00f to Color(0xFF08080B),
                        center = Offset(size.width * 0.32f, size.height * 0.26f),
                        radius = r * 1.3f,
                    ),
                    radius = r,
                    center = c,
                )

                // 2) 彩虹干涉带：两条方向不同的斜向渐变叠在盘面上。
                //    这是彩色的主要来源；整块跟着唱片一起转，色带就会流动。
                fun diagonal(deg: Float): Pair<Offset, Offset> {
                    val a = Math.toRadians(deg.toDouble())
                    val dx = sin(a).toFloat()
                    val dy = -cos(a).toFloat()
                    return Offset(c.x - dx * r, c.y - dy * r) to Offset(c.x + dx * r, c.y + dy * r)
                }

                val (a1, a2) = diagonal(35f)
                drawCircle(
                    Brush.linearGradient(
                        listOf(
                            Color(0x00FF5C93), Color(0x70FF5C93), Color(0x00FF9650),
                            Color(0x6BF7FF5C), Color(0x0038FFA8), Color(0x7538C4FF),
                            Color(0x008A5CFF), Color(0x70FF5CE0), Color(0x00FF5C93),
                        ),
                        start = a1,
                        end = a2,
                    ),
                    radius = r,
                    center = c,
                )
                val (b1, b2) = diagonal(-30f)
                drawCircle(
                    Brush.linearGradient(
                        listOf(
                            Color(0x0038C4FF), Color(0x4238C4FF), Color(0x00000000),
                            Color(0x3DFF783C), Color(0x00000000),
                        ),
                        start = b1,
                        end = b2,
                    ),
                    radius = r,
                    center = c,
                )

                // 3) 左上柔光：让盘面有层玻璃，不是一张平涂
                drawCircle(
                    Brush.radialGradient(
                        0.00f to Color(0x24FFFFFF),
                        0.42f to Color(0x00FFFFFF),
                        center = Offset(size.width * 0.34f, size.height * 0.26f),
                        radius = r * 1.1f,
                    ),
                    radius = r,
                    center = c,
                )

                // 4) 外缘压暗：彩色收进边缘阴影里，看着才像唱片
                drawCircle(
                    Brush.radialGradient(
                        0.00f to Color(0x00000000),
                        0.70f to Color(0x00000000),
                        0.86f to Color(0x57000000),
                        0.95f to Color(0x9E000000),
                        1.00f to Color(0xD1000000),
                        center = c,
                        radius = r,
                    ),
                    radius = r,
                    center = c,
                )

                for (p in listOf(0.96f, 0.92f, 0.88f, 0.84f, 0.80f, 0.76f, 0.72f, 0.68f, 0.64f, 0.60f, 0.56f)) {
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.20f),
                        radius = r * p,
                        center = c,
                        style = Stroke(width = 1.2f),
                    )
                }

                // 5) 斜向反光带：压在彩色盘面上，转起来有一道亮光扫过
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
                        .drawBehind {
                            val lr = size.minDimension / 2f
                            val lc = center
                            drawCircle(
                                Brush.radialGradient(
                                    0.00f to Color(0xFF1B1B24),
                                    0.55f to Color(0xFF0A0A0F),
                                    1.00f to Color(0xFF020204),
                                    center = Offset(size.width * 0.34f, size.height * 0.28f),
                                    radius = lr * 1.2f,
                                ),
                                radius = lr,
                                center = lc,
                            )
                        }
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
            .background(GYLine),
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
