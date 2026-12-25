package com.akshay.nseema

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Context-aware candlestick intelligence. Shapes are detected on completed
 * OHLC candles, then scored with trend, volume, RSI and nearby swing levels.
 * A detected shape is never itself a trade signal.
 */
internal object CandlestickPatternEngine {
    enum class Type {
        BULLISH_ENGULFING, BEARISH_ENGULFING,
        HAMMER, INVERTED_HAMMER, HANGING_MAN, SHOOTING_STAR, DOJI,
        MORNING_STAR, EVENING_STAR, PIERCING_PATTERN, DARK_CLOUD_COVER,
        BULLISH_HARAMI, BEARISH_HARAMI, TWEEZER_BOTTOM, TWEEZER_TOP,
        INSIDE_BAR, SPINNING_TOP, BULLISH_MARUBOZU, BEARISH_MARUBOZU,
        THREE_WHITE_SOLDIERS, THREE_BLACK_CROWS
    }
    enum class Direction { BULLISH, BEARISH, NEUTRAL }
    enum class Trend { UPTREND, DOWNTREND, SIDEWAYS, INSUFFICIENT_HISTORY }
    enum class Confirmation { CONFIRMED, UNCONFIRMED, NOT_APPLICABLE }

    data class Candle(val timestamp: Long, val open: Double, val high: Double,
        val low: Double, val close: Double, val volume: Double = 0.0) {
        fun isValid(): Boolean = timestamp > 0L &&
            listOf(open, high, low, close, volume).all { it.isFinite() } &&
            open > 0.0 && high >= max(open, max(close, low)) &&
            low <= min(open, close) && close > 0.0 && volume >= 0.0
    }

    data class Detection(
        val type: Type, val direction: Direction, val startIndex: Int, val endIndex: Int,
        val startTimestamp: Long, val detectedTimestamp: Long,
        val trend: Trend = Trend.INSUFFICIENT_HISTORY,
        val relativeVolume: Double? = null, val rsi: Double? = null,
        val nearSupportResistance: Boolean = false,
        val confidence: Int = 0,
        val confirmation: Confirmation = Confirmation.NOT_APPLICABLE,
        val context: String = "",
        val detectorVersion: Int = DETECTOR_VERSION
    )

    fun detect(candles: List<Candle>): List<Detection> {
        if (candles.size < 2 || candles.any { !it.isValid() }) return emptyList()
        val found = mutableListOf<Detection>()
        for (i in candles.indices) {
            val cur = candles[i]
            val prev = candles.getOrNull(i - 1)
            val two = candles.getOrNull(i - 2)
            fun add(type: Type, direction: Direction, start: Int = i,
                    confirmation: Confirmation = Confirmation.NOT_APPLICABLE) {
                val trend = trendAt(candles, start)
                val relVol = relativeVolume(candles, i)
                val rsi = rsiAt(candles, i)
                val sr = nearLevel(candles, i, direction)
                val score = score(direction, trend, relVol, rsi, sr, confirmation)
                val context = buildString {
                    append("Trend: ").append(trend.name.lowercase().replace('_',' '))
                    append(" · Volume: ").append(relVol?.let { String.format(java.util.Locale.US,"%.2fx",it) } ?: "n/a")
                    append(" · RSI: ").append(rsi?.let { String.format(java.util.Locale.US,"%.0f",it) } ?: "n/a")
                    append(" · ").append(if (sr) "Near support/resistance" else "No nearby swing level")
                    append(" · ").append(if (confirmation == Confirmation.CONFIRMED) "Confirmed by next completed candle" else if (confirmation == Confirmation.UNCONFIRMED) "Awaiting candle confirmation" else "Single/multi-candle formation")
                }
                found += Detection(type,direction,start,i,candles[start].timestamp,cur.timestamp,
                    trend,relVol,rsi,sr,score,confirmation,context)
            }
            if (prev != null) {
                val pLo=min(prev.open,prev.close); val pHi=max(prev.open,prev.close)
                val cLo=min(cur.open,cur.close); val cHi=max(cur.open,cur.close)
                if (bear(prev)&&bull(cur)&&cLo<=pLo&&cHi>=pHi&&body(cur)>body(prev))
                    add(Type.BULLISH_ENGULFING,Direction.BULLISH)
                if (bull(prev)&&bear(cur)&&cLo<=pLo&&cHi>=pHi&&body(cur)>body(prev))
                    add(Type.BEARISH_ENGULFING,Direction.BEARISH)
                if (cur.high<prev.high&&cur.low>prev.low) add(Type.INSIDE_BAR,Direction.NEUTRAL)
                if (bear(prev)&&bull(cur)&&cur.open<prev.low&&cur.close>(prev.open+prev.close)/2&&cur.close<prev.open)
                    add(Type.PIERCING_PATTERN,Direction.BULLISH,i-1)
                if (bull(prev)&&bear(cur)&&cur.open>prev.high&&cur.close<(prev.open+prev.close)/2&&cur.close>prev.open)
                    add(Type.DARK_CLOUD_COVER,Direction.BEARISH,i-1)
                if (bear(prev)&&bull(cur)&&cLo>pLo&&cHi<pHi)
                    add(Type.BULLISH_HARAMI,Direction.BULLISH,i-1)
                if (bull(prev)&&bear(cur)&&cLo>pLo&&cHi<pHi)
                    add(Type.BEARISH_HARAMI,Direction.BEARISH,i-1)
                val tolerance=max(cur.close,prev.close)*0.0015
                if (bear(prev)&&bull(cur)&&abs(prev.low-cur.low)<=tolerance)
                    add(Type.TWEEZER_BOTTOM,Direction.BULLISH,i-1)
                if (bull(prev)&&bear(cur)&&abs(prev.high-cur.high)<=tolerance)
                    add(Type.TWEEZER_TOP,Direction.BEARISH,i-1)
            }
            val range=cur.high-cur.low
            if (range>0.0) {
                val b=body(cur); val uw=cur.high-max(cur.open,cur.close); val lw=min(cur.open,cur.close)-cur.low
                val compact=b/range
                if (compact<=0.10) add(Type.DOJI,Direction.NEUTRAL)
                if (compact in 0.10..0.35 && uw<=b && lw>=2*b) {
                    val t=trendAt(candles,i)
                    if (t==Trend.DOWNTREND) add(Type.HAMMER,Direction.BULLISH)
                    if (t==Trend.UPTREND) add(Type.HANGING_MAN,Direction.BEARISH)
                }
                if (compact in 0.10..0.35 && lw<=b && uw>=2*b) {
                    val t=trendAt(candles,i)
                    if (t==Trend.DOWNTREND) add(Type.INVERTED_HAMMER,Direction.BULLISH)
                    if (t==Trend.UPTREND) add(Type.SHOOTING_STAR,Direction.BEARISH)
                }
                if (compact in 0.10..0.35 && uw>=b && lw>=b)
                    add(Type.SPINNING_TOP,Direction.NEUTRAL)
                if (compact>=0.90 && uw/range<=0.05 && lw/range<=0.05) {
                    if (bull(cur)) add(Type.BULLISH_MARUBOZU,Direction.BULLISH)
                    if (bear(cur)) add(Type.BEARISH_MARUBOZU,Direction.BEARISH)
                }
            }
            if (two!=null&&prev!=null) {
                val firstMid=(two.open+two.close)/2.0
                val small=body(prev)<=body(two)*0.60
                if (bear(two)&&small&&bull(cur)&&cur.close>firstMid)
                    add(Type.MORNING_STAR,Direction.BULLISH,i-2)
                if (bull(two)&&small&&bear(cur)&&cur.close<firstMid)
                    add(Type.EVENING_STAR,Direction.BEARISH,i-2)
            }
            if (i>=2) {
                val a=candles[i-2]; val b=candles[i-1]
                if (bull(a)&&bull(b)&&bull(cur)&&b.close>a.close&&cur.close>b.close&&
                    b.open in a.open..a.close && cur.open in b.open..b.close &&
                    body(a)>0&&body(b)>0&&body(cur)>0)
                    add(Type.THREE_WHITE_SOLDIERS,Direction.BULLISH,i-2)
                if (bear(a)&&bear(b)&&bear(cur)&&b.close<a.close&&cur.close<b.close&&
                    b.open in a.close..a.open && cur.open in b.close..b.open &&
                    body(a)>0&&body(b)>0&&body(cur)>0)
                    add(Type.THREE_BLACK_CROWS,Direction.BEARISH,i-2)
            }
            // Single-candle reversal candidates are confirmed only by a later
            // completed candle closing beyond the candidate's extreme.
            if (i>0) {
                val candidate=candles[i-1]
                val candidateTrend=trendAt(candles,i-1)
                val r=candidate.high-candidate.low
                if (r>0) {
                    val b=body(candidate); val uw=candidate.high-max(candidate.open,candidate.close)
                    val lw=min(candidate.open,candidate.close)-candidate.low
                    val down= candidateTrend==Trend.DOWNTREND
                    val up= candidateTrend==Trend.UPTREND
                    if (down&&b/r in 0.10..0.35&&lw>=2*b&&uw<=b&&bull(cur)&&cur.close>candidate.high)
                        add(Type.HAMMER,Direction.BULLISH,i-1,Confirmation.CONFIRMED)
                    if (up&&b/r in 0.10..0.35&&uw>=2*b&&lw<=b&&bear(cur)&&cur.close<candidate.low)
                        add(Type.SHOOTING_STAR,Direction.BEARISH,i-1,Confirmation.CONFIRMED)
                }
            }
        }
        return found.distinctBy { Triple(it.type,it.startIndex,it.endIndex) }
            .sortedWith(compareBy<Detection>{it.endIndex}.thenBy{it.type.name})
    }

    private fun body(c:Candle)=abs(c.close-c.open)
    private fun bull(c:Candle)=c.close>c.open
    private fun bear(c:Candle)=c.close<c.open

    private fun trendAt(c:List<Candle>, index:Int):Trend {
        if(index<5)return Trend.INSUFFICIENT_HISTORY
        val from=(index-5).coerceAtLeast(0)
        val first=c[from].close; val last=c[index-1].close
        if(first<=0)return Trend.INSUFFICIENT_HISTORY
        val move=(last-first)/first
        return when { move>=0.015->Trend.UPTREND; move<=-0.015->Trend.DOWNTREND; else->Trend.SIDEWAYS }
    }
    private fun relativeVolume(c:List<Candle>,i:Int):Double? {
        if(i<1)return null
        val prior=c.subList((i-20).coerceAtLeast(0),i).map{it.volume}.filter{it>0&&it.isFinite()}
        val avg=prior.average()
        return if(prior.isNotEmpty()&&avg>0&&c[i].volume>0)c[i].volume/avg else null
    }
    private fun rsiAt(c:List<Candle>,i:Int):Double? {
        if(i<14)return null
        var gains=0.0;var losses=0.0
        for(k in i-13..i){val d=c[k].close-c[k-1].close;if(d>0)gains+=d else losses-=d}
        return when { losses==0.0->100.0; gains==0.0->0.0; else->100.0-100.0/(1.0+gains/losses) }
    }
    private fun nearLevel(c:List<Candle>,i:Int,d:Direction):Boolean {
        if(i<5)return false
        val from=(i-20).coerceAtLeast(0)
        val sample=c.subList(from,i)
        val level=when(d){Direction.BULLISH->sample.minOf{it.low};Direction.BEARISH->sample.maxOf{it.high};Direction.NEUTRAL->return false}
        return abs(c[i].close-level)/c[i].close<=0.015
    }
    private fun score(d:Direction,t:Trend,v:Double?,r:Double?,sr:Boolean,conf:Confirmation):Int {
        var s=40
        if((d==Direction.BULLISH&&t==Trend.DOWNTREND)||(d==Direction.BEARISH&&t==Trend.UPTREND))s+=15
        if(v!=null&&v>=1.5)s+=15
        if((d==Direction.BULLISH&&r!=null&&r<=40)||(d==Direction.BEARISH&&r!=null&&r>=60))s+=10
        if(sr)s+=10
        if(conf==Confirmation.CONFIRMED)s+=10
        return s.coerceIn(0,100)
    }
    const val DETECTOR_VERSION=2
}
