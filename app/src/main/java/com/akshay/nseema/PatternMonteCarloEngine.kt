package com.akshay.nseema

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Transparent price-path experiment. Historical block resampling and a
 * parametric return model are reported independently; neither is a forecast.
 */
internal object PatternMonteCarloEngine {
    enum class Scenario(val volatilityMultiplier: Double) {
        LOWER(0.80), CURRENT(1.0), HIGHER(1.25)
    }

    data class MarketContext(
        val stockReturns: List<Double>,
        val niftyReturns: List<Double> = emptyList(),
        val sectorReturns: List<Double> = emptyList()
    )

    data class CrossingStats(
        val upperTouch: Int,
        val lowerTouch: Int,
        val upperClose: Int,
        val lowerClose: Int,
        val upperFirst: Int,
        val lowerFirst: Int,
        val neither: Int,
        val remainsInsideAtEnd: Int
    )

    data class Distribution(
        val medianPrice: Double,
        val p05Price: Double,
        val p10Price: Double,
        val p90Price: Double,
        val p95Price: Double,
        val medianFavourablePct: Double,
        val medianAdversePct: Double,
        val crossing: CrossingStats
    )

    data class MethodResult(
        val method: String,
        val paths: Int,
        val horizonBars: Int,
        val blockLength: Int?,
        val returnModel: String,
        val volatilityUsed: Double,
        val niftyInputUsed: Boolean,
        val sectorInputUsed: Boolean,
        val scenarios: Map<Scenario, Distribution>
    )

    data class Result(
        val currentPrice: Double,
        val upperBoundary: Double,
        val lowerBoundary: Double,
        val seed: Long,
        val historicalBlock: MethodResult,
        val parametric: MethodResult,
        val limitations: List<String>
    )

    fun run(
        currentPrice: Double,
        upperBoundary: Double,
        lowerBoundary: Double,
        context: MarketContext,
        paths: Int = 10_000,
        horizonBars: Int = 20,
        blockLength: Int = 5,
        seed: Long = 42L
    ): Result {
        require(currentPrice.isFinite() && currentPrice > 0.0)
        require(upperBoundary.isFinite() && lowerBoundary.isFinite() &&
            upperBoundary > lowerBoundary && lowerBoundary > 0.0)
        require(paths in 100..100_000)
        require(horizonBars in 1..100)
        require(blockLength in 1..20)
        val stock = context.stockReturns.filter { it.isFinite() && it > -1.0 }
        require(stock.size >= 10) { "At least 10 valid stock returns are required" }
        val nifty = context.niftyReturns.filter { it.isFinite() && it > -1.0 }
        val sector = context.sectorReturns.filter { it.isFinite() && it > -1.0 }
        val baseVol = sampleStd(stock)
        require(baseVol > 0.0 && baseVol.isFinite()) { "Stock return volatility is unavailable" }

        val historicalScenarios = Scenario.values().associateWith { scenario ->
            val rng = Random(seed + scenario.ordinal * 101L)
            val simulated = ArrayList<DoubleArray>(paths)
            repeat(paths) { simulated += historicalPath(currentPrice, stock, horizonBars, blockLength, scenario.volatilityMultiplier, rng) }
            summarize(simulated, currentPrice, upperBoundary, lowerBoundary)
        }
        val parametricScenarios = Scenario.values().associateWith { scenario ->
            val rng = Random(seed + 10_000L + scenario.ordinal * 101L)
            val simulated = ArrayList<DoubleArray>(paths)
            repeat(paths) { simulated += parametricPath(currentPrice, stock, nifty, sector, horizonBars, scenario.volatilityMultiplier, rng) }
            summarize(simulated, currentPrice, upperBoundary, lowerBoundary)
        }
        return Result(
            currentPrice, upperBoundary, lowerBoundary, seed,
            MethodResult("Historical block resampling", paths, horizonBars, blockLength,
                "Contiguous blocks sampled with replacement from observed stock returns",
                baseVol, false, false, historicalScenarios),
            MethodResult("Parametric return model", paths, horizonBars, null,
                "Gaussian daily log-return model; market return inputs blended only when aligned",
                baseVol, nifty.isNotEmpty(), sector.isNotEmpty(), parametricScenarios),
            listOf(
                "Simulations are conditional experiments, not predictions or trading recommendations.",
                "Nifty and sector inputs are paired by list position; provide pre-aligned returns.",
                "The parametric method assumes a Gaussian return distribution and may understate tail risk.",
                "Historical block resampling cannot represent regimes absent from the supplied sample.",
                "Scenario multipliers scale volatility; expected return is not adjusted."
            )
        )
    }

    private fun historicalPath(price: Double, returns: List<Double>, horizon: Int, block: Int, volScale: Double, rng: Random): DoubleArray {
        val path = DoubleArray(horizon)
        var p = price
        var cursor = 0
        while (cursor < horizon) {
            val start = rng.nextInt(returns.size)
            val take = minOf(block, horizon - cursor)
            repeat(take) {
                val raw = returns[(start + it) % returns.size]
                val scaled = raw * volScale
                p *= (1.0 + scaled).coerceAtLeast(0.000001)
                path[cursor++] = p
            }
        }
        return path
    }

    private fun parametricPath(price: Double, stock: List<Double>, nifty: List<Double>, sector: List<Double>,
        horizon: Int, volScale: Double, rng: Random): DoubleArray {
        val path = DoubleArray(horizon)
        val stockMean = stock.average()
        val marketMean = if (nifty.isNotEmpty()) nifty.average() else stockMean
        val sectorMean = if (sector.isNotEmpty()) sector.average() else stockMean
        val mean = 0.70 * stockMean + 0.20 * marketMean + 0.10 * sectorMean
        val vol = sampleStd(stock) * volScale
        var p = price
        for (i in 0 until horizon) {
            val u1 = (rng.nextDouble()).coerceAtLeast(1e-12)
            val u2 = rng.nextDouble()
            val z = sqrt(-2.0 * ln(u1)) * kotlin.math.cos(2.0 * Math.PI * u2)
            val logReturn = mean - 0.5 * vol * vol + vol * z
            p *= exp(logReturn).coerceAtLeast(0.000001)
            path[i] = p
        }
        return path
    }

    private fun summarize(paths: List<DoubleArray>, start: Double, upper: Double, lower: Double): Distribution {
        val finals = paths.map { it.last() }.sorted()
        val favourable = paths.map { path -> (path.maxOrNull()!! / start - 1.0) * 100.0 }.sorted()
        val adverse = paths.map { path -> (1.0 - path.minOrNull()!! / start) * 100.0 }.sorted()
        var upTouch = 0; var downTouch = 0; var upClose = 0; var downClose = 0
        var upFirst = 0; var downFirst = 0; var neither = 0; var inside = 0
        for (path in paths) {
            val firstUp = path.indexOfFirst { it >= upper }
            val firstDown = path.indexOfFirst { it <= lower }
            if (path.any { it >= upper }) upTouch++
            if (path.any { it <= lower }) downTouch++
            if (path.last() >= upper) upClose++
            if (path.last() <= lower) downClose++
            when {
                firstUp < 0 && firstDown < 0 -> neither++
                firstUp >= 0 && (firstDown < 0 || firstUp < firstDown) -> upFirst++
                firstDown >= 0 && (firstUp < 0 || firstDown < firstUp) -> downFirst++
                else -> { upFirst++; downFirst++ }
            }
            if (path.last() in lower..upper) inside++
        }
        return Distribution(
            percentile(finals, .50), percentile(finals, .05), percentile(finals, .10),
            percentile(finals, .90), percentile(finals, .95),
            percentile(favourable, .50), percentile(adverse, .50),
            CrossingStats(upTouch, downTouch, upClose, downClose, upFirst, downFirst, neither, inside)
        )
    }

    private fun percentile(values: List<Double>, p: Double): Double {
        if (values.size == 1) return values[0]
        val index = (p * (values.size - 1)).coerceIn(0.0, (values.size - 1).toDouble())
        val low = index.toInt(); val high = kotlin.math.ceil(index).toInt()
        return values[low] + (values[high] - values[low]) * (index - low)
    }

    private fun sampleStd(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        return sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1))
    }
}
