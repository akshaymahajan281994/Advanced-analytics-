package com.akshay.nseema

import java.util.Locale
import kotlin.math.abs

/** Descriptive latest-candle analytics. Developing-bar volume is never compared
 * with a full completed-bar average. */
internal object LastCandleIntelligence {
    enum class Direction { BULLISH, BEARISH, NEUTRAL }
    enum class VolumeBand { UNAVAILABLE, LOW, NORMAL, HIGH, VERY_HIGH }

    data class Snapshot(
        val movementPct: Double, val volume: Double, val averageVolume20: Double?,
        val relativeVolume: Double?, val range: Double, val bodyStrengthPct: Double,
        val direction: Direction, val volumeBand: VolumeBand, val isDeveloping: Boolean
    )

    fun calculate(candles: List<ChartPatternEngine.Candle>, isDeveloping: Boolean = false): Snapshot? {
        if (candles.isEmpty()) return null
        val last = candles.last()
        if (!last.isValid()) return null
        val range = last.high - last.low
        val priorVolumes = if (isDeveloping) emptyList() else
            candles.dropLast(1).takeLast(20).map { it.volume }.filter { it.isFinite() && it > 0.0 }
        val average = priorVolumes.takeIf { it.isNotEmpty() }?.average()
        // Partial intrabar volume is not comparable to a completed-bar average.
        val relative = if (!isDeveloping && average != null && average > 0.0 && last.volume > 0.0)
            last.volume / average else null
        val band = when {
            isDeveloping || relative == null -> VolumeBand.UNAVAILABLE
            relative < 0.8 -> VolumeBand.LOW
            relative < 1.5 -> VolumeBand.NORMAL
            relative < 2.5 -> VolumeBand.HIGH
            else -> VolumeBand.VERY_HIGH
        }
        return Snapshot(
            movementPct = (last.close - last.open) / last.open * 100.0,
            volume = last.volume, averageVolume20 = average, relativeVolume = relative,
            range = range, bodyStrengthPct = if (range > 0.0) abs(last.close - last.open) / range * 100.0 else 0.0,
            direction = when { last.close > last.open -> Direction.BULLISH; last.close < last.open -> Direction.BEARISH; else -> Direction.NEUTRAL },
            volumeBand = band, isDeveloping = isDeveloping
        )
    }

    fun describe(snapshot: Snapshot): String {
        val mode = if (snapshot.isDeveloping) "Developing live candle" else "Latest completed candle"
        val move = String.format(Locale.US, "%+.2f%%", snapshot.movementPct)
        val volume = String.format(Locale.US, "%.0f", snapshot.volume)
        val activity = when (snapshot.volumeBand) {
            VolumeBand.UNAVAILABLE -> "volume intensity unavailable"
            VolumeBand.LOW -> "low volume"
            VolumeBand.NORMAL -> "normal volume"
            VolumeBand.HIGH -> "high volume"
            VolumeBand.VERY_HIGH -> "very high volume"
        }
        val relative = snapshot.relativeVolume?.let { String.format(Locale.US, " (%.2f× the prior 20-candle average)", it) } ?: ""
        val liveNote = if (snapshot.isDeveloping) "; intrabar volume is not compared with completed candles" else ""
        return "$mode: ${snapshot.direction.name.lowercase(Locale.US)} move $move; volume $volume ($activity)$relative; " +
            "high-low range ${String.format(Locale.US, "%.2f", snapshot.range)}; body strength ${String.format(Locale.US, "%.0f", snapshot.bodyStrengthPct)}%$liveNote."
    }
}