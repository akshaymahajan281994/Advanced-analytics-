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
        val extendedHorizonBars: Int = 0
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
        pathCountPerModel: Int = 10_000, seed: Int = 42,
        onProgress: ((Int) -> Unit)? = null,
        volatilityMultiplier: Double = 1.0
    ): MonteCarloResult? {
        if (bars.size < 60 || horizonBars < 1 || entryPrice <= 0.0 ||
            targetPrice <= 0.0 || stopPrice <= 0.0 || pathCountPerModel < 100) return null
        val atr = atrAbsAt(bars, bars.lastIndex) ?: return null
        if ((bullish && !(stopPrice < entryPrice && targetPrice > entryPrice)) ||
            (!bullish && !(targetPrice < entryPrice && stopPrice > entryPrice))) return null

        data class ReturnBar(val logReturn: Double, val openGapLog: Double,
                             val upExcursion: Double, val downExcursion: Double)
        data class Bucket(
            var target: Int = 0, var stop: Int = 0, var unresolved: Int = 0,
            val targetTimes: MutableList<Double> = mutableListOf(),
            val stopTimes: MutableList<Double> = mutableListOf(),
            val terminal: MutableList<Double> = mutableListOf(),
            val targetReturns: MutableList<Double> = mutableListOf(),
            val stopReturns: MutableList<Double> = mutableListOf(),
            val unresolvedReturns: MutableList<Double> = mutableListOf(),
            var extendedTarget: Int = 0,
            var extendedStop: Int = 0,
            var extendedUnresolved: Int = 0
        )
        val fullHistory = bars.zipWithNext().mapNotNull { (p,b) ->
            if (p.close<=0 || b.close<=0 || b.open<=0 || b.high<b.low) null else {
                val up=(b.high/p.close-1.0).coerceAtLeast(0.0)
                val down=(1.0-b.low/p.close).coerceAtLeast(0.0)
                ReturnBar(ln(b.close/p.close),ln(b.open/p.close),up,down)
            }
        }
        if(fullHistory.size<100)return null
        // Strict chronological split: model fitting and path resampling use
        // only the first 70%; the final 30% is held out from model fitting.
        val trainingSize=(fullHistory.size*0.70).toInt().coerceAtLeast(50)
        val history=fullHistory.take(trainingSize)
        val holdoutReturns=fullHistory.drop(trainingSize).map{it.logReturn}
        if(holdoutReturns.size<20)return null
        val returns=history.map{it.logReturn}
        val mean=returns.average()
        val centered=returns.map{it-mean}
        val variance=centered.map{it*it}.average()
        if(!variance.isFinite()||variance<=1e-12)return null
        val garch=fitGarch11(centered) ?: return null
        val currentAtrPct=atr/bars.last().close
        val histRange=history.map{it.upExcursion+it.downExcursion}.average()
        val regimeScale=(currentAtrPct/(histRange/2.0).coerceAtLeast(0.0001)).coerceIn(0.60,1.80)*volatilityMultiplier.coerceIn(0.60,1.60)
        val historicalRandom=Random(seed.toLong() xor 0x4A17L)
        val garchRandom=Random(seed.toLong() xor 0x6C39L)
        val averageBlockLength=optimalBlockLength(centered).coerceIn(2.0,20.0)
        val blockLength=averageBlockLength.toInt().coerceAtLeast(2)
        val residuals=garch.residuals
        if(residuals.size<30)return null
        val historical=Bucket()
        val garchBucket=Bucket()
        val costPct=0.20
        var completed=0
        fun evaluatePath(useGarch:Boolean, bucket:Bucket){
            val random=if(useGarch)garchRandom else historicalRandom
            if(Thread.currentThread().isInterrupted) throw InterruptedException("Simulation cancelled")
            var close=entryPrice;var outcome=0;var hitAt=0
            var blockStart=0;var blockOffset=blockLength
            var conditionalVariance=garch.variance*regimeScale*regimeScale
            var previousInnovation=0.0
            for(step in 1..horizonBars){
                if(Thread.currentThread().isInterrupted) throw InterruptedException("Simulation cancelled")
                if(blockOffset>=blockLength){
                    blockStart=random.nextInt((if(useGarch)residuals.size else history.size)-blockLength+1)
                    blockOffset=0
                }
                val idx=(blockStart+blockOffset).coerceAtMost(if(useGarch)residuals.lastIndex else history.lastIndex)
                blockOffset++
                val open:Double;val nextClose:Double;val high:Double;val low:Double
                if(!useGarch){
                    val sample=history[idx]
                    open=(close*exp(sample.openGapLog*regimeScale)).coerceAtLeast(0.01)
                    nextClose=(close*exp(sample.logReturn*regimeScale)).coerceAtLeast(0.01)
                    high=max(max(open,nextClose),close*(1.0+sample.upExcursion*regimeScale))
                    low=min(min(open,nextClose),(close*(1.0-sample.downExcursion*regimeScale)).coerceAtLeast(0.01))
                }else{
                    val z=residuals[idx]
                    val innovation=sqrt(conditionalVariance)*z
                    val logMove=mean.coerceIn(-sqrt(garch.variance)*0.20,sqrt(garch.variance)*0.20)*regimeScale+innovation
                    val gap=(history[idx].openGapLog*regimeScale).coerceIn(-0.15,0.15)
                    open=(close*exp(gap)).coerceAtLeast(0.01)
                    nextClose=(close*exp(logMove)).coerceAtLeast(0.01)
                    val conditionalScale=(sqrt(conditionalVariance/garch.variance.coerceAtLeast(1e-12))).coerceIn(0.40,2.50)
                    val up=(history[idx].upExcursion*conditionalScale).coerceAtMost(0.25)
                    val down=(history[idx].downExcursion*conditionalScale).coerceAtMost(0.25)
                    high=max(max(open,nextClose),close*(1.0+up))
                    low=min(min(open,nextClose),(close*(1.0-down)).coerceAtLeast(0.01))
                    previousInnovation=innovation
                    conditionalVariance=(garch.omega*regimeScale*regimeScale+
                        garch.alpha*previousInnovation*previousInnovation+
                        garch.beta*conditionalVariance).coerceAtLeast(1e-12)
                }
                val stopTouched=if(bullish)low<=stopPrice else high>=stopPrice
                val targetTouched=if(bullish)high>=targetPrice else low<=targetPrice
                if(stopTouched||targetTouched){
                    outcome=if(stopTouched)-1 else 1
                    hitAt=step
                    break
                }
                close=nextClose
            }
            when(outcome){
                1->{val r=abs(targetPrice-entryPrice)/entryPrice*100.0-costPct;bucket.target++;bucket.targetTimes+=hitAt.toDouble();bucket.targetReturns+=r;bucket.terminal+=r}
                -1->{val r=-abs(stopPrice-entryPrice)/entryPrice*100.0-costPct;bucket.stop++;bucket.stopTimes+=hitAt.toDouble();bucket.stopReturns+=r;bucket.terminal+=r}
                else->{
                    val r=(close/entryPrice-1.0)*100.0*(if(bullish)1.0 else -1.0)-costPct
                    bucket.unresolved++;bucket.unresolvedReturns+=r;bucket.terminal+=r
                    // Separate continuation diagnostic: original target/stop
                    // probabilities remain frozen at the primary horizon.
                    var continuationClose=close
                    var continuationOutcome=0
                    for(extraStep in 1..horizonBars){
                        if(Thread.currentThread().isInterrupted)throw InterruptedException("Extended horizon diagnostic cancelled")
                        val sampleIndex=random.nextInt(if(useGarch)residuals.size else history.size)
                        val move=if(useGarch){
                            val innovation=sqrt(garch.variance*regimeScale*regimeScale)*residuals[sampleIndex]
                            exp((mean*regimeScale+innovation).coerceIn(-0.35,0.35))
                        }else exp((history[sampleIndex].logReturn*regimeScale).coerceIn(-0.35,0.35))
                        val next=(continuationClose*move).coerceAtLeast(0.01)
                        val range=history[sampleIndex]
                        val hi=max(next,continuationClose*(1.0+range.upExcursion*regimeScale))
                        val lo=min(next,(continuationClose*(1.0-range.downExcursion*regimeScale)).coerceAtLeast(0.01))
                        val hitStop=if(bullish)lo<=stopPrice else hi>=stopPrice
                        val hitTarget=if(bullish)hi>=targetPrice else lo<=targetPrice
                        if(hitStop||hitTarget){continuationOutcome=if(hitStop)-1 else 1;break}
                        continuationClose=next
                    }
                    when(continuationOutcome){1->bucket.extendedTarget++;-1->bucket.extendedStop++;else->bucket.extendedUnresolved++}
                }
            }
            completed++
            if(completed%256==0) onProgress?.invoke(completed)
        }
        repeat(pathCountPerModel){evaluatePath(false,historical)}
        repeat(pathCountPerModel){evaluatePath(true,garchBucket)}
        fun model(bucket:Bucket):MonteCarloModelResult{
            val total=bucket.terminal.size.toDouble()
            val sorted=bucket.terminal.sorted()
            fun q(p:Double):Double{
                val x=(sorted.size-1)*p;val lo=x.toInt();val hi=(lo+1).coerceAtMost(sorted.lastIndex)
                return sorted[lo]*(1-(x-lo))+sorted[hi]*(x-lo)
            }
            fun avgOrNull(values:List<Double>)=values.takeIf{it.isNotEmpty()}?.average()
            fun qOrNull(values:List<Double>,p:Double)=percentile(values.sorted(),p)
            val lowerTail=sorted.take(kotlin.math.ceil(sorted.size*0.05).toInt().coerceAtLeast(1))
            val lowerTail1=sorted.take(kotlin.math.ceil(sorted.size*0.01).toInt().coerceAtLeast(1))
            val targetP=bucket.target.toDouble()/total
            val stopP=bucket.stop.toDouble()/total
            fun ciHalf(p:Double)=1.96*sqrt((p*(1-p)/total)+(1.96*1.96/(4*total*total)))/(1+1.96*1.96/total)
            return MonteCarloModelResult(
                paths=sorted.size,targetFirst=bucket.target,stopFirst=bucket.stop,unresolved=bucket.unresolved,
                targetProbabilityPct=bucket.target/total*100.0,stopProbabilityPct=bucket.stop/total*100.0,
                unresolvedProbabilityPct=bucket.unresolved/total*100.0,expectedReturnPct=sorted.average(),
                p1TerminalReturnPct=q(.01),p50TerminalReturnPct=q(.50),p99TerminalReturnPct=q(.99),
                medianBarsToTarget=percentile(bucket.targetTimes.sorted(),.5),
                medianBarsToStop=percentile(bucket.stopTimes.sorted(),.5),
                p5TerminalReturnPct=q(.05),p95TerminalReturnPct=q(.95),
                cvar5TerminalReturnPct=lowerTail.average(),
                cvar1TerminalReturnPct=lowerTail1.average(),
                targetConditionalReturnPct=avgOrNull(bucket.targetReturns),
                stopConditionalReturnPct=avgOrNull(bucket.stopReturns),
                unresolvedAverageReturnPct=avgOrNull(bucket.unresolvedReturns),
                unresolvedMedianReturnPct=qOrNull(bucket.unresolvedReturns,.50),
                unresolvedP5ReturnPct=qOrNull(bucket.unresolvedReturns,.05),
                unresolvedP95ReturnPct=qOrNull(bucket.unresolvedReturns,.95),
                unresolvedProfitablePct=avgOrNull(bucket.unresolvedReturns.map{if(it>0.0)100.0 else 0.0}),
                probabilityStandardErrorPct=sqrt(targetP*(1.0-targetP)/total)*100.0,
                targetProbabilityLower95Pct=((targetP-ciHalf(targetP)).coerceAtLeast(0.0))*100.0,
                targetProbabilityUpper95Pct=((targetP+ciHalf(targetP)).coerceAtMost(1.0))*100.0,
                stopProbabilityLower95Pct=((stopP-ciHalf(stopP)).coerceAtLeast(0.0))*100.0,
                stopProbabilityUpper95Pct=((stopP+ciHalf(stopP)).coerceAtMost(1.0))*100.0,
                extendedTargetFirst=bucket.extendedTarget,
                extendedStopFirst=bucket.extendedStop,
                extendedStillUnresolved=bucket.extendedUnresolved,
                extendedHorizonBars=2*horizonBars
            )
        }
        val hm=model(historical)
        val gm=model(garchBucket)
        val total=hm.paths+gm.paths
        val terminal=(historical.terminal+garchBucket.terminal).sorted()
        fun combinedQ(p:Double):Double{
            val x=(terminal.size-1)*p;val lo=x.toInt();val hi=(lo+1).coerceAtMost(terminal.lastIndex)
            return terminal[lo]*(1-(x-lo))+terminal[hi]*(x-lo)
        }
        val targets=hm.targetFirst+gm.targetFirst
        val stops=hm.stopFirst+gm.stopFirst
        val unresolved=hm.unresolved+gm.unresolved
        return MonteCarloResult(
            totalPaths=total,historicalPaths=hm.paths,statisticalPaths=gm.paths,
            targetFirst=targets,stopFirst=stops,unresolved=unresolved,
            targetProbabilityPct=targets.toDouble()/total*100.0,
            stopProbabilityPct=stops.toDouble()/total*100.0,
            unresolvedProbabilityPct=unresolved.toDouble()/total*100.0,
            medianBarsToTarget=percentile((historical.targetTimes+garchBucket.targetTimes).sorted(),.5),
            medianBarsToStop=percentile((historical.stopTimes+garchBucket.stopTimes).sorted(),.5),
            expectedReturnPct=terminal.average(),medianTerminalReturnPct=combinedQ(.50),
            p1TerminalReturnPct=combinedQ(.01),p99TerminalReturnPct=combinedQ(.99),
            targetPrice=targetPrice,stopPrice=stopPrice,
            sufficientlySampled=bars.size>=250&&history.size>=200&&garch.converged,
            garchOmega=garch.omega,garchAlpha=garch.alpha,garchBeta=garch.beta,
            garchPersistence=garch.alpha+garch.beta,garchConverged=garch.converged,
            averageBlockLength=averageBlockLength,historicalModel=hm,garchModel=gm,
            calibrationTrainingBars=returns.size,
            calibrationHoldoutBars=holdoutReturns.size,
            trainingVolatilityPct=annualizedVolatility(returns),
            holdoutVolatilityPct=annualizedVolatility(holdoutReturns),
            holdoutVolatilityRatio=annualizedVolatility(holdoutReturns)/annualizedVolatility(returns).coerceAtLeast(1e-9),
            holdoutWithinP5P95Pct=holdoutReturns.count{it in (percentile(returns.sorted(),.05)?:Double.NEGATIVE_INFINITY)..(percentile(returns.sorted(),.95)?:Double.POSITIVE_INFINITY)}.toDouble()/holdoutReturns.size*100.0,
            holdoutWithinP1P99Pct=holdoutReturns.count{it in (percentile(returns.sorted(),.01)?:Double.NEGATIVE_INFINITY)..(percentile(returns.sorted(),.99)?:Double.POSITIVE_INFINITY)}.toDouble()/holdoutReturns.size*100.0,
            trainingMedianReturnPct=percentile(returns.sorted(),.50)?:0.0,
            holdoutMedianReturnPct=percentile(holdoutReturns.sorted(),.50)?:0.0,
            holdoutPositiveReturnPct=holdoutReturns.count{it>0.0}.toDouble()/holdoutReturns.size*100.0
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
