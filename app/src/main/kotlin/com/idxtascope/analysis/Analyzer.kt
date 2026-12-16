package com.idxtascope.analysis

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Rule-based reading of daily bars using concepts from Edwards & Magee,
 * "Technical Analysis of Stock Trends":
 *  - Dow-style trend from successive swing highs/lows
 *  - Support / resistance from clustered reversal points
 *  - Basic trendlines with the 3% closing-penetration filter
 *  - Reversal patterns: Head & Shoulders (top/bottom), Double Top/Bottom
 *  - Consolidation patterns: Ascending / Descending / Symmetrical Triangle, Rectangle
 *  - Gaps: breakaway / runaway / common (open gaps only)
 *  - Volume confirmation (volume should expand with the trend and on breakouts)
 *  - 50/200-day averages as a supplementary trend filter
 *
 * Thresholds are practical approximations meant to be tuned, not the book's exact figures.
 */
/** Tunable thresholds. Defaults are the hand-picked starting point; see tools/Backtest.kt for sweeps. */
data class Params(
    val pivotWindow: Int = 4,          // bars each side for a swing point
    val minSwing: Double = 0.04,       // smallest swing kept by the zig-zag filter
    val trendlineBreak: Double = 0.03, // E&M's 3% closing-penetration rule
    val patternBreak: Double = 0.02,   // decisive close beyond a pattern boundary
    val levelTol: Double = 0.015,      // clustering tolerance for support/resistance
    val shoulderTol: Double = 0.08,    // max left/right shoulder mismatch
    val doubleTol: Double = 0.03,      // max mismatch between the two tops/bottoms
    val doubleDip: Double = 0.08,      // min dip/rally between double tops/bottoms
)

object Analyzer {
    /** Global config; tests and the backtest sweep change this, the app keeps the defaults. */
    @Volatile var params = Params()
    private const val LOOKBACK = 250

    private val idr = Locale.forLanguageTag("id-ID")
    private fun fmt(v: Double) = String.format(idr, "%,.0f", v)
    private fun pct(v: Double) = String.format(Locale.US, "%.0f%%", v * 100)

    fun analyze(all: List<Candle>): Analysis {
        if (all.size < 60) return Analysis.insufficient(all.size)
        val lastIdx = all.lastIndex
        val price = all[lastIdx].close
        val closes = all.map { it.close }
        val ma50 = sma(closes, 50)
        val ma200 = sma(closes, 200)
        val base = max(0, all.size - LOOKBACK)
        val pivots = findPivots(all).filter { it.index >= base }

        val (trend, trendNote) = dowTrend(pivots)
        val levels = levels(pivots, price)
        val trendlines = trendlines(pivots, lastIdx, price)
        val consolidation = consolidation(all, pivots, trend)
        // Flat tops/bottoms are part of a triangle/rectangle, so don't also report them as unconfirmed doubles.
        val doubles = doubleTopsBottoms(all, pivots)
            .filter { it.confirmed || consolidation.none { c -> !c.confirmed } }
        val patterns = (headAndShoulders(all, pivots) + doubles + consolidation + gaps(all, trend))
            .sortedByDescending { it.endIdx }
            .distinctBy { it.name }
            .take(6)
        val (volScore, volNote) = volumeBalance(all)

        var score = 0
        val reasons = mutableListOf<String>()

        when (trend) {
            Bias.BULLISH -> score += 2
            Bias.BEARISH -> score -= 2
            Bias.NEUTRAL -> {}
        }
        reasons += trendNote

        val m50 = ma50[lastIdx]
        val m200 = ma200[lastIdx]
        if (m200 != null) {
            if (price > m200) { score += 1; reasons += "Price is above the 200-day average (long-term strength)." }
            else { score -= 1; reasons += "Price is below the 200-day average (long-term weakness)." }
        }
        if (m50 != null && m200 != null) {
            if (m50 > m200) { score += 1; reasons += "50-day average is above the 200-day average." }
            else { score -= 1; reasons += "50-day average is below the 200-day average." }
        }

        for (t in trendlines) {
            val v = t.line.yAt(lastIdx)
            val near = abs(price - v) / v < 0.04
            when {
                t.isUp && t.broken -> { score -= 2; reasons += "Up-trendline broken by more than 3% on a close: bearish." }
                t.isUp && near -> { score += 1; reasons += "Price is holding the up-trendline (~${fmt(v)})." }
                !t.isUp && t.broken -> { score += 2; reasons += "Down-trendline broken by more than 3% on a close: bullish." }
                !t.isUp && near -> { score -= 1; reasons += "Price is pressing a down-trendline (~${fmt(v)}) that has not been broken." }
            }
        }

        score += patterns.sumOf { it.weight }.coerceIn(-5, 5)
        patterns.forEach { reasons += "${it.name}: ${it.description}" }

        score += volScore
        if (volNote.isNotEmpty()) reasons += volNote

        val sup = levels.filter { it.isSupport }.maxByOrNull { it.price }
        val res = levels.filter { !it.isSupport }.minByOrNull { it.price }
        if (sup != null && (price - sup.price) / sup.price < 0.03) {
            score += 1; reasons += "Trading within 3% of support near ${fmt(sup.price)} (${sup.touches} touches)."
        }
        if (res != null && (res.price - price) / price < 0.03) {
            score -= 1; reasons += "Trading within 3% of resistance near ${fmt(res.price)} (${res.touches} touches)."
        }

        val signal = signalFor(score)

        var stop: Double? = null
        var target: Double? = null
        if (score > 0) {
            stop = sup?.price?.times(0.99)
            target = patterns.filter { it.weight > 0 && it.target != null && it.target > price }
                .maxByOrNull { it.weight }?.target ?: res?.price
        } else if (score < 0) {
            stop = res?.price?.times(1.01)
            target = patterns.filter { it.weight < 0 && it.target != null && it.target < price }
                .minByOrNull { it.weight }?.target ?: sup?.price
        }

        return Analysis(trend, trendNote, levels, trendlines, patterns, ma50, ma200, volNote, score, signal, reasons, stop, target)
    }

    fun signalFor(score: Int) = when {
        score >= 6 -> Signal.STRONG_BUY
        score >= 3 -> Signal.BUY
        score <= -6 -> Signal.STRONG_SELL
        score <= -3 -> Signal.SELL
        else -> Signal.HOLD
    }

    /** Blends a capped fundamental tilt (max +/-2) into the technical score. Idempotent. */
    fun withFundamentals(a: Analysis, f: Fundamentals?): Analysis {
        val technical = a.score - a.fundScore
        if (f == null) return a.copy(score = technical, signal = signalFor(technical), fundScore = 0, fundNotes = emptyList())
        val (raw, notes) = FundamentalScorer.score(f)
        val tilt = raw.coerceIn(-2, 2)
        val total = technical + tilt
        return a.copy(score = total, signal = signalFor(total), fundScore = tilt, fundNotes = notes)
    }

    // ---------- building blocks ----------

    fun sma(v: List<Double>, n: Int): List<Double?> {
        val out = ArrayList<Double?>(v.size)
        var sum = 0.0
        for (i in v.indices) {
            sum += v[i]
            if (i >= n) sum -= v[i - n]
            out += if (i >= n - 1) sum / n else null
        }
        return out
    }

    /** Swing highs/lows ([w] bars each side), then a zig-zag filter that drops swings smaller than [minSwing]. */
    fun findPivots(c: List<Candle>, w: Int = params.pivotWindow, minSwing: Double = params.minSwing): List<Pivot> {
        val raw = mutableListOf<Pivot>()
        for (i in w until c.size - w) {
            var isH = true
            var isL = true
            for (j in i - w..i + w) {
                if (j == i) continue
                if (if (j < i) c[j].high >= c[i].high else c[j].high > c[i].high) isH = false
                if (if (j < i) c[j].low <= c[i].low else c[j].low < c[i].low) isL = false
            }
            if (isH) raw += Pivot(i, c[i].high, true)
            if (isL) raw += Pivot(i, c[i].low, false)
        }
        val out = mutableListOf<Pivot>()
        for (p in raw.sortedBy { it.index }) {
            val last = out.lastOrNull()
            if (last == null) { out += p; continue }
            if (last.isHigh == p.isHigh) {
                if ((p.isHigh && p.price > last.price) || (!p.isHigh && p.price < last.price)) out[out.lastIndex] = p
            } else if (abs(p.price - last.price) / last.price >= minSwing) {
                out += p
            }
        }
        return out
    }

    private fun dowTrend(p: List<Pivot>): Pair<Bias, String> {
        val highs = p.filter { it.isHigh }.takeLast(2)
        val lows = p.filter { !it.isHigh }.takeLast(2)
        if (highs.size < 2 || lows.size < 2) return Bias.NEUTRAL to "Too few swing points to define a trend."
        val hh = highs[1].price > highs[0].price
        val hl = lows[1].price > lows[0].price
        return when {
            hh && hl -> Bias.BULLISH to "Higher highs and higher lows: uptrend (Dow)."
            !hh && !hl -> Bias.BEARISH to "Lower highs and lower lows: downtrend (Dow)."
            else -> Bias.NEUTRAL to "Mixed swings (${if (hh) "higher high" else "lower high"}, " +
                "${if (hl) "higher low" else "lower low"}): trend unconfirmed, possible reversal."
        }
    }

    private fun levels(p: List<Pivot>, price: Double): List<Level> {
        val groups = mutableListOf<MutableList<Pivot>>()
        for (pv in p.sortedBy { it.price }) {
            val g = groups.lastOrNull()
            if (g != null && pv.price <= g.map { it.price }.average() * (1 + params.levelTol)) g += pv else groups += mutableListOf(pv)
        }
        val all = groups.filter { it.size >= 2 }.map { g ->
            val avg = g.map { it.price }.average()
            Level(avg, avg < price, g.size)
        }
        return all.filter { it.isSupport }.sortedByDescending { it.price }.take(3) +
            all.filter { !it.isSupport }.sortedBy { it.price }.take(3)
    }

    private fun lineThrough(a: Pivot, b: Pivot, endIdx: Int): Line {
        val base = Line(a.index, a.price, b.index, b.price)
        return Line(a.index, a.price, endIdx, base.yAt(endIdx))
    }

    private fun trendlines(p: List<Pivot>, lastIdx: Int, lastClose: Double): List<Trendline> {
        val out = mutableListOf<Trendline>()
        val lows = p.filter { !it.isHigh }.takeLast(2)
        if (lows.size == 2 && lows[1].price > lows[0].price && lows[1].index - lows[0].index >= 5) {
            val l = lineThrough(lows[0], lows[1], lastIdx)
            val broken = lastClose < l.yAt(lastIdx) * (1 - params.trendlineBreak)
            out += Trendline(l, true, broken, if (broken) "Broken" else "Intact")
        }
        val highs = p.filter { it.isHigh }.takeLast(2)
        if (highs.size == 2 && highs[1].price < highs[0].price && highs[1].index - highs[0].index >= 5) {
            val l = lineThrough(highs[0], highs[1], lastIdx)
            val broken = lastClose > l.yAt(lastIdx) * (1 + params.trendlineBreak)
            out += Trendline(l, false, broken, if (broken) "Broken" else "Intact")
        }
        return out
    }

    private fun broke(close: Double, level: Double, down: Boolean, pct: Double) =
        if (down) close < level * (1 - pct) else close > level * (1 + pct)

    private fun volRatio(all: List<Candle>, i: Int): Double {
        val from = max(0, i - 20)
        if (i - from < 5) return 1.0
        val avg = (from until i).map { all[it].volume.toDouble() }.average()
        return if (avg <= 0) 1.0 else all[i].volume / avg
    }

    private fun volumeBalance(all: List<Candle>): Pair<Int, String> {
        val win = all.takeLast(31)
        var up = 0.0
        var dn = 0.0
        for (k in 1 until win.size) {
            val v = win[k].volume.toDouble()
            if (win[k].close > win[k - 1].close) up += v else if (win[k].close < win[k - 1].close) dn += v
        }
        if (up + dn == 0.0) return 0 to ""
        val r = if (dn == 0.0) 9.9 else up / dn
        val rs = String.format(Locale.US, "%.2f", r)
        return when {
            r >= 1.25 -> 1 to "Volume is heavier on up days (up/down ratio $rs): confirms the advance."
            r <= 0.8 -> -1 to "Volume is heavier on down days (up/down ratio $rs): confirms weakness."
            else -> 0 to "Volume is balanced between up and down days (ratio $rs): no confirmation either way."
        }
    }

    // ---------- patterns ----------

    private fun headAndShoulders(all: List<Candle>, p: List<Pivot>): List<PatternResult> {
        val lastIdx = all.lastIndex
        val out = mutableListOf<PatternResult>()
        for (i in 0..p.size - 5) {
            val ls = p[i]; val n1 = p[i + 1]; val head = p[i + 2]; val n2 = p[i + 3]; val rs = p[i + 4]
            val top = ls.isHigh
            if (rs.index < lastIdx - 80) continue
            val prominent = if (top) head.price >= max(ls.price, rs.price) * 1.02
            else head.price <= min(ls.price, rs.price) * 0.98
            if (!prominent) continue
            if (abs(ls.price - rs.price) / ((ls.price + rs.price) / 2) > params.shoulderTol) continue
            val neck = lineThrough(n1, n2, lastIdx)
            val range = rs.index + 1..lastIdx
            if (range.any { if (top) all[it].close > head.price else all[it].close < head.price }) continue
            val brk = range.firstOrNull { broke(all[it].close, neck.yAt(it), down = top, pct = params.trendlineBreak) }
            val h = abs(head.price - neck.yAt(head.index))
            val ref = brk ?: lastIdx
            val target = if (top) neck.yAt(ref) - h else neck.yAt(ref) + h
            val weakVol = !top && brk != null && volRatio(all, brk) < 1.3
            val weight = when {
                brk == null -> if (top) -1 else 1
                top -> -3
                weakVol -> 2
                else -> 3
            }
            val name = if (top) "Head & Shoulders Top" else "Head & Shoulders Bottom"
            val desc = buildString {
                append("Head ${fmt(head.price)} between shoulders ${fmt(ls.price)} / ${fmt(rs.price)}, neckline ~${fmt(neck.yAt(lastIdx))}. ")
                if (brk != null) {
                    append("Confirmed by a close more than 3% ${if (top) "below" else "above"} the neckline")
                    if (weakVol) append(" but on weak volume (E&M want a volume surge on bottoms)")
                    append(". Measured move ≈ ${fmt(target)}.")
                } else append("Not confirmed until a close 3% ${if (top) "under" else "over"} the neckline.")
            }
            out += PatternResult(name, if (top) Bias.BEARISH else Bias.BULLISH, brk != null, weight, desc, rs.index, target, listOf(neck))
        }
        return out
    }

    private fun doubleTopsBottoms(all: List<Candle>, p: List<Pivot>): List<PatternResult> {
        val lastIdx = all.lastIndex
        val out = mutableListOf<PatternResult>()
        for (i in 0..p.size - 3) {
            val a = p[i]; val m = p[i + 1]; val b = p[i + 2]
            val top = a.isHigh
            if (abs(a.price - b.price) / a.price > params.doubleTol) continue
            if (b.index - a.index < 15 || b.index < lastIdx - 60) continue
            val dip = abs(a.price - m.price) / a.price
            if (dip < params.doubleDip) continue
            val extreme = if (top) max(a.price, b.price) else min(a.price, b.price)
            val after = b.index + 1..lastIdx
            if (after.any { broke(all[it].close, extreme, down = !top, pct = params.patternBreak) }) continue
            val brk = after.firstOrNull { broke(all[it].close, m.price, down = top, pct = params.patternBreak) }
            val avg = (a.price + b.price) / 2
            val target = if (top) m.price - (avg - m.price) else m.price + (m.price - avg)
            val weakVol = !top && brk != null && volRatio(all, brk) < 1.2
            val weight = when {
                brk == null -> if (top) -1 else 1
                top -> -3
                weakVol -> 2
                else -> 3
            }
            val desc = buildString {
                append("Two ${if (top) "tops" else "bottoms"} near ${fmt(a.price)} / ${fmt(b.price)} with a ${pct(dip)} ")
                append("${if (top) "dip" else "rally"} to ${fmt(m.price)}. ")
                if (brk != null) {
                    append("Confirmed by a decisive close ${if (top) "below" else "above"} ${fmt(m.price)}")
                    if (weakVol) append(" on light volume (higher false-break risk)")
                    append(". Measured move ≈ ${fmt(target)}.")
                } else append("Not confirmed until a decisive close ${if (top) "below" else "above"} ${fmt(m.price)}.")
            }
            out += PatternResult(
                if (top) "Double Top" else "Double Bottom", if (top) Bias.BEARISH else Bias.BULLISH,
                brk != null, weight, desc, b.index, target, listOf(Line(a.index, m.price, lastIdx, m.price)),
            )
        }
        return out
    }

    private fun consolidation(all: List<Candle>, p: List<Pivot>, trend: Bias): List<PatternResult> {
        val lastIdx = all.lastIndex
        for (k in intArrayOf(6, 4)) {
            if (p.size < k) continue
            val tail = p.takeLast(k)
            val highs = tail.filter { it.isHigh }
            val lows = tail.filter { !it.isHigh }
            if (highs.size < 2 || lows.size < 2) continue
            val span = tail.last().index - tail.first().index
            if (span < 15 || span > 130 || tail.last().index < lastIdx - 25) continue
            val hChg = (highs.last().price - highs.first().price) / highs.first().price
            val lChg = (lows.last().price - lows.first().price) / lows.first().price
            val kind = when {
                abs(hChg) <= 0.02 && abs(lChg) <= 0.02 -> "Rectangle"
                abs(hChg) <= 0.02 && lChg > 0.02 -> "Ascending Triangle"
                abs(lChg) <= 0.02 && hChg < -0.02 -> "Descending Triangle"
                hChg < -0.02 && lChg > 0.02 -> "Symmetrical Triangle"
                else -> continue
            }
            val avgHi = highs.map { it.price }.average()
            val avgLo = lows.map { it.price }.average()
            if (kind == "Rectangle" && (avgHi - avgLo) / avgLo < 0.05) continue
            val upper = lineThrough(highs.first(), highs.last(), lastIdx)
            val lower = lineThrough(lows.first(), lows.last(), lastIdx)
            val start = tail.last().index + 1
            val upBreak = (start..lastIdx).firstOrNull { all[it].close > upper.yAt(it) * (1 + params.patternBreak) }
            val dnBreak = (start..lastIdx).firstOrNull { all[it].close < lower.yAt(it) * (1 - params.patternBreak) }
            val brk = listOfNotNull(upBreak?.let { it to 1 }, dnBreak?.let { it to -1 }).minByOrNull { it.first }
            val dir: Int
            val confirmed: Boolean
            if (brk != null) { dir = brk.second; confirmed = true } else {
                confirmed = false
                dir = when (kind) {
                    "Ascending Triangle" -> 1
                    "Descending Triangle" -> -1
                    "Symmetrical Triangle" -> when (trend) { Bias.BULLISH -> 1; Bias.BEARISH -> -1; else -> 0 }
                    else -> 0
                }
            }
            val height = if (kind == "Rectangle") avgHi - avgLo else max(0.0, highs.first().price - lows.first().price)
            val target = when (dir) {
                1 -> upper.yAt(lastIdx) + height
                -1 -> lower.yAt(lastIdx) - height
                else -> null
            }
            val vr = brk?.let { volRatio(all, it.first) }
            val weakUp = dir == 1 && vr != null && vr < 1.2
            val weight = when {
                dir == 0 -> 0
                confirmed -> dir * (if (weakUp) 2 else 3)
                else -> dir
            }
            val bias = when (dir) { 1 -> Bias.BULLISH; -1 -> Bias.BEARISH; else -> Bias.NEUTRAL }
            val desc = buildString {
                append("$kind over ${span} bars between ~${fmt(lower.yAt(lastIdx))} and ~${fmt(upper.yAt(lastIdx))}. ")
                if (confirmed) {
                    append("Breakout ${if (dir == 1) "up" else "down"} on a close 2%+ beyond the boundary")
                    if (weakUp) append(", but on light volume (upside breakouts need volume expansion)")
                    append(". Measured move ≈ ${fmt(target ?: 0.0)}.")
                } else when (dir) {
                    1 -> append("Bullish lean; wait for a close above ~${fmt(upper.yAt(lastIdx))} on rising volume.")
                    -1 -> append("Bearish lean; a close below ~${fmt(lower.yAt(lastIdx))} would confirm.")
                    else -> append("Direction undecided; trade the breakout, not the range.")
                }
            }
            return listOf(PatternResult(kind, bias, confirmed, weight, desc, tail.last().index, target, listOf(upper, lower)))
        }
        return emptyList()
    }

    private fun gaps(all: List<Candle>, trend: Bias): List<PatternResult> {
        val lastIdx = all.lastIndex
        val out = mutableListOf<PatternResult>()
        for (i in max(21, lastIdx - 40)..lastIdx) {
            val prev = all[i - 1]
            val cur = all[i]
            val up = cur.low > prev.high * 1.015
            val down = cur.high < prev.low * 0.985
            if (!up && !down) continue
            val edge = if (up) prev.high else prev.low
            if ((i + 1..lastIdx).any { if (up) all[it].low <= edge else all[it].high >= edge }) continue
            val dir = if (up) 1 else -1
            val vr = volRatio(all, i)
            val prior = all.subList(i - 20, i)
            val range = (prior.maxOf { it.high } - prior.minOf { it.low }) / prior.minOf { it.low }
            val dirName = if (up) "Up" else "Down"
            val (kind, w, why) = when {
                vr >= 1.5 && range < 0.12 -> Triple("Breakaway Gap", 2 * dir, "heavy volume out of a tight base: start of a move")
                (up && trend == Bias.BULLISH) || (down && trend == Bias.BEARISH) ->
                    Triple("Runaway Gap", dir, "mid-trend continuation gap")
                else -> Triple("Common Gap", 0, "no strong implication; such gaps usually fill")
            }
            out += PatternResult(
                "$kind ($dirName)", when (dir) { 1 -> Bias.BULLISH; else -> Bias.BEARISH }, kind == "Breakaway Gap", w,
                "Open gap at ${fmt(edge)}: $why.", i, null, listOf(Line(i, edge, lastIdx, edge)),
            )
        }
        return out
    }
}
