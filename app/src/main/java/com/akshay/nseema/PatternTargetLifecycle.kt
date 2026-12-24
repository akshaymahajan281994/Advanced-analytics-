package com.akshay.nseema

/**
 * Evaluates a measured-move target against traded candle ranges after confirmation.
 * The first qualifying candle is returned; closes are deliberately not required.
 */
internal object PatternTargetLifecycle {
    data class Bar(val timestamp: Long, val high: Double, val low: Double) {
        fun isValid(): Boolean = timestamp > 0L && high.isFinite() && low.isFinite() &&
            high > 0.0 && low > 0.0 && high >= low
    }

    data class Hit(val timestamp: Long, val index: Int, val tradedExtreme: Double)

    fun firstHit(
        bars: List<Bar>,
        target: Double,
        bullish: Boolean,
        confirmationIndex: Int
    ): Hit? {
        if (!target.isFinite() || target <= 0.0 || confirmationIndex !in bars.indices) return null
        if (bars.any { !it.isValid() } || bars.zipWithNext().any { (a, b) -> b.timestamp <= a.timestamp }) return null
        for (i in confirmationIndex until bars.size) {
            val bar = bars[i]
            val hit = if (bullish) bar.high >= target else bar.low <= target
            if (hit) return Hit(bar.timestamp, i, if (bullish) bar.high else bar.low)
        }
        return null
    }
}
