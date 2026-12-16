package com.idxtascope.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalyzerTest {
    @Test fun tooShortHistoryIsHold() {
        val a = Analyzer.analyze(Synthetic.doubleBottom.take(30))
        assertEquals(Signal.HOLD, a.signal)
    }

    @Test fun confirmedDoubleBottomIsBullish() {
        val a = Analyzer.analyze(Synthetic.doubleBottom)
        val p = a.patterns.firstOrNull { it.name == "Double Bottom" }
        assertNotNull("patterns=${a.patterns.map { it.name }}", p)
        assertTrue(p!!.confirmed)
        assertEquals(Bias.BULLISH, p.bias)
        assertTrue(a.signal == Signal.BUY || a.signal == Signal.STRONG_BUY)
    }

    @Test fun confirmedHeadAndShouldersTopIsBearish() {
        val a = Analyzer.analyze(Synthetic.headShouldersTop)
        val p = a.patterns.firstOrNull { it.name == "Head & Shoulders Top" }
        assertNotNull("patterns=${a.patterns.map { it.name }}", p)
        assertTrue(p!!.confirmed)
        assertTrue(a.signal == Signal.SELL || a.signal == Signal.STRONG_SELL)
    }

    @Test fun ascendingTriangleDetected() {
        val a = Analyzer.analyze(Synthetic.ascendingTriangle)
        val p = a.patterns.firstOrNull { it.name == "Ascending Triangle" }
        assertNotNull("patterns=${a.patterns.map { it.name }}", p)
        assertEquals(Bias.BULLISH, p!!.bias)
    }
}

class FundamentalsTest {
    @Test fun strongFundamentalsTiltBullishButCapped() {
        val a = Analyzer.analyze(Synthetic.ascendingTriangle)
        val f = Fundamentals(pe = 10.0, roe = 0.2, earningsGrowth = 0.3)
        val b = Analyzer.withFundamentals(a, f)
        assertEquals(2, b.fundScore)
        assertEquals(a.score + 2, b.score)
    }

    @Test fun combineIsIdempotentAndReversible() {
        val a = Analyzer.analyze(Synthetic.doubleBottom)
        val f = Fundamentals(pe = -3.0, roe = 0.01, earningsGrowth = -0.5)
        val once = Analyzer.withFundamentals(a, f)
        val twice = Analyzer.withFundamentals(once, f)
        assertEquals(once.score, twice.score)
        assertEquals(a.score, Analyzer.withFundamentals(twice, null).score)
    }
}

class VersionTest {
    @Test fun versionComparison() {
        assertTrue(com.idxtascope.data.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(com.idxtascope.data.isNewerVersion("v1.0.0", "0.0.7-dev"))
        assertTrue(com.idxtascope.data.isNewerVersion("v1.10.0", "1.9.0"))
        assertTrue(!com.idxtascope.data.isNewerVersion("v1.0.0", "1.0.0"))
        assertTrue(!com.idxtascope.data.isNewerVersion("v0.9.9", "1.0.0"))
    }
}
