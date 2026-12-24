package com.akshay.nseema

import org.junit.Assert.*
import org.junit.Test

class TechnicalIndicatorsTest {
    private fun bars(closes: List<Double>) = closes.mapIndexed { i, close ->
        TechnicalIndicators.Candle("2026-01-%02d".format(i + 1), close, close * 1.01, close * 0.99, close, 1000.0)
    }

    @Test fun emaUsesSmaSeedAndWilderContinuation() {
        val result = TechnicalIndicators.emaSeries(listOf(1.0, 2.0, 3.0, 4.0, 5.0), 3)
        assertNull(result[0])
        assertNull(result[1])
        assertEquals(2.0, result[2]!!, 1e-9)
        assertEquals(3.0, result[3]!!, 1e-9)
        assertEquals(4.0, result[4]!!, 1e-9)
    }

    @Test fun rsiHandlesRisingAndFlatSeries() {
        assertEquals(100.0, TechnicalIndicators.rsiSeries((1..20).map { it.toDouble() }, 14).last()!!, 1e-9)
        assertEquals(50.0, TechnicalIndicators.rsiSeries(List(20) { 100.0 }, 14).last()!!, 1e-9)
    }

    @Test fun atrReturnsNullUntilWarmupThenPositiveValue() {
        val result = TechnicalIndicators.atrSeries(bars(List(20) { 100.0 }), 14)
        assertNull(result[13])
        assertTrue(result.last()!! > 0.0)
    }

    @Test fun snapshotDoesNotInventLongLookbackValues() {
        val snapshot = TechnicalIndicators.snapshot(bars((1..30).map { it.toDouble() }))
        assertNotNull(snapshot.rsi14)
        assertNotNull(snapshot.atr14)
        assertNotNull(snapshot.adx14)
        assertNull(snapshot.ema200SlopePct5)
    }

    @Test fun invalidOhlcBarsAreExcluded() {
        val good = bars(listOf(100.0, 101.0))
        val bad = TechnicalIndicators.Candle("2026-01-03", 100.0, 99.0, 98.0, 100.0, 1000.0)
        assertEquals(2, TechnicalIndicators.validCandles(good + bad).size)
    }
}
