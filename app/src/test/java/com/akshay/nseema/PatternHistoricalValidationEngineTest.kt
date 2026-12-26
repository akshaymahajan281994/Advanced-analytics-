package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternHistoricalValidationEngineTest {
    private fun candles(): List<ChartPatternEngine.Candle> = (0 until 100).map { i ->
        val close = if (i == 33 || i == 63 || i == 83) 106.0 else 100.0
        ChartPatternEngine.Candle(
            timestamp = 1_700_000_000_000L + i * 86_400_000L,
            open = close, high = close + 0.5, low = close - 0.5,
            close = close, volume = 1_000.0
        )
    }

    @Test fun replayUsesOnlyPrefixAndSeparatesChronologicalHoldout() {
        var largestPrefix = 0
        val report = PatternHistoricalValidationEngine.replay(
            candles = candles(),
            horizonBars = 5,
            trainingFraction = 0.70,
            minimumHoldoutEvents = 1
        ) { prefix ->
            largestPrefix = maxOf(largestPrefix, prefix.size)
            val index = prefix.lastIndex
            if (index != 32 && index != 82) emptyList()
            else listOf(
                ChartPatternEngine.Detection(
                    pattern = ChartPatternEngine.PatternType.DOUBLE_BOTTOM,
                    direction = ChartPatternEngine.Direction.BULLISH,
                    status = ChartPatternEngine.Status.BREAKOUT,
                    startIndex = index,
                    endIndex = index,
                    startTimestamp = prefix[index].timestamp,
                    detectedTimestamp = prefix[index].timestamp,
                    upperBoundary = 105.0,
                    lowerBoundary = 95.0,
                    neckline = 105.0,
                    latestClose = prefix[index].close,
                    atr = 1.0,
                    upperDistancePct = 5.0,
                    lowerDistancePct = 5.0,
                    upperDistanceAtr = 5.0,
                    lowerDistanceAtr = 5.0,
                    proximityLabel = "Distant",
                    volumeRatio = null,
                    swingPoints = emptyList()
                )
            )
        }

        assertEquals(95, largestPrefix)
        assertEquals(70, report.splitIndex)
        assertEquals(1, report.training.detections)
        assertEquals(1, report.training.adverseFirst)
        assertEquals(1, report.holdout.detections)
        assertEquals(1, report.holdout.adverseFirst)
        assertTrue(report.holdoutSufficient)
        assertEquals(100.0, report.holdout.directionalPrecisionPct!!, 0.0)
        assertEquals(1, report.trainingByPattern[ChartPatternEngine.PatternType.DOUBLE_BOTTOM]?.detections)
        assertEquals(1, report.holdoutByPattern[ChartPatternEngine.PatternType.DOUBLE_BOTTOM]?.detections)
    }

    @Test fun replayUsesRollingWindowAbsoluteIndicesAndWarmup() {
        val input = (0 until 450).map { i ->
            ChartPatternEngine.Candle(
                timestamp = 1_700_000_000_000L + i * 86_400_000L,
                open = 100.0, high = 100.5, low = 99.5,
                close = 100.0, volume = 1_000.0
            )
        }
        var largestWindow = 0
        var progressCalls = 0
        val report = PatternHistoricalValidationEngine.replay(
            candles = input,
            horizonBars = 5,
            trainingFraction = 0.70,
            minimumHoldoutEvents = 1,
            warmupBars = 200,
            detectorWindowBars = 300,
            onProgress = { _, _ -> progressCalls++ }
        ) { prefix ->
            largestWindow = maxOf(largestWindow, prefix.size)
            val absoluteIndex = ((prefix.last().timestamp - input.first().timestamp) / 86_400_000L).toInt()
            if (absoluteIndex != 220 && absoluteIndex != 390) emptyList()
            else {
                val local = prefix.lastIndex
                listOf(
                    ChartPatternEngine.Detection(
                        pattern = ChartPatternEngine.PatternType.DOUBLE_BOTTOM,
                        direction = ChartPatternEngine.Direction.BULLISH,
                        status = ChartPatternEngine.Status.BREAKOUT,
                        startIndex = local,
                        endIndex = local,
                        startTimestamp = prefix[local].timestamp,
                        detectedTimestamp = prefix[local].timestamp,
                        upperBoundary = 105.0,
                        lowerBoundary = 95.0,
                        neckline = 105.0,
                        latestClose = prefix[local].close,
                        atr = 1.0,
                        upperDistancePct = 5.0,
                        lowerDistancePct = 5.0,
                        upperDistanceAtr = 5.0,
                        lowerDistanceAtr = 5.0,
                        proximityLabel = "Distant",
                        volumeRatio = null,
                        swingPoints = emptyList()
                    )
                )
            }
        }

        assertTrue(largestWindow <= 300)
        assertTrue(progressCalls > 0)
        assertEquals(220, report.training.events.single().formationStartIndex)
        assertEquals(390, report.holdout.events.single().formationStartIndex)
        assertEquals(375, report.splitIndex)
    }

    @Test fun insufficientHoldoutIsNeverPresentedAsReliable() {
        val report = PatternHistoricalValidationEngine.replay(
            candles = candles(), horizonBars = 5, minimumHoldoutEvents = 2
        ) { emptyList() }
        assertEquals(0, report.holdout.detections)
        assertFalse(report.holdoutSufficient)
        assertEquals(null, report.holdout.directionalPrecisionPct)
    }

    @Test fun sameBarTouchesOfBothBoundariesAreMarkedAmbiguous() {
        val input = candles().toMutableList()
        input[33] = input[33].copy(open = 100.0, high = 106.0, low = 94.0, close = 100.0)
        val report = PatternHistoricalValidationEngine.replay(
            candles = input, horizonBars = 5, trainingFraction = 0.70,
            minimumHoldoutEvents = 1
        ) { prefix ->
            val index = prefix.lastIndex
            if (index != 32) emptyList() else listOf(
                ChartPatternEngine.Detection(
                    pattern = ChartPatternEngine.PatternType.DOUBLE_BOTTOM,
                    direction = ChartPatternEngine.Direction.BULLISH,
                    status = ChartPatternEngine.Status.BREAKOUT,
                    startIndex = index, endIndex = index,
                    startTimestamp = prefix[index].timestamp,
                    detectedTimestamp = prefix[index].timestamp,
                    upperBoundary = 105.0, lowerBoundary = 95.0,
                    neckline = 105.0, latestClose = prefix[index].close,
                    atr = 1.0, upperDistancePct = 5.0, lowerDistancePct = 5.0,
                    upperDistanceAtr = 5.0, lowerDistanceAtr = 5.0,
                    proximityLabel = "Distant", volumeRatio = null, swingPoints = emptyList()
                )
            )
        }
        assertEquals(1, report.training.sameBar)
        assertEquals(PatternHistoricalValidationEngine.Outcome.SAME_BAR,
            report.training.events.single().outcome)
    }

}
