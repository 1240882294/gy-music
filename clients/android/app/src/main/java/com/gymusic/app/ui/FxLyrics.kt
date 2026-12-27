package com.gymusic.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import kotlin.math.sin
import kotlin.math.cos
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.session.MediaController
import com.gymusic.app.data.LyricLine
import com.gymusic.app.data.Track
import kotlinx.coroutines.delay
import kotlin.math.min

/**
 * 方案 D · 动态歌词（云阶 / 心象）—— 安卓测试版。
 *
 * 思路：整句歌词不作整行高亮，而是按当前句的时间进度逐字点亮：
 *   云阶 Yunjie：字形沿对角线逐级下落，当前字放大并转为暖金渐变，细金十字轴 + 时间码指向它；
 *   心象 Xinxiang：整句字形高低错落成星座，当前字发光，细线与节点串起阅读顺序。
 *
 * 数据仍是行级 LRC：一句的起止时间按字数均分推算每个字的点亮时刻。后续接逐字歌词
 * （TTML/QRC/YRC 等）时只需替换 FxLayout.board 里的 lit 计算，排版层不用动。
 */

enum class FxTheme(val label: String, val key: String, val en: String) {
    FUME("浮名", "fume", "Fume"),
    LUMI("流光", "lumi", "Lumi"),
    XINXIANG("心象", "xinxiang", "Xinxiang"),
    YUNJIE("云阶", "yunjie", "Yunjie"),
    CAPPELLA("群唱", "cappella", "Cappella"),
    TILT("倾诉", "tilt", "Tilt"),
    DIORAMA("镜台", "diorama", "Diorama"),
    PENDOLO("时计", "pendolo", "Pendolo");

    companion object {
        fun of(key: String?): FxTheme = values().firstOrNull { it.key == key } ?: YUNJIE
        fun next(t: FxTheme): FxTheme {
            val i = values().indexOf(t)
            return values()[(i + 1) % values().size]
        }
    }
}

data class FxGlyph(
    val ch: String,
    val x: Float,
    val y: Float,
    val size: Float,
    val rot: Float,
    val phase: Int, // 0 未唱 / 1 当前字 / 2 已唱
    val p: Float,
    val tone: Int = 0, // 0 默认 / 1 倾诉的第二行（蓝）
)

/** 群唱主题里的聊天气泡：当前句是右侧亮蓝气泡，前后句是左侧弱气泡 */
data class FxBubble(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val phase: Int, // 0 上一句 / 1 当前句 / 2 下一句
    val side: String, // left / right
    val kind: String, // prev / cur / next
)

data class FxAxis(
    val x0: Float,
    val x1: Float,
    val y: Float,
    val labelX: Float,
    val labelY: Float,
    val label: String,
)

data class FxBoard(
    val glyphs: List<FxGlyph>,
    val net: List<Pair<Float, Float>> = emptyList(),
    val netLinks: List<Pair<Int, Int>> = emptyList(),
    val glow: Pair<Float, Float>? = null,
    val axis: FxAxis? = null,
    val prev: String = "",
    val next: String = "",
    val timecode: String = "",
    val bubbles: List<FxBubble> = emptyList(),
    val progress: Float = 0f,
)

private data class FxSeed(val ch: String, val phase: Int, val p: Float)
private data class FxClause(val text: String, val start: Int, val end: Int)
private data class FxChunk(val text: String, val start: Int)

object FxLayout {
    const val W = 372f
    const val H = 520f

    private const val SEP = "，。！？；：、,.!?;:…—·～~\"'“”‘’（）()《》<>【】[]-"

    private fun isSep(c: Char): Boolean = c.isWhitespace() || SEP.indexOf(c) >= 0

    private fun clauses(text: String): List<FxClause> {
        val out = ArrayList<FxClause>()
        val sb = StringBuilder()
        var start = 0
        for (c in text) {
            if (isSep(c)) {
                if (sb.isNotEmpty()) {
                    val s = sb.toString()
                    out.add(FxClause(s, start, start + s.length))
                    start += s.length
                    sb.setLength(0)
                }
            } else {
                sb.append(c)
            }
        }
        if (sb.isNotEmpty()) {
            val s = sb.toString()
            out.add(FxClause(s, start, start + s.length))
        }
        return out
    }

    /** 只取当前字所在的分句；分句超过 7 个字再按 7 字切段，排版永远只处理 1~7 个字 */
    private fun chunkOf(text: String, lit: Float, preRoll: Boolean): FxChunk {
        val cls = clauses(text)
        if (cls.isEmpty()) return FxChunk("", 0)
        val total = cls[cls.size - 1].end
        val g = if (preRoll) 0 else lit.toInt().coerceIn(0, total - 1)
        var cl = cls[cls.size - 1]
        for (c in cls) {
            if (g >= c.start && g < c.end) {
                cl = c
                break
            }
        }
        val rel = g - cl.start
        val maxN = 7
        if (cl.text.length <= maxN) return FxChunk(cl.text, cl.start)
        val cs = (rel / maxN) * maxN
        val ce = minOf(cs + maxN, cl.text.length)
        return FxChunk(cl.text.substring(cs, ce), cl.start + cs)
    }

    private fun mmss(ms: Long): String {
        val s = (ms.coerceAtLeast(0L) / 1000).toInt()
        return "%02d:%02d".format(s / 60, s % 60)
    }

    fun board(theme: FxTheme, lines: List<LyricLine>, posMs: Long, offsetMs: Long): FxBoard? {
        val timed = lines.filter { it.timeMs >= 0 && it.text.isNotBlank() }
        if (timed.isEmpty()) return null
        val p = posMs - offsetMs
        var a = -1
        for (i in timed.indices) {
            if (timed[i].timeMs <= p) a = i else break
        }
        val pre = a < 0
        val idx = if (pre) 0 else a
        val line = timed[idx]
        val start = line.timeMs.toLong()
        val end = if (idx + 1 < timed.size) timed[idx + 1].timeMs.toLong() else start + 6000L
        val t = if (pre) 0f else ((p - start).toFloat() / (end - start).coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val cls = clauses(line.text)
        if (cls.isEmpty()) return null
        val total = cls[cls.size - 1].end
        val lit = if (pre) 0f else t * total
        val ck = chunkOf(line.text, lit, pre)
        if (ck.text.isEmpty()) return null
        val seeds = ArrayList<FxSeed>()
        for (k in ck.text.indices) {
            val g = ck.start + k
            val d = if (pre) -1f else lit - g
            val phase = when {
                pre || d < 0f -> 0
                d >= 1f -> 2
                else -> 1
            }
            seeds.add(FxSeed(ck.text[k].toString(), phase, d.coerceIn(0f, 1f)))
        }
        val prev = if (idx > 0) timed[idx - 1].text else ""
        val next = if (idx + 1 < timed.size) timed[idx + 1].text else ""
        val tc = mmss(start)
        return when (theme) {
            FxTheme.YUNJIE -> layoutYunjie(seeds, tc, prev, next, t)
            FxTheme.XINXIANG -> layoutXinxiang(seeds, tc, prev, next, t)
            FxTheme.FUME -> layoutFume(seeds, tc, prev, next, t)
            FxTheme.LUMI -> layoutLumi(seeds, tc, prev, next, t)
            FxTheme.CAPPELLA -> layoutCappella(seeds, tc, prev, next, t)
            FxTheme.TILT -> layoutTilt(seeds, tc, prev, next, t)
            FxTheme.DIORAMA -> layoutDiorama(seeds, tc, prev, next, t)
            FxTheme.PENDOLO -> layoutPendolo(seeds, tc, prev, next, t)
        }
    }

    private fun layoutYunjie(seeds: List<FxSeed>, tc: String, prev: String, next: String, prog: Float = 0f): FxBoard {
        val n = seeds.size
        val base = when (n) {
            1 -> 58f; 2 -> 52f; 3 -> 50f; 4 -> 48f; 5 -> 46f; 6 -> 44f; else -> 40f
        }
        val activeSize = when {
            n <= 3 -> 104f; n <= 5 -> 100f; else -> 86f
        }
        val preDx = when {
            n <= 4 -> 56f; n == 5 -> 54f; n == 6 -> 48f; else -> 42f
        }
        val preDy = if (n <= 5) 44f else 38f
        var activeLocal = -1
        for (i in seeds.indices) if (seeds[i].phase == 1) activeLocal = i
        val glyphs = ArrayList<FxGlyph>()
        var axis: FxAxis? = null
        var glow: Pair<Float, Float>? = null

        if (activeLocal < 0) {
            // 前奏 / 整句唱完：没有金色焦点，只保留安静的阶梯
            var x = 44f
            var y = 96f
            for (i in seeds.indices) {
                glyphs.add(FxGlyph(seeds[i].ch, x, y, base, -1.5f + (i % 2) * 3f, seeds[i].phase, seeds[i].p))
                x += preDx
                y += preDy
            }
        } else {
            var cx = 36f
            var cy = 68f
            for (i in 0 until activeLocal) {
                glyphs.add(FxGlyph(seeds[i].ch, cx, cy, base, 0f, seeds[i].phase, seeds[i].p))
                cx += preDx
                cy += preDy
            }
            val maxAx = (W - activeSize - 98f).coerceAtLeast(20f)
            val ax = (cx - base * 1.15f).coerceIn(22f, maxAx)
            val ay = (cy + base * 0.45f).coerceIn(30f, 382f)
            glyphs.add(FxGlyph(seeds[activeLocal].ch, ax, ay, activeSize, 0f, 1, seeds[activeLocal].p))
            glow = Pair(ax + activeSize * 0.5f, ay + activeSize * 0.54f)

            val x0 = ax + activeSize + 14f
            val x1 = minOf(W - 18f, x0 + 86f)
            val ayLine = ay + activeSize * 0.52f
            axis = FxAxis(x0, x1, ayLine, (x1 - 34f).coerceAtLeast(x0 + 2f), ayLine - 22f, tc)

            val fx = ax + activeSize * 0.74f
            val fy = ay + activeSize * 1.15f
            for (j in activeLocal + 1 until n) {
                val k = j - activeLocal - 1
                val x = (fx + k * base * 0.76f).coerceAtMost(W - base - 12f)
                val y = (fy + k * base * 0.96f).coerceAtMost(H - 44f - base)
                glyphs.add(FxGlyph(seeds[j].ch, x, y, base, 0f, seeds[j].phase, seeds[j].p))
            }
        }
        return FxBoard(glyphs = glyphs, glow = glow, axis = axis, prev = prev, next = next, timecode = tc, progress = prog)
    }

    private fun layoutXinxiang(seeds: List<FxSeed>, tc: String, prev: String, next: String, prog: Float = 0f): FxBoard {
        val n = seeds.size
        val base = when (n) {
            1 -> 58f; 2 -> 52f; 3 -> 48f; 4 -> 46f; 5 -> 44f; 6 -> 42f; else -> 40f
        }
        val activeSize = if (n <= 4) 96f else 88f
        val rots = floatArrayOf(-9f, 7f, -5f, 11f, 6f, -4f, 9f, -7f)
        var activeLocal = -1
        for (i in seeds.indices) if (seeds[i].phase == 1) activeLocal = i

        val topN = (n + 1) / 2
        val bottomN = n - topN
        val cxArr = FloatArray(n)
        val cyArr = FloatArray(n)
        val sizeArr = FloatArray(n)
        if (n == 1) {
            cxArr[0] = W / 2f
            cyArr[0] = if (activeLocal == 0) 236f else 222f
            sizeArr[0] = if (activeLocal == 0) activeSize else base
        } else {
            for (i in 0 until n) {
                val top = i < topN
                val k = if (top) i else i - topN
                val count = if (top) topN else bottomN
                var cx: Float
                val cy: Float
                if (top) {
                    cx = if (count == 1) W / 2f else 62f + (W - 68f - 62f) * k.toFloat() / (count - 1).toFloat()
                    cy = 130f + if (k % 2 == 0) -16f else 16f
                } else {
                    cx = if (count == 1) W / 2f + 8f else 88f + (W - 92f - 88f) * k.toFloat() / (count - 1).toFloat()
                    cy = 338f + if (k % 2 == 0) -22f else 22f
                }
                var sz = base
                var fy = cy
                if (i == activeLocal) {
                    sz = activeSize
                    cx = cx.coerceIn(activeSize / 2f + 30f, W - activeSize / 2f - 30f)
                    fy = if (top) 152f else 320f
                }
                cxArr[i] = cx
                cyArr[i] = fy
                sizeArr[i] = sz
            }
        }
        val glyphs = ArrayList<FxGlyph>()
        for (i in seeds.indices) {
            val sz = sizeArr[i]
            val rot = if (i == activeLocal) 3f else rots[i % rots.size]
            glyphs.add(FxGlyph(seeds[i].ch, cxArr[i] - sz / 2f, cyArr[i] - sz / 2f, sz, rot, seeds[i].phase, seeds[i].p))
        }
        val net = ArrayList<Pair<Float, Float>>()
        for (i in 0 until n) net.add(Pair(cxArr[i], cyArr[i]))
        val links = ArrayList<Pair<Int, Int>>()
        if (n >= 4 && activeLocal >= 0) {
            val a = 2
            if (a != activeLocal && kotlin.math.abs(a - activeLocal) > 1) links.add(Pair(a, activeLocal))
            val b = (topN - 1).coerceIn(0, n - 1)
            if (b != n - 1 && b != activeLocal && kotlin.math.abs(b - (n - 1)) > 1) links.add(Pair(b, n - 1))
        }
        val glow = if (activeLocal >= 0) Pair(cxArr[activeLocal], cyArr[activeLocal]) else null
        return FxBoard(glyphs = glyphs, net = net, netLinks = links, glow = glow, prev = prev, next = next, timecode = tc, progress = prog)
    }

    /**
     * 其余六套 Folia 主题（浮名 / 流光 / 群唱 / 倾诉 / 镜台 / 时计）。
     * 与 Windows 端 fxlyrics.js、鸿蒙端 FxLyrics.ets 使用同一套 372×520 画布坐标。
     */
    private fun boardOf(
        glyphs: List<FxGlyph>,
        tc: String,
        prev: String,
        next: String,
        prog: Float,
    ): FxBoard {
        var ai = -1
        for (i in glyphs.indices) if (glyphs[i].phase == 1) ai = i
        val glow = if (ai >= 0) Pair(glyphs[ai].x + glyphs[ai].size * 0.5f, glyphs[ai].y + glyphs[ai].size * 0.54f) else null
        return FxBoard(glyphs = glyphs, glow = glow, prev = prev, next = next, timecode = tc, progress = prog)
    }

    private fun layoutFume(seeds: List<FxSeed>, tc: String, prev: String, next: String, prog: Float): FxBoard {
        val n = seeds.size
        val base = floatArrayOf(60f, 56f, 52f, 48f, 44f, 40f, 36f)[(n - 1).coerceIn(0, 6)]
        val sp = base * 1.045f
        val total = n * sp
        val sx = (W - total) / 2f + sp * 0.02f
        val y = 236f - base * 0.52f
        val glyphs = seeds.mapIndexed { i, sd ->
            FxGlyph(sd.ch, sx + i * sp, y, base, 0f, sd.phase, sd.p, 0)
        }
        return boardOf(glyphs, tc, prev, next, prog)
    }

    private fun layoutLumi(seeds: List<FxSeed>, tc: String, prev: String, next: String, prog: Float): FxBoard {
        val n = seeds.size
        val base = floatArrayOf(48f, 48f, 45f, 42f, 40f, 37f, 33f)[(n - 1).coerceIn(0, 6)]
        val sp = base * 1.14f
        val total = n * sp
        val sx = (W - total) / 2f
        val y = 248f - base * 0.52f
        val glyphs = seeds.mapIndexed { i, sd ->
            FxGlyph(sd.ch, sx + i * sp, y, base, 0f, sd.phase, sd.p, 0)
        }
        return boardOf(glyphs, tc, prev, next, prog)
    }

    private fun layoutCappella(seeds: List<FxSeed>, tc: String, prev: String, next: String, prog: Float): FxBoard {
        val n = seeds.size
        val size = when { n <= 4 -> 24f; n <= 6 -> 21f; else -> 19f }
        val padX = 20f
        val padY = 13f
        val textW = n * size * 1.04f
        val bw = minOf(304f, textW + padX * 2 + 6f)
        val bh = size + padY * 2 + 6f
        val bx = W - 44f - bw
        val by = 226f
        val sx = bx + (bw - textW) / 2f
        val gy = by + (bh - size) / 2f - 1f
        val glyphs = seeds.mapIndexed { i, sd ->
            FxGlyph(sd.ch, sx + i * size * 1.04f, gy, size, 0f, sd.phase, sd.p, 0)
        }
        val bubbles = ArrayList<FxBubble>()
        if (prev.isNotEmpty()) {
            val pbw = minOf(246f, maxOf(64f, prev.length * 13.5f + 34f))
            bubbles.add(FxBubble(62f, 102f, pbw, 44f, 0, "left", "prev"))
        }
        bubbles.add(FxBubble(bx, by, bw, bh, 1, "right", "cur"))
        if (next.isNotEmpty()) {
            val nbw = minOf(246f, maxOf(64f, next.length * 13.5f + 34f))
            bubbles.add(FxBubble(62f, 356f, nbw, 44f, 2, "left", "next"))
        }
        var ai = -1
        for (i in glyphs.indices) if (glyphs[i].phase == 1) ai = i
        val glow = if (ai >= 0) Pair(glyphs[ai].x + glyphs[ai].size * 0.5f, glyphs[ai].y + glyphs[ai].size * 0.54f) else null
        return FxBoard(
            glyphs = glyphs, glow = glow, prev = prev, next = next, timecode = tc,
            bubbles = bubbles, progress = prog,
        )
    }

    private fun layoutTilt(seeds: List<FxSeed>, tc: String, prev: String, next: String, prog: Float): FxBoard {
        val n = seeds.size
        val base = when { n <= 2 -> 46f; n <= 4 -> 42f; n <= 5 -> 38f; else -> 34f }
        val gap = base * 1.28f
        val r0 = (n + 1) / 2
        val rows = if (r0 == n) listOf(seeds.subList(0, r0)) else listOf(seeds.subList(0, r0), seeds.subList(r0, n))
        val glyphs = ArrayList<FxGlyph>()
        val y0 = if (rows.size == 1) 228f else 200f
        rows.forEachIndexed { ri, row ->
            val sp = base * 1.06f
            val sx = (W - row.size * sp) / 2f
            val y = y0 + ri * gap
            row.forEachIndexed { i, sd ->
                glyphs.add(FxGlyph(sd.ch, sx + i * sp, y, base, 0f, sd.phase, sd.p, ri))
            }
        }
        return boardOf(glyphs, tc, prev, next, prog)
    }

    private fun layoutDiorama(seeds: List<FxSeed>, tc: String, prev: String, next: String, prog: Float): FxBoard {
        val n = seeds.size
        val base = when { n <= 4 -> 36f; n <= 5 -> 32f; n <= 6 -> 29f; else -> 26f }
        val sp = base * 1.08f
        val sx = (W - n * sp) / 2f
        val y = 306f - base * 0.5f
        val glyphs = seeds.mapIndexed { i, sd ->
            FxGlyph(sd.ch, sx + i * sp, y, base, 0f, sd.phase, sd.p, 0)
        }
        return boardOf(glyphs, tc, prev, next, prog)
    }

    private fun layoutPendolo(seeds: List<FxSeed>, tc: String, prev: String, next: String, prog: Float): FxBoard {
        val n = seeds.size
        val size = when { n <= 2 -> 34f; n <= 4 -> 30f; else -> 27f }
        val glyphs = ArrayList<FxGlyph>()
        if (n <= 4) {
            val sp = size * 1.06f
            val sx = (W - n * sp) / 2f + 10f
            val y = 326f
            seeds.forEachIndexed { i, sd ->
                glyphs.add(FxGlyph(sd.ch, sx + i * sp, y, size, 0f, sd.phase, sd.p, 0))
            }
        } else {
            val r0 = (n + 1) / 2
            val rows = listOf(seeds.subList(0, r0), seeds.subList(r0, n))
            rows.forEachIndexed { ri, row ->
                val sp = size * 1.06f
                val sx = (W - row.size * sp) / 2f + 10f
                val y = 314f + ri * (size * 1.3f)
                row.forEachIndexed { i, sd ->
                    glyphs.add(FxGlyph(sd.ch, sx + i * sp, y, size, 0f, sd.phase, sd.p, 0))
                }
            }
        }
        return boardOf(glyphs, tc, prev, next, prog)
    }
}

/* ---------------------------------------------------------------- 颜色 */

private val FxInk = Color(0xFFF5F0E6)
private val FxGold = Color(0xFFF2C777)
private val FxBg = Color(0xFF080B12)

private fun fmtFxTime(ms: Long): String {
    val s = (ms.coerceAtLeast(0L) / 1000).toInt()
    return "%02d:%02d".format(s / 60, s % 60)
}

/* ---------------------------------------------------------------- 全屏页 */

@Composable
fun FxNowPlayingScreen(
    track: Track,
    playing: Boolean,
    fav: Boolean,
    lines: List<LyricLine>,
    loading: Boolean,
    lyricHint: String,
    offsetSec: Float,
    controller: MediaController?,
    posMs: Long,
    theme: FxTheme,
    onTheme: (FxTheme) -> Unit,
    coverUrl: String?,
    onBack: () -> Unit,
    onToggle: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onFav: () -> Unit,
    onQueue: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    var tickMs by remember(track.id) { mutableStateOf(posMs) }
    var dragging by remember { mutableStateOf(false) }
    var dragMs by remember { mutableStateOf(0L) }
    // 8 套 Folia 主题面板：点顶部主题胶囊打开
    var showPicker by remember { mutableStateOf(false) }

    // 40ms 拉一次真实播放位置：逐字点亮要跟得上拍子，不能等 300ms 的进度刷新
    LaunchedEffect(track.id, playing) {
        while (true) {
            val p = controller?.currentPosition
            if (p != null && p >= 0) tickMs = p
            delay(40)
        }
    }

    val durMs = (controller?.duration ?: 0L).takeIf { it > 0 } ?: track.durationMs.toLong()
    val curMs = if (dragging) dragMs else tickMs
    val lyricPos = (curMs - offsetSec * 1000f).toLong()
    val timed = remember(lines) { lines.filter { it.timeMs >= 0 && it.text.isNotBlank() } }
    val hue = Math.floorMod(track.id * 37, 360).toFloat()
    val sideLight = Color.hsl((hue + 165f) % 360f, 0.45f, 0.2f)

    Box(Modifier.fillMaxSize().background(FxBg)) {
        // 墨夜底 + 两团缓慢存在的光（暖金主光 + 封面色相副光）
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF0B1119), FxBg, Color(0xFF05070B))),
            ),
        )
        Box(
            Modifier.size(360.dp, 360.dp).align(Alignment.TopEnd).offset(x = 84.dp, y = (-86).dp)
                .background(Brush.radialGradient(listOf(Color(0x66C68C3A), Color(0x00C68C3A)))),
        )
        Box(
            Modifier.size(340.dp, 340.dp).align(Alignment.BottomStart).offset(x = (-96).dp, y = 70.dp)
                .background(Brush.radialGradient(listOf(sideLight.copy(alpha = 0.5f), sideLight.copy(alpha = 0f)))),
        )

        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            FxTopBar(track, coverUrl, onBack, onQueue)

            // 主题胶囊：点一下在 云阶 / 心象 之间切换
            Row(
                Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Row(
                    Modifier
                        .height(26.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0x10F5F0E6))
                        .border(1.dp, Color(0x22F5F0E6), RoundedCornerShape(50))
                        .clickable { showPicker = true }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("✦", color = FxGold, fontSize = 9.sp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "歌词动效 · ${theme.label}",
                        color = FxInk.copy(alpha = 0.72f),
                        fontSize = 9.5.sp,
                        letterSpacing = 1.6.sp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("⇄", color = FxGold.copy(alpha = 0.7f), fontSize = 10.sp)
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = FxGold, strokeWidth = 2.dp)
                    }

                    timed.isEmpty() -> Column(
                        Modifier.fillMaxSize().padding(horizontal = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            if (track.online) "这首歌暂时没有歌词" else "这首歌还没有匹配到歌词",
                            color = FxInk.copy(alpha = 0.6f),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                        if (lyricHint.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                lyricHint,
                                color = FxInk.copy(alpha = 0.34f),
                                fontSize = 11.sp,
                                lineHeight = 17.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "返回经典播放页",
                            color = FxGold,
                            fontSize = 11.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x1AF2C777))
                                .clickable(onClick = onBack)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }

                    else -> FxLyricStage(theme, timed, lyricPos, Modifier.fillMaxSize())
                }
            }

            FxDock(
                playing = playing,
                fav = fav,
                posMs = curMs,
                durMs = durMs,
                onDrag = { f ->
                    if (f == null) {
                        dragging = false
                    } else {
                        if (!dragging) {
                            dragging = true
                        }
                        dragMs = (f * durMs).toLong()
                    }
                },
                onSeek = { ms ->
                    dragging = false
                    tickMs = ms
                    onSeek(ms)
                },
                onToggle = onToggle,
                onPrev = onPrev,
                onNext = onNext,
                onFav = onFav,
                onQueue = onQueue,
            )
        }

        // 主题选择面板（8 套 Folia 歌词主题）
        if (showPicker) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
                    .clickable { showPicker = false },
            )
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(Color(0xFF0D111A))
                    .border(1.dp, Color(0x1FF5F0E6), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 20.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("歌词主题", color = FxInk, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Serif)
                    Spacer(Modifier.weight(1f))
                    Text("FOLIA · 8 THEMES", color = FxInk.copy(alpha = 0.4f), fontSize = 9.sp, letterSpacing = 1.6.sp)
                }
                FxTheme.values().toList().chunked(4).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { t ->
                            val on = t == theme
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(if (on) Color(0x1FF2C777) else Color(0x0BF5F0E6))
                                    .border(
                                        1.dp,
                                        if (on) FxGold.copy(alpha = 0.7f) else Color(0x17F5F0E6),
                                        RoundedCornerShape(13.dp),
                                    )
                                    .clickable {
                                        onTheme(t)
                                        showPicker = false
                                    }
                                    .padding(vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    t.label,
                                    color = if (on) Color(0xFFFFE8BB) else FxInk.copy(alpha = 0.72f),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Serif,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    t.en.uppercase(),
                                    color = if (on) FxGold.copy(alpha = 0.75f) else FxInk.copy(alpha = 0.34f),
                                    fontSize = 7.5.sp,
                                    letterSpacing = 1.2.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FxTopBar(
    track: Track,
    coverUrl: String?,
    onBack: () -> Unit,
    onQueue: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color(0x12F5F0E6))
                .border(1.dp, Color(0x22F5F0E6), CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                contentDescription = "返回经典播放页",
                tint = FxInk.copy(alpha = 0.85f),
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        CoverBox(track.title, 34, track.id.toInt(), coverUrl, radius = 10)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                color = FxInk,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                color = FxInk.copy(alpha = 0.5f),
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color(0x12F5F0E6))
                .border(1.dp, Color(0x22F5F0E6), CircleShape)
                .clickable(onClick = onQueue),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.QueueMusic,
                contentDescription = "播放队列",
                tint = FxInk.copy(alpha = 0.8f),
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/* ---------------------------------------------------------------- 歌词舞台 */

@Composable
private fun FxLyricStage(theme: FxTheme, timed: List<LyricLine>, posMs: Long, modifier: Modifier) {
    val board = remember(theme, timed, posMs) { FxLayout.board(theme, timed, posMs, 0L) } ?: return
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val scale = minOf(maxWidth.value / FxLayout.W, maxHeight.value / FxLayout.H)
        if (scale <= 0f) return@BoxWithConstraints
        val density = LocalDensity.current
        val fScale = density.fontScale.coerceAtLeast(0.5f)
        val animT = posMs.toFloat()

        Box(Modifier.size((FxLayout.W * scale).dp, (FxLayout.H * scale).dp)) {
            Canvas(Modifier.matchParentSize()) {
                val k = size.width / FxLayout.W
                when (theme) {
                    FxTheme.FUME -> drawFumeBack(board, animT, k)
                    FxTheme.LUMI -> drawLumiBack(board, animT, k)
                    FxTheme.XINXIANG -> drawXinxiangBack(board, k)
                    FxTheme.YUNJIE -> drawYunjieBack(board, k)
                    FxTheme.CAPPELLA -> drawCappellaBack(board, animT, k)
                    FxTheme.TILT -> drawTiltBack(board, animT, k)
                    FxTheme.DIORAMA -> drawDioramaBack(board, animT, k)
                    FxTheme.PENDOLO -> drawPendoloBack(board, animT, k)
                }
                // 当前字辉光（各主题取色不同）
                board.glow?.let { g ->
                    val c = Offset(g.first * k, g.second * k)
                    val r = 126f * k
                    val base = when (theme) {
                        FxTheme.TILT, FxTheme.CAPPELLA -> Color(0xFF5FB8FF)
                        FxTheme.DIORAMA, FxTheme.PENDOLO -> Color(0xFFBEE1FF)
                        else -> Color(0xFFF2C777)
                    }
                    drawCircle(
                        brush = Brush.radialGradient(
                            listOf(base.copy(alpha = 0.30f), base.copy(alpha = 0.12f), base.copy(alpha = 0f)),
                            center = c, radius = r,
                        ),
                        radius = r, center = c,
                    )
                }
            }

            // 逐字
            board.glyphs.forEach { g ->
                FxGlyphText(g, theme, scale, fScale, density)
            }

            // 云阶：金色十字轴 + 时间码
            board.axis?.let { ax ->
                Box(
                    Modifier
                        .offset(x = (ax.x0 * scale).dp, y = (ax.y * scale).dp - 0.5.dp)
                        .width(((ax.x1 - ax.x0) * scale).coerceAtLeast(1f).dp)
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(FxGold.copy(alpha = 0.9f), FxGold.copy(alpha = 0.42f), FxGold.copy(alpha = 0f)),
                            ),
                        ),
                )
                Box(
                    Modifier
                        .offset(x = (ax.x0 * scale).dp - 0.5.dp, y = (ax.y * scale).dp - (11f * scale).dp)
                        .width(1.dp)
                        .height((22f * scale).dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    FxGold.copy(alpha = 0f), FxGold.copy(alpha = 0.85f),
                                    FxGold.copy(alpha = 0.85f), FxGold.copy(alpha = 0f),
                                ),
                            ),
                        ),
                )
                Box(
                    Modifier
                        .offset(x = (ax.x0 * scale).dp - (3f * scale).dp, y = (ax.y * scale).dp - (3f * scale).dp)
                        .size((6f * scale).dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFFE4AD)),
                )
                Text(
                    ax.label,
                    color = FxGold.copy(alpha = 0.62f),
                    fontSize = (9f * scale / fScale).sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = (0.7f * scale).sp,
                    modifier = Modifier.offset(x = (ax.labelX * scale).dp, y = (ax.labelY * scale).dp),
                )
            }

            // 主题专属文字：上一句 / 下一句 / 时间码 / 气泡文字
            FxThemeLabels(board, theme, scale, fScale)
        }
    }
}

/** 单个字的颜色/发光：按主题与 tone（倾诉第二行）区分 */
@Composable
private fun FxGlyphText(
    g: FxGlyph,
    theme: FxTheme,
    scale: Float,
    fScale: Float,
    density: androidx.compose.ui.unit.Density,
) {
    val fs = (g.size * scale / fScale).sp
    val m = Modifier
        .offset(x = (g.x * scale).dp, y = (g.y * scale).dp)
        .graphicsLayer { rotationZ = g.rot }
    val base = TextStyle(
        fontSize = fs,
        fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Serif,
        lineHeight = fs,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

    // 当前字：渐变 + 辉光
    if (g.phase == 1) {
        val stops: List<Color>
        val shadowColor: Color
        when {
            theme == FxTheme.CAPPELLA -> {
                stops = listOf(Color(0xFFFFFFFF), Color(0xFFF2FBFF), Color(0xFFCDEDFF))
                shadowColor = Color(0x9964D2FF)
            }
            theme == FxTheme.TILT && g.tone == 1 -> {
                stops = listOf(Color(0xFFEAF8FF), Color(0xFF7FCAFF), Color(0xFF3D9DF5))
                shadowColor = Color(0xCC50B4FF)
            }
            theme == FxTheme.DIORAMA || theme == FxTheme.PENDOLO -> {
                stops = listOf(Color(0xFFFFFFFF), Color(0xFFF2FAFF), Color(0xFFC9E4FF))
                shadowColor = Color(0xCCBEE1FF)
            }
            else -> {
                stops = listOf(Color(0xFFFFF4D8), Color(0xFFF9D083), Color(0xFFDFA048))
                shadowColor = when (theme) {
                    FxTheme.FUME -> Color(0xB3F0BE60)
                    FxTheme.LUMI -> Color(0xF2FFC86E)
                    else -> Color(0xD9F5BE70)
                }
            }
        }
        val blur = when (theme) {
            FxTheme.LUMI -> 0.34f
            FxTheme.CAPPELLA -> 0.22f
            FxTheme.DIORAMA, FxTheme.PENDOLO -> 0.30f
            FxTheme.TILT -> 0.26f
            else -> 0.24f
        }
        Text(
            g.ch,
            modifier = m,
            style = base.copy(
                brush = Brush.linearGradient(stops),
                shadow = Shadow(
                    color = shadowColor,
                    offset = Offset.Zero,
                    blurRadius = with(density) { (g.size * scale * blur).dp.toPx() },
                ),
            ),
        )
        return
    }

    val color: Color
    if (theme == FxTheme.TILT && g.tone == 1) {
        color = if (g.phase == 2) Color(0xFF5FB8FF).copy(alpha = 0.85f) else Color(0xFF5FB8FF).copy(alpha = 0.34f)
    } else if (theme == FxTheme.DIORAMA) {
        color = Color(0xFFF0F6FF).copy(alpha = if (g.phase == 2) 0.68f else 0.28f)
    } else if (theme == FxTheme.CAPPELLA) {
        color = Color(0xFFFFFFFF).copy(alpha = if (g.phase == 2) 0.86f else 0.92f)
    } else if (theme == FxTheme.PENDOLO) {
        color = FxInk.copy(alpha = if (g.phase == 2) 0.85f else 0.34f)
    } else {
        val past = when (theme) {
            FxTheme.FUME -> 0.80f
            FxTheme.LUMI -> 0.86f
            else -> 0.60f
        }
        val future = when (theme) {
            FxTheme.FUME -> 0.28f
            FxTheme.LUMI -> 0.32f
            else -> 0.30f
        }
        color = FxInk.copy(alpha = if (g.phase == 2) past else future)
    }
    Text(g.ch, modifier = m, style = base.copy(color = color))
}

@Composable
private fun FxThemeLabels(board: FxBoard, theme: FxTheme, scale: Float, fScale: Float) {
    val serif = FontFamily.Serif
    fun sp(v: Float) = (v * scale / fScale).sp
    val prev = board.prev
    val next = board.next

    if (theme == FxTheme.FUME) {
        if (prev.isNotBlank()) FxLabel(prev, 28f, 58f, 210f, 12f, FxInk.copy(alpha = 0.34f), scale, fScale, serif)
        if (next.isNotBlank()) FxLabel(next, 152f, 418f, 194f, 13f, FxInk.copy(alpha = 0.38f), scale, fScale, serif, TextAlign.End)
        FxLabel(board.timecode, 300f, 492f, 48f, 9f, FxInk.copy(alpha = 0.32f), scale, fScale, FontFamily.Monospace, TextAlign.End)
    } else if (theme == FxTheme.LUMI) {
        if (prev.isNotBlank()) FxLabel(prev, 56f, 88f, 260f, 11.5f, FxInk.copy(alpha = 0.30f), scale, fScale, serif, TextAlign.Center)
        if (next.isNotBlank()) FxLabel(next, 56f, 400f, 260f, 11.5f, FxInk.copy(alpha = 0.30f), scale, fScale, serif, TextAlign.Center)
        FxLabel(board.timecode, 122f, 463f, 50f, 9f, FxGold.copy(alpha = 0.72f), scale, fScale, FontFamily.Default)
        FxLabel("LUMI", 252f, 463f, 50f, 8f, FxInk.copy(alpha = 0.3f), scale, fScale, FontFamily.Monospace, TextAlign.End)
    } else if (theme == FxTheme.TILT) {
        if (prev.isNotBlank()) FxLabel(prev, 61f, 96f, 250f, 11.5f, FxInk.copy(alpha = 0.30f), scale, fScale, serif, TextAlign.Center)
        if (next.isNotBlank()) FxLabel(next, 56f, 438f, 260f, 12f, FxInk.copy(alpha = 0.46f), scale, fScale, FontFamily.Default, TextAlign.Center)
    } else if (theme == FxTheme.DIORAMA) {
        if (prev.isNotBlank()) FxLabel(prev, 56f, 238f, 260f, 11f, FxInk.copy(alpha = 0.26f), scale, fScale, serif, TextAlign.Center)
        if (next.isNotBlank()) FxLabel(next, 56f, 368f, 260f, 12f, Color(0xFFB4CDE8).copy(alpha = 0.56f), scale, fScale, FontFamily.Default, TextAlign.Center)
    } else if (theme == FxTheme.PENDOLO) {
        if (prev.isNotBlank()) FxLabel(prev, 190f, 70f, 166f, 11f, FxInk.copy(alpha = 0.32f), scale, fScale, serif, TextAlign.End)
        if (next.isNotBlank()) FxLabel(next, 61f, 430f, 250f, 11.5f, FxInk.copy(alpha = 0.32f), scale, fScale, serif, TextAlign.Center)
        FxLabel(board.timecode, 196f, 244f, 60f, 11f, FxGold.copy(alpha = 0.75f), scale, fScale, FontFamily.Monospace)
    } else if (theme == FxTheme.YUNJIE || theme == FxTheme.XINXIANG) {
        if (prev.isNotBlank()) FxLabel(prev, 34f, 12f, 300f, 12.5f, FxInk.copy(alpha = 0.24f), scale, fScale, serif)
        if (next.isNotBlank()) FxLabel(next, 34f, 490f, 300f, 12.5f, FxInk.copy(alpha = 0.24f), scale, fScale, serif)
    } else if (theme == FxTheme.CAPPELLA) {
        board.bubbles.forEach { b ->
            val txt = when (b.kind) { "prev" -> prev; "next" -> next; else -> "" }
            if (b.kind != "cur" && txt.isNotBlank()) {
                Text(
                    txt,
                    color = FxInk.copy(alpha = if (b.kind == "prev") 0.72f else 0.6f),
                    fontSize = sp(14f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .offset(x = ((b.x + 16f) * scale).dp, y = ((b.y + b.h / 2f - 11f) * scale).dp)
                        .width(((b.w - 28f) * scale).dp),
                )
            }
            // 头像里的音符
            val ax = if (b.side == "left") b.x - 26f else b.x + b.w + 26f
            val ay = b.y + b.h / 2f
            Text(
                if (b.phase == 1) "♪" else "♫",
                color = Color.White.copy(alpha = 0.86f),
                fontSize = sp(12f),
                modifier = Modifier.offset(x = ((ax - 7f) * scale).dp, y = ((ay - 8f) * scale).dp),
            )
            if (b.kind == "cur") {
                FxLabel(board.timecode, 0f, b.y + b.h + 4f, b.x + b.w - 2f, 9.5f, FxInk.copy(alpha = 0.36f), scale, fScale, FontFamily.Default, TextAlign.End)
            }
        }
    }
}

@Composable
private fun FxLabel(
    text: String,
    x: Float,
    y: Float,
    w: Float,
    size: Float,
    color: Color,
    scale: Float,
    fScale: Float,
    family: FontFamily,
    align: TextAlign = TextAlign.Start,
) {
    Text(
        text,
        color = color,
        fontSize = (size * scale / fScale).sp,
        fontFamily = family,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = align,
        modifier = Modifier
            .offset(x = (x * scale).dp, y = (y * scale).dp)
            .width((w * scale).dp),
    )
}

/* ---------------------------------------------------------------- 各主题背景 */

private fun DrawScope.fxSoftOrb(x: Float, y: Float, r: Float, color: Color, k: Float) {
    val c = Offset(x * k, y * k)
    val rr = r * k
    drawCircle(
        brush = Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center = c, radius = rr),
        radius = rr, center = c,
    )
}

private fun DrawScope.fxCross(x: Float, y: Float, len: Float, rotDeg: Float, color: Color, stroke: Float, k: Float) {
    val rad = Math.toRadians(rotDeg.toDouble())
    val dx = cos(rad).toFloat() * len * k / 2f
    val dy = sin(rad).toFloat() * len * k / 2f
    val c = Offset(x * k, y * k)
    drawLine(color, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), strokeWidth = stroke * k)
    drawLine(color, Offset(c.x + dy, c.y - dx), Offset(c.x - dy, c.y + dx), strokeWidth = stroke * k)
}

private fun DrawScope.drawFumeBack(board: FxBoard, time: Float, k: Float) {
    // 巨大的淡色 G
    val paint = android.graphics.Paint().apply {
        color = android.graphics.Color.argb(9, 245, 240, 230)
        textSize = 420f * k
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD)
        isAntiAlias = true
    }
    drawContext.canvas.nativeCanvas.drawText("G", -26f * k, 500f * k, paint)
    // 描边五角星
    val cx = 304f; val cy = 92f; val R = 30f; val r = 12f
    val star = Path()
    for (i in 0 until 10) {
        val a = -Math.PI / 2 + i * Math.PI / 5 + sin(time / 2800f) * 0.05
        val rr = if (i % 2 == 0) R else r
        val px = (cx + cos(a).toFloat() * rr) * k
        val py = (cy + sin(a).toFloat() * rr) * k
        if (i == 0) star.moveTo(px, py) else star.lineTo(px, py)
    }
    star.close()
    drawPath(star, color = FxGold.copy(alpha = 0.36f), style = Stroke(width = 1.2f * k))
    // 当前字金色方块
    board.glyphs.firstOrNull { it.phase == 1 }?.let { g ->
        val topLeft = Offset((g.x - 3f) * k, (g.y + g.size * 0.06f) * k)
        val sz = Size(g.size * 1.02f * k, g.size * 0.9f * k)
        drawRoundRect(FxGold.copy(alpha = 0.16f), topLeft, sz, CornerRadius(3f * k))
        drawRoundRect(
            FxGold.copy(alpha = 0.45f), topLeft, sz, CornerRadius(3f * k),
            style = Stroke(width = 1f * k),
        )
    }
    drawLine(FxInk.copy(alpha = 0.09f), Offset(26f * k, 44f * k), Offset((FxLayout.W - 26f) * k, 44f * k), 1f * k)
    drawLine(FxInk.copy(alpha = 0.09f), Offset(26f * k, (FxLayout.H - 38f) * k), Offset((FxLayout.W - 26f) * k, (FxLayout.H - 38f) * k), 1f * k)
    for (i in 0 until 8) {
        val on = i / 8f < board.progress
        drawRoundRect(
            if (on) FxGold.copy(alpha = 0.7f) else FxInk.copy(alpha = 0.14f),
            Offset((28f + i * 10f) * k, (FxLayout.H - 30f) * k),
            Size(6f * k, 3f * k), CornerRadius(1.5f * k),
        )
    }
}

private fun DrawScope.drawLumiBack(board: FxBoard, time: Float, k: Float) {
    fxSoftOrb(88f, 74f, 132f, Color(0x523EA4CD), k)
    fxSoftOrb(310f, 210f, 160f, Color(0x24F2B468), k)
    val tri = Path().apply {
        moveTo(118f * k, 196f * k); lineTo(176f * k, 140f * k); lineTo(196f * k, 214f * k); close()
    }
    drawPath(tri, Color(0x1F5A96BE))
    // 底部胶囊
    val tx = 98f; val ty = 450f; val tw = 176f; val th = 34f
    drawRoundRect(FxGold.copy(alpha = 0.12f), Offset(tx * k, ty * k), Size(tw * k, th * k), CornerRadius(17f * k))
    drawRoundRect(
        FxGold.copy(alpha = 0.34f), Offset(tx * k, ty * k), Size(tw * k, th * k), CornerRadius(17f * k),
        style = Stroke(width = 1f * k),
    )
    drawCircle(Color(0xFFF5F0E6).copy(alpha = 0.9f), 6f * k, Offset((tx + 18f) * k, (ty + 17f) * k))
    val tri2 = Path().apply {
        moveTo((tx + 19f) * k, (ty + 14f) * k); lineTo((tx + 25f) * k, (ty + 14f) * k); lineTo((tx + 22f) * k, (ty + 20f) * k); close()
    }
    drawPath(tri2, Color(0xFF0A0D14))
    drawRoundRect(FxInk.copy(alpha = 0.14f), Offset((tx + 58f) * k, (ty + 15.5f) * k), Size(88f * k, 3f * k), CornerRadius(2f * k))
    drawRoundRect(
        FxGold.copy(alpha = 0.85f), Offset((tx + 58f) * k, (ty + 15.5f) * k),
        Size(maxOf(3f, 88f * board.progress) * k, 3f * k), CornerRadius(2f * k),
    )
}

private fun DrawScope.drawXinxiangBack(board: FxBoard, k: Float) {
    fxCross(300f, 62f, 42f, 0f, FxInk.copy(alpha = 0.10f), 1.2f, k)
    fxCross(44f, 420f, 22f, 45f, FxInk.copy(alpha = 0.10f), 1.2f, k)
    drawCircle(
        FxInk.copy(alpha = 0.08f), 128f * k, Offset(-36f * k, 330f * k),
        style = Stroke(width = 1f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f * k, 6f * k))),
    )
    if (board.net.size > 1) {
        val path = Path()
        board.net.forEachIndexed { i, p ->
            if (i == 0) path.moveTo(p.first * k, p.second * k) else path.lineTo(p.first * k, p.second * k)
        }
        drawPath(path, Color(0x38F2C777), style = Stroke(width = 1f * k))
        val dash = PathEffect.dashPathEffect(floatArrayOf(2f * k, 5f * k))
        board.netLinks.forEach { (ia, ib) ->
            val a = board.net.getOrNull(ia); val b = board.net.getOrNull(ib)
            if (a != null && b != null) {
                drawLine(
                    Color(0x42F2C777), Offset(a.first * k, a.second * k), Offset(b.first * k, b.second * k),
                    strokeWidth = 1f * k, pathEffect = dash,
                )
            }
        }
        board.net.forEach { p ->
            drawCircle(Color(0x8CF2C777), 2.2f * k, Offset(p.first * k, p.second * k))
        }
    }
}

private fun DrawScope.drawYunjieBack(board: FxBoard, k: Float) {
    fxCross(300f, 62f, 42f, 0f, FxInk.copy(alpha = 0.10f), 1.2f, k)
    fxCross(44f, 420f, 22f, 45f, FxInk.copy(alpha = 0.09f), 1.2f, k)
    drawCircle(
        FxInk.copy(alpha = 0.07f), 128f * k, Offset(-36f * k, 330f * k),
        style = Stroke(width = 1f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f * k, 6f * k))),
    )
}

private fun DrawScope.drawCappellaBack(board: FxBoard, time: Float, k: Float) {
    // 大号淡色十字与三角
    fxCross(58f, 120f, 58f, 18f, FxInk.copy(alpha = 0.035f), 14f, k)
    fxCross(306f, 164f, 46f, 42f, FxInk.copy(alpha = 0.045f), 12f, k)
    fxCross(292f, 380f, 64f, 28f, FxInk.copy(alpha = 0.05f), 15f, k)
    val tri = Path().apply {
        moveTo(30f * k, 300f * k); lineTo(120f * k, 240f * k); lineTo(78f * k, 344f * k); close()
    }
    drawPath(tri, FxInk.copy(alpha = 0.03f))

    board.bubbles.forEach { b ->
        val tl = Offset(b.x * k, b.y * k)
        val sz = Size(b.w * k, b.h * k)
        val cr = CornerRadius(18f * k)
        if (b.phase == 1) {
            val brush = Brush.linearGradient(
                listOf(Color(0xFF8FD8FF), Color(0xFF49B6F2)),
                start = tl, end = Offset((b.x + b.w) * k, (b.y + b.h) * k),
            )
            drawRoundRect(brush = brush, topLeft = tl, size = sz, cornerRadius = cr)
            // 小尾巴
            val tail = Path().apply {
                moveTo((b.x + b.w - 12f) * k, (b.y + b.h - 2f) * k)
                lineTo((b.x + b.w + 2f) * k, (b.y + b.h + 6f) * k)
                lineTo((b.x + b.w - 24f) * k, (b.y + b.h - 1f) * k)
                close()
            }
            drawPath(tail, Color(0xFF49B6F2))
        } else {
            drawRoundRect(
                FxInk.copy(alpha = if (b.phase == 0) 0.15f else 0.10f), tl, sz, cr,
            )
            drawRoundRect(
                FxInk.copy(alpha = 0.08f), tl, sz, cr, style = Stroke(width = 1f * k),
            )
        }
        // 头像
        val ax = (if (b.side == "left") b.x - 26f else b.x + b.w + 26f) * k
        val ay = (b.y + b.h / 2f) * k
        val r = 16f * k
        val ag = Brush.radialGradient(
            listOf(
                if (b.phase == 1) Color(0xFFF0C48A) else Color(0xFFC9B79A),
                if (b.phase == 1) Color(0xFF8A5A34) else Color(0xFF6B5A45),
            ),
            center = Offset(ax - 5f * k, ay - 6f * k), radius = r,
        )
        drawCircle(ag, r, Offset(ax, ay))
        drawCircle(Color.White.copy(alpha = 0.2f), r, Offset(ax, ay), style = Stroke(width = 1f * k))
    }
}

private fun DrawScope.drawTiltBack(board: FxBoard, time: Float, k: Float) {
    // 顶部三条蒸汽曲线
    for (i in 0 until 3) {
        val bx = 138f + i * 46f
        val p = Path()
        for (step in 0..17) {
            val yy = step * 2f
            val xx = bx + sin((yy + time / 80f + i * 60f) / 32f) * 4f
            if (step == 0) p.moveTo(xx * k, (216f + yy) * k) else p.lineTo(xx * k, (216f + yy) * k)
        }
        drawPath(p, FxInk.copy(alpha = 0.16f), style = Stroke(width = 1.2f * k))
    }
    // 左下对话气泡涂鸦
    drawRoundRect(
        FxInk.copy(alpha = 0.13f), Offset(28f * k, 402f * k), Size(62f * k, 46f * k),
        CornerRadius(16f * k), style = Stroke(width = 1.1f * k),
    )
    val tail = Path().apply {
        moveTo(42f * k, 446f * k); lineTo(36f * k, 458f * k); lineTo(54f * k, 447f * k)
    }
    drawPath(tail, FxInk.copy(alpha = 0.13f), style = Stroke(width = 1.1f * k))
    drawLine(FxInk.copy(alpha = 0.13f), Offset(40f * k, 420f * k), Offset(56f * k, 420f * k), 1.1f * k)
    drawLine(FxInk.copy(alpha = 0.13f), Offset(40f * k, 430f * k), Offset(50f * k, 430f * k), 1.1f * k)
    // 右上叉
    fxCross(324f, 96f, 14f, 45f, FxInk.copy(alpha = 0.14f), 3.2f, k)
    // 右下星
    val star = Path()
    for (i in 0 until 10) {
        val a = -Math.PI / 2 + i * Math.PI / 5
        val rr = if (i % 2 == 0) 14f else 6f
        val px = (332f + cos(a).toFloat() * rr) * k
        val py = (428f + sin(a).toFloat() * rr) * k
        if (i == 0) star.moveTo(px, py) else star.lineTo(px, py)
    }
    star.close()
    drawPath(star, FxInk.copy(alpha = 0.13f), style = Stroke(width = 1.1f * k))
    // 底部三角
    val tri = Path().apply {
        moveTo(246f * k, 472f * k); lineTo(318f * k, 472f * k); lineTo(296f * k, 418f * k); close()
    }
    drawPath(tri, FxInk.copy(alpha = 0.035f))
}

private fun DrawScope.drawDioramaBack(board: FxBoard, time: Float, k: Float) {
    data class Obj(val x: Float, val y: Float, val w: Float, val h: Float, val rot: Float)
    val objs = listOf(
        Obj(54f, 112f, 46f, 78f, -7f),
        Obj(244f, 120f, 54f, 88f, 8f),
        Obj(288f, 312f, 58f, 96f, 7f),
        Obj(120f, 388f, 32f, 54f, -5f),
        Obj(28f, 292f, 36f, 62f, 4f),
        Obj(356f, 212f, 30f, 48f, -10f),
    )
    objs.forEachIndexed { oi, o ->
        val drift = sin(time / 2600f + oi * 1.7f) * 4f
        val cols = maxOf(6, (o.w / 3.4f).toInt())
        val rows = maxOf(8, (o.h / 3.4f).toInt())
        val rad = Math.toRadians(o.rot.toDouble())
        val cosR = cos(rad).toFloat(); val sinR = sin(rad).toFloat()
        val cxo = o.x * k; val cyo = (o.y + drift) * k
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val lx = (c * 3.4f - o.w / 2f) * k
                val ly = (r * 3.4f - o.h / 2f) * k
                val px = cxo + lx * cosR - ly * sinR
                val py = cyo + lx * sinR + ly * cosR
                val edge = minOf(c, cols - 1 - c) / (cols * 0.5f)
                val a = 0.1f + 0.36f * edge + 0.12f * (1f - r.toFloat() / rows)
                drawCircle(Color(0xFFCDE1FA).copy(alpha = a.coerceIn(0f, 1f)), 0.9f * k, Offset(px, py))
            }
        }
        // 发光体
        val orbX = cxo + (o.w * 0.18f - o.w / 2f) * k * cosR - (o.h * 0.34f - o.h / 2f) * k * sinR
        val orbY = cyo + (o.w * 0.18f - o.w / 2f) * k * sinR + (o.h * 0.34f - o.h / 2f) * k * cosR
        fxSoftOrb(orbX / k, orbY / k, o.w * 0.62f, Color(0x99FFEFFF), k)
    }
    // 小钥匙
    val kw = Offset(196f * k, (214f + sin(time / 2200f) * 3f) * k)
    drawCircle(Color(0xFFF0F8FF).copy(alpha = 0.85f), 4.5f * k, kw, style = Stroke(width = 2f * k))
    drawLine(Color(0xFFF0F8FF).copy(alpha = 0.85f), Offset(kw.x + 5f * k, kw.y), Offset(kw.x + 24f * k, kw.y), 2f * k)
    drawLine(Color(0xFFF0F8FF).copy(alpha = 0.85f), Offset(kw.x + 20f * k, kw.y), Offset(kw.x + 20f * k, kw.y + 5f * k), 2f * k)
    drawLine(Color(0xFFF0F8FF).copy(alpha = 0.85f), Offset(kw.x + 15f * k, kw.y), Offset(kw.x + 15f * k, kw.y + 4f * k), 2f * k)
    // 星点
    for (i in 0 until 22) {
        val x = ((i * 97 + 31) % 372).toFloat()
        val y = ((i * 53 + 17) % 520).toFloat()
        val tw = 0.25f + 0.45f * (0.5f + 0.5f * sin(time / 1400f + i))
        drawCircle(Color(0xFFD7E8FF).copy(alpha = (tw * 0.5f).coerceIn(0f, 1f)), (0.8f + (i % 3) * 0.3f) * k, Offset(x * k, y * k))
    }
}

private fun DrawScope.drawPendoloBack(board: FxBoard, time: Float, k: Float) {
    // 星空
    for (i in 0 until 44) {
        val x = ((i * 83 + 11) % 372).toFloat()
        val y = ((i * 47 + 29) % 520).toFloat()
        val tw = 0.2f + 0.5f * (0.5f + 0.5f * sin(time / 1700f + i * 1.3f))
        drawCircle(Color(0xFFD2E1F5).copy(alpha = tw.coerceIn(0f, 1f)), (0.6f + (i % 4) * 0.25f) * k, Offset(x * k, y * k))
    }
    val cx = 96f; val cy = 180f; val R = 126f
    val c = Offset(cx * k, cy * k)
    val rK = R * k
    // 外圈与刻度
    drawCircle(Color(0xFFB4CDE6).copy(alpha = 0.12f), (R + 14f) * k, c, style = Stroke(width = 1f * k))
    for (i in 0 until 60) {
        val a = i * Math.PI * 2 / 60
        val r0 = (R + 10f) * k
        val r1 = (R + if (i % 5 == 0) 20f else 15f) * k
        drawLine(
            Color(0xFFB4CDE6).copy(alpha = 0.18f),
            Offset(c.x + cos(a).toFloat() * r0, c.y + sin(a).toFloat() * r0),
            Offset(c.x + cos(a).toFloat() * r1, c.y + sin(a).toFloat() * r1),
            1f * k,
        )
    }
    // 外齿（缓慢旋转）
    rotate(degrees = time / 66f, pivot = c) {
        val gear = Path()
        val steps = 80
        for (i in 0 until steps) {
            val a = i * Math.PI * 2 / steps
            val rr = (R + if (i % 2 == 0) 4f else 0f) * k
            val px = c.x + cos(a).toFloat() * rr
            val py = c.y + sin(a).toFloat() * rr
            if (i == 0) gear.moveTo(px, py) else gear.lineTo(px, py)
        }
        gear.close()
        drawPath(gear, Color(0xFF96B4D2).copy(alpha = 0.10f))
        drawPath(gear, Color(0xFFBED7F0).copy(alpha = 0.34f), style = Stroke(width = 1.4f * k))
    }
    // 盘面
    drawCircle(
        brush = Brush.radialGradient(
            listOf(Color(0xFF7089A4), Color(0xFF3D5672), Color(0xFF17283C), Color(0xFF0A1320)),
            center = Offset((cx - 30f) * k, (cy - 40f) * k), radius = R * k * 1.25f,
        ),
        radius = rK, center = c,
    )
    // 海面纹理
    for (row in 0 until 3) {
        val p = Path()
        var first = true
        var x = -R
        while (x <= R) {
            val yy = 38f + row * 22f + sin((x + time / 30f) * 0.045f + row) * 5f
            val px = c.x + x * k
            val py = c.y + yy * k
            if (first) { p.moveTo(px, py); first = false } else p.lineTo(px, py)
            x += 6f
        }
        drawPath(p, Color(0xFFA8C7CF).copy(alpha = 0.2f), style = Stroke(width = 1f * k))
    }
    // 经纬线
    for (i in 0 until 8) {
        val a = i * Math.PI / 8
        drawLine(
            Color(0xFFD2E6FA).copy(alpha = 0.10f),
            Offset(c.x + cos(a).toFloat() * rK, c.y + sin(a).toFloat() * rK),
            Offset(c.x - cos(a).toFloat() * rK, c.y - sin(a).toFloat() * rK),
            1f * k,
        )
    }
    // 大齿轮
    val bigC = Offset((cx + 18f) * k, (cy - 18f) * k)
    rotate(degrees = time / 140f, pivot = bigC) {
        val g = Path()
        val steps = 36
        for (i in 0 until steps) {
            val a = i * Math.PI * 2 / steps
            val rr = (if (i % 2 == 0) 62f else 53.3f) * k
            val px = bigC.x + cos(a).toFloat() * rr
            val py = bigC.y + sin(a).toFloat() * rr
            if (i == 0) g.moveTo(px, py) else g.lineTo(px, py)
        }
        g.close()
        drawPath(g, Color(0xFF14263A).copy(alpha = 0.72f))
        drawPath(g, Color(0xFFC8DEF6).copy(alpha = 0.55f), style = Stroke(width = 1.6f * k))
        drawCircle(Color(0xFFC8DEF6).copy(alpha = 0.4f), 40f * k, bigC, style = Stroke(width = 1.2f * k))
        drawCircle(Color(0xFFB4D2F0).copy(alpha = 0.85f), 12f * k, bigC)
        for (i in 0 until 6) {
            val a = i * Math.PI / 3
            drawLine(
                Color(0xFFC8DEF6).copy(alpha = 0.34f),
                Offset(bigC.x + cos(a).toFloat() * 14f * k, bigC.y + sin(a).toFloat() * 14f * k),
                Offset(bigC.x + cos(a).toFloat() * 38f * k, bigC.y + sin(a).toFloat() * 38f * k),
                2f * k,
            )
        }
    }
    // 小齿轮反向
    val smC = Offset((cx + 68f) * k, (cy + 42f) * k)
    rotate(degrees = -time / 160f, pivot = smC) {
        val g = Path()
        val steps = 24
        for (i in 0 until steps) {
            val a = i * Math.PI * 2 / steps
            val rr = (if (i % 2 == 0) 28f else 23.5f) * k
            val px = smC.x + cos(a).toFloat() * rr
            val py = smC.y + sin(a).toFloat() * rr
            if (i == 0) g.moveTo(px, py) else g.lineTo(px, py)
        }
        g.close()
        drawPath(g, Color(0xFF102032).copy(alpha = 0.8f))
        drawPath(g, Color(0xFFBED8F5).copy(alpha = 0.5f), style = Stroke(width = 1.2f * k))
        drawCircle(Color(0xFFBED8F5).copy(alpha = 0.8f), 6f * k, smC)
    }
    // 进度弧
    drawArc(
        color = FxGold.copy(alpha = 0.7f),
        startAngle = -90f,
        sweepAngle = 360f * board.progress.coerceIn(0f, 1f),
        useCenter = false,
        topLeft = Offset((cx - R - 8f) * k, (cy - R - 8f) * k),
        size = Size((R + 8f) * 2f * k, (R + 8f) * 2f * k),
        style = Stroke(width = 2f * k, cap = androidx.compose.ui.graphics.StrokeCap.Round),
    )
    drawCircle(Color(0xFFE6F0FF).copy(alpha = 0.9f), 5f * k, c)
}

private fun DrawScope.fxPlus(c: Offset, s: Float, color: Color, stroke: Float, rot45: Boolean) {
    if (rot45) {
        val d = s * 0.7071f / 2f
        drawLine(color, Offset(c.x - d, c.y - d), Offset(c.x + d, c.y + d), strokeWidth = stroke)
        drawLine(color, Offset(c.x - d, c.y + d), Offset(c.x + d, c.y - d), strokeWidth = stroke)
    } else {
        drawLine(color, Offset(c.x - s / 2f, c.y), Offset(c.x + s / 2f, c.y), strokeWidth = stroke)
        drawLine(color, Offset(c.x, c.y - s / 2f), Offset(c.x, c.y + s / 2f), strokeWidth = stroke)
    }
}

/* ---------------------------------------------------------------- 底部玻璃面板 */

@Composable
private fun FxDock(
    playing: Boolean,
    fav: Boolean,
    posMs: Long,
    durMs: Long,
    onDrag: (Float?) -> Unit,
    onSeek: (Long) -> Unit,
    onToggle: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onFav: () -> Unit,
    onQueue: () -> Unit,
) {
    var localFrac by remember { mutableStateOf<Float?>(null) }
    val frac = (localFrac ?: (posMs.toFloat() / durMs.coerceAtLeast(1L).toFloat())).coerceIn(0f, 1f)
    val dragMs = if (localFrac != null) (localFrac!! * durMs).toLong() else posMs

    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp)
            .clip(RoundedCornerShape(30.dp))
            .background(Brush.verticalGradient(listOf(Color(0x17F5F0E6), Color(0x09F5F0E6))))
            .border(1.dp, Color(0x22F5F0E6), RoundedCornerShape(30.dp))
            .padding(start = 16.dp, end = 16.dp, top = 13.dp, bottom = 11.dp),
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(22.dp)
                .pointerInput(durMs) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        var f = (down.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        localFrac = f
                        onDrag(f)
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            f = (ch.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            localFrac = f
                            onDrag(f)
                            ch.consume()
                        }
                        localFrac = null
                        onDrag(null)
                        onSeek((f * durMs).toLong())
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            val w = maxWidth
            Box(
                Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(3.dp))
                    .background(Color(0x26F5F0E6)),
            )
            if (frac > 0.001f) {
                Box(
                    Modifier.fillMaxWidth(frac.coerceIn(0.001f, 1f)).height(3.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFF8A6A34), FxGold, Color(0xFFFFE4AD)))),
                )
            }
            Box(
                Modifier
                    .offset(x = (w * frac - 4.5.dp).coerceAtLeast(0.dp))
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFFFF7E6)),
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                fmtFxTime(dragMs),
                color = FxInk.copy(alpha = 0.46f),
                fontSize = 9.5.sp,
                letterSpacing = 0.5.sp,
            )
            Text(
                fmtFxTime(durMs),
                color = FxInk.copy(alpha = 0.46f),
                fontSize = 9.5.sp,
                letterSpacing = 0.5.sp,
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FxIconButton(
                icon = if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                tint = if (fav) FxGold else FxInk.copy(alpha = 0.55f),
                boxDp = 34, iconDp = 20, onClick = onFav,
            )
            FxIconButton(Icons.Rounded.SkipPrevious, FxInk, 38, 25, onPrev)
            Box(
                Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(0xFFFFFAF0), Color(0xFFEFE3CE))))
                    .clickable(onClick = onToggle),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playing) "暂停" else "播放",
                    tint = Color(0xFF0A0D14),
                    modifier = Modifier.size(23.dp),
                )
            }
            FxIconButton(Icons.Rounded.SkipNext, FxInk, 38, 25, onNext)
            FxIconButton(Icons.Rounded.QueueMusic, FxInk.copy(alpha = 0.55f), 34, 20, onQueue)
        }
    }
}

@Composable
private fun FxIconButton(
    icon: ImageVector,
    tint: Color,
    boxDp: Int,
    iconDp: Int,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(boxDp.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconDp.dp))
    }
}
