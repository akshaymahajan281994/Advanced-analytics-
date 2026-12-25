package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternEventLedgerTest {
    private fun snapshot(t: Long, close: Double, high: Double = close, low: Double = close,
        valid: Boolean = true, target: Double? = null) =
        PatternEventLedger.Snapshot("PAT-1", 1, t, close, 105.0, 95.0, high, low, valid, targetPrice = target)

    @Test fun developingCandleCrossNeverConfirmsBreakout() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, PatternEventLedger.Snapshot(
            "PAT-1", 1, 2, 108.0, 105.0, 95.0, 110.0, 99.0,
            completedCandle = false
        ))
        assertTrue(events.any { it.type == PatternEventLedger.EventType.INTRABAR_UPPER_CROSS })
        assertTrue(events.none { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT })
    }

    @Test fun recordsApproachingBoundaryWithoutPrematureConfirmation() {
        val events = PatternEventLedger.append(emptyList(), snapshot(1, 104.5))
        assertTrue(events.any { it.type == PatternEventLedger.EventType.APPROACHING })
        assertTrue(events.none { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT })
        assertTrue(events.none { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKDOWN })
    }

    @Test fun distinguishesWickCrossFromCloseConfirmedBreakout() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, snapshot(2, 103.0, high = 106.0))
        assertTrue(events.any { it.type == PatternEventLedger.EventType.INTRABAR_UPPER_CROSS })
        assertTrue(events.none { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT })
        events = PatternEventLedger.append(events, snapshot(3, 106.0, high = 107.0))
        assertTrue(events.any { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT })
    }

    @Test fun preservesBreakoutAndMarksFailedBreakoutOnReturnInside() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, snapshot(2, 106.0))
        events = PatternEventLedger.append(events, snapshot(3, 102.0))
        assertEquals(1, events.count { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT })
        assertTrue(events.any { it.type == PatternEventLedger.EventType.RETURNED_INSIDE })
        assertTrue(events.any { it.type == PatternEventLedger.EventType.FAILED_BREAKOUT })
    }

    @Test fun developingReturnInsideCannotFailConfirmedBreakout() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, snapshot(2, 106.0))
        events = PatternEventLedger.append(events, PatternEventLedger.Snapshot(
            "PAT-1", 1, 3, 102.0, 105.0, 95.0, 104.0, 99.0,
            completedCandle = false
        ))
        assertTrue(events.none { it.type == PatternEventLedger.EventType.RETURNED_INSIDE })
        assertTrue(events.none { it.type == PatternEventLedger.EventType.FAILED_BREAKOUT })
        events = PatternEventLedger.append(events, snapshot(4, 102.0))
        assertTrue(events.any { it.type == PatternEventLedger.EventType.FAILED_BREAKOUT })
    }

    @Test fun recordsTargetAchievementFromIntrabarRange() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, snapshot(2, 106.0))
        events = PatternEventLedger.append(events, snapshot(3, 108.0, high = 111.0, target = 110.0))
        assertEquals(1, events.count { it.type == PatternEventLedger.EventType.TARGET_ACHIEVED })
        assertEquals(1, events.count { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT })
    }

    @Test fun targetCanBeAchievedOnTheSameCandleThatConfirmsBreakout() {
        val events = PatternEventLedger.append(
            PatternEventLedger.append(emptyList(), snapshot(1, 100.0)),
            snapshot(2, 111.0, high = 112.0, target = 110.0)
        )
        assertEquals(1, events.count { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT })
        assertEquals(1, events.count { it.type == PatternEventLedger.EventType.TARGET_ACHIEVED })
        assertTrue(events.indexOfFirst { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT } <
            events.indexOfFirst { it.type == PatternEventLedger.EventType.TARGET_ACHIEVED })
    }

    @Test fun repeatedDevelopingSnapshotCanCaptureLaterWickInSameCandle() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, PatternEventLedger.Snapshot(
            "PAT-1", 1, 2, 103.0, 105.0, 95.0, 104.0, 99.0,
            completedCandle = false
        ))
        events = PatternEventLedger.append(events, PatternEventLedger.Snapshot(
            "PAT-1", 1, 2, 103.5, 105.0, 95.0, 106.0, 99.0,
            completedCandle = false
        ))
        assertEquals(1, events.count { it.type == PatternEventLedger.EventType.INTRABAR_UPPER_CROSS })
        assertTrue(events.none { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT })
    }

    @Test fun staleOrDuplicateSnapshotsDoNotAppendEvents() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        val original = events
        events = PatternEventLedger.append(events, snapshot(1, 106.0))
        assertEquals(original, events)
    }

    @Test fun targetHitThenReturnInsideIsNotMislabelledAsFailedBreakout() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, snapshot(2, 111.0, high = 112.0, target = 110.0))
        events = PatternEventLedger.append(events, snapshot(3, 102.0))
        assertTrue(events.any { it.type == PatternEventLedger.EventType.TARGET_ACHIEVED })
        assertTrue(events.any { it.type == PatternEventLedger.EventType.RETURNED_INSIDE })
        assertTrue(events.none { it.type == PatternEventLedger.EventType.FAILED_BREAKOUT })
    }

    @Test fun laterBreakoutCyclesAreRecordedAfterFailedAttempt() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, snapshot(2, 106.0))
        events = PatternEventLedger.append(events, snapshot(3, 102.0))
        events = PatternEventLedger.append(events, snapshot(4, 106.0))
        assertEquals(2, events.count { it.type == PatternEventLedger.EventType.CONFIRMED_BREAKOUT })
        assertEquals(1, events.count { it.type == PatternEventLedger.EventType.FAILED_BREAKOUT })
        assertEquals(2, events.count { it.type == PatternEventLedger.EventType.INTRABAR_UPPER_CROSS })
    }

    @Test fun invalidationAndExpiryAreExplicit() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, snapshot(2, 100.0, valid = false))
        assertEquals(PatternEventLedger.EventType.INVALIDATED, events.last().type)
        val expired = PatternEventLedger.expire(
            PatternEventLedger.append(emptyList(), snapshot(1, 100.0)), 10, 100.0
        )
        assertEquals(PatternEventLedger.EventType.EXPIRED_UNRESOLVED, expired.last().type)
    }

    @Test fun repeatedIntrabarPollingDoesNotDuplicateWickEvents() {
        var events = PatternEventLedger.append(emptyList(), snapshot(1, 100.0))
        events = PatternEventLedger.append(events, snapshot(2, 103.0, high = 106.0))
        events = PatternEventLedger.append(events, snapshot(3, 103.5, high = 107.0))
        assertEquals(1, events.count { it.type == PatternEventLedger.EventType.INTRABAR_UPPER_CROSS })
    }
}
