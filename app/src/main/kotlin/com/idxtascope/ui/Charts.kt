package com.idxtascope.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.idxtascope.analysis.Analysis
import com.idxtascope.analysis.Candle
import com.idxtascope.analysis.Line
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max

private val dateFmt = SimpleDateFormat("dd MMM yy", Locale.forLanguageTag("id-ID")).apply {
    timeZone = TimeZone.getTimeZone("Asia/Jakarta")
}

@Composable
fun Sparkline(values: List<Double>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val mn = values.min()
        val rng = (values.max() - mn).takeIf { it > 0 } ?: 1.0
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            val y = size.height * (1 - (v - mn) / rng).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 2.dp.toPx()))
    }
}

/**
 * Candlestick + volume chart. Analysis overlays use absolute bar indices into [all];
 * only the last [bars] candles are drawn. Drag horizontally to inspect a bar.
 */
@OptIn(ExperimentalTextApi::class)
@Composable
fun CandleChart(
    all: List<Candle>,
    bars: Int,
    analysis: Analysis,
    showPatterns: Boolean,
    showLevels: Boolean,
    showMa: Boolean,
    modifier: Modifier = Modifier,
) {
    val start = max(0, all.size - bars)
    val n = all.size - start
    val tm = rememberTextMeasurer()
    var sel by remember(all, bars) { mutableStateOf<Int?>(null) }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val grid = onSurface.copy(alpha = 0.12f)
    val label = TextStyle(fontSize = 10.sp, color = onSurface.copy(alpha = 0.7f))
    val rightPad = 52.dp
    val dash = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))

    Canvas(
        modifier
            .clipToBounds()
            .pointerInput(all, bars) {
                if (n < 2) return@pointerInput
                val w = size.width - rightPad.toPx()
                fun idx(x: Float) = ((x / w) * n).toInt().coerceIn(0, n - 1) + start
                detectHorizontalDragGestures(
                    onDragStart = { sel = idx(it.x) },
                    onDragEnd = { },
                    onHorizontalDrag = { change, _ -> sel = idx(change.position.x) },
                )
            }
            .pointerInput(all, bars) { detectTapGestures(onTap = { sel = null }) },
    ) {
        if (n < 2) return@Canvas
        val w = size.width - rightPad.toPx()
        val priceH = size.height * 0.76f
        val volTop = size.height * 0.80f
        val volH = size.height - volTop
        val vis = all.subList(start, all.size)
        val hi = vis.maxOf { it.high }
        val lo = vis.minOf { it.low }
        val pad = (hi - lo) * 0.05
        val top = hi + pad
        val bot = lo - pad
        val step = w / vis.size
        fun y(p: Double) = ((top - p) / (top - bot) * priceH).toFloat()
        fun x(i: Int) = (i - start + 0.5f) * step

        // grid + price labels
        for (k in 0..4) {
            val p = bot + (top - bot) * k / 4
            val yy = y(p)
            drawLine(grid, Offset(0f, yy), Offset(w, yy), 1f)
            drawText(tm, rupiah(p), Offset(w + 4.dp.toPx(), yy - 6.dp.toPx()), label)
        }

        // volume
        val maxVol = vis.maxOf { it.volume }.coerceAtLeast(1L)
        val bw = (step * 0.65f).coerceAtLeast(1f)
        vis.forEachIndexed { k, c ->
            val col = if (c.close >= c.open) UpColor else DownColor
            val h = volH * c.volume / maxVol
            drawRect(col.copy(alpha = 0.45f), Offset(x(start + k) - bw / 2, size.height - h), Size(bw, h))
        }

        // S/R levels
        if (showLevels) analysis.levels.forEach { l ->
            if (l.price in bot..top) {
                val col = if (l.isSupport) UpColor else DownColor
                drawLine(col.copy(alpha = 0.65f), Offset(0f, y(l.price)), Offset(w, y(l.price)), 1.2.dp.toPx(), pathEffect = dash)
            }
        }

        // moving averages
        if (showMa) {
            fun ma(values: List<Double?>, color: Color) {
                val path = Path()
                var started = false
                for (i in start until all.size) {
                    val v = values.getOrNull(i)
                    if (v == null) { started = false; continue }
                    if (!started) { path.moveTo(x(i), y(v)); started = true } else path.lineTo(x(i), y(v))
                }
                drawPath(path, color, style = Stroke(1.5.dp.toPx()))
            }
            ma(analysis.ma50, Color(0xFFF59E0B))
            ma(analysis.ma200, Color(0xFF8B5CF6))
        }

        // candles
        vis.forEachIndexed { k, c ->
            val i = start + k
            val col = if (c.close >= c.open) UpColor else DownColor
            drawLine(col, Offset(x(i), y(c.high)), Offset(x(i), y(c.low)), 1.dp.toPx())
            val t = y(max(c.open, c.close))
            val b = y(minOf(c.open, c.close))
            drawRect(col, Offset(x(i) - bw / 2, t), Size(bw, (b - t).coerceAtLeast(1.dp.toPx())))
        }

        // trendlines + pattern lines
        fun ln(l: Line, color: Color, dashed: Boolean) = drawLine(
            color, Offset(x(l.x1), y(l.y1)), Offset(x(l.x2), y(l.y2)), 1.6.dp.toPx(),
            pathEffect = if (dashed) dash else null,
        )
        if (showPatterns) {
            analysis.trendlines.forEach { ln(it.line, Color(0xFF3B82F6), false) }
            analysis.patterns.forEach { p -> p.lines.forEach { ln(it, Color(0xFFEAB308), true) } }
        }

        // crosshair
        sel?.let { i ->
            if (i in start until all.size) {
                val c = all[i]
                drawLine(onSurface.copy(alpha = 0.4f), Offset(x(i), 0f), Offset(x(i), size.height), 1f)
                val txt = "${dateFmt.format(Date(c.time * 1000))}  O ${rupiah(c.open)}  H ${rupiah(c.high)}  " +
                    "L ${rupiah(c.low)}  C ${rupiah(c.close)}  V ${compactVol(c.volume)}"
                drawText(tm, txt, Offset(4.dp.toPx(), 2.dp.toPx()), label.copy(fontWeight = FontWeight.Bold))
            }
        }
    }
}

private fun compactVol(v: Long): String = when {
    v >= 1_000_000_000 -> String.format(Locale.US, "%.1fB", v / 1e9)
    v >= 1_000_000 -> String.format(Locale.US, "%.1fM", v / 1e6)
    v >= 1_000 -> String.format(Locale.US, "%.0fK", v / 1e3)
    else -> v.toString()
}
