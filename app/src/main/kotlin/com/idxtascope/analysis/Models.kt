package com.idxtascope.analysis

data class Candle(
    val time: Long, // epoch seconds
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Long,
)

data class Pivot(val index: Int, val price: Double, val isHigh: Boolean)

enum class Bias { BULLISH, BEARISH, NEUTRAL }

enum class Signal(val label: String) {
    STRONG_BUY("Strong Buy"), BUY("Buy"), HOLD("Hold"), SELL("Sell"), STRONG_SELL("Strong Sell")
}

/** A line in (bar index, price) space. */
data class Line(val x1: Int, val y1: Double, val x2: Int, val y2: Double) {
    fun yAt(x: Int): Double = if (x2 == x1) y1 else y1 + (y2 - y1) * (x - x1) / (x2 - x1).toDouble()
}

data class Level(val price: Double, val isSupport: Boolean, val touches: Int)

data class Trendline(val line: Line, val isUp: Boolean, val broken: Boolean, val note: String)

data class PatternResult(
    val name: String,
    val bias: Bias,
    val confirmed: Boolean,
    /** Signed contribution to the score (positive = bullish). */
    val weight: Int,
    val description: String,
    val endIdx: Int,
    val target: Double?,
    val lines: List<Line>,
)

data class Analysis(
    val trend: Bias,
    val trendNote: String,
    val levels: List<Level>,
    val trendlines: List<Trendline>,
    val patterns: List<PatternResult>,
    val ma50: List<Double?>,
    val ma200: List<Double?>,
    val volumeNote: String,
    val score: Int,
    val signal: Signal,
    val reasons: List<String>,
    val stopLoss: Double?,
    val target: Double?,
    /** Fundamental tilt already included in [score] (0 when no fundamentals). */
    val fundScore: Int = 0,
    val fundNotes: List<String> = emptyList(),
) {
    companion object {
        fun insufficient(n: Int) = Analysis(
            Bias.NEUTRAL, "Not enough history.", emptyList(), emptyList(), emptyList(),
            emptyList(), emptyList(), "", 0, Signal.HOLD,
            listOf("Only $n daily bars available; at least 60 are needed for a reliable read."), null, null,
        )
    }
}
