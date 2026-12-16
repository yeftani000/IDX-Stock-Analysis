package com.idxtascope.analysis

import kotlin.math.max
import kotlin.math.min

/** Piecewise-linear daily bars from (barIndex, close) control points. */
object Synthetic {
    fun build(points: List<Pair<Int, Double>>, volumeAt: (Int) -> Long = { 1000L }): List<Candle> {
        val n = points.last().first + 1
        val closes = DoubleArray(n)
        for (k in 0 until points.size - 1) {
            val (x1, y1) = points[k]
            val (x2, y2) = points[k + 1]
            for (x in x1..x2) closes[x] = y1 + (y2 - y1) * (x - x1) / (x2 - x1).toDouble()
        }
        return (0 until n).map { i ->
            val c = closes[i]
            val o = if (i == 0) c else closes[i - 1]
            Candle(86_400L * i, o, max(o, c) * 1.004, min(o, c) * 0.996, c, volumeAt(i))
        }
    }

    val doubleBottom = build(
        listOf(0 to 110.0, 30 to 80.0, 55 to 95.0, 85 to 80.5, 120 to 100.0),
    ) { if (it >= 105) 3000L else 1000L }

    val headShouldersTop = build(
        listOf(0 to 80.0, 20 to 100.0, 35 to 90.0, 55 to 112.0, 72 to 91.0, 90 to 101.0, 110 to 86.0),
    )

    val ascendingTriangle = build(
        listOf(0 to 80.0, 20 to 100.0, 32 to 90.0, 45 to 100.0, 57 to 93.0, 70 to 100.0, 82 to 96.0, 92 to 100.0, 100 to 98.0),
    )
}
