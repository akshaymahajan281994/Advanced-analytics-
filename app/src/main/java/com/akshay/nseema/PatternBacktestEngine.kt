package com.akshay.nseema

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Deterministic, candle-by-candle pattern replay.
 *
 * The detector callback must only inspect candles in 0..signalIndex. The engine
 * then evaluates subsequent candles, never the candle that created the signal.
 */
internal object PatternBacktestEngine {
    data class Bar(
        val timestamp: String,
        val open: Double,
        val high: Double,
        val low: Double,
        val close: Double
    )

    data class Levels(
        val entry: Double,
        val stop: Double,
        val target: Double,
        val bullish: Boolean
    )

    data class Trade(
        val signalTimestamp: String,
        val exitTimestamp: String,
        val entry: Double,
        val stop: Double,
        val target: Double,
        val favourablePct: Double,
        val adversePct: Double,
        val outcome: String,
        val barsHeld: Int,
        val signalAtrPct: Double,
        val grossReturnPct: Double = 0.0,
        val netReturnPct: Double = 0.0
    )

    data class Result(
        val sampleCount: Int,
        val wins: Int,
        val losses: Int,
        val unresolved: Int,
        val winRatePct: Double?,
        val averageFavourablePct: Double?,
        val medianFavourablePct: Double?,
        val p60FavourablePct: Double?,
        val averageAdversePct: Double?,
        val medianAdversePct: Double?,
        val averageFailureAdversePct: Double?,
        val medianFailureAdversePct: Double?,
        val p70AdversePct: Double?,
        val averageAtrPct: Double?,
        val currentAtrPct: Double?,
        val medianFavourableAtr: Double?,
        val medianAdverseAtr: Double?,
        val averageBarsToExit: Double?,
        val suggestedTargetPct: Double?,
        val suggestedStopPct: Double?,
        val trades: List<Trade>,
        val sufficientSample: Boolean,
        val profitFactor: Double? = null,
        val expectancyPct: Double? = null,
        val maxDrawdownPct: Double? = null
    )

    fun run(
        bars: List<Bar>,
        horizonBars: Int,
        minimumSignalGapBars: Int = horizonBars.coerceAtLeast(1),
        roundTripCostPct: Double = 0.20,
        warmupBars: Int = 0,
        detector: (signalIndex: Int) -> Levels?
    ): Result {
        if (bars.size < 30 || horizonBars < 1) return emptyResult()
        val trades = mutableListOf<Trade>()
        var blockedUntil = -1
        val effectiveCostPct = roundTripCostPct.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
        val effectiveGapBars = minimumSignalGapBars.coerceAtLeast(1)

        require(warmupBars >= 0) { "Warm-up bars cannot be negative" }
        for (signalIndex in warmupBars.coerceAtMost(bars.lastIndex) until bars.lastIndex) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("Historical simulation cancelled")
            if (signalIndex <= blockedUntil) continue
            // Only score signals with a complete forward observation window.
            // Partial tail windows otherwise bias MFE/MAE and time-exit statistics.
            if (signalIndex + horizonBars > bars.lastIndex) continue
            val signal = detector(signalIndex) ?: continue
            if (!signal.entry.isFinite() || !signal.stop.isFinite() ||
                !signal.target.isFinite() || signal.entry <= 0.0 ||
                signal.stop <= 0.0 || signal.target <= 0.0) continue
            if (signal.bullish && !(signal.stop < signal.entry && signal.target > signal.entry)) continue
            if (!signal.bullish && !(signal.target < signal.entry && signal.stop > signal.entry)) continue

            val end = min(bars.lastIndex, signalIndex + horizonBars)
            if (end <= signalIndex) continue
            // Confirmation is known only at the signal candle close. Simulate
            // execution at the next candle open to avoid same-candle look-ahead.
            val executableEntry = bars[signalIndex + 1].open
            if (!executableEntry.isFinite() || executableEntry <= 0.0) continue
            if (signal.bullish && executableEntry >= signal.target) continue
            if (!signal.bullish && executableEntry <= signal.target) continue
            val effective = signal.copy(entry = executableEntry)
            if (effective.bullish && effective.stop >= executableEntry) continue
            if (!effective.bullish && effective.stop <= executableEntry) continue
            var maxFavourable = 0.0
            var maxAdverse = 0.0
            var outcome = "TIME_EXIT"
            var exitIndex = end
            var exitPrice = bars[end].close
            var resolved = false

            for (j in signalIndex + 1..end) {
                val bar = bars[j]
                val favourable = if (signal.bullish) {
                    (bar.high - effective.entry) / effective.entry * 100.0
                } else {
                    (effective.entry - bar.low) / effective.entry * 100.0
                }
                val adverse = if (signal.bullish) {
                    (effective.entry - bar.low) / effective.entry * 100.0
                } else {
                    (bar.high - effective.entry) / effective.entry * 100.0
                }
                maxFavourable = max(maxFavourable, favourable)
                maxAdverse = max(maxAdverse, adverse)

                val stopHit = if (signal.bullish) bar.low <= effective.stop else bar.high >= effective.stop
                val targetHit = if (signal.bullish) bar.high >= effective.target else bar.low <= effective.target
                if (stopHit || targetHit) {
                    // Model opening gaps on both barriers. A stop gap fills at
                    // the worse open; a favourable target gap receives price
                    // improvement at the open. Otherwise fill at the barrier.
                    val stopGap = if (signal.bullish) bar.open <= effective.stop else bar.open >= effective.stop
                    val targetGap = if (signal.bullish) bar.open >= effective.target else bar.open <= effective.target
                    exitPrice = when {
                        stopHit -> if (stopGap && bar.open > 0.0) bar.open else effective.stop
                        targetHit && targetGap && bar.open > 0.0 -> bar.open
                        else -> effective.target
                    }
                    outcome = if (stopHit) "LOSS" else "WIN"
                    exitIndex = j
                    resolved = true
                    break
                }
            }

            val direction = if (signal.bullish) 1.0 else -1.0
            val grossReturn = (exitPrice / effective.entry - 1.0) * 100.0 * direction
            val netReturn = grossReturn - effectiveCostPct
            val finalOutcome = when {
                !resolved -> "TIME_EXIT"
                netReturn > 0.0 -> "WIN"
                else -> "LOSS"
            }

            trades += Trade(
                signalTimestamp = bars[signalIndex].timestamp,
                exitTimestamp = bars[exitIndex].timestamp,
                entry = effective.entry,
                stop = effective.stop,
                target = effective.target,
                favourablePct = maxFavourable.coerceAtLeast(0.0),
                adversePct = maxAdverse.coerceAtLeast(0.0),
                outcome = finalOutcome,
                barsHeld = exitIndex - signalIndex,
                signalAtrPct = atrPctAt(bars, signalIndex) ?: 0.0,
                grossReturnPct = grossReturn,
                netReturnPct = netReturn
            )
            blockedUntil = signalIndex + effectiveGapBars
        }

        if (trades.isEmpty()) return emptyResult()
        val favourable = trades.map { it.favourablePct }.sorted()
        val adverse = trades.map { it.adversePct }.sorted()
        val failedAdverse = trades.filter { it.outcome == "LOSS" }.map { it.adversePct }.sorted()
        val atrPcts = bars.indices.mapNotNull { atrPctAt(bars, it) }
        val currentAtrPct = atrPctAt(bars, bars.lastIndex)
        val favourableAtr = trades.mapNotNull { t -> t.signalAtrPct.takeIf { it > 0.0 }?.let { t.favourablePct / it } }.sorted()
        val adverseAtr = trades.mapNotNull { t -> t.signalAtrPct.takeIf { it > 0.0 }?.let { t.adversePct / it } }.sorted()
        val wins = trades.count { it.outcome == "WIN" }
        val losses = trades.count { it.outcome == "LOSS" }
        val unresolved = trades.count { it.outcome == "TIME_EXIT" }
        val enough = trades.size >= MIN_RELIABLE_SAMPLES
        val positiveNet = trades.map { it.netReturnPct }.filter { it > 0.0 }.sum()
        val negativeNet = abs(trades.map { it.netReturnPct }.filter { it < 0.0 }.sum())
        val profitFactor = if (negativeNet > 0.0) positiveNet / negativeNet else null
        var equity = 1.0
        var peakEquity = 1.0
        var maxDrawdownPct = 0.0
        trades.forEach { trade ->
            equity *= (1.0 + trade.netReturnPct / 100.0).coerceAtLeast(0.0)
            peakEquity = max(peakEquity, equity)
            if (peakEquity > 0.0) maxDrawdownPct = max(maxDrawdownPct, (peakEquity - equity) / peakEquity * 100.0)
        }

        return Result(
            sampleCount = trades.size,
            wins = wins,
            losses = losses,
            unresolved = unresolved,
            winRatePct = if (wins + losses > 0) wins.toDouble() / (wins + losses) * 100.0 else null,
            averageFavourablePct = favourable.average(),
            medianFavourablePct = percentile(favourable, 0.50),
            p60FavourablePct = percentile(favourable, 0.60),
            averageAdversePct = adverse.average(),
            medianAdversePct = percentile(adverse, 0.50),
            averageFailureAdversePct = failedAdverse.takeIf { it.isNotEmpty() }?.average(),
            medianFailureAdversePct = percentile(failedAdverse, 0.50),
            p70AdversePct = percentile(adverse, 0.70),
            averageAtrPct = atrPcts.takeIf { it.isNotEmpty() }?.average(),
            currentAtrPct = currentAtrPct,
            medianFavourableAtr = percentile(favourableAtr, 0.50),
            medianAdverseAtr = percentile(adverseAtr, 0.50),
            averageBarsToExit = trades.map { it.barsHeld.toDouble() }.average(),
            // Normalize old excursions by the ATR regime at each signal, then
            // scale the selected percentiles by today's ATR regime.
            suggestedTargetPct = if (enough && currentAtrPct != null) percentile(favourableAtr, 0.60)?.times(currentAtrPct)?.minus(effectiveCostPct)?.takeIf { it > 0.0 } else null,
            suggestedStopPct = if (enough && currentAtrPct != null) percentile(adverseAtr, 0.70)?.times(currentAtrPct)?.plus(effectiveCostPct) else null,
            trades = trades,
            sufficientSample = enough,
            profitFactor = profitFactor,
            expectancyPct = trades.map { it.netReturnPct }.average(),
            maxDrawdownPct = maxDrawdownPct
        )
    }


    data class HorizonProbability(
        val horizonBars: Int,
        val targetFirst: Int,
        val stopFirst: Int,
        val unresolved: Int,
        val targetPctOfAll: Double?,
        val stopPctOfAll: Double?,
        val medianBarsToTarget: Double?
    )

    data class AdaptiveResult(
        val trainingSamples: Int,
        val testSamples: Int,
        val targetAtrMultiple: Double?,
        val stopAtrMultiple: Double?,
        val currentAtrPct: Double?,
        val targetDistancePct: Double?,
        val stopDistancePct: Double?,
        val horizons: List<HorizonProbability>,
        val sufficientlyTested: Boolean,
        val purgedTrainingSamples: Int = 0,
        val embargoBars: Int = 0
    )

    /**
     * Walk-forward volatility simulation. The earliest 70% of non-overlapping
     * signals are candidate calibration observations; overlapping outcome windows
     * are purged and a full-horizon embargo precedes the untouched later 30% test.
     * Same-candle target/stop collisions are conservatively counted as stop-first.
     */
    fun runAdaptive(
        bars: List<Bar>,
        maxHorizonBars: Int,
        bullish: Boolean,
        minimumSignalGapBars: Int = maxHorizonBars.coerceAtLeast(1),
        warmupBars: Int = 0,
        detector: (signalIndex: Int) -> Boolean
    ): AdaptiveResult {
        if (bars.size < 60 || maxHorizonBars < 3) return emptyAdaptiveResult()
        data class Observation(
            val signalIndex: Int,
            val entry: Double,
            val atr: Double,
            val favourableAtr: Double,
            val adverseAtr: Double
        )
        val observations = mutableListOf<Observation>()
        // Build ATR once in a single chronological pass. Each signal then reads
        // its already-warmed rolling value instead of recalculating 14 ranges.
        val atrSeries = rollingAtrSeries(bars, 14)
        var blockedUntil = -1
        require(warmupBars >= 0) { "Warm-up bars cannot be negative" }
        for (signalIndex in maxOf(1, warmupBars) until bars.lastIndex) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("Adaptive simulation cancelled")
            if (signalIndex <= blockedUntil || !detector(signalIndex)) continue
            // Calibration and holdout observations must have the full maximum
            // horizon; do not let recent, right-censored signals enter either set.
            if (signalIndex + maxHorizonBars > bars.lastIndex) continue
            val entry = bars[signalIndex + 1].open
            val atr = atrSeries.getOrNull(signalIndex)?.takeIf { it.isFinite() && it > 0.0 } ?: continue
            if (!entry.isFinite() || entry <= 0.0 || atr <= 0.0) continue
            val end = min(bars.lastIndex, signalIndex + maxHorizonBars)
            var favourable = 0.0
            var adverse = 0.0
            for (j in signalIndex + 1..end) {
                val b = bars[j]
                val fav = if (bullish) (b.high - entry) / atr else (entry - b.low) / atr
                val adv = if (bullish) (entry - b.low) / atr else (b.high - entry) / atr
                favourable = max(favourable, fav)
                adverse = max(adverse, adv)
            }
            observations += Observation(signalIndex, entry, atr, favourable.coerceAtLeast(0.0), adverse.coerceAtLeast(0.0))
            blockedUntil = signalIndex + minimumSignalGapBars.coerceAtLeast(1)
        }
        // Always expose the actual chronological split when observations exist.
        // Expose the chronological split, but do not label estimates reliable
        // until there are at least 30 calibration and 30 untouched test signals.
        if (observations.size < 2) return emptyAdaptiveResult(observations.size, 0)
        val split = (observations.size * 0.70).toInt().coerceIn(1, observations.lastIndex)
        val rawTraining = observations.take(split)
        val testing = observations.drop(split)
        // Purge training outcomes that touch the unseen boundary, then apply a
        // full-horizon embargo. Calibration labels therefore cannot overlap or
        // sit immediately adjacent to the first out-of-sample event.
        val embargoBars = maxHorizonBars.coerceAtLeast(1)
        val testBoundary = testing.first().signalIndex
        val training = rawTraining.filter { it.signalIndex + maxHorizonBars < testBoundary - embargoBars }
        val purgedTrainingSamples = rawTraining.size - training.size
        val targetMultiple = percentile(training.map { it.favourableAtr }.sorted(), 0.60)
        val stopMultiple = percentile(training.map { it.adverseAtr }.sorted(), 0.70)
        val currentAtr = atrSeries.lastOrNull()?.takeIf { it.isFinite() && it > 0.0 }
        val currentClose = bars.last().close
        val currentAtrPct = if (currentClose > 0.0 && currentAtr != null) currentAtr / currentClose * 100.0 else null
        if (targetMultiple == null || stopMultiple == null || targetMultiple <= 0.0 || stopMultiple <= 0.0) {
            return emptyAdaptiveResult(training.size, testing.size, purgedTrainingSamples, embargoBars)
        }
        val horizons = listOf(
            (maxHorizonBars / 3).coerceAtLeast(1),
            ((maxHorizonBars * 2) / 3).coerceAtLeast(2),
            maxHorizonBars
        ).distinct().sorted().map { horizon ->
            var targetFirst = 0
            var stopFirst = 0
            var unresolved = 0
            val targetBars = mutableListOf<Double>()
            for (observation in testing) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("Adaptive simulation cancelled")
                val target = observation.entry + (if (bullish) 1.0 else -1.0) * observation.atr * targetMultiple
                val stop = observation.entry + (if (bullish) -1.0 else 1.0) * observation.atr * stopMultiple
                val end = min(bars.lastIndex, observation.signalIndex + horizon)
                var outcome = "TIME"
                var hitBars = 0
                for (j in observation.signalIndex + 1..end) {
                    val b = bars[j]
                    val stopHit = if (bullish) b.low <= stop else b.high >= stop
                    val targetHit = if (bullish) b.high >= target else b.low <= target
                    if (stopHit || targetHit) {
                        outcome = if (stopHit) "STOP" else "TARGET"
                        hitBars = j - observation.signalIndex
                        break
                    }
                }
                when (outcome) {
                    "TARGET" -> { targetFirst++; targetBars += hitBars.toDouble() }
                    "STOP" -> stopFirst++
                    else -> unresolved++
                }
            }
            val total = testing.size.toDouble().takeIf { it > 0.0 }
            HorizonProbability(
                horizonBars = horizon,
                targetFirst = targetFirst,
                stopFirst = stopFirst,
                unresolved = unresolved,
                targetPctOfAll = total?.let { targetFirst / it * 100.0 },
                stopPctOfAll = total?.let { stopFirst / it * 100.0 },
                medianBarsToTarget = percentile(targetBars.sorted(), 0.50)
            )
        }
        val enough = training.size >= MIN_ADAPTIVE_TRAINING && testing.size >= MIN_ADAPTIVE_TEST
        return AdaptiveResult(
            trainingSamples = training.size,
            testSamples = testing.size,
            targetAtrMultiple = targetMultiple,
            stopAtrMultiple = stopMultiple,
            currentAtrPct = currentAtrPct,
            targetDistancePct = currentAtrPct?.let { targetMultiple * it },
            stopDistancePct = currentAtrPct?.let { stopMultiple * it },
            horizons = horizons,
            sufficientlyTested = enough,
            purgedTrainingSamples = purgedTrainingSamples,
            embargoBars = embargoBars
        )
    }


    data class MonteCarloModelResult(
        val paths: Int,
        val targetFirst: Int,
        val stopFirst: Int,
        val unresolved: Int,
        val targetProbabilityPct: Double,
        val stopProbabilityPct: Double,
        val unresolvedProbabilityPct: Double,
        val expectedReturnPct: Double,
        val p1TerminalReturnPct: Double,
        val p50TerminalReturnPct: Double,
        val p99TerminalReturnPct: Double,
        val medianBarsToTarget: Double?,
        val medianBarsToStop: Double?,
        val p5TerminalReturnPct: Double = 0.0,
        val p95TerminalReturnPct: Double = 0.0,
        val cvar5TerminalReturnPct: Double = 0.0,
        val cvar1TerminalReturnPct: Double = 0.0,
        val targetConditionalReturnPct: Double? = null,
        val stopConditionalReturnPct: Double? = null,
        val unresolvedAverageReturnPct: Double? = null,
        val unresolvedMedianReturnPct: Double? = null,
        val unresolvedP5ReturnPct: Double? = null,
        val unresolvedP95ReturnPct: Double? = null,
        val unresolvedProfitablePct: Double? = null,
        val probabilityStandardErrorPct: Double = 0.0,
        val targetProbabilityLower95Pct: Double = 0.0,
        val targetProbabilityUpper95Pct: Double = 0.0,
        val stopProbabilityLower95Pct: Double = 0.0,
        val stopProbabilityUpper95Pct: Double = 0.0,
        val extendedTargetFirst: Int = 0,
        val extendedStopFirst: Int = 0,
        val extendedStillUnresolved: Int = 0,
        val extendedHorizonBars: Int = 0,
        val medianAdditionalBarsToTarget: Double? = null,
        val medianAdditionalBarsToStop: Double? = null,
        val medianAdditionalBarsToResolution: Double? = null
    )

    data class MonteCarloResult(
        val totalPaths: Int,
        val historicalPaths: Int,
        val statisticalPaths: Int,
        val targetFirst: Int,
        val stopFirst: Int,
        val unresolved: Int,
        val targetProbabilityPct: Double,
        val stopProbabilityPct: Double,
        val unresolvedProbabilityPct: Double,
        val medianBarsToTarget: Double?,
        val medianBarsToStop: Double?,
        val expectedReturnPct: Double,
        val medianTerminalReturnPct: Double,
        val p1TerminalReturnPct: Double,
        val p99TerminalReturnPct: Double,
        val targetPrice: Double,
        val stopPrice: Double,
        val sufficientlySampled: Boolean,
        val garchOmega: Double = 0.0,
        val garchAlpha: Double = 0.0,
        val garchBeta: Double = 0.0,
        val garchPersistence: Double = 0.0,
        val garchConverged: Boolean = false,
        val averageBlockLength: Double = 0.0,
        val historicalModel: MonteCarloModelResult,
        val garchModel: MonteCarloModelResult,
        val calibrationTrainingBars: Int = 0,
        val calibrationHoldoutBars: Int = 0,
        val trainingVolatilityPct: Double = 0.0,
        val holdoutVolatilityPct: Double = 0.0,
        val holdoutVolatilityRatio: Double = 1.0,
        val holdoutWithinP5P95Pct: Double = 0.0,
        val holdoutWithinP1P99Pct: Double = 0.0,
        val trainingMedianReturnPct: Double = 0.0,
        val holdoutMedianReturnPct: Double = 0.0,
        val holdoutPositiveReturnPct: Double = 0.0
    )

    private data class GarchFit(
        val omega: Double, val alpha: Double, val beta: Double,
        val variance: Double, val residuals: List<Double>, val converged: Boolean
    )

    /**
     * Two-model Monte Carlo. pathCountPerModel is run independently for each
     * model, so the default produces 20,000 paths in total.
     */
    fun runMonteCarlo(
        bars: List<Bar>, bullish: Boolean, horizonBars: Int,
        entryPrice: Double, targetPrice: Double, stopPrice: Double,
        pathCountPerModel: Int = 20_000, seed: Int = 42,
        onProgress: ((Int) -> Unit)? = null,
        volatilityMultiplier: Double = 1.0,
        periodsPerYear: Double = 252.0
    ): MonteCarloResult? {
        if (bars.size < 60 || horizonBars < 1 || entryPrice <= 0.0 ||
            targetPrice <= 0.0 || stopPrice <= 0.0 || pathCountPerModel < 100) return null
        if ((bullish && !(stopPrice < entryPrice && targetPrice > entryPrice)) ||
            (!bullish && !(targetPrice < entryPrice && stopPrice > entryPrice))) return null
        val atr = atrAbsAt(bars, bars.lastIndex) ?: return null

        data class Sample(val move: Double, val gap: Double, val up: Double, val down: Double)
        class Bucket {
            val terminal = mutableListOf<Double>()
            val targetReturns = mutableListOf<Double>()
            val stopReturns = mutableListOf<Double>()
            val openReturns = mutableListOf<Double>()
            val targetTimes = mutableListOf<Double>()
            val stopTimes = mutableListOf<Double>()
            var extTarget = 0
            var extStop = 0
            var extOpen = 0
            val extTargetTimes = mutableListOf<Double>()
            val extStopTimes = mutableListOf<Double>()
        }

        // All completed candles feed the live forecast, including the most recent ones.
        val history = bars.zipWithNext().mapNotNull { (p, b) ->
            if (p.close <= 0 || b.close <= 0 || b.open <= 0 || b.high < b.low) null
            else Sample(
                ln(b.close / p.close), ln(b.open / p.close),
                (b.high / p.close - 1.0).coerceAtLeast(0.0),
                (1.0 - b.low / p.close).coerceAtLeast(0.0)
            )
        }
        if (history.size < 100) return null
        val returns = history.map { it.move }
        val mean = returns.average()
        val centered = returns.map { it - mean }
        val variance = centered.map { it * it }.average()
        if (!variance.isFinite() || variance <= 1e-12) return null
        val garch = fitGarch11(centered) ?: return null

        val multiplier = volatilityMultiplier.coerceIn(0.60, 1.60)
        // up + down is roughly one true range, so it compares directly with ATR%.
        val averageRange = history.map { it.up + it.down }.average().coerceAtLeast(0.0001)
        val regime = (atr / bars.last().close / averageRange).coerceIn(0.60, 1.80)
        // One-step-ahead GARCH variance from the latest candle.
        val nextVariance = garch.omega + garch.alpha * centered.last() * centered.last() +
            garch.beta * garch.variance
        val blockEstimate = optimalBlockLength(centered).coerceIn(2.0, 20.0)
        val block = blockEstimate.toInt().coerceAtLeast(2)
        val costPct = 0.20
        val direction = if (bullish) 1.0 else -1.0
        var completed = 0

        fun returnAt(price: Double) = (price / entryPrice - 1.0) * 100.0 * direction - costPct

        fun simulate(useGarch: Boolean, random: Random): Bucket {
            val bucket = Bucket()
            repeat(pathCountPerModel) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("Simulation cancelled")
                var close = entryPrice
                var h = nextVariance * multiplier * multiplier
                var start = 0
                var offset = block
                var resolved = false
                // Primary horizon, then the same process continues for the extended diagnostic.
                for (step in 1..horizonBars * 2) {
                    if (offset >= block) {
                        start = random.nextInt(history.size - block + 1)
                        offset = 0
                    }
                    val i = start + offset
                    offset++
                    val s = history[i]
                    val scale: Double
                    val move: Double
                    if (useGarch) {
                        scale = sqrt(h / variance).coerceIn(0.40, 2.50)
                        val shock = sqrt(h) * garch.residuals[i]
                        move = shock
                        h = (garch.omega * multiplier * multiplier + garch.alpha * shock * shock +
                            garch.beta * h).coerceAtLeast(1e-12)
                    } else {
                        scale = regime * multiplier
                        move = (s.move - mean) * scale // no drift is projected forward
                    }
                    val open = close * exp((s.gap * scale).coerceIn(-0.15, 0.15))
                    val next = close * exp(move.coerceIn(-0.35, 0.35))
                    val high = max(max(open, next), close * (1.0 + (s.up * scale).coerceAtMost(0.30)))
                    val low = min(min(open, next), close * (1.0 - (s.down * scale).coerceAtMost(0.30)))

                    val gapStop = if (bullish) open <= stopPrice else open >= stopPrice
                    val gapTarget = if (bullish) open >= targetPrice else open <= targetPrice
                    val hitStop = gapStop || (!gapTarget && if (bullish) low <= stopPrice else high >= stopPrice)
                    val hitTarget = !hitStop && (gapTarget || if (bullish) high >= targetPrice else low <= targetPrice)

                    if (hitStop || hitTarget) {
                        if (step <= horizonBars) {
                            val fill = when {
                                gapStop || gapTarget -> open
                                hitStop -> stopPrice
                                else -> targetPrice
                            }
                            val r = returnAt(fill)
                            bucket.terminal += r
                            if (hitStop) {
                                bucket.stopReturns += r
                                bucket.stopTimes += step.toDouble()
                            } else {
                                bucket.targetReturns += r
                                bucket.targetTimes += step.toDouble()
                            }
                        } else if (hitStop) {
                            bucket.extStop++
                            bucket.extStopTimes += (step - horizonBars).toDouble()
                        } else {
                            bucket.extTarget++
                            bucket.extTargetTimes += (step - horizonBars).toDouble()
                        }
                        resolved = true
                        break
                    }
                    close = next
                    if (step == horizonBars) {
                        val r = returnAt(close)
                        bucket.terminal += r
                        bucket.openReturns += r
                    }
                }
                if (!resolved) bucket.extOpen++
                completed++
                if (completed % 256 == 0) onProgress?.invoke(completed)
            }
            return bucket
        }

        val historical = simulate(false, Random(seed.toLong() xor 0x4A17L))
        val garchRun = simulate(true, Random(seed.toLong() xor 0x6C39L))

        fun q(sorted: List<Double>, p: Double) = percentile(sorted, p) ?: 0.0

        fun model(b: Bucket): MonteCarloModelResult {
            val sorted = b.terminal.sorted()
            val open = b.openReturns.sorted()
            val total = sorted.size.toDouble()
            val targetP = b.targetReturns.size / total
            val stopP = b.stopReturns.size / total
            // Wilson interval: centre and half width.
            fun interval(p: Double): Pair<Double, Double> {
                val z2 = 1.96 * 1.96
                val centre = (p + z2 / (2 * total)) / (1 + z2 / total)
                val half = 1.96 * sqrt(p * (1 - p) / total + z2 / (4 * total * total)) / (1 + z2 / total)
                return (centre - half).coerceAtLeast(0.0) * 100.0 to (centre + half).coerceAtMost(1.0) * 100.0
            }
            fun tail(f: Double) = sorted.take(kotlin.math.ceil(total * f).toInt().coerceAtLeast(1)).average()
            fun avg(v: List<Double>) = v.takeIf { it.isNotEmpty() }?.average()
            val targetCi = interval(targetP)
            val stopCi = interval(stopP)
            return MonteCarloModelResult(
                paths = sorted.size,
                targetFirst = b.targetReturns.size,
                stopFirst = b.stopReturns.size,
                unresolved = open.size,
                targetProbabilityPct = targetP * 100.0,
                stopProbabilityPct = stopP * 100.0,
                unresolvedProbabilityPct = open.size / total * 100.0,
                expectedReturnPct = sorted.average(),
                p1TerminalReturnPct = q(sorted, .01),
                p50TerminalReturnPct = q(sorted, .50),
                p99TerminalReturnPct = q(sorted, .99),
                medianBarsToTarget = percentile(b.targetTimes.sorted(), .5),
                medianBarsToStop = percentile(b.stopTimes.sorted(), .5),
                p5TerminalReturnPct = q(sorted, .05),
                p95TerminalReturnPct = q(sorted, .95),
                cvar5TerminalReturnPct = tail(0.05),
                cvar1TerminalReturnPct = tail(0.01),
                targetConditionalReturnPct = avg(b.targetReturns),
                stopConditionalReturnPct = avg(b.stopReturns),
                unresolvedAverageReturnPct = avg(open),
                unresolvedMedianReturnPct = percentile(open, .50),
                unresolvedP5ReturnPct = percentile(open, .05),
                unresolvedP95ReturnPct = percentile(open, .95),
                unresolvedProfitablePct = avg(open.map { if (it > 0.0) 100.0 else 0.0 }),
                probabilityStandardErrorPct = sqrt(targetP * (1 - targetP) / total) * 100.0,
                targetProbabilityLower95Pct = targetCi.first,
                targetProbabilityUpper95Pct = targetCi.second,
                stopProbabilityLower95Pct = stopCi.first,
                stopProbabilityUpper95Pct = stopCi.second,
                extendedTargetFirst = b.extTarget,
                extendedStopFirst = b.extStop,
                extendedStillUnresolved = b.extOpen,
                extendedHorizonBars = horizonBars * 2,
                medianAdditionalBarsToTarget = percentile(b.extTargetTimes.sorted(), .50),
                medianAdditionalBarsToStop = percentile(b.extStopTimes.sorted(), .50),
                medianAdditionalBarsToResolution = percentile((b.extTargetTimes + b.extStopTimes).sorted(), .50)
            )
        }

        val hm = model(historical)
        val gm = model(garchRun)
        val terminal = (historical.terminal + garchRun.terminal).sorted()
        val total = terminal.size

        // Chronological 70/30 split, used only as a diagnostic.
        val split = (returns.size * 0.70).toInt()
        val training = returns.take(split).sorted()
        val holdout = returns.drop(split)
        fun coverage(lo: Double, hi: Double) =
            holdout.count { it >= q(training, lo) && it <= q(training, hi) } * 100.0 / holdout.size
        val annual = sqrt(periodsPerYear / 252.0)
        val trainingVol = annualizedVolatility(returns.take(split)) * annual
        val holdoutVol = annualizedVolatility(holdout) * annual

        return MonteCarloResult(
            totalPaths = total,
            historicalPaths = hm.paths,
            statisticalPaths = gm.paths,
            targetFirst = hm.targetFirst + gm.targetFirst,
            stopFirst = hm.stopFirst + gm.stopFirst,
            unresolved = hm.unresolved + gm.unresolved,
            targetProbabilityPct = (hm.targetFirst + gm.targetFirst) * 100.0 / total,
            stopProbabilityPct = (hm.stopFirst + gm.stopFirst) * 100.0 / total,
            unresolvedProbabilityPct = (hm.unresolved + gm.unresolved) * 100.0 / total,
            medianBarsToTarget = percentile((historical.targetTimes + garchRun.targetTimes).sorted(), .5),
            medianBarsToStop = percentile((historical.stopTimes + garchRun.stopTimes).sorted(), .5),
            expectedReturnPct = terminal.average(),
            medianTerminalReturnPct = q(terminal, .50),
            p1TerminalReturnPct = q(terminal, .01),
            p99TerminalReturnPct = q(terminal, .99),
            targetPrice = targetPrice,
            stopPrice = stopPrice,
            sufficientlySampled = history.size >= 250 && garch.converged,
            garchOmega = garch.omega,
            garchAlpha = garch.alpha,
            garchBeta = garch.beta,
            garchPersistence = garch.alpha + garch.beta,
            garchConverged = garch.converged,
            averageBlockLength = blockEstimate,
            historicalModel = hm,
            garchModel = gm,
            calibrationTrainingBars = split,
            calibrationHoldoutBars = holdout.size,
            trainingVolatilityPct = trainingVol,
            holdoutVolatilityPct = holdoutVol,
            holdoutVolatilityRatio = holdoutVol / trainingVol.coerceAtLeast(1e-9),
            holdoutWithinP5P95Pct = coverage(.05, .95),
            holdoutWithinP1P99Pct = coverage(.01, .99),
            trainingMedianReturnPct = q(training, .50),
            holdoutMedianReturnPct = q(holdout.sorted(), .50),
            holdoutPositiveReturnPct = holdout.count { it > 0.0 } * 100.0 / holdout.size
        )
    }

    private fun annualizedVolatility(values:List<Double>):Double{
        if(values.size<2)return 0.0
        val mean=values.average()
        return sqrt(values.sumOf{(it-mean)*(it-mean)}/(values.size-1))*sqrt(252.0)*100.0
    }

    /** Estimate a data-driven block length from return autocorrelation decay. */
    private fun optimalBlockLength(values:List<Double>):Double{
        if(values.size<20)return 5.0
        val mean=values.average()
        val centered=values.map{it-mean}
        val denom=centered.sumOf{it*it}
        if(denom<=1e-12)return 5.0
        var decorrelationLag=1
        for(lag in 1..min(20,values.size/4)){
            val rho=centered.indices.drop(lag).sumOf{i->centered[i]*centered[i-lag]}/denom
            if(!rho.isFinite()||abs(rho)<0.10){decorrelationLag=lag;break}
            decorrelationLag=lag
        }
        return (2.0*decorrelationLag).coerceIn(2.0,20.0)
    }

    /** Constrained Gaussian-QMLE grid fit; innovations are subsequently bootstrapped empirically. */
    private fun fitGarch11(centered:List<Double>):GarchFit?{
        if(centered.size<100||centered.any{!it.isFinite()})return null
        val v=centered.map{it*it}.average()
        if(v<=1e-12||!v.isFinite())return null
        var bestLoss=Double.POSITIVE_INFINITY
        var best:GarchFit?=null
        val alphas=listOf(.03,.05,.08,.10,.12,.15,.18,.20,.25,.30)
        val betas=listOf(.55,.60,.65,.70,.75,.80,.82,.85,.88,.90,.92,.94,.96)
        for(a in alphas)for(b in betas){
            if(a+b>=.995)continue
            val omega=v*(1.0-a-b)
            var h=v
            var loss=0.0
            val hs=DoubleArray(centered.size)
            for(i in centered.indices){
                h=(omega+a*(if(i==0)v else centered[i-1]*centered[i-1])+b*h).coerceAtLeast(1e-12)
                hs[i]=h
                loss+=ln(h)+centered[i]*centered[i]/h
            }
            if(loss<bestLoss&&loss.isFinite()){
                bestLoss=loss
                val z=centered.indices.map{centered[it]/sqrt(hs[it])}
                val zMean=z.average()
                val zVar=z.map{(it-zMean)*(it-zMean)}.average()
                val normalized=z.map{(it-zMean)/sqrt(zVar.coerceAtLeast(1e-12))}
                best=GarchFit(omega,a,b,hs.last(),normalized,true)
            }
        }
        return best
    }

    /** O(n) rolling simple ATR series used by historical walk-forward calibration. */
    private fun rollingAtrSeries(bars: List<Bar>, period: Int): DoubleArray {
        val result = DoubleArray(bars.size) { Double.NaN }
        if (period <= 0 || bars.size <= period) return result
        var rolling = 0.0
        for (i in 1 until bars.size) {
            val bar = bars[i]
            val previousClose = bars[i - 1].close
            val trueRange = max(bar.high - bar.low, max(abs(bar.high - previousClose), abs(bar.low - previousClose)))
            rolling += trueRange
            if (i > period) {
                val removed = bars[i - period]
                val priorClose = bars[i - period - 1].close
                rolling -= max(removed.high - removed.low, max(abs(removed.high - priorClose), abs(removed.low - priorClose)))
            }
            if (i >= period) result[i] = rolling / period
        }
        return result
    }

    private fun atrAbsAt(bars: List<Bar>, index: Int): Double? {
        if (index !in bars.indices || index == 0) return null
        val from = (index - 13).coerceAtLeast(1)
        val ranges = (from..index).map { i ->
            val b = bars[i]
            val previous = bars[i - 1].close
            max(b.high - b.low, max(abs(b.high - previous), abs(b.low - previous)))
        }
        return ranges.average().takeIf { it.isFinite() && it > 0.0 }
    }

    private fun emptyAdaptiveResult(training: Int = 0, testing: Int = 0, purged: Int = 0, embargo: Int = 0) = AdaptiveResult(
        training, testing, null, null, null, null, null, emptyList(), false, purged, embargo
    )

    private fun atrPctAt(bars: List<Bar>, index: Int): Double? {
        if (index !in bars.indices || index == 0) return null
        val from = (index - 13).coerceAtLeast(1)
        val ranges = (from..index).map { i ->
            val b = bars[i]
            val previous = bars[i - 1].close
            max(b.high - b.low, max(abs(b.high - previous), abs(b.low - previous)))
        }
        val close = bars[index].close
        return if (close > 0.0 && ranges.isNotEmpty()) (ranges.average() / close * 100.0).takeIf { it.isFinite() && it > 0.0 } else null
    }

    private fun percentile(sorted: List<Double>, p: Double): Double? {
        if (sorted.isEmpty()) return null
        val position = (sorted.size - 1) * p.coerceIn(0.0, 1.0)
        val lower = position.toInt()
        val upper = (lower + 1).coerceAtMost(sorted.lastIndex)
        val fraction = position - lower
        return sorted[lower] * (1.0 - fraction) + sorted[upper] * fraction
    }

    private fun emptyResult() = Result(
        0, 0, 0, 0, null, null, null, null, null, null, null,
        null, null, null, null, null, null, null, null, null, emptyList(), false,
        null, null, null
    )

    const val MIN_RELIABLE_SAMPLES = 30
    const val MIN_ADAPTIVE_TRAINING = 20
    const val MIN_ADAPTIVE_TEST = 20
}
