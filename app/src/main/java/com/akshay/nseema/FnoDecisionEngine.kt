package com.akshay.nseema

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Explainable F&O decision model. It deliberately separates observed option positioning
 * from directional interpretation and never presents an evidence score as a win probability.
 */
object FnoDecisionEngine {
    enum class Horizon { INTRADAY, POSITIONAL }
    enum class Direction { BULLISH, BEARISH, NEUTRAL, CONFLICTED, INSUFFICIENT_DATA }
    enum class PositionSignal { LONG_BUILDUP, SHORT_BUILDUP, SHORT_COVERING, LONG_UNWINDING, UNCLASSIFIED }

    data class CandleContext(
        val trendScore: Double? = null, // 0..100
        val momentumScore: Double? = null, // 0..100
        val volumeConfirmation: Double? = null, // 0..100
        val sectorScore: Double? = null, // 0..100
        val indexScore: Double? = null, // 0..100
        val atr: Double? = null,
        val realisedVolatilityAnnual: Double? = null
    )

    data class StrikeEvidence(
        val strike: Double,
        val right: String,
        val oi: Double,
        val previousOi: Double,
        val premium: Double,
        val previousPremium: Double,
        val volume: Double,
        val iv: Double,
        val delta: Double?,
        val bid: Double,
        val ask: Double,
        val signal: PositionSignal,
        val confidence: Double
    )

    data class PriceScenario(
        val label: String,
        val low: Double,
        val high: Double,
        val basis: String
    )

    data class ContractCandidate(
        val strike: Double,
        val right: String,
        val moneyness: String,
        val ltp: Double,
        val delta: Double?,
        val iv: Double,
        val volume: Double,
        val oi: Double,
        val spreadPct: Double?,
        val score: Int,
        val reasons: List<String>
    )

    data class Report(
        val horizon: Horizon,
        val direction: Direction,
        val evidenceScore: Int?,
        val dataCoverage: Int,
        val spot: Double,
        val support: Double?,
        val resistance: Double?,
        val scenarios: List<PriceScenario>,
        val positioning: List<StrikeEvidence>,
        val contracts: List<ContractCandidate>,
        val explanation: List<String>,
        val warnings: List<String>,
        val asOfEpochMs: Long
    )

    data class Profile(
        val primaryTimeframes: List<String>,
        val confirmationTimeframes: List<String>,
        val minimumDirectionalCoverage: Int,
        val minimumSignalScore: Int,
        val holdingLabel: String
    )

    fun profile(horizon: Horizon): Profile = when (horizon) {
        Horizon.INTRADAY -> Profile(listOf("5m", "15m", "30m"), listOf("1H"), 3, 62, "Same session")
        Horizon.POSITIONAL -> Profile(listOf("1H", "4H", "Daily"), listOf("Weekly"), 3, 62, "Multi-session")
    }

    fun classifyPosition(priceChangePct: Double, oiChange: Double): PositionSignal {
        if (!priceChangePct.isFinite() || !oiChange.isFinite() || abs(priceChangePct) < 0.05 || oiChange == 0.0) {
            return PositionSignal.UNCLASSIFIED
        }
        return when {
            priceChangePct > 0 && oiChange > 0 -> PositionSignal.LONG_BUILDUP
            priceChangePct < 0 && oiChange > 0 -> PositionSignal.SHORT_BUILDUP
            priceChangePct > 0 && oiChange < 0 -> PositionSignal.SHORT_COVERING
            else -> PositionSignal.LONG_UNWINDING
        }
    }

    private data class RawSide(
        val oi: Double, val previousOi: Double, val premium: Double, val previousPremium: Double,
        val volume: Double, val iv: Double, val delta: Double?, val bid: Double, val ask: Double
    )

    private fun side(row: JSONObject, key: String): RawSide {
        val option = row.optJSONObject(key)
        val market = option?.optJSONObject("market_data")
        val greeks = option?.optJSONObject("option_greeks")
        val ltp = market?.optDouble("ltp", 0.0) ?: 0.0
        val close = market?.optDouble("close_price", 0.0) ?: 0.0
        return RawSide(
            market?.optDouble("oi", 0.0) ?: 0.0,
            market?.optDouble("prev_oi", 0.0) ?: 0.0,
            ltp, close,
            market?.optDouble("volume", 0.0) ?: 0.0,
            greeks?.optDouble("iv", 0.0) ?: 0.0,
            greeks?.optDouble("delta")?.takeIf { it.isFinite() && it != 0.0 },
            market?.optDouble("bid_price", 0.0) ?: 0.0,
            market?.optDouble("ask_price", 0.0) ?: 0.0
        )
    }

    fun analyse(
        chain: JSONArray,
        spot: Double,
        horizon: Horizon,
        context: CandleContext,
        previousSnapshot: JSONArray? = null,
        asOfEpochMs: Long = System.currentTimeMillis()
    ): Report {
        require(spot > 0 && spot.isFinite()) { "A valid underlying spot price is required." }
        val previous = mutableMapOf<Pair<Double, String>, RawSide>()
        if (previousSnapshot != null) for (i in 0 until previousSnapshot.length()) {
            val row = previousSnapshot.optJSONObject(i) ?: continue
            val strike = row.optDouble("strike_price", 0.0)
            if (strike > 0) {
                previous[strike to "CE"] = side(row, "call_options")
                previous[strike to "PE"] = side(row, "put_options")
            }
        }
        val evidence = mutableListOf<StrikeEvidence>()
        for (i in 0 until chain.length()) {
            val row = chain.optJSONObject(i) ?: continue
            val strike = row.optDouble("strike_price", 0.0)
            if (strike <= 0) continue
            for ((right, key) in listOf("CE" to "call_options", "PE" to "put_options")) {
                val now = side(row, key)
                val old = previous[strike to right]
                val oiDelta = if (old != null) now.oi - old.oi else now.oi - now.previousOi
                val oldPremium = old?.premium?.takeIf { it > 0 } ?: now.previousPremium
                val premiumMove = if (oldPremium > 0 && now.premium > 0) (now.premium / oldPremium - 1.0) * 100.0 else Double.NaN
                val signal = classifyPosition(premiumMove, oiDelta)
                val quoteValid = now.bid > 0 && now.ask >= now.bid && now.premium > 0
                val confidence = when {
                    old != null && quoteValid && now.volume > 0 -> 1.0
                    old != null && now.premium > 0 -> 0.75
                    now.previousOi > 0 && premiumMove.isFinite() -> 0.5
                    else -> 0.0
                }
                evidence += StrikeEvidence(strike, right, now.oi, old?.oi ?: now.previousOi,
                    now.premium, oldPremium, now.volume, now.iv, now.delta, now.bid, now.ask,
                    signal, confidence)
            }
        }
        val nearPct = if (horizon == Horizon.INTRADAY) 0.035 else 0.08
        val near = evidence.filter { abs(it.strike - spot) <= max(spot * nearPct, 1.0) }
        val usable = near.filter { it.signal != PositionSignal.UNCLASSIFIED && it.confidence > 0 }
        val callShortCover = usable.filter { it.right == "CE" && it.signal == PositionSignal.SHORT_COVERING }.sumOf { abs(it.oi - it.previousOi) * it.confidence }
        val callShortBuild = usable.filter { it.right == "CE" && it.signal == PositionSignal.SHORT_BUILDUP }.sumOf { abs(it.oi - it.previousOi) * it.confidence }
        val putShortBuild = usable.filter { it.right == "PE" && it.signal == PositionSignal.SHORT_BUILDUP }.sumOf { abs(it.oi - it.previousOi) * it.confidence }
        val putLongUnwind = usable.filter { it.right == "PE" && it.signal == PositionSignal.LONG_UNWINDING }.sumOf { abs(it.oi - it.previousOi) * it.confidence }
        val optionFlow = (callShortCover + putShortBuild) - (callShortBuild + putLongUnwind)
        val optionTotal = callShortCover + putShortBuild + callShortBuild + putLongUnwind
        val optionScore = if (optionTotal > 0) (50.0 + 50.0 * optionFlow / optionTotal).coerceIn(0.0, 100.0) else null

        val components = listOfNotNull(
            context.trendScore?.takeIf { it in 0.0..100.0 }?.let { 0.30 to it },
            context.momentumScore?.takeIf { it in 0.0..100.0 }?.let { 0.15 to it },
            context.volumeConfirmation?.takeIf { it in 0.0..100.0 }?.let { 0.10 to it },
            optionScore?.let { 0.30 to it },
            context.sectorScore?.takeIf { it in 0.0..100.0 }?.let { 0.075 to it },
            context.indexScore?.takeIf { it in 0.0..100.0 }?.let { 0.075 to it }
        )
        val coverage = components.size
        val totalWeight = components.sumOf { it.first }
        val score = if (totalWeight > 0 && coverage >= profile(horizon).minimumDirectionalCoverage) components.sumOf { it.first * it.second } / totalWeight else null
        val bullishVotes = components.count { it.second >= 58 }
        val bearishVotes = components.count { it.second <= 42 }
        val direction = when {
            coverage < profile(horizon).minimumDirectionalCoverage || score == null -> Direction.INSUFFICIENT_DATA
            bullishVotes >= 3 && bearishVotes >= 2 -> Direction.CONFLICTED
            bearishVotes >= 3 && bullishVotes >= 2 -> Direction.CONFLICTED
            score >= profile(horizon).minimumSignalScore && bullishVotes >= 3 -> Direction.BULLISH
            score <= 100 - profile(horizon).minimumSignalScore && bearishVotes >= 3 -> Direction.BEARISH
            else -> Direction.NEUTRAL
        }

        val puts = evidence.filter { it.right == "PE" && it.oi > 0 && it.strike <= spot }.groupBy { it.strike }.mapValues { it.value.maxOf { e -> e.oi } }
        val calls = evidence.filter { it.right == "CE" && it.oi > 0 && it.strike >= spot }.groupBy { it.strike }.mapValues { it.value.maxOf { e -> e.oi } }
        val support = puts.maxByOrNull { it.value }?.key
        val resistance = calls.maxByOrNull { it.value }?.key
        val horizonDays = if (horizon == Horizon.INTRADAY) 1.0 else 5.0
        val atrMove = context.atr?.takeIf { it > 0 && it.isFinite() }?.let { it * if (horizon == Horizon.INTRADAY) 1.0 else 2.0 }
        val volMove = context.realisedVolatilityAnnual?.takeIf { it > 0 && it.isFinite() }?.let { spot * it / 100.0 * kotlin.math.sqrt(horizonDays / 252.0) }
        val move = listOfNotNull(atrMove, volMove).minOrNull()
        val scenarios = if (move != null) {
            val lower = max(0.0, spot - move); val upper = spot + move
            listOf(
                PriceScenario("Bear case", max(0.0, lower - move * 0.5), lower, "ATR and realised-volatility envelope"),
                PriceScenario("Base case", max(0.0, spot - move * 0.5), spot + move * 0.5, "Central volatility envelope"),
                PriceScenario("Bull case", upper, upper + move * 0.5, "ATR and realised-volatility envelope")
            )
        } else emptyList()

        val candidates = evidence.filter { it.premium > 0 && it.volume > 0 && it.oi > 0 && (it.right == "CE" && direction == Direction.BULLISH || it.right == "PE" && direction == Direction.BEARISH) }
            .map { e ->
                val moneyness = when {
                    abs(e.strike - spot) / spot <= 0.01 -> "ATM"
                    e.right == "CE" && e.strike < spot || e.right == "PE" && e.strike > spot -> "ITM"
                    else -> "OTM"
                }
                val spread = if (e.bid > 0 && e.ask >= e.bid && (e.ask + e.bid) > 0) (e.ask - e.bid) / ((e.ask + e.bid) / 2.0) * 100.0 else null
                val deltaScore = e.delta?.let { 100.0 - abs(abs(it) - if (moneyness == "ITM") 0.65 else 0.50) * 100.0 } ?: 40.0
                val liquidityScore = (min(100.0, kotlin.math.ln(1.0 + e.volume) * 12.0) * 0.5 + min(100.0, kotlin.math.ln(1.0 + e.oi) * 8.0) * 0.5)
                val spreadScore = spread?.let { (100.0 - it * 8.0).coerceIn(0.0, 100.0) } ?: 25.0
                val scoreValue = (deltaScore * 0.35 + liquidityScore * 0.40 + spreadScore * 0.25).toInt().coerceIn(0, 100)
                ContractCandidate(e.strike, e.right, moneyness, e.premium, e.delta, e.iv, e.volume, e.oi, spread, scoreValue,
                    listOf("Delta fit", "Volume/OI liquidity", if (spread == null) "Spread unavailable" else "Bid–ask spread checked"))
            }.sortedByDescending { it.score }.take(5)

        val explanation = buildList {
            add("Horizon: " + profile(horizon).holdingLabel + "; independent " + horizon.name.lowercase() + " profile.")
            add("Directional inputs available: $coverage of 6 evidence groups.")
            if (optionScore != null) add("Near-spot option-flow evidence score: " + optionScore.toInt() + "/100; this is not a probability.")
            if (callShortCover > 0) add("Call short covering detected near spot; potential resistance easing.")
            if (putShortBuild > 0) add("Put short buildup detected near spot; potential support formation.")
            if (callShortBuild > 0) add("Call short buildup detected near spot; potential resistance formation.")
            if (putLongUnwind > 0) add("Put long unwinding detected near spot; potential support weakening.")
            add("Support/resistance are largest nearby OI concentrations, not guaranteed barriers.")
        }
        val warnings = buildList {
            if (previousSnapshot == null) add("No prior in-app snapshot: OI classification uses provider previous OI and previous close, which is a daily comparison rather than true intraday flow.")
            if (usable.size < 4) add("Insufficient strike-level price/OI observations for a strong positioning conclusion.")
            if (coverage < 3) add("Insufficient independent evidence groups: direction withheld.")
            if (scenarios.isEmpty()) add("Expected price scenarios unavailable: ATR or realised volatility was not supplied.")
            if (candidates.isEmpty()) add("No liquid directional option contract can currently be ranked for this view.")
            add("Scenario ranges are volatility envelopes, not calibrated directional forecasts or guaranteed targets.")
            add("Paper analysis only. No orders are placed.")
        }
        return Report(horizon, direction, score?.toInt(), coverage, spot, support, resistance,
            scenarios, evidence.sortedByDescending { abs(it.oi - it.previousOi) }.take(12),
            candidates, explanation, warnings, asOfEpochMs)
    }
}
