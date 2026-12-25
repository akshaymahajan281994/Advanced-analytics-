package com.akshay.nseema

import kotlin.math.abs

/**
 * Pattern-family measured-move targets.
 *
 * These are indicative technical projections, not probability forecasts or
 * guaranteed prices. The projection is anchored at the actual breakout trigger.
 * A caller may display it before confirmation as tentative; target achievement
 * must be evaluated separately against post-confirmation candle highs/lows.
 */
internal object PatternMeasuredMoveTargets {
    data class Projection(
        val price: Double,
        val measuredDistance: Double,
        val method: String
    )

    fun calculate(
        detection: ChartPatternEngine.Detection,
        candles: List<ChartPatternEngine.Candle>,
        triggerLevel: Double
    ): Double? = project(detection, candles, triggerLevel)?.price

    fun isBullishProjection(detection: ChartPatternEngine.Detection): Boolean =
        when (detection.direction) {
            ChartPatternEngine.Direction.BULLISH -> true
            ChartPatternEngine.Direction.BEARISH -> false
            ChartPatternEngine.Direction.NEUTRAL -> when (detection.status) {
                ChartPatternEngine.Status.BREAKOUT,
                ChartPatternEngine.Status.READY_TO_BREAK_OUT -> true
                ChartPatternEngine.Status.BREAKDOWN,
                ChartPatternEngine.Status.READY_TO_BREAK_DOWN -> false
                else -> detection.upperDistanceAtr <= detection.lowerDistanceAtr
            }
        }

    fun project(
        detection: ChartPatternEngine.Detection,
        candles: List<ChartPatternEngine.Candle>,
        triggerLevel: Double
    ): Projection? {
        if (!triggerLevel.isFinite() || triggerLevel <= 0.0) return null
        val bullish = isBullishProjection(detection)
        val upper = detection.upperBoundary
        val lower = detection.lowerBoundary
        val endHeight = (upper - lower).takeIf { it.isFinite() && it > 0.0 } ?: return null
        val span = (detection.endIndex - detection.startIndex).coerceAtLeast(0)
        val startHeight = (upper - detection.upperSlope * span) -
            (lower - detection.lowerSlope * span)
        val formationHeight = when (detection.pattern) {
            ChartPatternEngine.PatternType.ASCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.DESCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE ->
                maxOf(endHeight, startHeight.takeIf { it.isFinite() && it > 0.0 } ?: endHeight)
            else -> endHeight
        }
        val swings = detection.swingPoints
        val highs = swings.filter { it.isHigh }.map { it.price }.filter { it.isFinite() && it > 0.0 }
        val lows = swings.filter { !it.isHigh }.map { it.price }.filter { it.isFinite() && it > 0.0 }
        val neckline = detection.neckline?.takeIf { it.isFinite() && it > 0.0 }
        val pattern = detection.pattern

        val measured = when (pattern) {
            ChartPatternEngine.PatternType.DOUBLE_BOTTOM ->
                neckline?.minus(lows.minOrNull() ?: lower)
            ChartPatternEngine.PatternType.DOUBLE_TOP ->
                (highs.maxOrNull() ?: upper).minus(neckline ?: return null)
            ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS ->
                (highs.maxOrNull() ?: upper).minus(neckline ?: return null)
            ChartPatternEngine.PatternType.INVERSE_HEAD_AND_SHOULDERS ->
                (neckline ?: return null).minus(lows.minOrNull() ?: lower)

            ChartPatternEngine.PatternType.CUP_AND_HANDLE ->
                upper - (lows.minOrNull() ?: lower)
            ChartPatternEngine.PatternType.INVERSE_CUP_AND_HANDLE ->
                (highs.maxOrNull() ?: upper) - lower

            ChartPatternEngine.PatternType.BULLISH_FLAG,
            ChartPatternEngine.PatternType.BEARISH_FLAG,
            ChartPatternEngine.PatternType.BULLISH_PENNANT,
            ChartPatternEngine.PatternType.BEARISH_PENNANT -> priorPoleHeight(candles, detection) ?: formationHeight

            ChartPatternEngine.PatternType.ASCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.DESCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE,
            ChartPatternEngine.PatternType.RECTANGLE,
            ChartPatternEngine.PatternType.RISING_WEDGE,
            ChartPatternEngine.PatternType.FALLING_WEDGE,
            ChartPatternEngine.PatternType.RISING_CHANNEL,
            ChartPatternEngine.PatternType.FALLING_CHANNEL,
            ChartPatternEngine.PatternType.BROADENING_TOP,
            ChartPatternEngine.PatternType.BROADENING_BOTTOM,
            ChartPatternEngine.PatternType.VOLATILITY_COMPRESSION,
            ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST,
            ChartPatternEngine.PatternType.BEARISH_RESISTANCE_RETEST,
            ChartPatternEngine.PatternType.BULLISH_BREAKOUT_RETEST,
            ChartPatternEngine.PatternType.BEARISH_BREAKDOWN_RETEST,
            ChartPatternEngine.PatternType.BULLISH_TRENDLINE_RETEST,
            ChartPatternEngine.PatternType.BEARISH_TRENDLINE_RETEST,
            ChartPatternEngine.PatternType.BULLISH_TRENDLINE_REVERSAL,
            ChartPatternEngine.PatternType.BEARISH_TRENDLINE_REVERSAL -> formationHeight

        }.let { value -> value?.takeIf { it.isFinite() && it > 0.0 } } ?: return null

        val target = if (bullish) triggerLevel + measured else triggerLevel - measured
        if (!target.isFinite() || target <= 0.0) return null
        val method = when (pattern) {
            ChartPatternEngine.PatternType.DOUBLE_BOTTOM -> "Neckline + trough-to-neckline height"
            ChartPatternEngine.PatternType.DOUBLE_TOP -> "Neckline - peak-to-neckline height"
            ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS -> "Neckline - head-to-neckline height"
            ChartPatternEngine.PatternType.INVERSE_HEAD_AND_SHOULDERS -> "Neckline + head-to-neckline height"
            ChartPatternEngine.PatternType.CUP_AND_HANDLE,
            ChartPatternEngine.PatternType.INVERSE_CUP_AND_HANDLE -> "Cup depth projected from handle breakout"
            ChartPatternEngine.PatternType.BULLISH_FLAG,
            ChartPatternEngine.PatternType.BEARISH_FLAG -> "Prior flagpole projected from breakout"
            ChartPatternEngine.PatternType.BULLISH_PENNANT,
            ChartPatternEngine.PatternType.BEARISH_PENNANT -> "Prior impulse pole projected from breakout"
            ChartPatternEngine.PatternType.ASCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.DESCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE -> "Triangle height projected from breakout"
            ChartPatternEngine.PatternType.RISING_WEDGE,
            ChartPatternEngine.PatternType.FALLING_WEDGE -> "Wedge height projected from breakout"
            ChartPatternEngine.PatternType.RECTANGLE -> "Rectangle height projected from breakout"
            else -> "Formation height projected from trigger"
        }
        return Projection(target, measured, method)
    }

    private fun priorPoleHeight(
        candles: List<ChartPatternEngine.Candle>,
        detection: ChartPatternEngine.Detection
    ): Double? {
        val end = detection.startIndex.coerceIn(0, candles.size)
        val start = (end - 30).coerceAtLeast(0)
        if (end - start < 5) return null
        val prior = candles.subList(start, end)
        val height = (prior.maxOf { it.high } - prior.minOf { it.low })
        return height.takeIf { it.isFinite() && it > 0.0 }
    }
}
