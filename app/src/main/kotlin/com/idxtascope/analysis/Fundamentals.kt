package com.idxtascope.analysis

import java.util.Locale

/** Ratios as plain numbers: ROE, margins, growth and yield are fractions (0.15 = 15%); D/E is a percent (80 = 0.8x). */
data class Fundamentals(
    val pe: Double? = null,
    val pbv: Double? = null,
    val roe: Double? = null,
    val debtToEquity: Double? = null,
    val earningsGrowth: Double? = null,
    val profitMargin: Double? = null,
    val dividendYield: Double? = null,
) {
    val isEmpty get() = listOf(pe, pbv, roe, debtToEquity, earningsGrowth, profitMargin, dividendYield).all { it == null }
}

/**
 * Coarse quality/valuation screen. Deliberately simple and sector-blind: banks, miners and property
 * companies have very different "normal" ratios, so treat it as a tilt on the technical read, not a verdict.
 */
object FundamentalScorer {
    fun score(f: Fundamentals): Pair<Int, List<String>> {
        var s = 0
        val notes = mutableListOf<String>()
        fun n(v: Double) = String.format(Locale.US, "%.1f", v)
        fun p(v: Double) = String.format(Locale.US, "%.0f%%", v * 100)

        f.pe?.let {
            when {
                it <= 0 -> { s -= 1; notes += "Negative earnings (P/E n/a)." }
                it < 15 -> { s += 1; notes += "P/E ${n(it)}: modest valuation." }
                it > 35 -> { s -= 1; notes += "P/E ${n(it)}: rich valuation." }
                else -> notes += "P/E ${n(it)}: mid-range."
            }
        }
        f.roe?.let {
            when {
                it >= 0.15 -> { s += 1; notes += "ROE ${p(it)}: strong returns on equity." }
                it < 0.05 -> { s -= 1; notes += "ROE ${p(it)}: weak returns on equity." }
                else -> notes += "ROE ${p(it)}."
            }
        }
        f.earningsGrowth?.let {
            when {
                it >= 0.10 -> { s += 1; notes += "Earnings growth ${p(it)} y/y." }
                it <= -0.10 -> { s -= 1; notes += "Earnings down ${p(-it)} y/y." }
                else -> notes += "Earnings growth ${p(it)} y/y: roughly flat."
            }
        }
        f.debtToEquity?.let {
            if (it > 200) { s -= 1; notes += "Debt/equity ${n(it / 100)}x: heavily leveraged (ignore for banks)." }
            else notes += "Debt/equity ${n(it / 100)}x."
        }
        f.pbv?.let { notes += "P/B ${n(it)}." }
        f.profitMargin?.let { notes += "Net margin ${p(it)}." }
        f.dividendYield?.let { notes += "Dividend yield ${p(it)}." }
        return s.coerceIn(-3, 3) to notes
    }
}
