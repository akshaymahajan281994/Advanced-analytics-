package com.akshay.nseema

import kotlin.math.max
import kotlin.math.min

/**
 * Historical pattern-behaviour study.
 *
 * Measures post-detection price excursions and structural resolution only.
 * It deliberately has no entry, stop, target, win-rate, or trade recommendation.
 * The caller is responsible for supplying occurrences detected without
 * looking beyond each occurrence's signalIndex.
 */
internal object PatternBehaviorStudyEngine {
    enum class Direction { BULLISH, BEARISH, NEUTRAL }
    enum class Resolution { UPPER_FIRST, LOWER_FIRST, BOTH_SAME_CANDLE, UNRESOLVED }

    data class Candle(
        val timestamp: Long,
        val open: Double,
        val high: Double,
        val low: Double,
        val close: Double
    ) {
        fun isValid(): Boolean = timestamp > 0L &&
            listOf(open, high, low, close).all { it.isFinite() && it > 0.0 } &&
            high >= max(open, max(close, low)) && low <= min(open, close)
    }

    data class Occurrence(
        val signalIndex: Int,
        val direction: Direction,
        val upperBoundary: Double,
        val lowerBoundary: Double
    )

    data class Observation(
        val signalIndex: Int,
        val horizonBars: Int,
        val favourableExcursionPct: Double?,
        val adverseExcursionPct: Double?,
        val upsideExcursionPct: Double,
        val downsideExcursionPct: Double,
        val barsToFavourableExtreme: Int?,
        val barsToAdverseExtreme: Int?,
        val resolution: Resolution,
        val barsToResolution: Int?
    )

    data class Summary(
        val horizonBars: Int,
        val sampleCount: Int,
        val averageFavourableExcursionPct: Double?,
        val medianFavourableExcursionPct: Double?,
        val averageAdverseExcursionPct: Double?,
        val medianAdverseExcursionPct: Double?,
        val averageUpsideExcursionPct: Double?,
        val averageDownsideExcursionPct: Double?,
        val upperFirstCount: Int,
        val lowerFirstCount: Int,
        val bothSameCandleCount: Int,
        val unresolvedCount: Int,
        val averageBarsToResolution: Double?,
        val observations: List<Observation>
    )

    data class Result(
        val detectorVersion: Int,
        val horizons: List<Summary>,
        val sampleQuality: String
    )

    fun study(
        candles: List<Candle>,
        occurrences: List<Occurrence>,
        horizons: List<Int> = DEFAULT_HORIZONS
    ): Result {
        require(candles.all { it.isValid() }) { "Invalid OHLC candle data" }
        require(horizons.isNotEmpty() && horizons.all { it > 0 }) { "Horizons must be positive" }
        require(occurrences.all {
            it.signalIndex in candles.indices &&
                it.upperBoundary.isFinite() && it.lowerBoundary.isFinite() &&
                it.upperBoundary > it.lowerBoundary
        }) { "Invalid pattern occurrence" }

        val summaries = horizons.distinct().sorted().map { horizon ->
            val observations = occurrences.mapNotNull { occurrence ->
                observe(candles, occurrence, horizon)
            }
            val favourable = observations.mapNotNull { it.favourableExcursionPct }.sorted()
            val adverse = observations.mapNotNull { it.adverseExcursionPct }.sorted()
            val resolutions = observations.filter { it.resolution != Resolution.UNRESOLVED }
            Summary(
                horizonBars = horizon,
                sampleCount = observations.size,
                averageFavourableExcursionPct = favourable.takeIf { it.isNotEmpty() }?.average(),
                medianFavourableExcursionPct = median(favourable),
                averageAdverseExcursionPct = adverse.takeIf { it.isNotEmpty() }?.average(),
                medianAdverseExcursionPct = median(adverse),
                averageUpsideExcursionPct = observations.takeIf { it.isNotEmpty() }?.map { it.upsideExcursionPct }?.average(),
                averageDownsideExcursionPct = observations.takeIf { it.isNotEmpty() }?.map { it.downsideExcursionPct }?.average(),
                upperFirstCount = observations.count { it.resolution == Resolution.UPPER_FIRST },
                lowerFirstCount = observations.count { it.resolution == Resolution.LOWER_FIRST },
                bothSameCandleCount = observations.count { it.resolution == Resolution.BOTH_SAME_CANDLE },
                unresolvedCount = observations.count { it.resolution == Resolution.UNRESOLVED },
                averageBarsToResolution = resolutions.mapNotNull { it.barsToResolution?.toDouble() }
                    .takeIf { it.isNotEmpty() }?.average(),
                observations = observations
            )
        }
        return Result(DETECTOR_VERSION, summaries, sampleQuality(occurrences.size))
    }

    private fun observe(bars: List<Candle>, occurrence: Occurrence, horizon: Int): Observation? {
        val start = occurrence.signalIndex + 1
        if (start > bars.lastIndex) return null
        val end = min(bars.lastIndex, occurrence.signalIndex + horizon)
        if (end < start) return null
        val base = bars[occurrence.signalIndex].close
        var maxHigh = 0.0
        var minLow = 0.0
        var maxHighAt = 0
        var minLowAt = 0
        var resolution = Resolution.UNRESOLVED
        var resolutionBars: Int? = null

        for (i in start..end) {
            val bar = bars[i]
            val up = (bar.high / base - 1.0) * 100.0
            val down = (1.0 - bar.low / base) * 100.0
            if (i == start || up > maxHigh) { maxHigh = up; maxHighAt = i - occurrence.signalIndex }
            if (i == start || down > minLow) { minLow = down; minLowAt = i - occurrence.signalIndex }
            if (resolution == Resolution.UNRESOLVED) {
                val upper = bar.close > occurrence.upperBoundary
                val lower = bar.close < occurrence.lowerBoundary
                if (upper || lower) {
                    resolution = when {
                        upper && lower -> Resolution.BOTH_SAME_CANDLE
                        upper -> Resolution.UPPER_FIRST
                        else -> Resolution.LOWER_FIRST
                    }
                    resolutionBars = i - occurrence.signalIndex
                }
            }
        }

        val favourable = when (occurrence.direction) {
            Direction.BULLISH -> maxHigh
            Direction.BEARISH -> minLow
            Direction.NEUTRAL -> null
        }
        val adverse = when (occurrence.direction) {
            Direction.BULLISH -> minLow
            Direction.BEARISH -> maxHigh
            Direction.NEUTRAL -> null
        }
        return Observation(
            occurrence.signalIndex, horizon, favourable, adverse, maxHigh, minLow,
            when (occurrence.direction) {
                Direction.BULLISH -> maxHighAt
                Direction.BEARISH -> minLowAt
                Direction.NEUTRAL -> null
            },
            when (occurrence.direction) {
                Direction.BULLISH -> minLowAt
                Direction.BEARISH -> maxHighAt
                Direction.NEUTRAL -> null
            },
            resolution, resolutionBars
        )
    }

    private fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val middle = values.size / 2
        return if (values.size % 2 == 0) (values[middle - 1] + values[middle]) / 2.0
        else values[middle]
    }

    private fun sampleQuality(count: Int): String = when {
        count < 5 -> "Extremely limited"
        count < 20 -> "Limited"
        count < 50 -> "Moderate; uncertainty remains"
        else -> "Larger sample; not automatically reliable"
    }

    val DEFAULT_HORIZONS = listOf(1, 3, 5, 10, 20, 30)
    const val DETECTOR_VERSION = 1
}
