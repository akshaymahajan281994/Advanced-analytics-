package com.akshay.nseema

import kotlin.math.abs
import kotlin.math.max

/** Pure deterministic indicators for chronologically ordered completed OHLCV candles. */
internal object TechnicalIndicators {
    data class Candle(val timestamp: String, val open: Double, val high: Double, val low: Double, val close: Double, val volume: Double)
    data class Snapshot(
        val rsi14: Double?, val atr14: Double?, val atrPct: Double?, val adx14: Double?,
        val plusDi14: Double?, val minusDi14: Double?, val macd: Double?, val macdSignal: Double?,
        val macdHistogram: Double?, val ema20SlopePct5: Double?, val ema50SlopePct5: Double?,
        val ema200SlopePct5: Double?
    )

    fun validCandles(input: List<Candle>): List<Candle> = input.filter {
        it.open.isFinite() && it.high.isFinite() && it.low.isFinite() && it.close.isFinite() &&
            it.volume.isFinite() && it.open > 0.0 && it.high > 0.0 && it.low > 0.0 &&
            it.close > 0.0 && it.volume >= 0.0 && it.high >= max(it.open, it.close) &&
            it.low <= kotlin.math.min(it.open, it.close) && it.high >= it.low
    }.sortedBy { it.timestamp }

    fun emaSeries(values: List<Double>, period: Int): List<Double?> {
        require(period > 0)
        val result = MutableList<Double?>(values.size) { null }
        if (values.size < period || values.take(period).any { !it.isFinite() }) return result
        var ema = values.take(period).average()
        result[period - 1] = ema
        val alpha = 2.0 / (period + 1.0)
        for (i in period until values.size) {
            if (!values[i].isFinite()) return result
            ema = alpha * values[i] + (1.0 - alpha) * ema
            result[i] = ema
        }
        return result
    }

    fun rsiSeries(values: List<Double>, period: Int): List<Double?> {
        require(period > 0)
        val result = MutableList<Double?>(values.size) { null }
        if (values.size <= period) return result
        var gains = 0.0
        var losses = 0.0
        for (i in 1..period) {
            val change = values[i] - values[i - 1]
            gains += max(change, 0.0)
            losses += max(-change, 0.0)
        }
        var avgGain = gains / period
        var avgLoss = losses / period
        fun current(): Double = when {
            avgGain == 0.0 && avgLoss == 0.0 -> 50.0
            avgLoss == 0.0 -> 100.0
            else -> 100.0 - 100.0 / (1.0 + avgGain / avgLoss)
        }
        result[period] = current()
        for (i in period + 1 until values.size) {
            val change = values[i] - values[i - 1]
            avgGain = (avgGain * (period - 1) + max(change, 0.0)) / period
            avgLoss = (avgLoss * (period - 1) + max(-change, 0.0)) / period
            result[i] = current()
        }
        return result
    }

    fun atrSeries(candles: List<Candle>, period: Int): List<Double?> {
        require(period > 0)
        val result = MutableList<Double?>(candles.size) { null }
        if (candles.size <= period) return result
        val tr = (1 until candles.size).map { i ->
            val c = candles[i]
            val previousClose = candles[i - 1].close
            max(c.high - c.low, max(abs(c.high - previousClose), abs(c.low - previousClose)))
        }
        var atr = tr.take(period).average()
        result[period] = atr
        for (i in period + 1 until candles.size) {
            atr = (atr * (period - 1) + tr[i - 1]) / period
            result[i] = atr
        }
        return result
    }

    private fun dmi(candles: List<Candle>, period: Int): Triple<Double, Double, Double>? {
        if (candles.size <= period * 2) return null
        val tr = mutableListOf<Double>()
        val plus = mutableListOf<Double>()
        val minus = mutableListOf<Double>()
        for (i in 1 until candles.size) {
            val c = candles[i]
            val p = candles[i - 1]
            val up = c.high - p.high
            val down = p.low - c.low
            plus += if (up > down && up > 0.0) up else 0.0
            minus += if (down > up && down > 0.0) down else 0.0
            tr += max(c.high - c.low, max(abs(c.high - p.close), abs(c.low - p.close)))
        }
        var smoothTr = tr.take(period).sum()
        var smoothPlus = plus.take(period).sum()
        var smoothMinus = minus.take(period).sum()
        val dx = mutableListOf<Double>()
        fun addDx() {
            val pdi = if (smoothTr > 0.0) 100.0 * smoothPlus / smoothTr else 0.0
            val mdi = if (smoothTr > 0.0) 100.0 * smoothMinus / smoothTr else 0.0
            dx += if (pdi + mdi > 0.0) 100.0 * abs(pdi - mdi) / (pdi + mdi) else 0.0
        }
        addDx()
        for (i in period until tr.size) {
            smoothTr = smoothTr - smoothTr / period + tr[i]
            smoothPlus = smoothPlus - smoothPlus / period + plus[i]
            smoothMinus = smoothMinus - smoothMinus / period + minus[i]
            addDx()
        }
        if (dx.size < period) return null
        var adx = dx.take(period).average()
        for (i in period until dx.size) adx = (adx * (period - 1) + dx[i]) / period
        val pdi = if (smoothTr > 0.0) 100.0 * smoothPlus / smoothTr else 0.0
        val mdi = if (smoothTr > 0.0) 100.0 * smoothMinus / smoothTr else 0.0
        return Triple(adx, pdi, mdi)
    }

    private fun macd(values: List<Double>): Pair<Double?, Double?> {
        val fast = emaSeries(values, 12)
        val slow = emaSeries(values, 26)
        val line = values.indices.map { i ->
            val f = fast[i]
            val s = slow[i]
            if (f != null && s != null) f - s else null
        }
        val first = line.indexOfFirst { it != null }
        if (first < 0) return null to null
        val signalValues = emaSeries(line.drop(first).map { it!! }, 9)
        return line.lastOrNull() to signalValues.lastOrNull()
    }

    fun snapshot(input: List<Candle>): Snapshot {
        val candles = validCandles(input)
        val closes = candles.map { it.close }
        val e20 = emaSeries(closes, 20)
        val e50 = emaSeries(closes, 50)
        val e200 = emaSeries(closes, 200)
        fun slope(series: List<Double?>): Double? {
            if (series.size < 6) return null
            val now = series.lastOrNull() ?: return null
            val before = series[series.lastIndex - 5] ?: return null
            return if (before != 0.0) (now / before - 1.0) * 100.0 else null
        }
        val atr = atrSeries(candles, 14).lastOrNull()
        val rsi = rsiSeries(closes, 14).lastOrNull()
        val dmi = dmi(candles, 14)
        val (macdLine, macdSignal) = macd(closes)
        return Snapshot(
            rsi, atr, if (atr != null && closes.lastOrNull() != null) atr / closes.last() * 100.0 else null,
            dmi?.first, dmi?.second, dmi?.third, macdLine, macdSignal,
            if (macdLine != null && macdSignal != null) macdLine - macdSignal else null,
            slope(e20), slope(e50), slope(e200)
        )
    }
}
