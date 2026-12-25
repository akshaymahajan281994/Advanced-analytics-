package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PatternMeasuredMoveTargetsTest {
    private fun detection(
        type: ChartPatternEngine.PatternType,
        direction: ChartPatternEngine.Direction,
        upper: Double = 120.0,
        lower: Double = 100.0,
        neckline: Double? = 110.0,
        swings: List<ChartPatternEngine.SwingPoint> = emptyList(),
        start: Int = 40,
        status: ChartPatternEngine.Status = ChartPatternEngine.Status.READY_TO_BREAK_OUT,
        upperSlope: Double = 0.0,
        lowerSlope: Double = 0.0
    ) = ChartPatternEngine.Detection(
        pattern = type, direction = direction, status = status,
        startIndex = start, endIndex = 60, startTimestamp = 1L, detectedTimestamp = 60L,
        upperBoundary = upper, lowerBoundary = lower, neckline = neckline,
        latestClose = 109.0, atr = 2.0, upperDistancePct = 1.0, lowerDistancePct = 9.0,
        upperDistanceAtr = 0.5, lowerDistanceAtr = 4.5, proximityLabel = "Near",
        volumeRatio = null, swingPoints = swings,
        upperSlope = upperSlope, lowerSlope = lowerSlope
    )

    @Test fun doubleBottomProjectsTroughToNecklineAboveBreakout() {
        val d = detection(ChartPatternEngine.PatternType.DOUBLE_BOTTOM,
            ChartPatternEngine.Direction.BULLISH, swings = listOf(
                ChartPatternEngine.SwingPoint(10, 100.0, false),
                ChartPatternEngine.SwingPoint(20, 102.0, false)
            ))
        assertEquals(120.0, PatternMeasuredMoveTargets.calculate(d, emptyList(), 110.0)!!, 0.0001)
    }

    @Test fun doubleTopProjectsPeakToNecklineBelowBreakdown() {
        val d = detection(ChartPatternEngine.PatternType.DOUBLE_TOP,
            ChartPatternEngine.Direction.BEARISH, swings = listOf(
                ChartPatternEngine.SwingPoint(10, 120.0, true),
                ChartPatternEngine.SwingPoint(20, 118.0, true)
            ))
        assertEquals(100.0, PatternMeasuredMoveTargets.calculate(d, emptyList(), 110.0)!!, 0.0001)
    }

    @Test fun headAndShouldersUsesHeadToNecklineHeight() {
        val d = detection(ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS,
            ChartPatternEngine.Direction.BEARISH, swings = listOf(
                ChartPatternEngine.SwingPoint(10, 115.0, true),
                ChartPatternEngine.SwingPoint(20, 125.0, true),
                ChartPatternEngine.SwingPoint(30, 116.0, true)
            ))
        assertEquals(95.0, PatternMeasuredMoveTargets.calculate(d, emptyList(), 110.0)!!, 0.0001)
    }

    @Test fun inverseHeadAndShouldersUsesHeadToNecklineHeight() {
        val d = detection(ChartPatternEngine.PatternType.INVERSE_HEAD_AND_SHOULDERS,
            ChartPatternEngine.Direction.BULLISH, swings = listOf(
                ChartPatternEngine.SwingPoint(10, 105.0, false),
                ChartPatternEngine.SwingPoint(20, 95.0, false),
                ChartPatternEngine.SwingPoint(30, 104.0, false)
            ))
        assertEquals(125.0, PatternMeasuredMoveTargets.calculate(d, emptyList(), 110.0)!!, 0.0001)
    }

    @Test fun trianglesAndWedgesUseFormationHeight() {
        val types = listOf(
            ChartPatternEngine.PatternType.ASCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.DESCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE,
            ChartPatternEngine.PatternType.RISING_WEDGE,
            ChartPatternEngine.PatternType.FALLING_WEDGE
        )
        types.forEach { type ->
            val bullish = type == ChartPatternEngine.PatternType.ASCENDING_TRIANGLE ||
                type == ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE ||
                type == ChartPatternEngine.PatternType.FALLING_WEDGE
            val direction = if (bullish) ChartPatternEngine.Direction.BULLISH else ChartPatternEngine.Direction.BEARISH
            val target = PatternMeasuredMoveTargets.calculate(detection(type, direction), emptyList(), 110.0)!!
            assertEquals(if (bullish) 130.0 else 90.0, target, 0.0001)
        }
    }

    @Test fun cupAndHandleUsesCupDepth() {
        val d = detection(ChartPatternEngine.PatternType.CUP_AND_HANDLE,
            ChartPatternEngine.Direction.BULLISH, upper = 130.0, lower = 95.0)
        assertEquals(145.0, PatternMeasuredMoveTargets.calculate(d, emptyList(), 110.0)!!, 0.0001)
    }

    @Test fun flagUsesPriorImpulseHeightWhenAvailable() {
        val candles = (0 until 40).map { i ->
            val price = if (i < 40) 100.0 + i else 100.0
            ChartPatternEngine.Candle(i + 1L, price, price + 1.0, price - 1.0, price, 1000.0)
        }
        val d = detection(ChartPatternEngine.PatternType.BULLISH_FLAG,
            ChartPatternEngine.Direction.BULLISH, start = 35)
        assertEquals(141.0, PatternMeasuredMoveTargets.calculate(d, candles, 110.0)!!, 0.0001)
    }

    @Test fun neutralRectangleProjectsDownwardTargetAfterConfirmedBreakdown() {
        val rectangle = detection(
            ChartPatternEngine.PatternType.RECTANGLE,
            ChartPatternEngine.Direction.NEUTRAL,
            status = ChartPatternEngine.Status.BREAKDOWN
        )
        assertEquals(90.0, PatternMeasuredMoveTargets.calculate(rectangle, emptyList(), 110.0)!!, 0.0001)
    }

    @Test fun neutralSymmetricalTriangleUsesWidestFormationHeightAndBreakoutDirection() {
        val triangle = detection(
            ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE,
            ChartPatternEngine.Direction.NEUTRAL,
            status = ChartPatternEngine.Status.BREAKOUT,
            upperSlope = -0.25,
            lowerSlope = 0.25
        )
        assertEquals(150.0, PatternMeasuredMoveTargets.calculate(triangle, emptyList(), 120.0)!!, 0.0001)
    }

    @Test fun invalidTriggerDoesNotProduceTarget() {
        val bullish = detection(ChartPatternEngine.PatternType.RECTANGLE,
            ChartPatternEngine.Direction.BULLISH)
        assertNull(PatternMeasuredMoveTargets.calculate(bullish, emptyList(), Double.NaN))
    }
}
