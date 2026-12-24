package com.akshay.nseema

import org.junit.Assert.*
import org.junit.Test

class LastCandleIntelligenceTest {
    private fun bar(i: Int, open: Double, high: Double, low: Double, close: Double, volume: Double) =
        ChartPatternEngine.Candle(1_700_000_000_000L + i * 60_000L, open, high, low, close, volume)

    @Test fun completedCandleCalculatesMovementRelativeVolumeAndBodyStrength() {
        val rows = (0 until 20).map { bar(it, 100.0, 101.0, 99.0, 100.0, 100.0) } +
            bar(20, 100.0, 104.0, 99.0, 103.0, 200.0)
        val result = LastCandleIntelligence.calculate(rows)!!
        assertEquals(3.0, result.movementPct, 1e-9)
        assertEquals(2.0, result.relativeVolume!!, 1e-9)
        assertEquals(60.0, result.bodyStrengthPct, 1e-9)
        assertEquals(LastCandleIntelligence.Direction.BULLISH, result.direction)
        assertEquals(LastCandleIntelligence.VolumeBand.HIGH, result.volumeBand)
    }

    @Test fun developingCandleDoesNotComparePartialVolumeToFullBarAverage() {
        val rows = (0 until 20).map { bar(it, 100.0, 101.0, 99.0, 100.0, 100.0) } +
            bar(20, 100.0, 102.0, 99.0, 101.0, 12.0)
        val result = LastCandleIntelligence.calculate(rows, isDeveloping = true)!!
        assertNull(result.relativeVolume)
        assertNull(result.averageVolume20)
        assertEquals(LastCandleIntelligence.VolumeBand.UNAVAILABLE, result.volumeBand)
        assertTrue(LastCandleIntelligence.describe(result).contains("not compared"))
    }

    @Test fun flatCandleHasZeroBodyStrengthAndNeutralDirection() {
        val result = LastCandleIntelligence.calculate(listOf(bar(1, 100.0, 101.0, 99.0, 100.0, 10.0)))!!
        assertEquals(0.0, result.bodyStrengthPct, 0.0)
        assertEquals(LastCandleIntelligence.Direction.NEUTRAL, result.direction)
    }
}