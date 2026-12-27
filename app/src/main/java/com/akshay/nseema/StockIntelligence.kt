package com.akshay.nseema

import kotlin.math.max
import kotlin.math.min

/** Deterministic ranking layer. Scores rank setups; they are not win probabilities. */
internal object StockIntelligence {
    enum class Horizon { INTRADAY, SWING, POSITIONAL }
    enum class Regime { BULLISH, BEARISH, MIXED }

    data class Factors(
        val trend: Double?,
        val relativeStrength: Double?,
        val structure: Double?,
        val volume: Double?,
        val pattern: Double?,
        val momentum: Double?
    )

    data class Score(
        val total: Int,
        val availableWeight: Int,
        val coveragePct: Int,
        val breakdown: Map<String, Int>
    )

    data class RegimeSnapshot(
        val regime: Regime,
        val bullishBreadthPct: Double,
        val bearishBreadthPct: Double,
        val sampleSize: Int
    )

    data class HorizonAssessment(
        val horizon: Horizon,
        val eligible: Boolean,
        val reasons: List<String>
    )

    /**
     * Directional EMA setup score (0..100). This ranks technical alignment;
     * it is not a probability or a trade recommendation. Missing inputs are
     * excluded and the remaining weights are normalized.
     */
    fun emaTrendScore(
        close: Double,
        ema20: Double?, ema50: Double?, ema200: Double?,
        goldenCross: Boolean, deathCross: Boolean,
        breakoutConfirmed: Boolean, breakdownConfirmed: Boolean,
        relativeVolume: Double?, bullish: Boolean
    ): Score {
        val validEma = listOf(ema20, ema50, ema200).all { it != null && it.isFinite() && it > 0.0 }
        // EMA structure is foundational; volume alone cannot create an EMA score.
        if (!validEma) return Score(0, 0, 0, emptyMap())
        val weighted = mutableListOf<Triple<String, Int, Double>>()
        if (validEma) {
            val e20 = ema20!!; val e50 = ema50!!; val e200 = ema200!!
            val aligned = if (bullish) e20 > e50 && e50 > e200 else e20 < e50 && e50 < e200
            val opposed = if (bullish) e20 < e50 && e50 < e200 else e20 > e50 && e50 > e200
            weighted += Triple("EMA alignment", 40, when { aligned -> 100.0; opposed -> 0.0; else -> 50.0 })
            if (close.isFinite() && close > 0.0) {
                val above = listOf(e20, e50, e200).count { close > it }
                val below = 3 - above
                weighted += Triple("Price position", 30, (if (bullish) above else below) / 3.0 * 100.0)
            }
            weighted += Triple("Fresh crossover", 10, when {
                bullish && goldenCross -> 100.0
                !bullish && deathCross -> 100.0
                (bullish && deathCross) || (!bullish && goldenCross) -> 0.0
                else -> 50.0
            })
        }
        weighted += Triple("Confirmed setup", 10, when {
            bullish && breakoutConfirmed -> 100.0
            !bullish && breakdownConfirmed -> 100.0
            else -> 0.0
        })
        relativeVolume?.takeIf { it.isFinite() && it > 0.0 }?.let {
            weighted += Triple("Relative volume", 10, (it / 2.0 * 100.0).coerceIn(0.0, 100.0))
        }
        val weight = weighted.sumOf { it.second }
        val total = if (weight == 0) 0 else (weighted.sumOf { it.second * it.third } / weight).toInt().coerceIn(0, 100)
        return Score(total, weight, weight, weighted.associate { it.first to it.third.toInt() })
    }

    /** Breadth uses only valid rows with a usable close and EMA50. */
    fun marketRegime(rows: List<Pair<Double, Double>>): RegimeSnapshot {
        val valid = rows.filter { (close, ema50) ->
            close.isFinite() && ema50.isFinite() && close > 0.0 && ema50 > 0.0
        }
        if (valid.isEmpty()) return RegimeSnapshot(Regime.MIXED, 0.0, 0.0, 0)
        val bullish = valid.count { it.first > it.second }
        val bearish = valid.count { it.first < it.second }
        val bullPct = bullish.toDouble() / valid.size * 100.0
        val bearPct = bearish.toDouble() / valid.size * 100.0
        val regime = when {
            bullPct >= 60.0 -> Regime.BULLISH
            bearPct >= 60.0 -> Regime.BEARISH
            else -> Regime.MIXED
        }
        return RegimeSnapshot(regime, bullPct, bearPct, valid.size)
    }

    /**
     * Each supplied factor is on a 0..100 scale. Missing relative strength is
     * excluded and the remaining weights are normalized; missing data never
     * silently receives a zero score.
     */
    fun score(f: Factors): Score {
        val weighted = listOf(
            "Trend" to (22 to f.trend),
            "Relative strength" to (18 to f.relativeStrength),
            "Price action" to (17 to f.structure),
            "Volume" to (16 to f.volume),
            "Breakout / pattern" to (17 to f.pattern),
            "Momentum" to (10 to f.momentum)
        )
        val present = weighted.mapNotNull { (name, pair) ->
            val (weight, value) = pair
            value?.takeIf { it.isFinite() }?.let { Triple(name, weight, it.coerceIn(0.0, 100.0)) }
        }
        val totalWeight = present.sumOf { it.second }
        val raw = if (totalWeight == 0) 0.0 else present.sumOf { it.second * it.third } / totalWeight
        val breakdown = present.associate { (name, _, value) ->
            name to value.toInt()
        }
        return Score(raw.toInt().coerceIn(0, 100), totalWeight, (totalWeight * 100 / 100), breakdown)
    }

    data class HorizonFrame(val label:String,val signal:String,val candles:Int,val close:Double?,val ema20:Double?,val ema50:Double?,val ema200:Double?,val adx:Double?,val relativeVolume:Double?,val breakoutConfirmed:Boolean,val breakdownConfirmed:Boolean)
    data class HorizonResult(val horizon:Horizon,val eligible:Boolean,val direction:String,val qualityScore:Int,val coveragePct:Int,val primary:HorizonFrame,val confirmation:HorizonFrame,val reasons:List<String>,val warnings:List<String> = emptyList())
    private fun valid(v:Double?)=v!=null&&v.isFinite()&&v>0.0
    private fun frameReady(f:HorizonFrame,minCandles:Int,needEma50:Boolean=true,needEma200:Boolean=false):Boolean {
        val requiredCandles = if (needEma200) max(minCandles, 250) else minCandles
        return f.candles>=requiredCandles&&valid(f.close)&&valid(f.ema20)&&(!needEma50||valid(f.ema50))&&(!needEma200||valid(f.ema200))
    }
    private fun frameDirection(f:HorizonFrame,needEma50:Boolean=true,needEma200:Boolean=false):String{
        val close=f.close?:return "MIXED"
        val e20=f.ema20?:return "MIXED"
        if(!valid(close)||!valid(e20))return "MIXED"
        val e50=f.ema50
        if(needEma50&& !valid(e50))return "MIXED"
        val e200=f.ema200
        if(needEma200&& !valid(e200))return "MIXED"
        val middle = if (needEma50 || needEma200) e50?.takeIf { valid(it) } ?: return "MIXED" else null
        val slow = if (needEma200) e200?.takeIf { valid(it) } ?: return "MIXED" else null
        val bullish=close>e20&&(!needEma50||e20>middle!!)&&(!needEma200||middle!!>slow!!)
        val bearish=close<e20&&(!needEma50||e20<middle!!)&&(!needEma200||middle!!<slow!!)
        return when{bullish->"BULLISH";bearish->"BEARISH";else->"MIXED"}
    }
    private fun evaluateHorizon(
        horizon:Horizon,primary:HorizonFrame,confirmation:HorizonFrame,
        adxMinimum:Double,volumeMinimum:Double?,qualityMinimum:Int,
        primaryMinCandles:Int,confirmationMinCandles:Int,
        primaryNeedEma50:Boolean,primaryNeedEma200:Boolean,
        confirmationNeedEma50:Boolean,confirmationNeedEma200:Boolean
    ):HorizonResult{
        val reasons=mutableListOf<String>()
        val pReady=frameReady(primary,primaryMinCandles,primaryNeedEma50,primaryNeedEma200)
        val cReady=frameReady(confirmation,confirmationMinCandles,confirmationNeedEma50,confirmationNeedEma200)
        if(!pReady)reasons+="Insufficient ${primary.label} history or EMA data (at least ${primaryMinCandles} completed candles required)"
        if(!cReady)reasons+="Insufficient ${confirmation.label} confirmation history or EMA data (at least ${confirmationMinCandles} completed candles required)"
        val direction=if(pReady)frameDirection(primary,primaryNeedEma50,primaryNeedEma200) else "MIXED"
        val confirmDirection=if(cReady)frameDirection(confirmation,confirmationNeedEma50,confirmationNeedEma200) else "MIXED"
        if(direction=="MIXED")reasons+="Primary ${primary.label} trend is mixed or unavailable"
        if(confirmDirection=="MIXED")reasons+="Confirmation ${confirmation.label} trend is mixed or unavailable"
        if(direction!="MIXED"&&confirmDirection!="MIXED"&&direction!=confirmDirection)reasons+="Primary and confirmation trends are not aligned"
        val adx=primary.adx?.takeIf{it.isFinite()&&it>=0.0}
        if(adx==null||adx<adxMinimum)reasons+="Primary ${primary.label} ADX below ${adxMinimum.toInt()}"
        val rv=primary.relativeVolume?.takeIf{it.isFinite()&&it>0.0}
        if(volumeMinimum!=null&&(rv==null||rv<volumeMinimum))reasons+="Primary ${primary.label} relative volume below ${"%.1f".format(java.util.Locale.US,volumeMinimum)}"
        val setup=when(direction){"BULLISH"->primary.breakoutConfirmed;"BEARISH"->primary.breakdownConfirmed;else->false}
        if(!setup)reasons+="No direction-matched confirmed breakout/breakdown on primary ${primary.label}"
        val parts=mutableListOf<Pair<Int,Double>>()
        if(pReady&&direction!="MIXED")parts+=30 to 100.0
        if(adx!=null)parts+=20 to ((adx/40.0)*100.0).coerceIn(0.0,100.0)
        if(rv!=null&&volumeMinimum!=null)parts+=15 to ((rv/2.5)*100.0).coerceIn(0.0,100.0)
        if(direction!="MIXED")parts+=25 to if(setup)100.0 else 0.0
        if(cReady&&direction!="MIXED"&&confirmDirection!="MIXED")parts+=10 to if(direction==confirmDirection)100.0 else 0.0
        val weight=parts.sumOf{it.first}
        val applicableWeight = 30 + 20 + (if (volumeMinimum != null) 15 else 0) + (if (direction != "MIXED") 25 else 0) + 10
        val coverage = if (applicableWeight == 0) 0 else (weight * 100 / applicableWeight).coerceIn(0,100)
        val quality=if(weight==0)0 else (parts.sumOf{it.first*it.second}/weight).toInt()
        if(quality<qualityMinimum)reasons+="Quality score below $qualityMinimum"
        return HorizonResult(horizon,pReady&&cReady&&reasons.isEmpty(),direction,quality,coverage,primary,confirmation,reasons)
    }
    fun assessIntraday(thirtyMin:HorizonFrame,oneHour:HorizonFrame,twoHour:HorizonFrame,fourHour:HorizonFrame):HorizonResult{
        // 30m is the entry/setup timeframe; 1h is the required direction confirmation.
        val result=evaluateHorizon(Horizon.INTRADAY,thirtyMin,oneHour,18.0,1.2,65,
            200,200,true,true,true,true)
        // 2h/4h are context only. Missing history never blocks an otherwise valid setup.
        val conflict=listOf(twoHour,fourHour).filter{frameReady(it,100,true,false)}
            .any{frameDirection(it,true,false)!="MIXED"&&frameDirection(it,true,false)!=result.direction}
        return if(conflict&&result.direction!="MIXED"){
            val adjusted=(result.qualityScore-10).coerceAtLeast(0)
            val warning="2h/4h context conflicts with the 30m direction (quality reduced by 10)"
            result.copy(eligible=result.eligible&&adjusted>=65,qualityScore=adjusted,warnings=result.warnings+warning)
        }else result
    }
    fun assessSwing(daily:HorizonFrame,weekly:HorizonFrame)=evaluateHorizon(
        Horizon.SWING,daily,weekly,20.0,1.3,70,
        200,52,true,true,true,false
    )
    fun assessPositional(weekly:HorizonFrame,monthly:HorizonFrame)=evaluateHorizon(
        Horizon.POSITIONAL,weekly,monthly,22.0,null,75,
        104,24,true,false,false,false
    )

    /** Conservative eligibility gates; horizon-specific thresholds, not predictions. */
    fun assess(
        horizon: Horizon,
        score: Int,
        adx: Double?,
        relativeVolume: Double?,
        trendAligned: Boolean,
        confirmedSetup: Boolean,
        dataAvailable: Boolean
    ): HorizonAssessment {
        val reasons = mutableListOf<String>()
        if (!dataAvailable) reasons += "Insufficient completed-candle history"
        if (!confirmedSetup) reasons += "No confirmed setup"
        when (horizon) {
            Horizon.INTRADAY -> {
                if (adx == null || !adx.isFinite() || adx < 18.0) reasons += "Intraday trend strength below threshold"
                if (relativeVolume == null || !relativeVolume.isFinite() || relativeVolume < 1.2) reasons += "Intraday participation not confirmed"
                if (!trendAligned) reasons += "Intraday trend is mixed or unavailable"
                if (score < 65) reasons += "Quality score below 65"
            }
            Horizon.SWING -> {
                if (adx == null || !adx.isFinite() || adx < 20.0) reasons += "Swing trend strength below threshold"
                if (relativeVolume == null || !relativeVolume.isFinite() || relativeVolume < 1.3) reasons += "Volume confirmation below threshold"
                if (score < 70) reasons += "Quality score below 70"
                if (!trendAligned) reasons += "Daily and weekly trend are not aligned"
            }
            Horizon.POSITIONAL -> {
                if (adx == null || !adx.isFinite() || adx < 22.0) reasons += "Positional trend strength below threshold"
                if (score < 75) reasons += "Quality score below 75"
                if (!trendAligned) reasons += "Weekly and monthly trend are not aligned"
            }
        }
        return HorizonAssessment(horizon, reasons.isEmpty(), reasons)
    }
}