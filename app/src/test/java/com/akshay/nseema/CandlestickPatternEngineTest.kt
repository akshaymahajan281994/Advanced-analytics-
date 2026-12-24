package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CandlestickPatternEngineTest {
    private fun c(i: Int, o: Double, h: Double, l: Double, close: Double) =
        CandlestickPatternEngine.Candle(1_700_000_000_000L + i * 60_000L, o, h, l, close, 1000.0)

    private fun types(vararg candles: CandlestickPatternEngine.Candle) =
        CandlestickPatternEngine.detect(candles.toList()).map { it.type }.toSet()

    @Test fun detectsBullishAndBearishEngulfing() {
        assertTrue(CandlestickPatternEngine.Type.BULLISH_ENGULFING in types(
            c(0, 10.0, 10.2, 8.8, 9.0), c(1, 8.7, 10.5, 8.5, 10.3)))
        assertTrue(CandlestickPatternEngine.Type.BEARISH_ENGULFING in types(
            c(0, 9.0, 10.2, 8.8, 10.0), c(1, 10.3, 10.5, 8.5, 8.7)))
    }

    @Test fun detectsHammerShootingStarAndDoji() {
        // The detector requires at least two candles; the second candle supplies
        // the minimum history while assertions target the first candle's shape.
        val followingCandle = c(1, 10.0, 10.4, 9.8, 10.2)
        assertTrue(CandlestickPatternEngine.Type.HAMMER in types(
            c(0, 10.0, 10.15, 7.8, 10.1), followingCandle))
        assertTrue(CandlestickPatternEngine.Type.SHOOTING_STAR in types(
            c(0, 10.0, 12.2, 9.95, 10.1), followingCandle))
        assertTrue(CandlestickPatternEngine.Type.DOJI in types(
            c(0, 10.0, 11.0, 9.0, 10.05), followingCandle))
    }

    @Test fun detectsMorningAndEveningStars() {
        assertTrue(CandlestickPatternEngine.Type.MORNING_STAR in types(
            c(0, 12.0, 12.2, 9.8, 10.0), c(1, 10.1, 10.4, 9.9, 10.2),
            c(2, 10.3, 11.8, 10.2, 11.5)))
        assertTrue(CandlestickPatternEngine.Type.EVENING_STAR in types(
            c(0, 10.0, 12.2, 9.8, 12.0), c(1, 11.9, 12.1, 11.6, 11.8),
            c(2, 11.7, 11.8, 10.2, 10.5)))
    }

    @Test fun detectsPiercingDarkCloudAndInsideBar() {
        assertTrue(CandlestickPatternEngine.Type.PIERCING_PATTERN in types(
            c(0, 12.0, 12.2, 9.8, 10.0), c(1, 9.5, 11.2, 9.3, 11.2)))
        assertTrue(CandlestickPatternEngine.Type.DARK_CLOUD_COVER in types(
            c(0, 10.0, 12.2, 9.8, 12.0), c(1, 12.5, 12.7, 10.5, 10.8)))
        assertTrue(CandlestickPatternEngine.Type.INSIDE_BAR in types(
            c(0, 10.0, 12.0, 8.0, 11.0), c(1, 10.5, 11.5, 8.5, 10.8)))
    }

    @Test fun invalidDataIsRejectedAndDetectionIsDeterministic() {
        val valid = listOf(c(0, 10.0, 10.5, 9.5, 10.2), c(1, 10.2, 11.0, 10.0, 10.8))
        assertEquals(CandlestickPatternEngine.detect(valid), CandlestickPatternEngine.detect(valid))
        assertTrue(CandlestickPatternEngine.detect(listOf(valid[0], valid[1].copy(high = 9.0))).isEmpty())
    }
}
