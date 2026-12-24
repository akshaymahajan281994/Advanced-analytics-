package com.akshay.nseema

/**
 * Classical measured-move projections. These are optional study levels for
 * the detail/backtest view; they are deliberately not part of pattern cards.
 */
internal object PatternMeasuredMoveTargets {
    enum class Family {
        DOUBLE_TOP_BOTTOM, HEAD_AND_SHOULDERS, TRIANGLE, WEDGE,
        RECTANGLE, FLAG, PENNANT
    }

    data class Projection(
        val price: Double,
        val distance: Double,
        val method: String
    )

    /**
     * breakoutPrice is the confirmed close/trigger reference. For flags and
     * pennants, poleMove is the absolute pre-consolidation impulse distance.
     * For reversal structures, neckline is the measured head/peak/trough level.
     */
    fun project(
        family: Family,
        bullish: Boolean,
        breakoutPrice: Double,
        formationHigh: Double,
        formationLow: Double,
        neckline: Double? = null,
        headOrExtreme: Double? = null,
        poleMove: Double? = null
    ): Projection? {
        if (!breakoutPrice.isFinite() || breakoutPrice <= 0.0 ||
            !formationHigh.isFinite() || !formationLow.isFinite() ||
            formationHigh <= formationLow || formationLow <= 0.0) return null
        val height = formationHigh - formationLow
        val distanceAndMethod = when (family) {
            Family.DOUBLE_TOP_BOTTOM, Family.HEAD_AND_SHOULDERS -> {
                val neck = neckline?.takeIf { it.isFinite() && it > 0.0 } ?: return null
                val extreme = headOrExtreme?.takeIf { it.isFinite() && it > 0.0 }
                    ?: if (bullish) formationLow else formationHigh
                val measured = kotlin.math.abs(extreme - neck)
                if (measured <= 0.0) return null
                measured to "Neckline-to-pattern-extreme measured move"
            }
            Family.TRIANGLE -> height to "Triangle base height projected from breakout"
            Family.WEDGE -> height to "Wedge widest height projected from breakout"
            Family.RECTANGLE -> height to "Rectangle range projected from breakout"
            Family.FLAG, Family.PENNANT -> {
                val pole = poleMove?.takeIf { it.isFinite() && it > 0.0 } ?: return null
                pole to "Prior flagpole impulse projected from breakout"
            }
        }
        val target = breakoutPrice + if (bullish) distanceAndMethod.first else -distanceAndMethod.first
        if (!target.isFinite() || target <= 0.0) return null
        return Projection(target, distanceAndMethod.first, distanceAndMethod.second)
    }
}
