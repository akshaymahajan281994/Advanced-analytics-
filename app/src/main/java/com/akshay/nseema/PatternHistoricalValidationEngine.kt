package com.akshay.nseema

/**
 * Chronological, prefix-only validation of chart-pattern detections.
 *
 * The detector is invoked repeatedly with candles ending at the current bar.
 * Each (pattern, formation start, formation end) is recorded only once.
 * Outcomes are measured strictly after the detection bar. The chronological
 * holdout is never used to choose detector thresholds.
 */
internal object PatternHistoricalValidationEngine {
    enum class Outcome { FAVOURABLE_FIRST, ADVERSE_FIRST, SAME_BAR, UNRESOLVED }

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
        val holdoutSufficient: Boolean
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
            { prefix -> ChartPatternEngine.detect(prefix, pivotSideBars, timeframe) }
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
        val allEvents = mutableListOf<Event>()

        // The detector only needs its bounded structural lookback. Replaying
        // the entire prefix on every bar made long histories quadratic in work
        // and repeatedly allocated large temporary lists. Keep absolute indices
        // when recording events, while passing a rolling window to the detector.
        val firstSignal = maxOf(29, warmupBars)
        val lastSignal = candles.lastIndex - horizonBars
        val totalBars = (lastSignal - firstSignal + 1).coerceAtLeast(0)
        for (signalIndex in firstSignal..lastSignal) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("Pattern validation cancelled")
            val windowStart = (signalIndex + 1 - detectorWindowBars).coerceAtLeast(0)
            val prefix = candles.subList(windowStart, signalIndex + 1)
            val detections = detector(prefix)
            for (detection in detections) {
                if (detection.detectedTimestamp != candles[signalIndex].timestamp) continue
                if (detection.startIndex !in 0..prefix.lastIndex ||
                    detection.endIndex !in detection.startIndex..prefix.lastIndex) continue
                val absoluteStart = windowStart + detection.startIndex
                val absoluteEnd = windowStart + detection.endIndex
                val key = Triple(detection.pattern, absoluteStart, absoluteEnd)
                if (!seen.add(key)) continue
                val (outcome, barsToResolution) = resolve(
                    candles, signalIndex, horizonBars, detection.direction,
                    detection.upperBoundary, detection.lowerBoundary
                )
                allEvents += Event(
                    detection.pattern, detection.direction, signalIndex,
                    candles[signalIndex].timestamp, absoluteStart,
                    absoluteEnd, outcome, barsToResolution
                )
            }
            val processed = signalIndex - firstSignal + 1
            if (processed % 64 == 0 || processed == totalBars) {
                onProgress?.invoke(processed, totalBars)
                Thread.yield()
            }
        }

        // Training events must finish their entire evaluation horizon before
        // the holdout begins. Holdout events are evaluated only inside holdout.
        val trainingEvents = allEvents.filter { it.signalIndex + horizonBars < split }
        val holdoutEvents = allEvents.filter { it.signalIndex >= split }
        return Report(
            detectorVersion = ChartPatternEngine.DETECTOR_VERSION,
            splitIndex = split,
            training = metrics(trainingEvents),
            holdout = metrics(holdoutEvents),
            trainingByPattern = groupedMetrics(trainingEvents),
            holdoutByPattern = groupedMetrics(holdoutEvents),
            holdoutSufficient = holdoutEvents.size >= minimumHoldoutEvents
        )
    }

    private fun resolve(
        candles: List<ChartPatternEngine.Candle>,
        signalIndex: Int,
        horizon: Int,
        direction: ChartPatternEngine.Direction,
        upper: Double,
        lower: Double
    ): Pair<Outcome, Int?> {
        if (!upper.isFinite() || !lower.isFinite() || upper <= lower) {
            return Outcome.UNRESOLVED to null
        }
        val end = (signalIndex + horizon).coerceAtMost(candles.lastIndex)
        for (i in signalIndex + 1..end) {
            val bar = candles[i]
            // OHLC touch ordering is unknowable within a candle. If both
            // boundaries trade during the same bar, count it as ambiguous
            // instead of using the close to manufacture a directional winner.
            val up = bar.high > upper
            val down = bar.low < lower
            if (up || down) {
                if (up && down) return Outcome.SAME_BAR to (i - signalIndex)
                val favourable = when (direction) {
                    ChartPatternEngine.Direction.BULLISH -> up
                    ChartPatternEngine.Direction.BEARISH -> down
                    ChartPatternEngine.Direction.NEUTRAL -> true
                }
                return (if (favourable) Outcome.FAVOURABLE_FIRST else Outcome.ADVERSE_FIRST) to
                    (i - signalIndex)
            }
        }
        return Outcome.UNRESOLVED to null
    }

    private fun groupedMetrics(events: List<Event>): Map<ChartPatternEngine.PatternType, Metrics> =
        events.groupBy { it.pattern }.mapValues { (_, patternEvents) -> metrics(patternEvents) }

    private fun metrics(events: List<Event>): Metrics {
        val favourable = events.count { it.outcome == Outcome.FAVOURABLE_FIRST }
        val adverse = events.count { it.outcome == Outcome.ADVERSE_FIRST }
        val same = events.count { it.outcome == Outcome.SAME_BAR }
        val unresolved = events.count { it.outcome == Outcome.UNRESOLVED }
        val resolvedDirectional = favourable + adverse
        return Metrics(
            detections = events.size,
            favourableFirst = favourable,
            adverseFirst = adverse,
            sameBar = same,
            unresolved = unresolved,
            directionalPrecisionPct = if (resolvedDirectional > 0)
                favourable.toDouble() / resolvedDirectional * 100.0 else null,
            events = events
        )
    }
}
