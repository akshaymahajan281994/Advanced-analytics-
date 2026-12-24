package com.akshay.nseema

import kotlin.math.abs
import kotlin.math.max

/**
 * Independent candlestick-pattern detector.
 *
 * Patterns describe candle geometry only. They do not create trade signals,
 * targets, stops, or chart-pattern eligibility rules.
 */
internal object CandlestickPatternEngine {
    enum class Type {
        BULLISH_ENGULFING, BEARISH_ENGULFING, HAMMER, SHOOTING_STAR, DOJI,
        MORNING_STAR, EVENING_STAR, PIERCING_PATTERN, DARK_CLOUD_COVER, INSIDE_BAR
    }

    enum class Direction { BULLISH, BEARISH, NEUTRAL }

    data class Candle(
        val timestamp: Long,
        val open: Double,
        val high: Double,
        val low: Double,
        val close: Double,
        val volume: Double = 0.0
    ) {
        fun isValid(): Boolean = timestamp > 0L &&
            listOf(open, high, low, close, volume).all { it.isFinite() } &&
            open > 0.0 && high > 0.0 && low > 0.0 && close > 0.0 &&
            high >= max(open, max(close, low)) && low <= minOf(open, close) &&
            volume >= 0.0
    }

    data class Detection(
        val type: Type,
        val direction: Direction,
        val startIndex: Int,
        val endIndex: Int,
        val startTimestamp: Long,
        val detectedTimestamp: Long,
        val detectorVersion: Int = DETECTOR_VERSION
    )

    fun detect(candles: List<Candle>): List<Detection> {
        if (candles.size < 2 || candles.any { !it.isValid() }) return emptyList()
        val found = mutableListOf<Detection>()
        for (i in candles.indices) {
            val current = candles[i]
            val previous = candles.getOrNull(i - 1)
            val twoBack = candles.getOrNull(i - 2)

            fun add(type: Type, direction: Direction, start: Int = i) {
                found += Detection(type, direction, start, i, candles[start].timestamp,
                    current.timestamp)
            }

            if (previous != null) {
                val pBodyLow = minOf(previous.open, previous.close)
                val pBodyHigh = max(previous.open, previous.close)
                val cBodyLow = minOf(current.open, current.close)
                val cBodyHigh = max(current.open, current.close)

                if (isBearish(previous) && isBullish(current) &&
                    cBodyLow <= pBodyLow && cBodyHigh >= pBodyHigh &&
                    body(current) > body(previous)) {
                    add(Type.BULLISH_ENGULFING, Direction.BULLISH)
                }
                if (isBullish(previous) && isBearish(current) &&
                    cBodyLow <= pBodyLow && cBodyHigh >= pBodyHigh &&
                    body(current) > body(previous)) {
                    add(Type.BEARISH_ENGULFING, Direction.BEARISH)
                }
                if (current.high < previous.high && current.low > previous.low) {
                    add(Type.INSIDE_BAR, Direction.NEUTRAL)
                }
                val previousMidpoint = (previous.open + previous.close) / 2.0
                if (isBearish(previous) && isBullish(current) &&
                    current.open < previous.low && current.close > previousMidpoint &&
                    current.close < previous.open) {
                    add(Type.PIERCING_PATTERN, Direction.BULLISH, i - 1)
                }
                if (isBullish(previous) && isBearish(current) &&
                    current.open > previous.high && current.close < previousMidpoint &&
                    current.close > previous.open) {
                    add(Type.DARK_CLOUD_COVER, Direction.BEARISH, i - 1)
                }
            }

            val range = current.high - current.low
            if (range > 0.0) {
                val realBody = body(current)
                val upperWick = current.high - max(current.open, current.close)
                val lowerWick = minOf(current.open, current.close) - current.low
                if (realBody / range <= 0.10) add(Type.DOJI, Direction.NEUTRAL)
                if (realBody / range <= 0.35 && lowerWick >= realBody * 2.0 &&
                    upperWick <= realBody) {
                    add(Type.HAMMER, Direction.BULLISH)
                }
                if (realBody / range <= 0.35 && upperWick >= realBody * 2.0 &&
                    lowerWick <= realBody) {
                    add(Type.SHOOTING_STAR, Direction.BEARISH)
                }
            }

            if (twoBack != null && previous != null) {
                val firstMid = (twoBack.open + twoBack.close) / 2.0
                val previousSmall = body(previous) <= body(twoBack) * 0.60
                if (isBearish(twoBack) && previousSmall && isBullish(current) &&
                    current.close > firstMid) {
                    add(Type.MORNING_STAR, Direction.BULLISH, i - 2)
                }
                if (isBullish(twoBack) && previousSmall && isBearish(current) &&
                    current.close < firstMid) {
                    add(Type.EVENING_STAR, Direction.BEARISH, i - 2)
                }

            }
        }
        return found.sortedWith(compareBy<Detection> { it.endIndex }.thenBy { it.type.name })
    }

    private fun body(c: Candle): Double = abs(c.close - c.open)
    private fun isBullish(c: Candle): Boolean = c.close > c.open
    private fun isBearish(c: Candle): Boolean = c.close < c.open

    const val DETECTOR_VERSION = 1
}
