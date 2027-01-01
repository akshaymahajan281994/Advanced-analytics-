package com.akshay.nseema

import java.util.Locale

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Independent, price-structure based chart-pattern detector.
 *
 * This module deliberately contains no trade entries, stops, targets, R:R gates,
 * or broker calls. It only describes observable formations and their status.
 * Pivots are confirmed using bars on both sides; callers should pass completed
 * candles when they want non-intrabar, reproducible detections.
 */
internal object ChartPatternEngine {
    // Volume grades are descriptive analytics only. They must never gate
    // price-based breakout/breakdown classification.
    private const val STRONG_VOLUME_RATIO = 2.0
    private const val GOOD_VOLUME_RATIO = 1.5
    private const val NORMAL_VOLUME_RATIO = 0.8

    /** Retest formations describe reactions at support/resistance, not neckline breaks. */
    internal fun isRetestPattern(type: PatternType): Boolean = when (type) {
        PatternType.BULLISH_SUPPORT_RETEST,
        PatternType.BEARISH_RESISTANCE_RETEST,
        PatternType.BULLISH_BREAKOUT_RETEST,
        PatternType.BEARISH_BREAKDOWN_RETEST,
        PatternType.BULLISH_TRENDLINE_RETEST,
        PatternType.BEARISH_TRENDLINE_RETEST -> true
        else -> false
    }

    enum class PatternType {
        DOUBLE_TOP, DOUBLE_BOTTOM, HEAD_AND_SHOULDERS, INVERSE_HEAD_AND_SHOULDERS,
        ASCENDING_TRIANGLE, DESCENDING_TRIANGLE, SYMMETRICAL_TRIANGLE, RECTANGLE,
        BULLISH_SUPPORT_RETEST, BEARISH_RESISTANCE_RETEST,
        BULLISH_BREAKOUT_RETEST, BEARISH_BREAKDOWN_RETEST,
        BULLISH_FLAG, BEARISH_FLAG, BULLISH_PENNANT, BEARISH_PENNANT,
        BULLISH_TRENDLINE_RETEST, BEARISH_TRENDLINE_RETEST,
        BULLISH_TRENDLINE_REVERSAL, BEARISH_TRENDLINE_REVERSAL,
        RISING_CHANNEL, FALLING_CHANNEL, RISING_WEDGE, FALLING_WEDGE,
        CUP_AND_HANDLE, INVERSE_CUP_AND_HANDLE, BROADENING_TOP, BROADENING_BOTTOM,
        VOLATILITY_COMPRESSION
    }

    enum class Status { DETECTED, READY_TO_BREAK_OUT, BREAKOUT, READY_TO_BREAK_DOWN, BREAKDOWN, FAILED_BREAKOUT, FAILED_BREAKDOWN, INVALIDATED }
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
            high >= max(open, max(close, low)) && low <= min(open, min(close, high)) &&
            volume >= 0.0
    }

    data class SwingPoint(val index: Int, val price: Double, val isHigh: Boolean, val confirmedIndex: Int = index)

    data class Detection(
        val pattern: PatternType,
        val direction: Direction,
        val status: Status,
        val startIndex: Int,
        val endIndex: Int,
        val startTimestamp: Long,
        val detectedTimestamp: Long,
        val upperBoundary: Double,
        val lowerBoundary: Double,
        val neckline: Double?,
        val latestClose: Double,
        val atr: Double,
        val upperDistancePct: Double,
        val lowerDistancePct: Double,
        val upperDistanceAtr: Double,
        val lowerDistanceAtr: Double,
        val proximityLabel: String,
        val volumeRatio: Double?,
        val swingPoints: List<SwingPoint>,
        val volumeTrendRatio: Double? = null,
        val volumePressurePct: Double? = null,
        val volumeScore: Int = 0,
        val volumeLabel: String = "Volume unavailable",
        val qualityScore: Int = 0,
        val detectorVersion: Int = DETECTOR_VERSION,
        val timeframe: String = "Daily",
        val upperSlope: Double = 0.0,
        val lowerSlope: Double = 0.0,
        val endTimestamp: Long = 0L
    )

    private data class Candidate(
        val type: PatternType,
        val direction: Direction,
        val start: Int,
        val end: Int,
        val upper: Double,
        val lower: Double,
        val neckline: Double?,
        val swings: List<SwingPoint>,
        val upperSlope: Double = 0.0,
        val lowerSlope: Double = 0.0
    )

    fun detect(candles: List<Candle>, pivotSideBars: Int = 3, timeframe: String = "Daily", includeAwayFromTrigger: Boolean = false): List<Detection> {
        // Balanced mode combines sensitive, standard and structural pivots.
        // Each pivot is confirmed independently; merging by candle index keeps
        // alternate views of the same swing from manufacturing duplicate points.
        if (candles.size < MIN_HISTORY_BARS || pivotSideBars < 2) return emptyList()
        if (candles.any { !it.isValid() }) return emptyList()
        // Swing geometry is meaningless when bars are duplicated or out of order.
        if (candles.zipWithNext().any { (a, b) -> b.timestamp <= a.timestamp }) return emptyList()
        val pivots = listOf(2, pivotSideBars, 4).distinct()
            .flatMap { confirmedPivots(candles, it) }
            .distinctBy { it.index to it.isHigh }
            .sortedBy { it.index }
            .let { merged ->
                val collapsed = mutableListOf<SwingPoint>()
                merged.forEach { point ->
                    val previous = collapsed.lastOrNull()
                    if (previous != null && previous.isHigh == point.isHigh) {
                        val keepPoint = if (point.isHigh) {
                            if (point.price >= previous.price) point else previous
                        } else {
                            if (point.price <= previous.price) point else previous
                        }
                        collapsed[collapsed.lastIndex] = keepPoint
                    } else collapsed += point
                }
                collapsed
            }
        // Three confirmed pivots are sufficient for double tops/bottoms; each other detector enforces its own structural minimum.
        if (pivots.size < 3) return emptyList()
        val atr = wilderAtr(candles, 14)
        if (atr <= 0.0 || !atr.isFinite()) return emptyList()
        val candidates = mutableListOf<Candidate>()

        addDoublePatterns(candles, pivots, candidates, timeframe)
        addHeadShoulders(candles, pivots, candidates)
        addTriangleAndRectangle(candles, pivots, candidates, timeframe)
        addPriceActionPatterns(candles, pivots, candidates)
        addImpulseConsolidationPatterns(candles, pivots, candidates)
        addCupAndHandlePatterns(candles, pivots, candidates)
        addBroadeningPatterns(candles, pivots, candidates)
        addVolatilityCompression(candles, candidates)

        // A formation must still be structurally current. Old pivots are not
        // recycled as fresh signals simply because price later revisits a level.
        val detections = candidates
            .distinctBy { Triple(it.type, it.start, it.end) }
            // Age starts when the final swing is actually confirmed, not when
            // its pivot first occurred. This avoids giving delayed pivots a
            // false freshness window.
            .filter { candidate ->
                val confirmedAt = candidate.swings.maxOfOrNull { it.confirmedIndex } ?: candidate.end
                // Discovery widens trigger distance only; stale formations remain excluded.
                candles.lastIndex - confirmedAt <= maxFormationAgeBars(timeframe)
            }
            .filter { candidate -> passesPatternGeometry(candles, candidate, timeframe) }
            // Structural invalidation (e.g. a double top broken by a later
            // higher high) remains a hard rejection. Neckline recrosses are
            // different: they are retained as lifecycle-negated records.
            .filterNot { candidate ->
                isOppositeBoundaryInvalidated(candidate.direction, candles, candidate.end,
                    candidate.upper, candidate.lower, atr)
            }
            .mapNotNull { candidate -> toDetection(candles, candidate, atr, timeframe) }
            // Hard eligibility gate before results leave the engine. Quality score
            // cannot rescue a distant or invalidated formation.
            .filter { detection ->
                val trigger = detection.neckline?.takeIf { it.isFinite() && it > 0.0 }
                    ?: when (detection.direction) {
                        Direction.BULLISH -> detection.upperBoundary
                        Direction.BEARISH -> detection.lowerBoundary
                        Direction.NEUTRAL -> if (abs(detection.upperBoundary - detection.latestClose) <=
                            abs(detection.latestClose - detection.lowerBoundary)) detection.upperBoundary else detection.lowerBoundary
                    }
                includeAwayFromTrigger || isDisplayEligible(detection.status, detection.direction, detection.latestClose, trigger, detection.pattern)
            }
        // Do not suppress overlapping but distinct formations. Two patterns
        // can share pivots and still be independently valid (e.g. a triangle
        // nested inside a channel). Only exact same-pattern duplicates above
        // are collapsed; consumers can rank the complete candidate set.
        return detections.sortedWith(
            compareBy<Detection> {
                // Prefer complete triangle/rectangle structures over shorter
                // overlapping windows describing the same visible formation.
                if (it.pattern in setOf(
                        PatternType.ASCENDING_TRIANGLE, PatternType.DESCENDING_TRIANGLE,
                        PatternType.SYMMETRICAL_TRIANGLE, PatternType.RECTANGLE
                    )) -it.swingPoints.size else 0
            }
                .thenBy { min(it.upperDistanceAtr, it.lowerDistanceAtr) }
                .thenByDescending { it.qualityScore }
                .thenByDescending { it.detectedTimestamp }
        )
    }

    /**
     * Build a volatility-normalized alternating swing sequence.
     *
     * Local extrema are only raw pivot candidates. Consecutive highs (or lows)
     * are collapsed to the more extreme point, and a direction change is kept
     * only when the reversal is material relative to ATR at that point. This
     * prevents small candle noise from becoming artificial pattern geometry.
     */
    internal fun confirmedPivots(bars: List<Candle>, side: Int): List<SwingPoint> {
        if (side < 2 || bars.size < side * 2 + 5) return emptyList()
        val raw = mutableListOf<SwingPoint>()
        for (i in side until bars.size - side) {
            val bar = bars[i]
            val isHigh = (1..side).all { bar.high > bars[i - it].high && bar.high >= bars[i + it].high }
            val isLow = (1..side).all { bar.low < bars[i - it].low && bar.low <= bars[i + it].low }
            // Outside bars are ambiguous: never manufacture two swings at one timestamp.
            if (isHigh.xor(isLow)) raw += SwingPoint(i, if (isHigh) bar.high else bar.low, isHigh, i + side)
        }
        if (raw.isEmpty()) return emptyList()

        // First collapse adjacent extrema of the same kind. This preserves the
        // most extreme high/low before applying reversal significance.
        val collapsed = mutableListOf<SwingPoint>()
        raw.forEach { point ->
            val previous = collapsed.lastOrNull()
            if (previous == null || previous.isHigh != point.isHigh) {
                collapsed += point
            } else {
                val moreExtreme = if (point.isHigh) point.price > previous.price else point.price < previous.price
                if (moreExtreme) collapsed[collapsed.lastIndex] = point
            }
        }

        // Filter shallow counter-swings without allowing a large impulse candle
        // to set an outsized ATR threshold for the entire following structure.
        val alternating = mutableListOf<SwingPoint>()
        collapsed.forEach { point ->
            val previous = alternating.lastOrNull()
            if (previous == null) {
                alternating += point
                return@forEach
            }
            if (previous.isHigh == point.isHigh) {
                val moreExtreme = if (point.isHigh) point.price > previous.price else point.price < previous.price
                if (moreExtreme) alternating[alternating.lastIndex] = point
                return@forEach
            }
            val localRanges = (max(1, previous.index - 13)..previous.index).map { index ->
                val candle = bars[index]
                val priorClose = bars[index - 1].close
                max(candle.high - candle.low,
                    max(abs(candle.high - priorClose), abs(candle.low - priorClose)))
            }.sorted()
            val medianRange = if (localRanges.isEmpty()) 0.0 else {
                val middle = localRanges.size / 2
                if (localRanges.size % 2 == 0) (localRanges[middle - 1] + localRanges[middle]) / 2.0
                else localRanges[middle]
            }
            // ATR ZigZag significance: require a 2x ATR reversal before
            // accepting the next swing. The median true-range fallback keeps
            // early-history pivots usable before a full Wilder ATR is seeded.
            val swingAtr = wilderAtr(bars.take(previous.index + 1), 14)
                .takeIf { it.isFinite() && it > 0.0 } ?: medianRange
            val minimumReversal = max(swingAtr * MIN_SWING_REVERSAL_ATR, previous.price * 0.001)
            if (abs(point.price - previous.price) >= minimumReversal) alternating += point
        }
        return alternating
    }

    private fun addDoublePatterns(bars: List<Candle>, pivots: List<SwingPoint>, out: MutableList<Candidate>, timeframe: String) {
        val maximumSpan = maxDoublePatternSpanBars(timeframe)
        val highs = pivots.filter { it.isHigh }
        val lows = pivots.filter { !it.isHigh }
        val recentHighs = highs.takeLast(12)
        for (i in 0 until recentHighs.lastIndex) for (j in i + 1 until recentHighs.size) {
            val a = recentHighs[i]; val b = recentHighs[j]
            if (b.index - a.index !in 12..maximumSpan) continue
            // Use volatility before the first peak: the pattern's own large
            // swings must not inflate ATR and then invalidate their depth.
            val formationAtr = wilderAtr(bars.take(a.index + 1), 14)
            if (formationAtr <= 0.0) continue
            if (abs(a.price - b.price) > max(a.price * 0.012, formationAtr * 0.55)) continue
            // Keep the formation candidate even if later price action negates it.
            // toDetection assigns INVALIDATED so the UI can explain the failure
            // instead of silently erasing the historical structure.
            // The neckline for a double top is the deepest confirmed trough between the two peaks.
            // A classical double top must be one uninterrupted High-Low-High
            // sequence. Do not skip intervening confirmed pivots and stitch
            // unrelated peaks together into a synthetic formation.
            val between = pivots.filter { it.index in (a.index + 1) until b.index }
            if (between.size != 1 || between.single().isHigh) continue
            val valley = between.single()
            if (min(a.price, b.price) - valley.price < max(formationAtr * 1.5, a.price * 0.025)) continue
            out += Candidate(PatternType.DOUBLE_TOP, Direction.BEARISH, a.index, b.index,
                max(a.price, b.price), valley.price, valley.price, listOf(a, valley, b))
        }
        // Require a confirmed intervening swing high: a raw maximum wick is not a neckline pivot.
        val recentLows = lows.takeLast(12)
        for (i in 0 until recentLows.lastIndex) for (j in i + 1 until recentLows.size) {
            val a = recentLows[i]; val b = recentLows[j]
            if (b.index - a.index !in 12..maximumSpan) continue
            val formationAtr = wilderAtr(bars.take(a.index + 1), 14)
            if (formationAtr <= 0.0) continue
            if (abs(a.price - b.price) > max(a.price * 0.012, formationAtr * 0.55)) continue
            // Retain later-negated bottoms; lifecycle classification below
            // marks them INVALIDATED and preserves their original structure.
            // A classical double bottom must be one uninterrupted Low-High-Low
            // sequence. Requiring the intervening pivot to be the only pivot
            // prevents a multi-swing rising base / triangle from being reduced
            // to a misleading two-support pattern.
            val between = pivots.filter { it.index in (a.index + 1) until b.index }
            if (between.size != 1 || !between.single().isHigh) continue
            val peak = between.single()
            if (peak.price - max(a.price, b.price) < max(formationAtr * 1.5, a.price * 0.025)) continue
            out += Candidate(PatternType.DOUBLE_BOTTOM, Direction.BULLISH, a.index, b.index,
                peak.price, min(a.price, b.price), peak.price, listOf(a, peak, b))
        }
    }

    private fun addHeadShoulders(bars: List<Candle>, pivots: List<SwingPoint>, out: MutableList<Candidate>) {
        val atr = wilderAtr(bars, 14)
        if (atr <= 0.0) return
        // A valid classical formation has five alternating pivots:
        // shoulder, neckline trough, head, neckline trough, shoulder.
        val ordered = pivots.sortedBy { it.index }
        for (i in 0..ordered.size - 5) {
            val p = ordered.subList(i, i + 5)
            val span1 = p[1].index - p[0].index
            val span2 = p[2].index - p[1].index
            val span3 = p[3].index - p[2].index
            val span4 = p[4].index - p[3].index
            if (listOf(span1, span2, span3, span4).any { it !in 3..45 }) continue
            // Both sides of the head should have comparable duration.
            // This rejects formations where the apparent right shoulder is
            // simply a distant unrelated pivot.
            val leftSideDuration = span1 + span2
            val rightSideDuration = span3 + span4
            val sideDurationRatio = min(leftSideDuration, rightSideDuration).toDouble() /
                max(leftSideDuration, rightSideDuration).coerceAtLeast(1)
            val balanced = min(span1, span2).toDouble() / max(span1, span2) >= 0.28 &&
                min(span3, span4).toDouble() / max(span3, span4) >= 0.28 &&
                sideDurationRatio >= 0.40
            if (!balanced) continue

            val isTop = p[0].isHigh && !p[1].isHigh && p[2].isHigh &&
                !p[3].isHigh && p[4].isHigh
            val isBottom = !p[0].isHigh && p[1].isHigh && !p[2].isHigh &&
                p[3].isHigh && !p[4].isHigh
            if (!isTop && !isBottom) continue

            val left = p[0].price
            val head = p[2].price
            val right = p[4].price
            val shoulderTolerance = max(head * 0.025, atr * 0.70)
            val headClearance = max(head * 0.015, atr * 1.20)
            val shouldersAligned = abs(left - right) <= shoulderTolerance
            val headDominant = if (isTop) head > max(left, right) + headClearance
                else head < min(left, right) - headClearance
            if (!shouldersAligned || !headDominant) continue

            val neckLeft = p[1].price
            val neckRight = p[3].price
            val neckMean = (neckLeft + neckRight) / 2.0
            val neckSlopePct = abs(neckRight - neckLeft) / neckMean
            if (neckSlopePct > 0.035) continue
            val necklineAnchorsValid = if (isTop) {
                neckLeft < left - atr * 0.20 && neckRight < right - atr * 0.20
            } else {
                neckLeft > left + atr * 0.20 && neckRight > right + atr * 0.20
            }
            if (!necklineAnchorsValid) continue
            // The trigger is the neckline projected to the latest candle,
            // not the midpoint of two historical reactions. This keeps
            // readiness and breakout classification correct for sloped necklines.
            val neckSlopePerBar = (neckRight - neckLeft) /
                (p[3].index - p[1].index).toDouble()
            val necklineNow = neckRight + neckSlopePerBar *
                (bars.lastIndex - p[3].index).coerceAtMost(MAX_FORMATION_AGE_BARS)
            if (!necklineNow.isFinite() || necklineNow <= 0.0) continue
            if (isTop) {
                if (neckMean >= min(left, right) - atr * 0.25) continue
                out += Candidate(PatternType.HEAD_AND_SHOULDERS, Direction.BEARISH,
                    p.first().index, p.last().index, head, necklineNow, necklineNow, p.toList())
            } else {
                if (neckMean <= max(left, right) + atr * 0.25) continue
                out += Candidate(PatternType.INVERSE_HEAD_AND_SHOULDERS, Direction.BULLISH,
                    p.first().index, p.last().index, necklineNow, head, necklineNow, p.toList())
            }
        }
    }

    private fun addTriangleAndRectangle(bars: List<Candle>, pivots: List<SwingPoint>, out: MutableList<Candidate>, timeframe: String) {
        val atr = wilderAtr(bars, 14)
        if (atr <= 0.0) return
        // Share volatility-scaled tolerance between construction and validation.
        val tol = max(atr * 0.35, bars.last().close * 0.003)
        val minimumSpan = minimumTriangleSpanBars(timeframe)
        val found = mutableListOf<Candidate>()
        for (side in listOf(2, 3, 4)) {
            val p = confirmedPivots(bars, side).filter { it.index >= bars.lastIndex - 90 }
            for (skip in 0..2) for (n in 4..8) {
                val w = p.dropLast(skip).takeLast(n)
                if (w.size < n) continue
                val start = w.first().index
                val end = w.last().index
                val span = end - start
                if (span < minimumSpan) continue
                // Correct incomplete pivot selection before classifying the structure.
                // A candle with a materially higher high / lower low inside the candidate
                // window must become an anchor candidate instead of being silently ignored.
                val corrected = w.toMutableList()
                repeat(4) {
                    val currentHighs = corrected.filter { it.isHigh }
                    val currentLows = corrected.filter { !it.isHigh }
                    if (currentHighs.size < 2 || currentLows.size < 2) return@repeat
                    val currentUpper = fitLine(currentHighs)
                    val currentLower = fitLine(currentLows)
                    val missingHigh = (start..end).asSequence()
                        .filter { index -> corrected.none { it.index == index && it.isHigh } }
                        .map { index -> SwingPoint(index, bars[index].high, true, index) }
                        .filter { point -> point.price > currentUpper.at(point.index) + tol }
                        .maxByOrNull { it.price - currentUpper.at(it.index) }
                    val missingLow = (start..end).asSequence()
                        .filter { index -> corrected.none { it.index == index && !it.isHigh } }
                        .map { index -> SwingPoint(index, bars[index].low, false, index) }
                        .filter { point -> point.price < currentLower.at(point.index) - tol }
                        .minByOrNull { it.price - currentLower.at(it.index) }
                    if (missingHigh == null && missingLow == null) return@repeat
                    missingHigh?.let { corrected += it }
                    missingLow?.let { corrected += it }
                }
                val structuralSwings = corrected.distinctBy { it.index to it.isHigh }.sortedBy { it.index }
                val highs = structuralSwings.filter { it.isHigh }
                val lows = structuralSwings.filter { !it.isHigh }
                if (highs.size < 2 || lows.size < 2) continue
                val up = fitLine(highs)
                val lo = fitLine(lows)
                // R² is meaningful for sloped boundaries. A flat ceiling/floor
                // has almost no variance by design, so its ATR residual check below
                // is the appropriate quality test instead.
                if (abs(up.slope * span) > atr * 0.8 && up.rSquared < 0.70) continue
                if (abs(lo.slope * span) > atr * 0.8 && lo.rSquared < 0.70) continue
                // If material extremes remain outside after re-anchoring, the
                // candidate is structurally inconsistent and must be rejected.
                if (highs.any { it.price > up.at(it.index) + tol } ||
                    lows.any { it.price < lo.at(it.index) - tol }) continue
                val window = bars.subList(start, end + 1)
                // Wicks may briefly probe a boundary in a valid formation.
                // Reject repeated candle-body closes outside the structure instead.
                val boundaryBreaches = window.withIndex().count { (offset, candle) ->
                    val index = start + offset
                    candle.close > up.at(index) + tol || candle.close < lo.at(index) - tol
                }
                if (boundaryBreaches > max(2, window.size / 6)) continue
                val upMove = up.slope * span
                val loMove = lo.slope * span
                // Rectangle boundaries must remain nearly horizontal over the full formation.
                val upFlat = abs(upMove) <= atr * 0.35
                val loFlat = abs(loMove) <= atr * 0.35
                val startW = up.at(start) - lo.at(start)
                val endW = up.at(end) - lo.at(end)
                if (startW < atr * 1.5 || endW <= 0.0) continue
                val type = when {
                    upFlat && loFlat -> PatternType.RECTANGLE
                    upFlat && loMove > atr * 0.8 -> PatternType.ASCENDING_TRIANGLE
                    loFlat && upMove < -atr * 0.8 -> PatternType.DESCENDING_TRIANGLE
                    up.slope < 0 && lo.slope > 0 && endW < startW * 0.82 -> PatternType.SYMMETRICAL_TRIANGLE
                    else -> continue
                }
                val dir = when (type) {
                    PatternType.ASCENDING_TRIANGLE -> Direction.BULLISH
                    PatternType.DESCENDING_TRIANGLE -> Direction.BEARISH
                    else -> Direction.NEUTRAL
                }
                val neck = when (dir) {
                    Direction.BULLISH -> up.at(end)
                    Direction.BEARISH -> lo.at(end)
                    Direction.NEUTRAL -> null
                }
                found += Candidate(type, dir, start, end, up.at(end), lo.at(end), neck, structuralSwings, up.slope, lo.slope)
            }
        }
        found.groupBy { it.type }.values.forEach { group ->
            out += group.maxWith(compareBy<Candidate> { it.end }.thenBy { it.swings.size })
        }
    }
    private fun collapseConsecutivePivots(points: List<SwingPoint>): List<SwingPoint> {
        val result = mutableListOf<SwingPoint>()
        points.sortedBy { it.index }.forEach { point ->
            val previous = result.lastOrNull()
            if (previous == null || previous.isHigh != point.isHigh) {
                result += point
            } else {
                val moreExtreme = if (point.isHigh) point.price > previous.price else point.price < previous.price
                if (moreExtreme) result[result.lastIndex] = point
            }
        }
        return result
    }

    /**
     * Rounded base + handle recognition. The left rim, rounded recovery and
     * pullback handle are required; a generic U-shaped price series alone is
     * not enough to produce a candidate.
     */
    private fun addCupAndHandlePatterns(
        bars: List<Candle>, pivots: List<SwingPoint>, out: MutableList<Candidate>
    ) {
        val atr = wilderAtr(bars, 14)
        if (atr <= 0.0) return
        val highs = pivots.filter { it.isHigh }.takeLast(12)
        val lows = pivots.filter { !it.isHigh }.takeLast(12)
        if (highs.size < 3 || lows.size < 2) return
        val end = bars.lastIndex
        for (i in 0 until highs.size - 2) {
            val left = highs[i]
            for (j in i + 1 until highs.size) {
                val right = highs[j]
                val span = right.index - left.index
                if (span !in 18..100) continue
                val trough = lows.filter { it.index in (left.index + 1) until right.index }
                    .minByOrNull { it.price } ?: continue
                val rim = (left.price + right.price) / 2.0
                val rimTolerance = max(rim * 0.035, atr * 1.0)
                val depth = rim - trough.price
                if (abs(left.price - right.price) > rimTolerance ||
                    depth < max(atr * 2.0, rim * 0.045)) continue
                val handleStart = right.index
                val firstRimBreak = (right.index + 1 until bars.size).firstOrNull { bars[it].close > rim }
                val handleEnd = (firstRimBreak?.minus(1) ?: bars.lastIndex)
                val handleBars = if (handleEnd > handleStart) bars.subList(handleStart + 1, handleEnd + 1) else emptyList()
                if (handleBars.size !in 3..15) continue
                val handleLow = handleBars.minOf { it.low }
                val handleHigh = handleBars.maxOf { it.high }
                val handleDepth = rim - handleLow
                val handleRange = handleHigh - handleLow
                val handleDrift = (handleBars.last().close - handleBars.first().close) / rim
                val handleStartDistance = abs(handleBars.first().close - rim)
                val handleCloseToRim = handleBars.last().close >= rim - depth * 0.30
                // A handle must begin near the right rim and consolidate shallowly.
                // This rejects a steep V-shaped recovery/continuation leg masquerading
                // as the handle simply because its final range happens to be narrow.
                if (handleDepth < atr * 0.25 || handleDepth > depth * 0.35 ||
                    handleStartDistance > max(atr * 1.5, rim * 0.025) || !handleCloseToRim ||
                    handleLow < rim - depth * 0.35 || handleHigh > rim + atr * 0.35 ||
                    handleRange > max(depth * 0.45, atr * 1.8) || handleDrift > 0.015) continue
                out += Candidate(PatternType.CUP_AND_HANDLE, Direction.BULLISH,
                    left.index, end, max(rim, handleHigh), min(trough.price, handleLow),
                    rim, listOf(left, trough, right))
            }
        }
        for (i in 0 until lows.size - 2) {
            val left = lows[i]
            for (j in i + 1 until lows.size) {
                val right = lows[j]
                val span = right.index - left.index
                if (span !in 18..100) continue
                val peak = highs.filter { it.index in (left.index + 1) until right.index }
                    .maxByOrNull { it.price } ?: continue
                val rim = (left.price + right.price) / 2.0
                val depth = peak.price - rim
                if (abs(left.price - right.price) > max(rim * 0.035, atr) ||
                    depth < max(atr * 2.0, rim * 0.045)) continue
                val firstRimBreak = (right.index + 1 until bars.size).firstOrNull { bars[it].close < rim }
                val handleEnd = firstRimBreak?.minus(1) ?: bars.lastIndex
                val handleBars = if (handleEnd > right.index) bars.subList(right.index + 1, handleEnd + 1) else emptyList()
                if (handleBars.size !in 3..15) continue
                val handleHigh = handleBars.maxOf { it.high }
                val handleLow = handleBars.minOf { it.low }
                val handleDepth = handleHigh - rim
                val handleRange = handleHigh - handleLow
                val handleDrift = (handleBars.last().close - handleBars.first().close) / rim
                val handleStartDistance = abs(handleBars.first().close - rim)
                val handleCloseToRim = handleBars.last().close <= rim + depth * 0.30
                // Bearish inverse handle mirrors the shallow right-rim pause.
                if (handleDepth < atr * 0.25 || handleDepth > depth * 0.35 ||
                    handleStartDistance > max(atr * 1.5, rim * 0.025) || !handleCloseToRim ||
                    handleHigh > rim + depth * 0.35 || handleLow < rim - atr * 0.35 ||
                    handleRange > max(depth * 0.45, atr * 1.8) || handleDrift < -0.015) continue
                out += Candidate(PatternType.INVERSE_CUP_AND_HANDLE, Direction.BEARISH,
                    left.index, end, max(peak.price, handleHigh), min(rim, handleLow),
                    rim, listOf(left, peak, right))
            }
        }
    }

    /** Expanding swing envelopes with at least three alternating tests. */
    private fun addBroadeningPatterns(
        bars: List<Candle>, pivots: List<SwingPoint>, out: MutableList<Candidate>
    ) {
        val points = pivots.filter { it.index >= (bars.lastIndex - 70).coerceAtLeast(0) }
            .takeLast(10)
        if (points.size < 6 || points.zipWithNext().any { (a, b) -> a.isHigh == b.isHigh }) return
        val highs = points.filter { it.isHigh }
        val lows = points.filter { !it.isHigh }
        if (highs.size < 3 || lows.size < 3) return
        val upper = fitLine(highs); val lower = fitLine(lows)
        val start = points.first().index; val end = points.last().index
        val startWidth = upper.at(start) - lower.at(start)
        val endWidth = upper.at(end) - lower.at(end)
        val atr = wilderAtr(bars, 14)
        if (atr <= 0.0 || startWidth <= atr || endWidth <= startWidth * 1.18) return
        if (upper.slope <= 0.0 || lower.slope >= 0.0) return
        if (upper.rSquared < 0.50 || lower.rSquared < 0.50) return
        val trendStart=(start-20).coerceAtLeast(0)
        val priorMove=(bars[start].close-bars[trendStart].close)/bars[trendStart].close
        if (priorMove>0.025) {
            out += Candidate(PatternType.BROADENING_TOP, Direction.BEARISH, start, end,
                upper.at(end), lower.at(end), null, points, upper.slope, lower.slope)
        } else if (priorMove< -0.025) {
            out += Candidate(PatternType.BROADENING_BOTTOM, Direction.BULLISH, start, end,
                upper.at(end), lower.at(end), null, points)
        }
    }

    /** Low-volatility range compression, reported as a neutral watch structure. */
    private fun addVolatilityCompression(bars: List<Candle>, out: MutableList<Candidate>) {
        if (bars.size < 35) return
        val atrNow = wilderAtr(bars, 14)
        val priorAtr = wilderAtr(bars.dropLast(14), 14)
        if (atrNow <= 0.0 || priorAtr <= 0.0 || atrNow / priorAtr > 0.72) return
        // Exclude the current/trigger candle: compression is measured only from
        // candles that preceded the latest completed bar.
        val window = bars.dropLast(1).takeLast(20)
        if (window.size < 20) return
        val upper = window.maxOf { it.high }
        val lower = window.minOf { it.low }
        if (upper <= lower || upper - lower > priorAtr * 5.0) return
        val recentRange = window.takeLast(5).map { it.high - it.low }.average()
        val earlyRange = window.take(5).map { it.high - it.low }.average()
        if (earlyRange <= 0.0 || recentRange / earlyRange > 0.75) return
        out += Candidate(PatternType.VOLATILITY_COMPRESSION, Direction.NEUTRAL,
            bars.lastIndex - 19, bars.lastIndex, upper, lower, null, emptyList())
    }

    /**
     * Price-action setups use confirmed swing points and completed-candle retests.
     * A retest is only labelled when price approaches the level and closes back
     * on the expected side; a wick touch alone is not treated as confirmation.
     */
    private fun addPriceActionPatterns(
        bars: List<Candle>,
        pivots: List<SwingPoint>,
        out: MutableList<Candidate>
    ) {
        val last = bars.last()
        val atr = wilderAtr(bars, 14)
        if (atr <= 0.0) return
        val highs = pivots.filter { it.isHigh }.takeLast(5)
        val lows = pivots.filter { !it.isHigh }.takeLast(5)
        val recentStart = (bars.lastIndex - 36).coerceAtLeast(0)

        // Cluster only nearby, recent confirmed pivots into a horizontal level.
        // Averaging unrelated swing lows/highs creates fictitious support/resistance.
        fun levelCluster(points: List<SwingPoint>): List<SwingPoint> {
            val recent = points.filter { it.index >= recentStart && it.index < bars.lastIndex }.takeLast(5)
            val anchor = recent.lastOrNull() ?: return emptyList()
            val tolerance = max(atr * 0.70, anchor.price * 0.005)
            return recent.filter { abs(it.price - anchor.price) <= tolerance }
        }
        val prior = bars.subList(recentStart, bars.lastIndex)
        val supportTouches = levelCluster(lows)
        if (supportTouches.size >= 2) {
            val level = supportTouches.map { it.price }.average()
            val tolerance = max(atr * 0.70, level * 0.005)
            val priorClosesAbove = prior.count { it.close > level }
            val retestBar = bars.takeLast(3).withIndex().lastOrNull { (_, bar) -> bar.low <= level + tolerance && bar.close > level && bar.close >= bar.open }
            if (priorClosesAbove >= 3 && retestBar != null) {
                out += Candidate(PatternType.BULLISH_SUPPORT_RETEST, Direction.BULLISH,
                    supportTouches.first().index, bars.lastIndex, max(level + atr, last.high), level, level, supportTouches)
            }
            val priorBreak = prior.indexOfFirst { it.close < level - tolerance }
            val breakdownRetestBar = bars.takeLast(3).withIndex().lastOrNull { (_, bar) -> bar.high >= level - tolerance && bar.close < level && bar.close <= bar.open }
            if (priorBreak >= 0 && breakdownRetestBar != null) {
                out += Candidate(PatternType.BEARISH_BREAKDOWN_RETEST, Direction.BEARISH,
                    supportTouches.first().index, bars.lastIndex, level, min(level - atr, last.low), level, supportTouches)
            }
        }
        val resistanceTouches = levelCluster(highs)
        if (resistanceTouches.size >= 2) {
            val level = resistanceTouches.map { it.price }.average()
            val tolerance = max(atr * 0.70, level * 0.005)
            val priorClosesBelow = prior.count { it.close < level }
            val retestBar = bars.takeLast(3).withIndex().lastOrNull { (_, bar) -> bar.high >= level - tolerance && bar.close < level && bar.close <= bar.open }
            if (priorClosesBelow >= 3 && retestBar != null) {
                out += Candidate(PatternType.BEARISH_RESISTANCE_RETEST, Direction.BEARISH,
                    resistanceTouches.first().index, bars.lastIndex, level, min(level - atr, last.low), level, resistanceTouches)
            }
            val priorBreak = prior.indexOfFirst { it.close > level + tolerance }
            val breakoutRetestBar = bars.takeLast(3).withIndex().lastOrNull { (_, bar) -> bar.low <= level + tolerance && bar.close > level && bar.close >= bar.open }
            if (priorBreak >= 0 && breakoutRetestBar != null) {
                out += Candidate(PatternType.BULLISH_BREAKOUT_RETEST, Direction.BULLISH,
                    resistanceTouches.first().index, bars.lastIndex, max(level + atr, last.high), level, level, resistanceTouches)
            }
        }

        // Build channel/wedge candidates from one coherent, alternating swing
        // sequence. Using the last highs and lows independently can combine
        // unrelated price swings from different parts of the chart.
        val recentPivots = pivots.filter { it.index < bars.lastIndex && it.index >= (bars.lastIndex - 90).coerceAtLeast(0) }
        if (recentPivots.size >= 6) {
            data class WedgeFit(val ordered: List<SwingPoint>, val upper: LineFit, val lower: LineFit,
                val start: Int, val end: Int, val score: Double)
            val fits = mutableListOf<WedgeFit>()
            // Only contiguous, strictly alternating swing sequences are eligible.
            for (length in 6..min(8, recentPivots.size)) {
                for (offset in 0..recentPivots.size-length) {
                    val points = recentPivots.subList(offset, offset+length)
                    if (points.zipWithNext().any { (a,b) -> a.isHigh == b.isHigh || b.index-a.index < 2 }) continue
                    val highs = points.filter { it.isHigh }; val lows = points.filter { !it.isHigh }
                    if (highs.size < 3 || lows.size < 3) continue
                    val start = points.first().index; val end = points.last().index
                    if (end-start < 12) continue
                    val upper = fitLine(highs); val lower = fitLine(lows)
                    if (upper.rSquared < 0.72 || lower.rSquared < 0.72) continue
                    val upperTol = max(atr*0.55, highs.map { it.price }.average()*0.004)
                    val lowerTol = max(atr*0.55, lows.map { it.price }.average()*0.004)
                    if (highs.any { abs(it.price-upper.at(it.index)) > upperTol } ||
                        lows.any { abs(it.price-lower.at(it.index)) > lowerTol }) continue
                    val upperNorm = upper.slope / highs.map { it.price }.average()
                    val lowerNorm = lower.slope / lows.map { it.price }.average()
                    val startWidth = upper.at(start)-lower.at(start)
                    val endWidth = upper.at(end)-lower.at(end)
                    if (startWidth <= atr*1.5 || endWidth <= atr*0.65 ||
                        upper.at(start)<=lower.at(start) || upper.at(end)<=lower.at(end) ||
                        endWidth >= startWidth*0.82) continue
                    val upperMean=highs.map { it.price }.average()
                    val lowerMean=lows.map { it.price }.average()
                    val rising = isRisingWedgeConverging(upper.slope,lower.slope,upperMean,lowerMean)
                    val falling = isFallingWedgeConverging(upper.slope,lower.slope,upperMean,lowerMean)
                    if (!rising && !falling) continue
                    fits += WedgeFit(points,upper,lower,start,end,
                        upper.rSquared+lower.rSquared+(1.0-endWidth/startWidth)+length*0.01)
                }
            }
            val best = fits.maxWithOrNull(compareBy<WedgeFit>{it.end}.thenBy{it.score})
            if (best != null) {
                val rising = best.upper.slope > 0.0
                out += Candidate(if(rising) PatternType.RISING_WEDGE else PatternType.FALLING_WEDGE,
                    if(rising) Direction.BEARISH else Direction.BULLISH,
                    best.start,best.end,best.upper.at(best.end),best.lower.at(best.end),null,best.ordered,best.upper.slope,best.lower.slope)
            }
        }

        // Parallel channels require repeated coherent tests on both sides,
        // same-sign slopes and approximately constant width.
        if (recentPivots.size >= 6) {
            val points=recentPivots.takeLast(8)
            val highs=points.filter{it.isHigh}; val lows=points.filter{!it.isHigh}
            if(highs.size>=3 && lows.size>=3 && points.zipWithNext().all{(a,b)->a.isHigh!=b.isHigh}) {
                val upper=fitLine(highs); val lower=fitLine(lows)
                val start=points.first().index; val end=points.last().index
                val startWidth=upper.at(start)-lower.at(start); val endWidth=upper.at(end)-lower.at(end)
                val stableWidth=startWidth>atr*1.5 && abs(endWidth-startWidth)<=max(atr,startWidth*0.22)
                val parallel=abs(upper.slope-lower.slope)*(end-start)<=atr*0.9
                val residuals=highs.all{abs(it.price-upper.at(it.index))<=max(atr*0.65,it.price*0.004)} &&
                    lows.all{abs(it.price-lower.at(it.index))<=max(atr*0.65,it.price*0.004)}
                if(stableWidth && parallel && residuals && upper.at(end)>lower.at(end)) {
                    if(upper.slope>0.0 && lower.slope>0.0)
                        out+=Candidate(PatternType.RISING_CHANNEL,Direction.BULLISH,start,end,upper.at(end),lower.at(end),null,points,upper.slope,lower.slope)
                    else if(upper.slope<0.0 && lower.slope<0.0)
                        out+=Candidate(PatternType.FALLING_CHANNEL,Direction.BEARISH,start,end,upper.at(end),lower.at(end),null,points,upper.slope,lower.slope)
                }
            }
        }
    }

    /** Detect impulse + orderly consolidation (flags/pennants) and sloping
     * trendline retests/rejections from confirmed pivots only. */
    private fun addImpulseConsolidationPatterns(
        bars: List<Candle>,
        pivots: List<SwingPoint>,
        out: MutableList<Candidate>
    ) {
        val atr = wilderAtr(bars, 14)
        if (atr <= 0.0) return
        val end = bars.lastIndex
        val consolidationBars = 10
        if (end < consolidationBars + 12) return
        val start = end - consolidationBars + 1
        val impulseStart = (start - 16).coerceAtLeast(0)
        val impulse = bars.subList(impulseStart, start)
        val consolidation = bars.subList(start, end + 1)
        if (impulse.size >= 8 && consolidation.size >= 8) {
            val impulseMove = impulse.last().close - impulse.first().open
            val impulsePct = abs(impulseMove) / impulse.first().open
            val impulseAtr = abs(impulseMove) / atr
            val consHigh = consolidation.maxOf { it.high }
            val consLow = consolidation.minOf { it.low }
            val consRange = consHigh - consLow
            val orderly = consRange <= max(abs(impulseMove) * 0.55, atr * 2.8)
            val volumeFirst = impulse.map { it.volume }.filter { it > 0.0 }.average()
            val volumePause = consolidation.map { it.volume }.filter { it > 0.0 }.average()
            val volumeContracting = volumeFirst > 0.0 && volumePause > 0.0 && volumePause <= volumeFirst * 0.90
            val local = pivots.filter { it.index in start..end }
            val localHighs = local.filter { it.isHigh }.takeLast(4)
            val localLows = local.filter { !it.isHigh }.takeLast(4)
            val enoughStructure = localHighs.size >= 2 && localLows.size >= 2
            if (impulseAtr >= 3.0 && impulsePct >= 0.035 && orderly && volumeContracting && enoughStructure) {
                val highSlope = fitLine(localHighs).slope
                val lowSlope = fitLine(localLows).slope
                val counterTrend = if (impulseMove > 0) highSlope < 0.0 && lowSlope < 0.0
                    else highSlope > 0.0 && lowSlope > 0.0
                val highFit = fitLine(localHighs)
                val lowFit = fitLine(localLows)
                val widthAtStart = highFit.at(start) - lowFit.at(start)
                val widthAtEnd = highFit.at(end) - lowFit.at(end)
                val contracting = highFit.rSquared >= 0.45 && lowFit.rSquared >= 0.45 &&
                    widthAtEnd > 0.0 && widthAtEnd < widthAtStart * 0.90
                val parallel = abs(highSlope / consHigh - lowSlope / consLow) <= 0.0012
                val converging = highSlope < lowSlope && contracting
                val upper = highFit.at(end)
                val lower = lowFit.at(end)
                val swings = (localHighs + localLows).sortedBy { it.index }
                // Pennants are converging consolidations and need not drift
                // against the impulse. Flags are counter-trend parallel channels.
                if (converging && upper > lower) out += Candidate(
                    if (impulseMove > 0) PatternType.BULLISH_PENNANT else PatternType.BEARISH_PENNANT,
                    if (impulseMove > 0) Direction.BULLISH else Direction.BEARISH,
                    impulseStart, end, upper, lower,
                    if (impulseMove > 0) upper else lower, swings, highFit.slope, lowFit.slope)
                if (counterTrend && parallel && upper > lower) out += Candidate(
                    if (impulseMove > 0) PatternType.BULLISH_FLAG else PatternType.BEARISH_FLAG,
                    if (impulseMove > 0) Direction.BULLISH else Direction.BEARISH,
                    impulseStart, end, upper, lower,
                    if (impulseMove > 0) upper else lower, swings, highFit.slope, lowFit.slope)
            }
        }

        // Trendline tests must be based on recent pivots and a fitted line,
        // not a two-point extrapolation from stale historical swings.
        val trendStart = (bars.lastIndex - MAX_FORMATION_AGE_BARS).coerceAtLeast(0)
        val highs = pivots.filter { it.isHigh && it.index >= trendStart && it.index < end }.takeLast(4)
        val lows = pivots.filter { !it.isHigh && it.index >= trendStart && it.index < end }.takeLast(4)
        val last = bars.last()
        if (lows.size >= 3) {
            val points = lows.takeLast(3)
            val fit = fitLine(points)
            val lineSlope = fit.slope
            val lineAtLast = fit.at(end)
            val tolerance = max(atr * 0.5, lineAtLast * 0.003)
            if (fit.rSquared >= 0.55 && lineSlope > 0 &&
                abs(last.low - lineAtLast) <= tolerance &&
                last.close > lineAtLast && last.close >= last.open) {
                out += Candidate(PatternType.BULLISH_TRENDLINE_RETEST, Direction.BULLISH,
                    points.first().index, end,
                    max(highs.lastOrNull()?.price ?: last.high, last.high), lineAtLast,
                    lineAtLast, points)
            } else if (fit.rSquared >= 0.55 && lineSlope > 0 &&
                last.close < lineAtLast - tolerance && last.open >= lineAtLast) {
                out += Candidate(PatternType.BEARISH_TRENDLINE_REVERSAL, Direction.BEARISH,
                    points.first().index, end,
                    max(highs.lastOrNull()?.price ?: lineAtLast + atr, lineAtLast + atr),
                    lineAtLast, lineAtLast, points)
            }
        }
        if (highs.size >= 3) {
            val points = highs.takeLast(3)
            val fit = fitLine(points)
            val lineSlope = fit.slope
            val lineAtLast = fit.at(end)
            val tolerance = max(atr * 0.5, lineAtLast * 0.003)
            if (fit.rSquared >= 0.55 && lineSlope < 0 &&
                abs(last.high - lineAtLast) <= tolerance &&
                last.close < lineAtLast && last.close <= last.open) {
                out += Candidate(PatternType.BEARISH_TRENDLINE_RETEST, Direction.BEARISH,
                    points.first().index, end,
                    lineAtLast, min(lows.lastOrNull()?.price ?: last.low, last.low),
                    lineAtLast, points)
            } else if (fit.rSquared >= 0.55 && lineSlope < 0 &&
                last.close > lineAtLast + tolerance && last.open <= lineAtLast) {
                out += Candidate(PatternType.BULLISH_TRENDLINE_REVERSAL, Direction.BULLISH,
                    points.first().index, end,
                    lineAtLast, min(lows.lastOrNull()?.price ?: lineAtLast - atr, lineAtLast - atr),
                    lineAtLast, points)
            }
        }
    }

    private data class LineFit(val slope: Double, val intercept: Double, val rSquared: Double) {
        fun at(index: Int): Double = slope * index + intercept
    }

    private fun fitLine(points: List<SwingPoint>): LineFit {
        val meanX = points.map { it.index.toDouble() }.average()
        val meanY = points.map { it.price }.average()
        val numerator = points.sumOf { (it.index - meanX) * (it.price - meanY) }
        val denominator = points.sumOf { (it.index - meanX) * (it.index - meanX) }
        val m = if (denominator > 0.0) numerator / denominator else 0.0
        val b = meanY - m * meanX
        val total = points.sumOf { (it.price - meanY) * (it.price - meanY) }
        val residual = points.sumOf { (it.price - (m * it.index + b)).let { err -> err * err } }
        val r2 = if (total > 0.0) (1.0 - residual / total).coerceIn(0.0, 1.0) else 0.0
        return LineFit(m, b, r2)
    }

    private fun slope(points: List<SwingPoint>): Double {
        val first = points.first(); val last = points.last()
        return (last.price - first.price) / (last.index - first.index).coerceAtLeast(1)
    }

    private fun hasStaleNecklineCrossing(bars: List<Candle>, candidate: Candidate): Boolean {
        val trigger = candidate.neckline?.takeIf { it.isFinite() && it > 0.0 } ?: return false
        // Begin immediately after the final pivot itself. A neckline break can
        // occur during the bars that confirm that pivot and must still count.
        return hasStaleNecklineCrossing(bars, candidate.direction, trigger, candidate.end)
    }

    internal fun hasStaleNecklineCrossing(
        bars: List<Candle>, direction: Direction, trigger: Double, formationConfirmedAt: Int
    ): Boolean {
        if (!trigger.isFinite() || trigger <= 0.0 || direction == Direction.NEUTRAL) return false
        if (formationConfirmedAt !in bars.indices || formationConfirmedAt >= bars.lastIndex) return false
        val firstCrossing = (formationConfirmedAt + 1 until bars.size).firstOrNull { index ->
            val previous = bars[index - 1].close
            val current = bars[index].close
            when (direction) {
                Direction.BULLISH -> previous <= trigger && current > trigger
                Direction.BEARISH -> previous >= trigger && current < trigger
                Direction.NEUTRAL -> false
            }
        } ?: return false
        // Only the latest completed candle may create a fresh confirmed event.
        // A crossing on any earlier candle means the formation's initial
        // breakout cycle has already played out.
        return firstCrossing < bars.lastIndex
    }

    internal fun isOppositeBoundaryInvalidated(
        direction: Direction,
        bars: List<Candle>,
        formationEnd: Int,
        upperBoundary: Double,
        lowerBoundary: Double,
        atr: Double
    ): Boolean {
        if (formationEnd !in bars.indices || !atr.isFinite() || atr <= 0.0 ||
            !upperBoundary.isFinite() || !lowerBoundary.isFinite() || upperBoundary <= lowerBoundary
        ) return true
        val tolerance = max(atr * 0.35, max(abs(upperBoundary), abs(lowerBoundary)) * 0.005)
        return when (direction) {
            Direction.BULLISH -> bars.drop(formationEnd + 1).any { it.close < lowerBoundary - tolerance }
            Direction.BEARISH -> bars.drop(formationEnd + 1).any { it.close > upperBoundary + tolerance }
            Direction.NEUTRAL -> false
        }
    }


    internal fun hasRoundedCupContour(closes: List<Double>, basePrice: Double, depth: Double, bullish: Boolean): Boolean {
        if (closes.size < 12 || !basePrice.isFinite() || !depth.isFinite() || depth <= 0.0 ||
            closes.any { !it.isFinite() || it <= 0.0 }) return false
        val quarter=max(3,closes.size/4)
        val leftMean=closes.take(quarter).average()
        val rightMean=closes.takeLast(quarter).average()
        val centreStart=(closes.size*3/8).coerceAtMost(closes.lastIndex)
        val centreEnd=(closes.size*5/8).coerceAtLeast(centreStart+1).coerceAtMost(closes.size)
        val centreMean=closes.subList(centreStart,centreEnd).average()
        val lift=depth*0.30
        val contourValid=if(bullish) leftMean-centreMean>=lift && rightMean-centreMean>=lift
            else centreMean-leftMean>=lift && centreMean-rightMean>=lift
        if(!contourValid) return false
        // The central basin must contain multiple closes near the base; one
        // isolated extreme candle is a V-shaped spike, not a rounded cup.
        val centre=closes.subList(centreStart,centreEnd)
        val nearBase=centre.count { if(bullish) it<=basePrice+depth*0.25 else it>=basePrice-depth*0.25 }
        if(nearBase<max(2,centre.size/2)) return false
        val basinIndex=closes.indices.minByOrNull { if(bullish) closes[it] else -closes[it] } ?: return false
        return basinIndex in (closes.size/4)..(closes.size*3/4)
    }

    internal fun isRisingWedgeConverging(upperSlope: Double, lowerSlope: Double, upperMean: Double, lowerMean: Double): Boolean {
        if (upperMean <= 0.0 || lowerMean <= 0.0) return false
        return upperSlope > 0.0 && lowerSlope > 0.0 && lowerSlope / lowerMean > upperSlope / upperMean
    }

    internal fun isFallingWedgeConverging(upperSlope: Double, lowerSlope: Double, upperMean: Double, lowerMean: Double): Boolean {
        if (upperMean <= 0.0 || lowerMean <= 0.0) return false
        return upperSlope < 0.0 && lowerSlope < 0.0 && upperSlope / upperMean > lowerSlope / lowerMean
    }

    /** One-sided retests legitimately use repeated highs OR repeated lows. */
    internal fun hasValidSwingOrder(type: PatternType, swings: List<SwingPoint>): Boolean {
        if (swings.zipWithNext().any { (a,b) -> a.index >= b.index }) return false
        val oneSided = type in setOf(
            PatternType.BULLISH_SUPPORT_RETEST, PatternType.BEARISH_RESISTANCE_RETEST,
            PatternType.BULLISH_BREAKOUT_RETEST, PatternType.BEARISH_BREAKDOWN_RETEST,
            PatternType.BULLISH_TRENDLINE_RETEST, PatternType.BEARISH_TRENDLINE_RETEST,
            PatternType.BULLISH_TRENDLINE_REVERSAL, PatternType.BEARISH_TRENDLINE_REVERSAL
        )
        return oneSided || swings.zipWithNext().all { (a,b) -> a.isHigh != b.isHigh }
    }

    /**
     * Strict pattern-specific geometry gate. Candidate generation is permissive;
     * this validation layer rejects formations whose defining geometry is absent.
     */
    private fun passesPatternGeometry(bars: List<Candle>, c: Candidate, timeframe: String): Boolean {
        val atr = wilderAtr(bars, 14)
        if (atr <= 0.0 || c.start !in bars.indices || c.end !in bars.indices) return false
        val tf = timeframe.lowercase(Locale.US)
        val cupMinimum = when {
            tf.contains("month") -> 18
            tf.contains("week") -> 26
            tf.contains("30") || tf.contains("hour") || tf.contains("min") -> 35
            else -> 45
        }
        val s = c.swings.sortedBy { it.index }
        if (s.any { it.index !in bars.indices || it.confirmedIndex < it.index || it.confirmedIndex > bars.lastIndex }) return false
        if (!hasValidSwingOrder(c.type, s)) return false
        val span = c.end - c.start
        if (span < 8 || c.upper <= c.lower) return false
        val tol = max(atr * 0.35, bars.last().close * 0.003)
        return when (c.type) {
            PatternType.CUP_AND_HANDLE, PatternType.INVERSE_CUP_AND_HANDLE -> {
                if (bars.size < cupMinimum || s.size != 3) return false
                val bullish = c.type == PatternType.CUP_AND_HANDLE
                val left=s[0]; val base=s[1]; val right=s[2]
                if (bullish && !(left.isHigh && !base.isHigh && right.isHigh)) return false
                if (!bullish && !(!left.isHigh && base.isHigh && !right.isHigh)) return false
                val rim=(left.price+right.price)/2.0
                val rimGap=abs(left.price-right.price)/rim
                val depth=if(bullish) rim-base.price else base.price-rim
                val depthPct=depth/rim
                val firstLeg=base.index-left.index
                val secondLeg=right.index-base.index
                if (rimGap>0.018 || depth<atr*2.5 || depthPct !in 0.04..0.32 ||
                    min(firstLeg,secondLeg).toDouble()/max(firstLeg,secondLeg)<0.45) return false
                val baseStart=left.index+(right.index-left.index)*35/100
                val baseEnd=left.index+(right.index-left.index)*65/100
                if (baseEnd<=baseStart) return false
                val baseBars=bars.subList(baseStart,baseEnd.coerceAtMost(right.index))
                val baseDwell=if(bullish) baseBars.count{it.close<=base.price+depth*0.28}
                    else baseBars.count{it.close>=base.price-depth*0.28}
                if (baseDwell<max(2,baseBars.size/3)) return false
                val cupCloses=bars.subList(left.index,right.index+1).map{it.close}
                if(!hasRoundedCupContour(cupCloses,base.price,depth,bullish)) return false
                val firstRimBreak=(right.index+1 until bars.size).firstOrNull { i -> if(bullish) bars[i].close>rim else bars[i].close<rim }
                val handleEnd=firstRimBreak?.minus(1)?:bars.lastIndex
                val handle=if(handleEnd>right.index)bars.subList(right.index+1,handleEnd+1) else emptyList()
                val minHandle=max(3,(right.index-left.index)*8/100)
                val maxHandle=max(minHandle,(right.index-left.index)*45/100)
                if(handle.size !in minHandle..maxHandle) return false
                val pullback=if(bullish) rim-handle.minOf{it.low} else handle.maxOf{it.high}-rim
                if(pullback<atr*0.25 || pullback>depth*0.40) return false
                val handleMove=(handle.last().close-handle.first().close)/handle.first().close
                if(bullish && handleMove>0.015) return false
                if(!bullish && handleMove< -0.015) return false
                return true
            }
            PatternType.DOUBLE_TOP, PatternType.DOUBLE_BOTTOM -> {
                if(s.size!=3) return false
                val top=c.type==PatternType.DOUBLE_TOP
                if(top && !(s[0].isHigh && !s[1].isHigh && s[2].isHigh)) return false
                if(!top && !(!s[0].isHigh && s[1].isHigh && !s[2].isHigh)) return false
                val mean=(s[0].price+s[2].price)/2.0
                if(abs(s[0].price-s[2].price)/mean>0.015) return false
                val retrace=if(top) min(s[0].price,s[2].price)-s[1].price
                    else s[1].price-max(s[0].price,s[2].price)
                val leg1=s[1].index-s[0].index
                val leg2=s[2].index-s[1].index
                retrace>=max(atr*1.5,mean*0.025) &&
                    min(leg1,leg2).toDouble()/max(leg1,leg2)>=0.35
            }
            PatternType.HEAD_AND_SHOULDERS, PatternType.INVERSE_HEAD_AND_SHOULDERS -> {
                if(s.size!=5) return false
                val top=c.type==PatternType.HEAD_AND_SHOULDERS
                val shoulders=abs(s[0].price-s[4].price)
                val headClear=if(top) s[2].price-max(s[0].price,s[4].price)
                    else min(s[0].price,s[4].price)-s[2].price
                val neckGap=abs(s[1].price-s[3].price)/((s[1].price+s[3].price)/2.0)
                shoulders<=max(atr*0.65,s[2].price*0.02) &&
                    headClear>=atr*1.2 && neckGap<=0.04
            }
            PatternType.ASCENDING_TRIANGLE, PatternType.DESCENDING_TRIANGLE,
            PatternType.SYMMETRICAL_TRIANGLE, PatternType.RECTANGLE,
            PatternType.RISING_WEDGE, PatternType.FALLING_WEDGE,
            PatternType.RISING_CHANNEL, PatternType.FALLING_CHANNEL -> {
                val highs=s.filter{it.isHigh}; val lows=s.filter{!it.isHigh}
                val isTriangleOrRectangle = c.type in setOf(
                    PatternType.ASCENDING_TRIANGLE, PatternType.DESCENDING_TRIANGLE,
                    PatternType.SYMMETRICAL_TRIANGLE, PatternType.RECTANGLE
                )
                if (isTriangleOrRectangle) {
                    if (highs.size < 2 || lows.size < 2 ||
                        span < minimumTriangleSpanBars(timeframe)) return false
                    if (abs(c.upperSlope * span) > atr * 0.8 &&
                        fitLine(highs).rSquared < 0.70) return false
                    if (abs(c.lowerSlope * span) > atr * 0.8 &&
                        fitLine(lows).rSquared < 0.70) return false
                } else if (highs.size < 2 || lows.size < 2) return false
                val up=LineFit(c.upperSlope,c.upper-c.upperSlope*c.end,1.0)
                val down=LineFit(c.lowerSlope,c.lower-c.lowerSlope*c.end,1.0)
                val upperFlat=abs(c.upperSlope)*span<=atr*0.8
                val lowerFlat=abs(c.lowerSlope)*span<=atr*0.8
                val upperAtStart=up.at(c.start); val lowerAtStart=down.at(c.start)
                val upperAtEnd=c.upper; val lowerAtEnd=c.lower
                val geometryTolerance=max(atr*0.25,bars.last().close*0.002)
                if(highs.any{abs(it.price-up.at(it.index))>geometryTolerance} ||
                    lows.any{abs(it.price-down.at(it.index))>geometryTolerance}) return false
                if (isTriangleOrRectangle) {
                    val window = bars.subList(c.start, c.end + 1)
                    // Count structural closes outside the range, not normal wick probes.
                    val breaches = window.withIndex().count { (offset, candle) ->
                        val index = c.start + offset
                        candle.close > up.at(index) + geometryTolerance ||
                            candle.close < down.at(index) - geometryTolerance
                    }
                    if (breaches > max(2, window.size / 6)) return false
                }
                when(c.type) {
                    PatternType.ASCENDING_TRIANGLE -> upperFlat && down.slope*span>atr*0.8
                    PatternType.DESCENDING_TRIANGLE -> lowerFlat && up.slope*span< -atr*0.8
                    PatternType.SYMMETRICAL_TRIANGLE ->
                        up.slope<0 && down.slope>0 && upperAtEnd>lowerAtEnd &&
                            (upperAtEnd-lowerAtEnd)<(upperAtStart-lowerAtStart)*0.85
                    PatternType.RECTANGLE -> upperFlat && lowerFlat
                    PatternType.RISING_WEDGE -> isRisingWedgeConverging(
                        up.slope,down.slope,highs.map{it.price}.average(),lows.map{it.price}.average()
                    ) && upperAtEnd-lowerAtEnd < (upperAtStart-lowerAtStart)*0.88
                    PatternType.FALLING_WEDGE -> isFallingWedgeConverging(
                        up.slope,down.slope,highs.map{it.price}.average(),lows.map{it.price}.average()
                    ) && upperAtEnd-lowerAtEnd < (upperAtStart-lowerAtStart)*0.88
                    PatternType.RISING_CHANNEL -> up.slope>0 && down.slope>0 &&
                        abs(up.slope-down.slope)*span<=atr*0.8
                    else -> up.slope<0 && down.slope<0 &&
                        abs(up.slope-down.slope)*span<=atr*0.8
                }
            }
            PatternType.BULLISH_FLAG, PatternType.BEARISH_FLAG,
            PatternType.BULLISH_PENNANT, PatternType.BEARISH_PENNANT -> {
                val bullish=c.type==PatternType.BULLISH_FLAG || c.type==PatternType.BULLISH_PENNANT
                // Candidate.start is the first impulse candle; the final ten
                // bars are the consolidation window used by the candidate builder.
                val consolidationStart=(c.end-9).coerceAtLeast(c.start)
                if(consolidationStart<=c.start || consolidationStart>bars.lastIndex) return false
                val pole=bars.subList(c.start,consolidationStart)
                if(pole.size<8) return false
                val impulse=(pole.last().close-pole.first().open)/pole.first().open
                if(bullish && impulse<0.06 || !bullish && impulse> -0.06) return false
                if(s.size<4) return false
                val highs=s.filter{it.isHigh}; val lows=s.filter{!it.isHigh}
                if(highs.size<2 || lows.size<2) return false
                val up=fitLine(highs); val down=fitLine(lows)
                if(c.type==PatternType.BULLISH_FLAG || c.type==PatternType.BEARISH_FLAG)
                    abs(up.slope-down.slope)*span<=atr
                else up.slope<0 && down.slope>0
            }
            PatternType.BROADENING_TOP, PatternType.BROADENING_BOTTOM -> {
                val highs=s.filter{it.isHigh}; val lows=s.filter{!it.isHigh}
                if(highs.size<3 || lows.size<3) return false
                val up=fitLine(highs); val down=fitLine(lows)
                val startWidth=up.at(c.start)-down.at(c.start)
                val endWidth=up.at(c.end)-down.at(c.end)
                up.slope>0 && down.slope<0 && endWidth>startWidth*1.15
            }
            PatternType.BULLISH_SUPPORT_RETEST, PatternType.BEARISH_RESISTANCE_RETEST,
            PatternType.BULLISH_BREAKOUT_RETEST, PatternType.BEARISH_BREAKDOWN_RETEST -> {
                val level=c.neckline?:return false
                val recent=bars.takeLast(36)
                val tolerance=max(atr*0.70,level*0.005)
                val touches=recent.count{it.high>=level-tolerance && it.low<=level+tolerance}
                if(touches<2)return false
                val retest=recent.withIndex().lastOrNull{(index,bar)->
                    index>=recent.size-3 && when(c.type){
                        PatternType.BULLISH_SUPPORT_RETEST,PatternType.BULLISH_BREAKOUT_RETEST ->
                            bar.low<=level+tolerance && bar.close>level && bar.close>=bar.open
                        else -> bar.high>=level-tolerance && bar.close<level && bar.close<=bar.open
                    }
                }?.value?:return false
                when(c.type){
                    PatternType.BULLISH_SUPPORT_RETEST ->
                        recent.dropLast(3).count{it.close>level}>=3
                    PatternType.BEARISH_RESISTANCE_RETEST ->
                        recent.dropLast(3).count{it.close<level}>=3
                    PatternType.BULLISH_BREAKOUT_RETEST ->
                        recent.dropLast(3).any{it.close>level+tolerance}
                    else ->
                        recent.dropLast(3).any{it.close<level-tolerance}
                }
            }
            PatternType.BULLISH_TRENDLINE_RETEST, PatternType.BEARISH_TRENDLINE_RETEST -> {
                val bullish=c.type==PatternType.BULLISH_TRENDLINE_RETEST
                val linePoints=if(bullish) s.filter{!it.isHigh} else s.filter{it.isHigh}
                if(linePoints.size<3)return false
                val fit=fitLine(linePoints)
                val level=fit.at(bars.lastIndex)
                val last=bars.last()
                val tolerance=max(atr*0.55,level*0.004)
                val correctSlope=if(bullish)fit.slope>0 else fit.slope<0
                correctSlope && fit.rSquared>=0.55 &&
                    abs((if(bullish)last.low else last.high)-level)<=tolerance &&
                    (if(bullish)last.close>level && last.close>=last.open
                        else last.close<level && last.close<=last.open)
            }
            PatternType.BULLISH_TRENDLINE_REVERSAL, PatternType.BEARISH_TRENDLINE_REVERSAL -> {
                val bullish=c.type==PatternType.BULLISH_TRENDLINE_REVERSAL
                val lookback=bars.takeLast(25)
                if(lookback.size<15)return false
                val priorMove=(lookback[lookback.size-6].close-lookback.first().close)/lookback.first().close
                val last=bars.last()
                if(bullish) priorMove< -0.025 && last.close>last.open && last.close>lookback.dropLast(1).maxOf{it.high}
                else priorMove>0.025 && last.close<last.open && last.close<lookback.dropLast(1).minOf{it.low}
            }
            PatternType.VOLATILITY_COMPRESSION -> {
                val prior=wilderAtr(bars.dropLast(14),14)
                prior>0 && atr/prior<=0.75 && c.upper-c.lower<=prior*5.0
            }
        }
    }

    private fun toDetection(bars: List<Candle>, c: Candidate, atr: Double, timeframe: String): Detection? {
        if (c.upper <= c.lower || c.start !in bars.indices || c.end !in bars.indices || c.end <= c.start) return null
        val structurallyInvalidated = isOppositeBoundaryInvalidated(c.direction, bars, c.end, c.upper, c.lower, atr)
        val last = bars.last()
        val upperDistance = abs(c.upper - last.close)
        val lowerDistance = abs(last.close - c.lower)
        val upperAtr = upperDistance / atr
        val lowerAtr = lowerDistance / atr
        val priorVolumes = bars.subList((bars.lastIndex - 20).coerceAtLeast(0), bars.lastIndex)
            .map { it.volume }.filter { it > 0.0 }
        val averageVolume20 = priorVolumes.average().takeIf { priorVolumes.isNotEmpty() && it > 0.0 }
        val volumeRatio = if (last.volume > 0.0 && averageVolume20 != null) last.volume / averageVolume20 else null
        val formationVolumes = bars.subList(c.start, c.end + 1).filter { it.volume > 0.0 }
        val midpoint = (formationVolumes.size / 2).coerceAtLeast(1)
        val firstHalfVolume = formationVolumes.take(midpoint).map { it.volume }.average()
        val secondHalfVolume = formationVolumes.drop(midpoint).map { it.volume }.average()
        val volumeTrendRatio = if (firstHalfVolume > 0.0 && secondHalfVolume > 0.0) secondHalfVolume / firstHalfVolume else null
        val formationBars = bars.subList(c.start, c.end + 1)
        val upVolume = formationBars.filter { it.close > it.open }.sumOf { it.volume }
        val downVolume = formationBars.filter { it.close < it.open }.sumOf { it.volume }
        val totalDirectionalVolume = upVolume + downVolume
        val volumePressurePct = if (totalDirectionalVolume > 0.0) (upVolume - downVolume) / totalDirectionalVolume * 100.0 else null
        val contractionScore = when {
            volumeTrendRatio == null -> 0
            volumeTrendRatio <= 0.70 -> 35
            volumeTrendRatio <= 0.90 -> 25
            volumeTrendRatio <= 1.10 -> 15
            else -> 5
        }
        val participationScore = when {
            volumeRatio == null -> 0
            volumeRatio >= 2.0 -> 35
            volumeRatio >= 1.5 -> 30
            volumeRatio >= 1.2 -> 22
            volumeRatio >= 0.8 -> 15
            else -> 5
        }
        val pressureScore = volumePressurePct?.let { ((it + 100.0) / 200.0 * 30.0).toInt().coerceIn(0, 30) } ?: 0
        val volumeScore = (contractionScore + participationScore + pressureScore).coerceIn(0, 100)
        val volumeLabel = when {
            volumeRatio == null -> "Volume unavailable"
            volumeRatio >= STRONG_VOLUME_RATIO -> "Strong volume"
            volumeRatio >= GOOD_VOLUME_RATIO -> "Good volume"
            volumeRatio >= NORMAL_VOLUME_RATIO -> "Normal volume"
            else -> "Weak volume"
        }
        val direction = c.direction
        val trigger = when (direction) {
            Direction.BULLISH -> c.neckline?.takeIf { it.isFinite() && it > 0.0 } ?: c.upper
            Direction.BEARISH -> c.neckline?.takeIf { it.isFinite() && it > 0.0 } ?: c.lower
            Direction.NEUTRAL -> c.neckline?.takeIf { it.isFinite() && it > 0.0 }
                ?: if (upperDistance <= lowerDistance) c.upper else c.lower
        }
        // Completed-candle breakout/breakdown classification follows price crossing
        // the neckline; volume remains an informational quality metric, not a gate.
        // Intrabar quotes remain provisional and are handled by the live lifecycle.
        val previousClose = bars.getOrNull(bars.lastIndex - 1)?.close
        val isRetest = isRetestPattern(c.type)
        val rawStatus = if (isRetest) Status.DETECTED else
            lifecycleStatus(direction, bars, c.end, last.close, c.upper, c.lower, atr, trigger, previousClose)
        // Expire only untriggered READY setups. Confirmed breakouts/breakdowns
        // retain their existing lifecycle until negated or target-achieved.
        val finalSwingConfirmedAt = c.swings.maxOfOrNull { it.confirmedIndex } ?: c.end
        val readyExpired = bars.lastIndex - finalSwingConfirmedAt > maxActiveSetupAgeBars(timeframe) &&
            rawStatus in setOf(Status.READY_TO_BREAK_OUT, Status.READY_TO_BREAK_DOWN)
        val status = when {
            structurallyInvalidated || rawStatus == Status.INVALIDATED -> Status.INVALIDATED
            readyExpired -> Status.DETECTED
            else -> rawStatus
        }
        val nearestAtr = min(upperAtr, lowerAtr)
        val proximity = when {
            nearestAtr <= 0.5 -> "Very close"
            nearestAtr <= 1.0 -> "Approaching"
            else -> "Distant"
        }
        return Detection(
            pattern = c.type, direction = direction, status = status,
            startIndex = c.start, endIndex = c.end,
            startTimestamp = bars[c.start].timestamp, detectedTimestamp = last.timestamp,
            upperBoundary = c.upper, lowerBoundary = c.lower, neckline = c.neckline,
            latestClose = last.close, atr = atr,
            upperDistancePct = upperDistance / last.close * 100.0,
            lowerDistancePct = lowerDistance / last.close * 100.0,
            upperDistanceAtr = upperAtr, lowerDistanceAtr = lowerAtr,
            proximityLabel = proximity, volumeRatio = volumeRatio, swingPoints = c.swings,
            volumeTrendRatio = volumeTrendRatio, volumePressurePct = volumePressurePct,
            volumeScore = volumeScore, volumeLabel = volumeLabel,
            qualityScore = calculateQualityScore(
                bars = bars, candidate = c, status = status, volumeScore = volumeScore,
                volumeRatio = volumeRatio, nearestAtr = nearestAtr
            ),
            timeframe = timeframe,
            upperSlope = c.upperSlope,
            lowerSlope = c.lowerSlope,
            endTimestamp = bars[c.end].timestamp
        )
    }

    /**
     * Evidence-weighted quality score (0..100), not a probability of profit.
     * Structure is dominant; trend context, volume and lifecycle confirmation
     * contribute separately so proximity alone can never create a high score.
     */
    private fun calculateQualityScore(
        bars: List<Candle>,
        candidate: Candidate,
        status: Status,
        volumeScore: Int,
        volumeRatio: Double?,
        nearestAtr: Double
    ): Int {
        val swings = candidate.swings.sortedBy { it.index }
        val alternations = swings.zipWithNext().count { (a, b) -> a.isHigh != b.isHigh }
        val alternationRatio = if (swings.size > 1) alternations.toDouble() / (swings.size - 1) else 0.0
        val pivotCoverage = (swings.size / 5.0).coerceIn(0.0, 1.0)
        val structureScore = (alternationRatio * 22.0 + pivotCoverage * 13.0 +
            (if (candidate.end - candidate.start >= 12) 5.0 else 2.0)).toInt().coerceIn(0, 40)

        val lookbackStart = (candidate.start - 20).coerceAtLeast(0)
        val preMove = if (candidate.start > lookbackStart) {
            bars[candidate.start].close - bars[lookbackStart].close
        } else 0.0
        val priorTrend = preMove / bars[lookbackStart].close
        val reversalPattern = candidate.type in setOf(
            PatternType.DOUBLE_TOP, PatternType.DOUBLE_BOTTOM, PatternType.HEAD_AND_SHOULDERS,
            PatternType.INVERSE_HEAD_AND_SHOULDERS, PatternType.FALLING_WEDGE,
            PatternType.RISING_WEDGE
        )
        val trendAligned = when (candidate.direction) {
            Direction.BULLISH -> if (reversalPattern) priorTrend < -0.025 else priorTrend > 0.015
            Direction.BEARISH -> if (reversalPattern) priorTrend > 0.025 else priorTrend < -0.015
            Direction.NEUTRAL -> abs(priorTrend) < 0.08
        }
        val trendScore = if (trendAligned) 20 else 7

        val normalizedVolumeScore = (volumeScore * 0.20).toInt().coerceIn(0, 20)
        val volumeEvidence = if (volumeRatio == null) 0 else when {
            volumeRatio >= 1.8 -> 4
            volumeRatio >= 1.3 -> 3
            volumeRatio >= 0.9 -> 2
            else -> 0
        }
        val volumePoints = (normalizedVolumeScore + volumeEvidence).coerceAtMost(20)

        val confirmationScore = when (status) {
            Status.BREAKOUT, Status.BREAKDOWN -> 20
            Status.READY_TO_BREAK_OUT, Status.READY_TO_BREAK_DOWN -> 14
            Status.DETECTED -> if (nearestAtr <= 1.5) 9 else 5
            Status.FAILED_BREAKOUT, Status.FAILED_BREAKDOWN, Status.INVALIDATED -> 0
        }
        return (structureScore + trendScore + volumePoints + confirmationScore).coerceIn(0, 100)
    }

    /**
     * Carries a completed-candle breakout/breakdown forward across scans.
     * Once a formation has closed beyond its trigger, it stays confirmed while
     * subsequent completed closes hold that side. A later completed close back
     * through the trigger marks the original event negated.
     */
    internal fun lifecycleStatus(
        direction: Direction,
        bars: List<Candle>,
        formationEnd: Int,
        close: Double,
        upperBoundary: Double,
        lowerBoundary: Double,
        atr: Double,
        trigger: Double,
        previousClose: Double? = null
    ): Status {
        if (formationEnd !in bars.indices || !trigger.isFinite() || trigger <= 0.0 ||
            bars.isEmpty()) return Status.DETECTED

        // Replay completed closes from the end of the formation. The first
        // close beyond the neckline confirms the event; it remains confirmed
        // until a later completed close crosses back through that same level.
        // Wicks and live quotes are deliberately excluded from this state machine.
        val firstAfterFormation = (formationEnd + 1).coerceAtMost(bars.size)
        if (firstAfterFormation >= bars.size) {
            return classifyStatus(direction, close, upperBoundary, lowerBoundary, atr, trigger, previousClose)
        }
        val bullish = direction == Direction.BULLISH
        val bearish = direction == Direction.BEARISH
        if (!bullish && !bearish) {
            // Neutral formations (notably symmetrical triangles) can break in
            // either direction. Replay completed closes so a genuine breakout
            // retest that holds outside the boundary remains confirmed, while
            // a completed close back inside is recorded as a failed breakout.
            var neutralBreak: Status? = null
            for (index in firstAfterFormation until bars.size) {
                val completedClose = bars[index].close
                if (!completedClose.isFinite() || completedClose <= 0.0) continue
                when (neutralBreak) {
                    null -> when {
                        completedClose > upperBoundary -> neutralBreak = Status.BREAKOUT
                        completedClose < lowerBoundary -> neutralBreak = Status.BREAKDOWN
                    }
                    Status.BREAKOUT -> if (completedClose <= upperBoundary) return Status.FAILED_BREAKOUT
                    Status.BREAKDOWN -> if (completedClose >= lowerBoundary) return Status.FAILED_BREAKDOWN
                    else -> Unit
                }
            }
            return neutralBreak ?: classifyStatus(direction, close, upperBoundary, lowerBoundary, atr, trigger,
                previousClose ?: bars.getOrNull(bars.lastIndex - 1)?.close)
        }
        var confirmed = false
        for (index in firstAfterFormation until bars.size) {
            val completedClose = bars[index].close
            if (!completedClose.isFinite() || completedClose <= 0.0) continue
            if (!confirmed) {
                if (bullish && completedClose < lowerBoundary) return Status.INVALIDATED
                if (bearish && completedClose > upperBoundary) return Status.INVALIDATED
                if (bullish && completedClose > trigger) confirmed = true
                if (bearish && completedClose < trigger) confirmed = true
            } else {
                if (bullish && completedClose <= trigger) return Status.FAILED_BREAKOUT
                if (bearish && completedClose >= trigger) return Status.FAILED_BREAKDOWN
            }
        }
        if (confirmed) return if (bullish) Status.BREAKOUT else Status.BREAKDOWN
        return classifyStatus(direction, close, upperBoundary, lowerBoundary, atr, trigger,
            previousClose ?: bars.getOrNull(bars.lastIndex - 1)?.close)
    }

    /** Deterministic lifecycle classification; no trade entry/exit recommendations. */
    internal fun classifyStatus(
        direction: Direction,
        close: Double,
        upperBoundary: Double,
        lowerBoundary: Double,
        atr: Double,
        neckline: Double? = null,
        previousClose: Double? = null
    ): Status {
        if (!close.isFinite() || close <= 0.0 || !upperBoundary.isFinite() || !lowerBoundary.isFinite() ||
            !atr.isFinite() || atr <= 0.0 || upperBoundary <= lowerBoundary) return Status.DETECTED
        val trigger = neckline?.takeIf { it.isFinite() && it > 0.0 } ?: when (direction) {
            Direction.BULLISH -> upperBoundary
            Direction.BEARISH -> lowerBoundary
            Direction.NEUTRAL -> if (abs(upperBoundary-close) <= abs(close-lowerBoundary)) upperBoundary else lowerBoundary
        }
        val distancePct = abs(close - trigger) / trigger * 100.0
        val withinOnePercent = distancePct <= MAX_READY_DISTANCE_PCT
        return when (direction) {
            Direction.BULLISH -> when {
                close < lowerBoundary -> Status.INVALIDATED
                close > trigger && previousClose != null && previousClose <= trigger -> Status.BREAKOUT
                close > trigger -> Status.DETECTED
                close < trigger && withinOnePercent -> Status.READY_TO_BREAK_OUT
                else -> Status.DETECTED
            }
            Direction.BEARISH -> when {
                close > upperBoundary -> Status.INVALIDATED
                close < trigger && previousClose != null && previousClose >= trigger -> Status.BREAKDOWN
                close < trigger -> Status.DETECTED
                close > trigger && withinOnePercent -> Status.READY_TO_BREAK_DOWN
                else -> Status.DETECTED
            }
            Direction.NEUTRAL -> {
                val upperDistancePct = abs(close - upperBoundary) / upperBoundary * 100.0
                val lowerDistancePct = abs(close - lowerBoundary) / lowerBoundary * 100.0
                val upperEligible = upperDistancePct <= MAX_READY_DISTANCE_PCT
                val lowerEligible = lowerDistancePct <= MAX_READY_DISTANCE_PCT
                when {
                    close > upperBoundary && previousClose != null && previousClose <= upperBoundary -> Status.BREAKOUT
                    close < lowerBoundary && previousClose != null && previousClose >= lowerBoundary -> Status.BREAKDOWN
                    close > upperBoundary || close < lowerBoundary -> Status.DETECTED
                    upperEligible && lowerEligible ->
                        if (upperDistancePct < lowerDistancePct) Status.READY_TO_BREAK_OUT
                        else Status.READY_TO_BREAK_DOWN
                    upperEligible && close < upperBoundary -> Status.READY_TO_BREAK_OUT
                    lowerEligible && close > lowerBoundary -> Status.READY_TO_BREAK_DOWN
                    else -> Status.DETECTED
                }
            }
        }
    }

    /** Maps internal detector states to the four user-facing pattern lifecycle labels. */
    internal fun displayStatusLabel(
        status: Status,
        direction: Direction,
        upperDistanceAtr: Double,
        lowerDistanceAtr: Double
    ): String = when (status) {
        Status.BREAKOUT -> "BREAKOUT"
        Status.BREAKDOWN -> "BREAKDOWN"
        Status.READY_TO_BREAK_OUT -> "READY TO BREAK OUT"
        Status.READY_TO_BREAK_DOWN -> "READY TO BREAK DOWN"
        Status.DETECTED -> "DETECTED"
        Status.FAILED_BREAKOUT -> "FAILED BREAKOUT"
        Status.FAILED_BREAKDOWN -> "FAILED BREAKDOWN"
        Status.INVALIDATED -> "PATTERN NEGATED"
    }

    /**
     * Median true range prevents isolated impulse candles from inflating the
     * swing-reversal threshold and hiding subsequent valid structure.
     */
    private fun robustSwingAtr(bars: List<Candle>, period: Int): Double {
        if (bars.size < 3 || period < 1) return 0.0
        val ranges = (1 until bars.size).map { i ->
            val candle = bars[i]
            val previousClose = bars[i - 1].close
            max(candle.high - candle.low,
                max(abs(candle.high - previousClose), abs(candle.low - previousClose)))
        }.takeLast(period).sorted()
        if (ranges.isEmpty()) return 0.0
        val middle = ranges.size / 2
        return if (ranges.size % 2 == 0) (ranges[middle - 1] + ranges[middle]) / 2.0
            else ranges[middle]
    }

    /** Wilder ATR(14), seeded with the arithmetic mean of the first 14 TRs. */
    internal fun wilderAtr(bars: List<Candle>, period: Int = 14): Double {
        if (period < 1 || bars.size <= period) return 0.0
        val trueRanges = (1 until bars.size).map { i ->
            val b = bars[i]; val previousClose = bars[i - 1].close
            max(b.high - b.low, max(abs(b.high - previousClose), abs(b.low - previousClose)))
        }
        if (trueRanges.size < period) return 0.0
        var value = trueRanges.take(period).average()
        for (i in period until trueRanges.size) value = (value * (period - 1) + trueRanges[i]) / period
        return value
    }

    /** Maximum completed bars an untriggered setup remains actionable. */
    internal fun maxActiveSetupAgeBars(timeframe: String): Int = when {
        timeframe.contains("month", ignoreCase = true) -> 4
        timeframe.contains("week", ignoreCase = true) -> 8
        timeframe.contains("30", ignoreCase = true) -> 24
        timeframe.contains("4", ignoreCase = true) -> 12
        timeframe.contains("2", ignoreCase = true) -> 18
        timeframe.contains("hour", ignoreCase = true) || timeframe.trim().lowercase(Locale.US) == "1h" -> 24
        else -> 15
    }

    private fun minimumTriangleSpanBars(timeframe: String): Int = when {
        timeframe.contains("month", ignoreCase = true) -> 6
        timeframe.contains("week", ignoreCase = true) -> 8
        else -> 12
    }

    private fun maxFormationAgeBars(timeframe: String): Int = when {
        timeframe.contains("month", ignoreCase = true) -> 12
        timeframe.contains("week", ignoreCase = true) -> 26
        timeframe.contains("30", ignoreCase = true) -> 24
        timeframe.contains("hour", ignoreCase = true) || timeframe.contains("min", ignoreCase = true) ||
            timeframe.trim().lowercase(Locale.US) in setOf("1h", "2h", "4h") -> 30
        else -> 40
    }

    private fun maxDoublePatternSpanBars(timeframe: String): Int = when {
        timeframe.contains("month", ignoreCase = true) -> 24
        timeframe.contains("week", ignoreCase = true) -> 40
        timeframe.contains("30", ignoreCase = true) -> 160
        timeframe.contains("hour", ignoreCase = true) || timeframe.contains("min", ignoreCase = true) ||
            timeframe.trim().lowercase(Locale.US) in setOf("1h", "2h", "4h") -> 100
        else -> 60
    }

    const val MAX_FORMATION_AGE_BARS = 40
    const val MIN_HISTORY_BARS = 24
    fun maxReadyDistancePct(timeframe: String): Double = MAX_READY_DISTANCE_PCT
    const val MAX_READY_DISTANCE_PCT = 1.0
    // Engine-level eligibility: distant formations never enter scanner results.
    const val MAX_DISPLAY_DISTANCE_PCT = 1.0

    internal fun isDisplayEligible(
        status: Status,
        direction: Direction,
        price: Double,
        trigger: Double,
        pattern: PatternType? = null
    ): Boolean {
        if (!price.isFinite() || price <= 0.0 || !trigger.isFinite() || trigger <= 0.0) return false
        // Retests are reactions at a previously established level. Their valid
        // geometry is checked by passesPatternGeometry(); applying the generic
        // pre-breakout directional gate here incorrectly removes bullish
        // support/breakout retests and bearish resistance/breakdown retests.
        if (pattern != null && isRetestPattern(pattern)) return true
        // Keep lifecycle outcomes visible even after price moves beyond the
        // readiness window. Proximity filtering applies only to active,
        // unconfirmed formations.
        if (status == Status.INVALIDATED || status == Status.BREAKOUT || status == Status.BREAKDOWN || status == Status.FAILED_BREAKOUT || status == Status.FAILED_BREAKDOWN) return true
        val signedDistancePct = (price - trigger) / trigger * 100.0
        return when (direction) {
            Direction.BULLISH -> price <= trigger && signedDistancePct >= -MAX_DISPLAY_DISTANCE_PCT
            Direction.BEARISH -> price >= trigger && signedDistancePct <= MAX_DISPLAY_DISTANCE_PCT
            Direction.NEUTRAL -> abs(signedDistancePct) <= MAX_DISPLAY_DISTANCE_PCT
        }
    }

    /** Live quote crossings are provisional; only a completed candle can confirm the event. */
    internal fun liveStatus(detection: Detection, price: Double): Status {
        if (!price.isFinite() || price <= 0.0 || detection.atr <= 0.0) return detection.status
        if (detection.status == Status.INVALIDATED) return detection.status
        // A retest is a support/resistance reaction, not a neckline breakout.
        // Its fitted line is not a breakout trigger.
        if (isRetestPattern(detection.pattern)) return Status.DETECTED
        val trigger = detection.neckline?.takeIf { it.isFinite() && it > 0.0 } ?: when (detection.direction) {
            Direction.BULLISH -> detection.upperBoundary
            Direction.BEARISH -> detection.lowerBoundary
            Direction.NEUTRAL -> if (abs(detection.upperBoundary-price) <= abs(price-detection.lowerBoundary)) detection.upperBoundary else detection.lowerBoundary
        }
        val extensionPct = abs(price-trigger) / trigger * 100.0
        // Confirmation is a one-candle event, not a persistent state. Once the
        // quote has moved beyond the neckline, do not keep showing the old
        // confirmation in live views; only a fresh completed-candle crossing
        // can create BREAKOUT / BREAKDOWN again.
        when (detection.direction) {
            Direction.BULLISH -> if (price < detection.lowerBoundary) return Status.DETECTED
            Direction.BEARISH -> if (price > detection.upperBoundary) return Status.DETECTED
            Direction.NEUTRAL -> Unit
        }
        // A live quote crossing is still provisional until the selected
        // timeframe candle closes. Keep it in the corresponding READY state;
        // only lifecycleStatus() over completed candles may emit BREAKOUT or
        // BREAKDOWN. Once crossed, do not apply the pre-breakout distance cap.
        return when (detection.direction) {
            Direction.BULLISH -> if (price >= trigger || extensionPct <= MAX_READY_DISTANCE_PCT)
                Status.READY_TO_BREAK_OUT else Status.DETECTED
            Direction.BEARISH -> if (price <= trigger || extensionPct <= MAX_READY_DISTANCE_PCT)
                Status.READY_TO_BREAK_DOWN else Status.DETECTED
            Direction.NEUTRAL -> if (detection.pattern == PatternType.RECTANGLE) {
                val upperGap = (detection.upperBoundary-price)/detection.upperBoundary*100.0
                val lowerGap = (price-detection.lowerBoundary)/detection.lowerBoundary*100.0
                when {
                    price > detection.upperBoundary -> Status.READY_TO_BREAK_OUT
                    price < detection.lowerBoundary -> Status.READY_TO_BREAK_DOWN
                    upperGap in 0.0..MAX_READY_DISTANCE_PCT -> Status.READY_TO_BREAK_OUT
                    lowerGap in 0.0..MAX_READY_DISTANCE_PCT -> Status.READY_TO_BREAK_DOWN
                    else -> Status.DETECTED
                }
            } else Status.DETECTED
        }
    }

    internal fun invalidationDescription(detection: Detection): String {
        if (detection.pattern == PatternType.RECTANGLE) return "Range invalidation: reassess after a completed " + detection.timeframe + " candle closes outside either boundary. Resistance: " + String.format(Locale.US, "%.2f", detection.upperBoundary) + "; support: " + String.format(Locale.US, "%.2f", detection.lowerBoundary) + "."
        val level = when (detection.direction) {
            Direction.BULLISH -> detection.lowerBoundary
            Direction.BEARISH -> detection.upperBoundary
            Direction.NEUTRAL -> return "No single directional invalidation level applies. Reassess both formation boundaries."
        }
        val rule = if (detection.direction == Direction.BULLISH) "below" else "above"
        return "Negation level: " + String.format(Locale.US, "%.2f", level) +
            ". The formation is invalidated by a completed " + detection.timeframe +
            " candle closing " + rule + " this level. A live-price breach remains provisional until candle close."
    }

    private const val MIN_SWING_REVERSAL_ATR = 0.85
    const val DETECTOR_VERSION = 31
}
