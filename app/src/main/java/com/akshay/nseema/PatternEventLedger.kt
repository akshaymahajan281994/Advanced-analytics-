package com.akshay.nseema

/**
 * Append-only pattern lifecycle ledger. Events are immutable snapshots; a
 * later return inside the formation never overwrites the original breakout.
 */
internal object PatternEventLedger {
    enum class EventType {
        DETECTED, APPROACHING, INTRABAR_UPPER_CROSS, INTRABAR_LOWER_CROSS,
        CONFIRMED_BREAKOUT, CONFIRMED_BREAKDOWN, RETURNED_INSIDE,
        FAILED_BREAKOUT, FAILED_BREAKDOWN, TARGET_ACHIEVED,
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
        val valid: Boolean = true,
        /** False for an exchange-supplied still-forming candle: wick events only. */
        val completedCandle: Boolean = true,
        /** Optional measured-move target supplied by the pattern-family target model. */
        val targetPrice: Double? = null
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
        require(snapshot.targetPrice == null || (snapshot.targetPrice.isFinite() && snapshot.targetPrice > 0.0))
        require(history.all { it.patternId == snapshot.patternId })
        if (history.lastOrNull()?.timestamp?.let { snapshot.timestamp < it } == true) return history
        // A completed candle is immutable: ignore a second snapshot for its timestamp.
        // Developing candles remain pollable so later wick extremes are captured.
        if (snapshot.completedCandle && history.lastOrNull()?.timestamp == snapshot.timestamp) return history

        val events = history.toMutableList()
        fun add(type: EventType) {
            if (events.any { it.type == type && it.timestamp == snapshot.timestamp }) return
            events += Event(snapshot.patternId, type, snapshot.timestamp, snapshot.close,
                snapshot.upperBoundary, snapshot.lowerBoundary, snapshot.detectorVersion)
        }
        val latest = history.lastOrNull()?.type
        if (!snapshot.valid && snapshot.completedCandle) {
            if (latest != EventType.INVALIDATED) add(EventType.INVALIDATED)
            return events
        }
        if (history.isEmpty()) add(EventType.DETECTED)

        // Record one wick-cross event per attempt cycle. Repeated polling of
        // the same candle is idempotent, while a later attempt after a failed
        // confirmation/return-inside is retained as a distinct event.
        val latestCycleReset = maxOf(
            history.indexOfLast { it.type == EventType.RETURNED_INSIDE },
            history.indexOfLast { it.type == EventType.FAILED_BREAKOUT || it.type == EventType.FAILED_BREAKDOWN }
        )
        val cycleHistory = history.drop(latestCycleReset + 1)
        if (snapshot.intrabarHigh > snapshot.upperBoundary &&
            cycleHistory.none { it.type == EventType.INTRABAR_UPPER_CROSS }) add(EventType.INTRABAR_UPPER_CROSS)
        if (snapshot.intrabarLow < snapshot.lowerBoundary &&
            cycleHistory.none { it.type == EventType.INTRABAR_LOWER_CROSS }) add(EventType.INTRABAR_LOWER_CROSS)

        val confirmed = if (!snapshot.completedCandle) null else when {
            snapshot.close > snapshot.upperBoundary -> EventType.CONFIRMED_BREAKOUT
            snapshot.close < snapshot.lowerBoundary -> EventType.CONFIRMED_BREAKDOWN
            else -> null
        }
        val distanceToUpperPct = (snapshot.upperBoundary - snapshot.close) / snapshot.upperBoundary * 100.0
        val distanceToLowerPct = (snapshot.close - snapshot.lowerBoundary) / snapshot.lowerBoundary * 100.0
        val latestApproachReset = maxOf(
            history.indexOfLast { it.type == EventType.RETURNED_INSIDE },
            history.indexOfLast { it.type == EventType.FAILED_BREAKOUT || it.type == EventType.FAILED_BREAKDOWN }
        )
        val approachCycle = history.drop(latestApproachReset + 1)
        if (snapshot.completedCandle && confirmed == null &&
            minOf(distanceToUpperPct, distanceToLowerPct) in 0.0..1.0 &&
            approachCycle.none { it.type == EventType.APPROACHING }) {
            add(EventType.APPROACHING)
        }
        val latestConfirmationIndex = history.indexOfLast { event ->
            event.type == EventType.CONFIRMED_BREAKOUT || event.type == EventType.CONFIRMED_BREAKDOWN
        }
        val latestReturnIndex = history.indexOfLast { it.type == EventType.RETURNED_INSIDE }
        val activeConfirmation = latestConfirmationIndex > latestReturnIndex

        if (confirmed != null && !activeConfirmation) {
            add(confirmed)
        } else if (snapshot.completedCandle && confirmed == null && activeConfirmation) {
            add(EventType.RETURNED_INSIDE)
            val targetHitInCycle = history.drop(latestConfirmationIndex + 1)
                .any { it.type == EventType.TARGET_ACHIEVED }
            if (!targetHitInCycle) {
                add(if (history[latestConfirmationIndex].type == EventType.CONFIRMED_BREAKOUT)
                    EventType.FAILED_BREAKOUT else EventType.FAILED_BREAKDOWN)
            }
        }

        // Target achievement is based on the traded range from the same
        // candle that confirms the move onward. Use the updated event list so
        // a breakout candle that already trades through its measured target is
        // recorded immediately rather than one polling cycle late.
        val target = snapshot.targetPrice
        if (target != null && events.none { it.type == EventType.TARGET_ACHIEVED }) {
            val latestConfirmation = events.lastOrNull {
                it.type == EventType.CONFIRMED_BREAKOUT || it.type == EventType.CONFIRMED_BREAKDOWN
            }
            val latestReturn = events.indexOfLast { it.type == EventType.RETURNED_INSIDE }
            val confirmationIndex = latestConfirmation?.let { confirmation ->
                events.indexOfLast { it === confirmation }
            } ?: -1
            val confirmedInCurrentCycle = confirmationIndex > latestReturn
            val targetHit = when {
                !confirmedInCurrentCycle -> false
                latestConfirmation?.type == EventType.CONFIRMED_BREAKOUT -> snapshot.intrabarHigh >= target
                latestConfirmation?.type == EventType.CONFIRMED_BREAKDOWN -> snapshot.intrabarLow <= target
                else -> false
            }
            if (targetHit) add(EventType.TARGET_ACHIEVED)
        }
        return events
    }

    fun expire(history: List<Event>, timestamp: Long, close: Double): List<Event> {
        if (history.isEmpty()) return history
        if (history.last().type in setOf(EventType.EXPIRED_UNRESOLVED, EventType.INVALIDATED) ||
            history.any { it.type in setOf(
                EventType.CONFIRMED_BREAKOUT, EventType.CONFIRMED_BREAKDOWN,
                EventType.FAILED_BREAKOUT, EventType.FAILED_BREAKDOWN, EventType.TARGET_ACHIEVED
            ) }) return history
        return history + history.last().copy(type = EventType.EXPIRED_UNRESOLVED, timestamp = timestamp, close = close)
    }
}
