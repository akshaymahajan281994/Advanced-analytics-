package com.akshay.nseema

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Advanced, leakage-aware diagnostics for the historical pattern replay.
 *
 * This layer evaluates already-replayed, next-candle-executable trades. It does
 * not tune the detector and never feeds holdout outcomes back into calibration.
 * PBO is deliberately reported as unavailable until a genuine multi-configuration
 * candidate-return matrix is supplied; a single strategy cannot identify PBO.
 */
internal object AdvancedValidationEngine {
    data class Fold(
        val number: Int,
        val trainingSamples: Int,
        val purgedTrainingSamples: Int,
        val testSamples: Int,
        val winRatePct: Double?,
        val expectancyPct: Double?,
        val profitFactor: Double?
    )

    data class Regime(
        val name: String,
        val samples: Int,
        val wins: Int,
        val losses: Int,
        val winRatePct: Double?,
        val expectancyPct: Double?
    )

    data class Stress(
        val roundTripFrictionPct: Double,
        val expectancyPct: Double?,
        val profitFactor: Double?,
        val profitableTrades: Int
    )

    data class Report(
        val eligibleTrades: Int,
        val resolvedTrades: Int,
        val folds: List<Fold>,
        val wilsonLowerPct: Double?,
        val wilsonUpperPct: Double?,
        val expectancyBootstrapLowerPct: Double?,
        val expectancyBootstrapUpperPct: Double?,
        val deflatedSharpeProbability: Double?,
        val deflatedSharpe: Double?,
        val pboAvailable: Boolean,
        val regimes: List<Regime>,
        val stress: List<Stress>,
        val duplicateTimestamps: Int,
        val invalidCandles: Int,
        val chronologyValid: Boolean,
        val status: String
    )

    private data class Observation(
        val trade: PatternBacktestEngine.Trade,
        val signalIndex: Int,
        val exitIndex: Int
    )

    fun evaluate(
        trades: List<PatternBacktestEngine.Trade>,
        bars: List<PatternBacktestEngine.Bar>,
        horizonBars: Int,
        baseRoundTripCostPct: Double = 0.20,
        bootstrapIterations: Int = 2_000,
        candidateConfigurations: Int = 1,
        seed: Int = 7_311
    ): Report {
        val duplicateTimestamps = bars.size - bars.map { it.timestamp }.distinct().size
        val invalidCandles = bars.count { b ->
            !b.open.isFinite() || !b.high.isFinite() || !b.low.isFinite() || !b.close.isFinite() ||
                b.open <= 0.0 || b.close <= 0.0 || b.high < max(b.open, b.close) ||
                b.low > minOf(b.open, b.close) || b.high < b.low
        }
        val chronologyValid = bars.zipWithNext().all { (a, b) -> a.timestamp < b.timestamp }
        val indexByTimestamp = bars.mapIndexed { index, bar -> bar.timestamp to index }.toMap()
        val observations = trades.mapNotNull { trade ->
            val signal = indexByTimestamp[trade.signalTimestamp]
            val exit = indexByTimestamp[trade.exitTimestamp]
            if (signal == null || exit == null || exit <= signal) null
            else Observation(trade, signal, exit)
        }.sortedBy { it.signalIndex }

        if (observations.isEmpty()) {
            return Report(0, 0, emptyList(), null, null, null, null, null, null,
                false, emptyList(), emptyList(), duplicateTimestamps,
                invalidCandles, chronologyValid, "INSUFFICIENT EVIDENCE")
        }

        val embargo = horizonBars.coerceAtLeast(1)
        val folds = expandingPurgedFolds(observations, embargo)
        val returns = observations.map { it.trade.netReturnPct }.filter { it.isFinite() }
        val resolved = observations.map { it.trade }.filter { it.outcome == "WIN" || it.outcome == "LOSS" }
        val wilson = wilsonInterval(resolved.count { it.outcome == "WIN" }, resolved.size)
        val bootstrap = bootstrapMeanInterval(returns, bootstrapIterations, seed)
        val dsr = deflatedSharpe(returns, candidateConfigurations.coerceAtLeast(1))
        val regimes = regimeBreakdown(observations, bars)
        val stress = stressBreakdown(observations.map { it.trade }, baseRoundTripCostPct)
        val enough = observations.size >= 30 && resolved.size >= 20 && folds.count { it.testSamples > 0 } >= 3
        val quality = duplicateTimestamps == 0 && invalidCandles == 0 && chronologyValid
        val status = when {
            !quality -> "DATA QUALITY WARNING"
            !enough -> "INSUFFICIENT EVIDENCE"
            folds.any { it.expectancyPct != null && it.expectancyPct < 0.0 } -> "REGIME / PERIOD INSTABILITY"
            else -> "VALIDATION AVAILABLE · NOT A GUARANTEE"
        }
        return Report(
            eligibleTrades = observations.size,
            resolvedTrades = resolved.size,
            folds = folds,
            wilsonLowerPct = wilson?.first,
            wilsonUpperPct = wilson?.second,
            expectancyBootstrapLowerPct = bootstrap?.first,
            expectancyBootstrapUpperPct = bootstrap?.second,
            deflatedSharpeProbability = dsr?.first,
            deflatedSharpe = dsr?.second,
            pboAvailable = false,
            regimes = regimes,
            stress = stress,
            duplicateTimestamps = duplicateTimestamps,
            invalidCandles = invalidCandles,
            chronologyValid = chronologyValid,
            status = status
        )
    }

    /**
     * Expanding chronological folds. For each test window, prior training trades
     * whose forward outcome overlaps the test boundary or its embargo are purged.
     * No future observations enter the training set.
     */
    private fun expandingPurgedFolds(data: List<Observation>, embargoBars: Int): List<Fold> {
        if (data.size < 8) return emptyList()
        val firstTest = (data.size * 0.40).toInt().coerceIn(2, data.size - 1)
        val remaining = data.size - firstTest
        val foldCount = minOf(5, remaining)
        val chunk = kotlin.math.ceil(remaining.toDouble() / foldCount).toInt()
        val result = mutableListOf<Fold>()
        for (fold in 0 until foldCount) {
            val start = firstTest + fold * chunk
            if (start >= data.size) break
            val end = minOf(data.size, start + chunk)
            val boundary = data[start].signalIndex
            val prior = data.take(start)
            val training = prior.filter { it.exitIndex < boundary - embargoBars }
            val test = data.subList(start, end)
            val returns = test.map { it.trade.netReturnPct }
            val resolved = test.map { it.trade }.filter { it.outcome == "WIN" || it.outcome == "LOSS" }
            val wins = resolved.count { it.outcome == "WIN" }
            result += Fold(
                number = fold + 1,
                trainingSamples = training.size,
                purgedTrainingSamples = prior.size - training.size,
                testSamples = test.size,
                winRatePct = if (resolved.isNotEmpty()) wins.toDouble() / resolved.size * 100.0 else null,
                expectancyPct = returns.takeIf { it.isNotEmpty() }?.average(),
                profitFactor = profitFactor(returns)
            )
        }
        return result
    }

    private fun regimeBreakdown(data: List<Observation>, bars: List<PatternBacktestEngine.Bar>): List<Regime> {
        if (bars.size < 22) return emptyList()
        fun atrPct(index: Int): Double? {
            if (index <= 0) return null
            val from = (index - 13).coerceAtLeast(1)
            val ranges = (from..index).map { i ->
                val b = bars[i]
                val prev = bars[i - 1].close
                max(b.high - b.low, max(abs(b.high - prev), abs(b.low - prev)))
            }
            val close = bars[index].close
            return ranges.average().takeIf { close > 0.0 }?.div(close)?.times(100.0)
        }
        val atrValues = bars.indices.mapNotNull { atrPct(it) }.sorted()
        if (atrValues.isEmpty()) return emptyList()
        val medianAtr = atrValues[atrValues.size / 2]
        val grouped = linkedMapOf<String, MutableList<PatternBacktestEngine.Trade>>()
        data.forEach { observation ->
            val i = observation.signalIndex
            val prior = bars[(i - 20).coerceAtLeast(0)].close
            val current = bars[i].close
            val trendPct = if (prior > 0.0) (current / prior - 1.0) * 100.0 else 0.0
            val trend = when {
                trendPct >= 2.0 -> "BULL"
                trendPct <= -2.0 -> "BEAR"
                else -> "SIDEWAYS"
            }
            val volatility = if ((atrPct(i) ?: medianAtr) > medianAtr) "HIGH_VOL" else "LOW_VOL"
            grouped.getOrPut("$trend · $volatility") { mutableListOf() } += observation.trade
        }
        return grouped.map { (name, trades) ->
            val resolved = trades.filter { it.outcome == "WIN" || it.outcome == "LOSS" }
            val wins = resolved.count { it.outcome == "WIN" }
            Regime(name, trades.size, wins, resolved.size - wins,
                if (resolved.isNotEmpty()) wins.toDouble() / resolved.size * 100.0 else null,
                trades.map { it.netReturnPct }.average())
        }
    }

    private fun stressBreakdown(
        trades: List<PatternBacktestEngine.Trade>,
        baseCostPct: Double
    ): List<Stress> = listOf(0.10, 0.20, 0.30, 0.40).map { friction ->
        val stressed = trades.map { it.netReturnPct + baseCostPct - friction }
        Stress(friction, stressed.average(), profitFactor(stressed), stressed.count { it > 0.0 })
    }

    private fun profitFactor(values: List<Double>): Double? {
        val gains = values.filter { it > 0.0 }.sum()
        val losses = abs(values.filter { it < 0.0 }.sum())
        return if (losses > 0.0) gains / losses else null
    }

    private fun wilsonInterval(wins: Int, total: Int): Pair<Double, Double>? {
        if (total <= 0) return null
        val z = 1.959963984540054
        val p = wins.toDouble() / total
        val denominator = 1.0 + z * z / total
        val center = (p + z * z / (2.0 * total)) / denominator
        val margin = z * sqrt((p * (1.0 - p) / total) + z * z / (4.0 * total * total)) / denominator
        return ((center - margin).coerceAtLeast(0.0) * 100.0) to ((center + margin).coerceAtMost(1.0) * 100.0)
    }

    private fun bootstrapMeanInterval(
        values: List<Double>,
        iterations: Int,
        seed: Int
    ): Pair<Double, Double>? {
        if (values.size < 2 || iterations < 100) return null
        val random = Random(seed)
        val means = DoubleArray(iterations)
        repeat(iterations) { i ->
            var sum = 0.0
            repeat(values.size) { sum += values[random.nextInt(values.size)] }
            means[i] = sum / values.size
        }
        means.sort()
        return means[(iterations * 0.025).toInt().coerceIn(0, iterations - 1)] to
            means[(iterations * 0.975).toInt().coerceIn(0, iterations - 1)]
    }

    /**
     * Deflated Sharpe probability. The expected-best-Sharpe hurdle is adjusted
     * for the number of tried configurations. This is not PBO; PBO needs a
     * cross-validated matrix of returns for multiple candidate configurations.
     */
    private fun deflatedSharpe(values: List<Double>, trials: Int): Pair<Double, Double>? {
        if (values.size < 3) return null
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
        if (variance <= 1e-16) return null
        val sd = sqrt(variance)
        val sharpe = mean / sd
        val centered = values.map { it - mean }
        val m2 = centered.sumOf { it * it } / values.size
        val skew = if (m2 > 0.0) centered.sumOf { it * it * it } / values.size / m2.pow(1.5) else 0.0
        val kurtosis = if (m2 > 0.0) centered.sumOf { it * it * it * it } / values.size / (m2 * m2) else 3.0
        val sharpeVariance = ((1.0 - skew * sharpe + ((kurtosis - 1.0) / 4.0) * sharpe * sharpe) /
            (values.size - 1).toDouble()).coerceAtLeast(1e-12)
        val expectedMax = if (trials <= 1) 0.0 else {
            val gamma = 0.5772156649015329
            sqrt(sharpeVariance) * ((1.0 - gamma) * inverseNormal(1.0 - 1.0 / trials) +
                gamma * inverseNormal(1.0 - 1.0 / (trials * kotlin.math.E)))
        }
        val z = (sharpe - expectedMax) / sqrt(sharpeVariance)
        return normalCdf(z).coerceIn(0.0, 1.0) to sharpe
    }

    private fun Double.pow(power: Double): Double = exp(power * ln(this))

    // Acklam inverse-normal approximation.
    private fun inverseNormal(pInput: Double): Double {
        val p = pInput.coerceIn(1e-12, 1.0 - 1e-12)
        val a = doubleArrayOf(-39.69683028665376, 220.9460984245205, -275.9285104469687, 138.3577518672690, -30.66479806614716, 2.506628277459239)
        val b = doubleArrayOf(-54.47609879822406, 161.5858368580409, -155.6989798598866, 66.80131188771972, -13.28068155288572)
        val c = doubleArrayOf(-0.007784894002430293, -0.3223964580411365, -2.400758277161838, -2.549732539343734, 4.374664141464968, 2.938163982698783)
        val d = doubleArrayOf(0.007784695709041462, 0.3224671290700398, 2.445134137142996, 3.754408661907416)
        if (p < 0.02425) {
            val q = sqrt(-2.0 * ln(p))
            return (((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) /
                ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1.0)
        }
        if (p > 1.0 - 0.02425) {
            val q = sqrt(-2.0 * ln(1.0 - p))
            return -(((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) /
                ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1.0)
        }
        val q = p - 0.5
        val r = q * q
        return (((((a[0] * r + a[1]) * r + a[2]) * r + a[3]) * r + a[4]) * r + a[5]) * q /
            (((((b[0] * r + b[1]) * r + b[2]) * r + b[3]) * r + b[4]) * r + 1.0)
    }

    private fun normalCdf(x: Double): Double {
        val sign = if (x < 0.0) -1.0 else 1.0
        val z = abs(x) / sqrt(2.0)
        val t = 1.0 / (1.0 + 0.3275911 * z)
        val erf = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t -
            0.284496736) * t + 0.254829592) * t * exp(-z * z)
        return 0.5 * (1.0 + sign * erf)
    }
}
