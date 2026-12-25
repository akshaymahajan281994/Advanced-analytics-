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
        val scenarios: Map<Scenario, Distribution>,
        val niftyBeta: Double = 0.0,
        val sectorBeta: Double = 0.0,
        val niftyCorrelation: Double = 0.0,
        val sectorCorrelation: Double = 0.0,
        val pairedObservations: Int = 0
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
        // Fit factors against the original, unfiltered rows. Filtering stock returns first
        // shifts every subsequent index and pairs a stock return with the wrong
        // Nifty/sector observation whenever an invalid stock row is present.
        val factorModel = fitFactorModel(context.stockReturns, context.niftyReturns, context.sectorReturns)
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
            repeat(paths) { simulated += parametricPath(currentPrice, stock, factorModel, horizonBars, scenario.volatilityMultiplier, rng) }
            summarize(simulated, currentPrice, upperBoundary, lowerBoundary)
        }
        return Result(
            currentPrice, upperBoundary, lowerBoundary, seed,
            MethodResult("Historical block resampling", paths, horizonBars, blockLength,
                "Contiguous blocks sampled with replacement from observed stock returns",
                baseVol, false, false, historicalScenarios),
            MethodResult("Parametric return model", paths, horizonBars, null,
                "Gaussian residual model with paired Nifty/sector factor shocks and estimated betas",
                baseVol, factorModel.niftyUsed, factorModel.sectorUsed, parametricScenarios,
                factorModel.niftyBeta, factorModel.sectorBeta, factorModel.niftyCorrelation,
                factorModel.sectorCorrelation, factorModel.observations),
            listOf(
                "Simulations are conditional experiments, not predictions or trading recommendations.",
                "Nifty and sector factor observations are aligned by original list position before filtering; beta estimates require adequate paired history.",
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

    private data class FactorObservation(val stock: Double, val nifty: Double?, val sector: Double?)

    private data class FactorModel(
        val observations: Int,
        val niftyUsed: Boolean,
        val sectorUsed: Boolean,
        val niftyBeta: Double,
        val sectorBeta: Double,
        val niftyMean: Double,
        val sectorMean: Double,
        val residualVolatility: Double,
        val niftyCorrelation: Double,
        val sectorCorrelation: Double,
        val factorObservations: List<Pair<Double?, Double?>>
    )

    /**
     * Estimates market sensitivities from paired observations. Filtering is
     * performed on complete rows, never independently per series, so dates
     * cannot silently drift out of alignment.
     */
    private fun fitFactorModel(stock: List<Double>, niftyRaw: List<Double>, sectorRaw: List<Double>): FactorModel {
        val useNifty = niftyRaw.isNotEmpty()
        val useSector = sectorRaw.isNotEmpty()
        val rowCount = minOf(stock.size,
            if (useNifty) niftyRaw.size else stock.size,
            if (useSector) sectorRaw.size else stock.size)
        val rows = (0 until rowCount).mapNotNull { i ->
            val s = stock[i]
            val n = if (useNifty) niftyRaw[i] else null
            val sec = if (useSector) sectorRaw[i] else null
            if (!s.isFinite() || s <= -1.0 ||
                (n != null && (!n.isFinite() || n <= -1.0)) ||
                (sec != null && (!sec.isFinite() || sec <= -1.0))) null
            else FactorObservation(s, n, sec)
        }
        if (rows.size < 10) {
            return FactorModel(
                observations = 0, niftyUsed = false, sectorUsed = false,
                niftyBeta = 0.0, sectorBeta = 0.0, niftyMean = 0.0, sectorMean = 0.0,
                residualVolatility = sampleStd(stock),
                niftyCorrelation = 0.0, sectorCorrelation = 0.0,
                factorObservations = List(stock.size) { null to null }
            )
        }
        val nValues = rows.mapNotNull { it.nifty }
        val sValues = rows.mapNotNull { it.sector }
        val nMean = nValues.averageOrZero()
        val sMean = sValues.averageOrZero()
        val stockMean = rows.map { it.stock }.average()
        val nVar = variance(nValues)
        val sVar = variance(sValues)
        val nCov = if (useNifty) covariance(rows.map { it.stock }, nValues) else 0.0
        val sCov = if (useSector) covariance(rows.map { it.stock }, sValues) else 0.0
        var betaN = if (useNifty && nVar > 1e-12) nCov / nVar else 0.0
        var betaS = if (useSector && sVar > 1e-12) sCov / sVar else 0.0
        if (useNifty && useSector && rows.size >= 3) {
            val covNS = covariance(nValues, sValues)
            val determinant = nVar * sVar - covNS * covNS
            if (determinant > 1e-12) {
                betaN = (nCov * sVar - sCov * covNS) / determinant
                betaS = (sCov * nVar - nCov * covNS) / determinant
            }
        }
        val residuals = rows.map { row ->
            row.stock - stockMean -
                (row.nifty?.let { betaN * (it - nMean) } ?: 0.0) -
                (row.sector?.let { betaS * (it - sMean) } ?: 0.0)
        }
        val residualVol = sampleStd(residuals).takeIf { it.isFinite() && it > 1e-8 }
            ?: sampleStd(rows.map { it.stock })
        return FactorModel(rows.size, useNifty && nValues.size >= 10, useSector && sValues.size >= 10,
            if (useNifty && nValues.size >= 10) betaN else 0.0,
            if (useSector && sValues.size >= 10) betaS else 0.0,
            nMean, sMean, residualVol,
            correlation(rows.map { it.stock }, nValues),
            correlation(rows.map { it.stock }, sValues),
            rows.map { it.nifty to it.sector })
    }

    private fun parametricPath(
        price: Double, stock: List<Double>, model: FactorModel,
        horizon: Int, volScale: Double, rng: Random
    ): DoubleArray {
        val path = DoubleArray(horizon)
        val stockMean = stock.average()
        val residualVol = model.residualVolatility * volScale
        var p = price
        for (i in 0 until horizon) {
            val factor = model.factorObservations[rng.nextInt(model.factorObservations.size)]
            val factorShock = (factor.first?.let { model.niftyBeta * (it - model.niftyMean) } ?: 0.0) +
                (factor.second?.let { model.sectorBeta * (it - model.sectorMean) } ?: 0.0)
            val u1 = rng.nextDouble().coerceAtLeast(1e-12)
            val u2 = rng.nextDouble()
            val z = sqrt(-2.0 * ln(u1)) * kotlin.math.cos(2.0 * Math.PI * u2)
            val logReturn = stockMean + factorShock - 0.5 * residualVol * residualVol + residualVol * z
            p *= exp(logReturn).coerceAtLeast(0.000001)
            path[i] = p
        }
        return path
    }

    private fun List<Double>.averageOrZero(): Double = if (isEmpty()) 0.0 else average()

    private fun variance(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        return values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
    }

    private fun covariance(a: List<Double>, b: List<Double>): Double {
        val size = minOf(a.size, b.size)
        if (size < 2) return 0.0
        val am = a.take(size).average(); val bm = b.take(size).average()
        return (0 until size).sumOf { (a[it] - am) * (b[it] - bm) } / (size - 1)
    }

    private fun correlation(a: List<Double>, b: List<Double>): Double {
        val denominator = sqrt(variance(a) * variance(b))
        return if (denominator > 1e-12) (covariance(a, b) / denominator).coerceIn(-1.0, 1.0) else 0.0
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
