package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PatternMeasuredMoveTargetsTest {
    @Test fun flagsAndPennantsUsePoleNotConsolidationHeight() {
        val flag = PatternMeasuredMoveTargets.project(
            PatternMeasuredMoveTargets.Family.FLAG, true, 110.0, 112.0, 106.0, poleMove = 20.0
        )!!
        assertEquals(130.0, flag.price, 0.0001)
        assertEquals("Prior flagpole impulse projected from breakout", flag.method)
    }

    @Test fun triangleWedgeAndRectangleUseTheirOwnFormationHeight() {
        val cases = listOf(
            PatternMeasuredMoveTargets.Family.TRIANGLE,
            PatternMeasuredMoveTargets.Family.WEDGE,
            PatternMeasuredMoveTargets.Family.RECTANGLE
        )
        cases.forEach { family ->
            val p = PatternMeasuredMoveTargets.project(family, false, 90.0, 110.0, 100.0)!!
            assertEquals(80.0, p.price, 0.0001)
        }
    }

    @Test fun reversalPatternsUseExtremeToNecklineDistance() {
        val p = PatternMeasuredMoveTargets.project(
            PatternMeasuredMoveTargets.Family.HEAD_AND_SHOULDERS, false, 95.0,
            120.0, 90.0, neckline = 100.0, headOrExtreme = 120.0
        )!!
        assertEquals(75.0, p.price, 0.0001)
    }

    @Test fun invalidOrMissingPoleAndNecklineDoNotInventTargets() {
        assertNull(PatternMeasuredMoveTargets.project(
            PatternMeasuredMoveTargets.Family.FLAG, true, 100.0, 110.0, 105.0
        ))
        assertNull(PatternMeasuredMoveTargets.project(
            PatternMeasuredMoveTargets.Family.DOUBLE_TOP_BOTTOM, false, 100.0, 110.0, 90.0
        ))
    }
}
