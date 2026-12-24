package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternBehaviorStudyEngineTest {
    private fun bar(i: Int, high: Double, low: Double, close: Double = 100.0) =
        PatternBehaviorStudyEngine.Candle(1_700_000_000_000L + i * 60_000L, 100.0, high, low, close)

    @Test fun measuresBullishFavourableAndAdverseExcursionsAfterSignalOnly() {
        val bars = listOf(
            bar(0, 101.0, 99.0, 100.0),
            bar(1, 106.0, 98.0, 104.0),
            bar(2, 105.0, 97.0, 101.0)
        )
        val result = PatternBehaviorStudyEngine.study(
            bars, listOf(PatternBehaviorStudyEngine.Occurrence(
                0, PatternBehaviorStudyEngine.Direction.BULLISH, 105.0, 95.0
            )), listOf(2)
        )
        val observation = result.horizons.single().observations.single()
        assertEquals(6.0, observation.favourableExcursionPct!!, 0.0001)
        assertEquals(3.0, observation.adverseExcursionPct!!, 0.0001)
        assertEquals(PatternBehaviorStudyEngine.Resolution.UNRESOLVED, observation.resolution)
    }

    @Test fun recordsCloseConfirmedResolutionAndDoesNotUseWickOnlyBreak() {
        val bars = listOf(
            bar(0, 101.0, 99.0, 100.0),
            bar(1, 106.0, 99.0, 104.0), // wick crosses upper boundary; close does not
            bar(2, 106.0, 100.0, 106.0) // close confirms upper boundary
        )
        val occurrence = PatternBehaviorStudyEngine.Occurrence(
            0, PatternBehaviorStudyEngine.Direction.NEUTRAL, 105.0, 95.0
        )
        val result = PatternBehaviorStudyEngine.study(bars, listOf(occurrence), listOf(1, 2))
        assertEquals(PatternBehaviorStudyEngine.Resolution.UNRESOLVED, result.horizons[0].observations[0].resolution)
        assertEquals(PatternBehaviorStudyEngine.Resolution.UPPER_FIRST, result.horizons[1].observations[0].resolution)
        assertNull(result.horizons[1].observations[0].favourableExcursionPct)
        assertTrue(result.horizons[1].observations[0].upsideExcursionPct > 0.0)
    }

    @Test fun reportsSmallSamplesInsteadOfSuppressingThem() {
        val bars = listOf(bar(0, 101.0, 99.0), bar(1, 102.0, 98.0))
        val occurrence = PatternBehaviorStudyEngine.Occurrence(
            0, PatternBehaviorStudyEngine.Direction.BEARISH, 105.0, 95.0
        )
        val result = PatternBehaviorStudyEngine.study(bars, listOf(occurrence), listOf(1))
        assertEquals(1, result.horizons.single().sampleCount)
        assertEquals("Extremely limited", result.sampleQuality)
        assertEquals(2.0, result.horizons.single().favourableExcursionPctOrNull(), 0.0001)
    }

    private fun PatternBehaviorStudyEngine.Summary.favourableExcursionPctOrNull(): Double =
        averageFavourableExcursionPct ?: Double.NaN

    @Test fun validatesOccurrenceAndCandleData() {
        val invalid = bar(0, 99.0, 101.0)
        try {
            PatternBehaviorStudyEngine.study(listOf(invalid), emptyList(), listOf(1))
            throw AssertionError("Expected invalid OHLC to be rejected")
        } catch (_: IllegalArgumentException) { }
    }
}
