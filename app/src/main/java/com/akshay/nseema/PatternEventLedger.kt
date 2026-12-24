package com.akshay.nseema

/**
 * Append-only pattern lifecycle ledger. Events are immutable snapshots; a
 * later return inside the formation never overwrites the original breakout.
 */
internal object PatternEventLedger {
    enum class EventType {
        DETECTED, APPROACHING, INTRABAR_UPPER_CROSS, INTRABAR_LOWER_CROSS,
        CONFIRMED_BREAKOUT, CONFIRMED_BREAKDOWN, RETURNED_INSIDE,
        INVALIDATED, EXPIRED_UNRESOLVED
    }

    data class Snapshot(
        val patternId: String,
        val detectorVersion: Int,
        val timestamp: Long,
        val close: Double,
        val upperBoundary: Double,
        val lowerBoundary: Double,
        val intrabarHigh: Double,
        val intrabarLow: Double,
        val valid: Boolean = true
    )

    data class Event(
        val patternId: String,
        val type: EventType,
        val timestamp: Long,
        val close: Double,
        val upperBoundary: Double,
        val lowerBoundary: Double,
        val detectorVersion: Int
    )

    fun append(history: List<Event>, snapshot: Snapshot): List<Event> {
        require(snapshot.patternId.isNotBlank())
        require(snapshot.detectorVersion > 0 && snapshot.timestamp > 0)
        require(snapshot.close.isFinite() && snapshot.close > 0.0)
        require(snapshot.upperBoundary.isFinite() && snapshot.lowerBoundary.isFinite())
        require(snapshot.upperBoundary > snapshot.lowerBoundary && snapshot.lowerBoundary > 0.0)
        require(snapshot.intrabarHigh >= snapshot.close && snapshot.intrabarLow <= snapshot.close)
        require(history.all { it.patternId == snapshot.patternId })
        if (history.lastOrNull()?.timestamp?.let { snapshot.timestamp <= it } == true) return history

        val events = history.toMutableList()
        fun add(type: EventType) {
            events += Event(snapshot.patternId, type, snapshot.timestamp, snapshot.close,
                snapshot.upperBoundary, snapshot.lowerBoundary, snapshot.detectorVersion)
        }
        val latest = history.lastOrNull()?.type
        if (!snapshot.valid) {
            if (latest != EventType.INVALIDATED) add(EventType.INVALIDATED)
            return events
        }
        if (history.isEmpty()) add(EventType.DETECTED)
        // Record the first intrabar wick event only; repeated polling of the
        // same live candle must not grow the ledger with duplicate crossings.
        if (snapshot.intrabarHigh > snapshot.upperBoundary &&
            history.none { it.type == EventType.INTRABAR_UPPER_CROSS }) add(EventType.INTRABAR_UPPER_CROSS)
        if (snapshot.intrabarLow < snapshot.lowerBoundary &&
            history.none { it.type == EventType.INTRABAR_LOWER_CROSS }) add(EventType.INTRABAR_LOWER_CROSS)

        val firstConfirmed = history.firstOrNull {
            it.type == EventType.CONFIRMED_BREAKOUT || it.type == EventType.CONFIRMED_BREAKDOWN
        }
        val confirmed = when {
            snapshot.close > snapshot.upperBoundary -> EventType.CONFIRMED_BREAKOUT
            snapshot.close < snapshot.lowerBoundary -> EventType.CONFIRMED_BREAKDOWN
            else -> null
        }
        if (firstConfirmed == null && confirmed != null) {
            add(confirmed)
        } else if (firstConfirmed != null && confirmed == null &&
            latest != EventType.RETURNED_INSIDE) {
            add(EventType.RETURNED_INSIDE)
        }
        return events
    }

    fun expire(history: List<Event>, timestamp: Long, close: Double): List<Event> {
        if (history.isEmpty()) return history
        if (history.last().type in setOf(EventType.EXPIRED_UNRESOLVED, EventType.INVALIDATED) ||
            history.any { it.type == EventType.CONFIRMED_BREAKOUT || it.type == EventType.CONFIRMED_BREAKDOWN }) return history
        return history + history.last().copy(type = EventType.EXPIRED_UNRESOLVED, timestamp = timestamp, close = close)
    }
}
