package com.akshay.nseema

import kotlin.math.abs
import kotlin.math.max

/**
 * Chronological, prefix-only validation of confirmed breakouts and breakdowns.
 *
 * Entry is the next candle open. Target and stop are the same ATR distance from
 * entry, so the result can be compared with entering on any candle (baseline).
 */
internal object PatternHistoricalValidationEngine {
    enum class Outcome { FAVOURABLE_FIRST, ADVERSE_FIRST, SAME_BAR, UNRESOLVED }

    private const val ATR_MULTIPLE = 1.5

    data class Event(
        val pattern: ChartPatternEngine.PatternType,
        val direction: ChartPatternEngine.Direction,
        val signalIndex: Int,
        val signalTimestamp: Long,
        val formationStartIndex: Int,
        val formationEndIndex: Int,
        val outcome: Outcome,
        val barsToResolution: Int?
    )

    data class Metrics(
        val detections: Int,
        val favourableFirst: Int,
        val adverseFirst: Int,
        val sameBar: Int,
        val unresolved: Int,
        val directionalPrecisionPct: Double?,
        val events: List<Event>
    )

    data class Report(
        val detectorVersion: Int,
        val splitIndex: Int,
        val training: Metrics,
        val holdout: Metrics,
        val trainingByPattern: Map<ChartPatternEngine.PatternType, Metrics>,
        val holdoutByPattern: Map<ChartPatternEngine.PatternType, Metrics>,
        val holdoutSufficient: Boolean,
        /** Same rule applied to every holdout candle, weighted by the signal direction mix. */
        val baselineHoldoutPrecisionPct: Double? = null
    )

    fun replay(
        candles: List<ChartPatternEngine.Candle>,
        horizonBars: Int = 20,
        trainingFraction: Double = 0.70,
        minimumHoldoutEvents: Int = 30,
        pivotSideBars: Int = 3,
        timeframe: String = "Daily",
        warmupBars: Int = 0,
        detectorWindowBars: Int = 300,
        onProgress: ((processedBars: Int, totalBars: Int) -> Unit)? = null,
        detector: (List<ChartPatternEngine.Candle>) -> List<ChartPatternEngine.Detection> =
            { prefix ->
                ChartPatternEngine.detect(
                    prefix, pivotSideBars, timeframe, includeAwayFromTrigger = true
                )
            }
    ): Report {
        require(horizonBars > 0) { "Horizon must be positive" }
        require(trainingFraction in 0.10..0.90) { "Training fraction must be between 0.10 and 0.90" }
        require(minimumHoldoutEvents >= 1) { "Minimum holdout events must be positive" }
        require(warmupBars >= 0) { "Warm-up bars cannot be negative" }
        require(detectorWindowBars >= 30) { "Detector window must contain at least 30 bars" }
        require(candles.all { it.isValid() }) { "Invalid OHLC candle data" }

        val eligibleBars = (candles.size - warmupBars).coerceAtLeast(0)
        val split = (warmupBars + eligibleBars * trainingFraction).toInt().coerceIn(1, candles.size)
        val seen = mutableSetOf<Triple<ChartPatternEngine.PatternType, Int, Int>>()
        val events = mutableListOf<Event>()
        val firstSignal = maxOf(29, warmupBars)
        val lastSignal = candles.lastIndex - horizonBars
        val totalBars = (lastSignal - firstSignal + 1).coerceAtLeast(0)

        for (signalIndex in firstSignal..lastSignal) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("Pattern validation cancelled")
            val windowStart = (signalIndex + 1 - detectorWindowBars).coerceAtLeast(0)
            val prefix = candles.subList(windowStart, signalIndex + 1)
            for (detection in detector(prefix)) {
                if (detection.detectedTimestamp != candles[signalIndex].timestamp) continue
                if (detection.startIndex !in 0..prefix.lastIndex ||
                    detection.endIndex !in detection.startIndex..prefix.lastIndex) continue
                // Only confirmed events are signals; the status gives the direction.
                val direction = when (detection.status) {
                    ChartPatternEngine.Status.BREAKOUT -> ChartPatternEngine.Direction.BULLISH
                    ChartPatternEngine.Status.BREAKDOWN -> ChartPatternEngine.Direction.BEARISH
                    else -> continue
                }
                val start = windowStart + detection.startIndex
                val end = windowStart + detection.endIndex
                if (!seen.add(Triple(detection.pattern, start, end))) continue
                val (outcome, bars) = resolve(
                    candles, signalIndex, horizonBars,
                    direction == ChartPatternEngine.Direction.BULLISH
                )
                events += Event(
                    detection.pattern, direction, signalIndex,
                    candles[signalIndex].timestamp, start, end, outcome, bars
                )
            }
            val processed = signalIndex - firstSignal + 1
            if (processed % 64 == 0 || processed == totalBars) {
                onProgress?.invoke(processed, totalBars)
                Thread.yield()
            }
        }

        val training = events.filter { it.signalIndex + horizonBars < split }
        val holdout = events.filter { it.signalIndex >= split }
        return Report(
            detectorVersion = ChartPatternEngine.DETECTOR_VERSION,
            splitIndex = split,
            training = metrics(training),
            holdout = metrics(holdout),
            trainingByPattern = training.groupBy { it.pattern }.mapValues { metrics(it.value) },
            holdoutByPattern = holdout.groupBy { it.pattern }.mapValues { metrics(it.value) },
            holdoutSufficient = holdout.size >= minimumHoldoutEvents,
            baselineHoldoutPrecisionPct =
                baseline(candles, maxOf(split, firstSignal), lastSignal, horizonBars, holdout)
        )
    }

    private fun resolve(
        candles: List<ChartPatternEngine.Candle>,
        signalIndex: Int,
        horizon: Int,
        bullish: Boolean
    ): Pair<Outcome, Int?> {
        val from = (signalIndex - 13).coerceAtLeast(1)
        if (signalIndex < from) return Outcome.UNRESOLVED to null
        val atr = (from..signalIndex).map { i ->
            val bar = candles[i]
            val previous = candles[i - 1].close
            max(bar.high - bar.low, max(abs(bar.high - previous), abs(bar.low - previous)))
        }.average()
        if (!atr.isFinite() || atr <= 0.0) return Outcome.UNRESOLVED to null

        val entry = candles[signalIndex + 1].open
        val upper = entry + ATR_MULTIPLE * atr
        val lower = entry - ATR_MULTIPLE * atr
        val end = (signalIndex + horizon).coerceAtMost(candles.lastIndex)
        for (i in signalIndex + 1..end) {
            val bar = candles[i]
            // A gap through a level is decided at the open.
            val gapUp = bar.open >= upper
            val gapDown = bar.open <= lower
            val up = gapUp || (!gapDown && bar.high >= upper)
            val down = gapDown || (!gapUp && bar.low <= lower)
            if (!up && !down) continue
            val held = i - signalIndex
            if (up && down) return Outcome.SAME_BAR to held
            val favourable = if (bullish) up else down
            return (if (favourable) Outcome.FAVOURABLE_FIRST else Outcome.ADVERSE_FIRST) to held
        }
        return Outcome.UNRESOLVED to null
    }

    private fun baseline(
        candles: List<ChartPatternEngine.Candle>,
        from: Int,
        to: Int,
        horizon: Int,
        events: List<Event>
    ): Double? {
        if (events.isEmpty() || from > to) return null
        fun rate(bullish: Boolean): Double? {
            var wins = 0
            var resolved = 0
            for (i in from..to) {
                when (resolve(candles, i, horizon, bullish).first) {
                    Outcome.FAVOURABLE_FIRST -> { wins++; resolved++ }
                    Outcome.ADVERSE_FIRST, Outcome.SAME_BAR -> resolved++
                    Outcome.UNRESOLVED -> Unit
                }
            }
            return if (resolved > 0) wins * 100.0 / resolved else null
        }
        val bullishShare =
            events.count { it.direction == ChartPatternEngine.Direction.BULLISH }.toDouble() / events.size
        val long = rate(true) ?: return null
        val short = rate(false) ?: return null
        return long * bullishShare + short * (1 - bullishShare)
    }

    private fun metrics(events: List<Event>): Metrics {
        val favourable = events.count { it.outcome == Outcome.FAVOURABLE_FIRST }
        val adverse = events.count { it.outcome == Outcome.ADVERSE_FIRST }
        val same = events.count { it.outcome == Outcome.SAME_BAR }
        val unresolved = events.count { it.outcome == Outcome.UNRESOLVED }
        // Same-bar hits count against the signal, matching the stop-first rule.
        val resolved = favourable + adverse + same
        return Metrics(
            detections = events.size,
            favourableFirst = favourable,
            adverseFirst = adverse,
            sameBar = same,
            unresolved = unresolved,
            directionalPrecisionPct = if (resolved > 0) favourable * 100.0 / resolved else null,
            events = events
        )
    }
}