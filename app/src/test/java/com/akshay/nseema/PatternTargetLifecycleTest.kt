package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PatternTargetLifecycleTest {
    private fun bar(t: Long, high: Double, low: Double) =
        PatternTargetLifecycle.Bar(t, high, low)

    @Test fun bullishTargetUsesHighEvenWhenCloseWouldBeBelowTarget() {
        val hit = PatternTargetLifecycle.firstHit(
            listOf(bar(1, 100.0, 98.0), bar(2, 112.0, 99.0)),
            110.0, true, 1
        )
        assertEquals(2L, hit?.timestamp)
        assertEquals(1, hit?.index)
    }

    @Test fun bearishTargetUsesLowEvenWhenCloseWouldBeAboveTarget() {
        val hit = PatternTargetLifecycle.firstHit(
            listOf(bar(1, 102.0, 100.0), bar(2, 101.0, 88.0)),
            90.0, false, 1
        )
        assertEquals(2L, hit?.timestamp)
    }

    @Test fun ignoresCandlesBeforeConfirmation() {
        val hit = PatternTargetLifecycle.firstHit(
            listOf(bar(1, 120.0, 100.0), bar(2, 108.0, 100.0)),
            115.0, true, 1
        )
        assertNull(hit)
    }

    @Test fun returnsFirstHitOnly() {
        val hit = PatternTargetLifecycle.firstHit(
            listOf(bar(1, 108.0, 100.0), bar(2, 111.0, 100.0), bar(3, 115.0, 100.0)),
            110.0, true, 0
        )
        assertEquals(2L, hit?.timestamp)
    }
}
