package com.akshay.nseema

import org.json.JSONArray

/**
 * Converts completed Upstox candles into the analytical detector's canonical
 * model. Upstox v3 candle order: timestamp, open, high, low, close, volume, OI.
 */
internal object PatternScanAdapter {
    data class StockDetection(
        val symbol: String,
        val timeframe: String,
        val detection: ChartPatternEngine.Detection,
        val ltp: Double,
        val latestCandlestickPatterns: List<CandlestickPatternEngine.Detection>
    )

    data class CandleBatch(
        val candles: List<ChartPatternEngine.Candle>,
        val rejectedRows: Int,
        val duplicateRows: Int
    )

    private fun canonicalTimestampMillis(timestampText: String): Long? = runCatching {
        java.time.OffsetDateTime.parse(timestampText).toInstant().toEpochMilli()
    }.getOrElse {
        runCatching {
            java.time.LocalDate.parse(timestampText.take(10))
                .atStartOfDay(java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        }.getOrNull()
    }

    data class ConfirmationVolumeStats(
        val volume: Double = 0.0,
        val averageVolume20: Double = 0.0,
        val relativeVolume: Double = 0.0
    )

    /** Volume of the actual first completed neckline-crossing candle and the
     * average of up to 20 completed candles immediately before that event. */
    fun confirmationVolumeStats(
        candles: List<ChartPatternEngine.Candle>,
        detection: ChartPatternEngine.Detection
    ): ConfirmationVolumeStats {
        val formationEndIndex = detection.endIndex
        if (formationEndIndex !in candles.indices) return ConfirmationVolumeStats()
        fun boundaryAt(index: Int): Double = when (detection.direction) {
            ChartPatternEngine.Direction.BULLISH ->
                detection.upperBoundary + detection.upperSlope * (index - formationEndIndex)
            ChartPatternEngine.Direction.BEARISH ->
                detection.lowerBoundary + detection.lowerSlope * (index - formationEndIndex)
            ChartPatternEngine.Direction.NEUTRAL -> when (detection.status) {
                ChartPatternEngine.Status.BREAKOUT ->
                    detection.upperBoundary + detection.upperSlope * (index - formationEndIndex)
                ChartPatternEngine.Status.BREAKDOWN ->
                    detection.lowerBoundary + detection.lowerSlope * (index - formationEndIndex)
                else -> detection.neckline ?: if (detection.upperDistanceAtr <= detection.lowerDistanceAtr)
                    detection.upperBoundary else detection.lowerBoundary
            }
        }
        val confirmationIndex = when (detection.status) {
            ChartPatternEngine.Status.BREAKOUT -> (formationEndIndex + 1 until candles.size)
                .firstOrNull { i -> boundaryAt(i) > 0.0 && candles[i].close > boundaryAt(i) }
            ChartPatternEngine.Status.BREAKDOWN -> (formationEndIndex + 1 until candles.size)
                .firstOrNull { i -> boundaryAt(i) > 0.0 && candles[i].close < boundaryAt(i) }
            else -> null
        } ?: return ConfirmationVolumeStats()
        val volume = candles[confirmationIndex].volume.takeIf { it.isFinite() && it > 0.0 }
            ?: return ConfirmationVolumeStats()
        val prior = candles.subList((confirmationIndex - 20).coerceAtLeast(0), confirmationIndex)
            .map { it.volume }.filter { it.isFinite() && it > 0.0 }
        val average = prior.average().takeIf { prior.isNotEmpty() && it.isFinite() && it > 0.0 }
            ?: return ConfirmationVolumeStats(volume = volume)
        return ConfirmationVolumeStats(volume, average, volume / average)
    }


    fun parseCompletedRows(rows: List<JSONArray>, nowMillis: Long): CandleBatch {
        val parsed = mutableListOf<ChartPatternEngine.Candle>()
        var rejected = 0
        rows.forEach { row ->
            try {
                val timestampText = row.optString(0)
                val timestamp = canonicalTimestampMillis(timestampText)
                    ?: throw IllegalArgumentException("Invalid candle timestamp")
                val candle = ChartPatternEngine.Candle(
                    timestamp = timestamp,
                    open = row.optDouble(1, Double.NaN),
                    high = row.optDouble(2, Double.NaN),
                    low = row.optDouble(3, Double.NaN),
                    close = row.optDouble(4, Double.NaN),
                    volume = row.optDouble(5, 0.0)
                )
                if (candle.isValid() && timestamp < nowMillis) parsed += candle else rejected++
            } catch (_: Exception) {
                rejected++
            }
        }
        val sorted = parsed.sortedBy { it.timestamp }
        val unique = sorted.distinctBy { it.timestamp }
        return CandleBatch(unique, rejected, sorted.size - unique.size)
    }

    internal fun shouldIncludeDetection(
        detection: ChartPatternEngine.Detection,
        includeAwayFromTrigger: Boolean
    ): Boolean {
        if (includeAwayFromTrigger) return true
        val trigger = detection.neckline?.takeIf { it.isFinite() && it > 0.0 } ?: when (detection.direction) {
            ChartPatternEngine.Direction.BULLISH -> detection.upperBoundary
            ChartPatternEngine.Direction.BEARISH -> detection.lowerBoundary
            ChartPatternEngine.Direction.NEUTRAL -> if (kotlin.math.abs(detection.upperBoundary-detection.latestClose) <=
                kotlin.math.abs(detection.latestClose-detection.lowerBoundary)) detection.upperBoundary else detection.lowerBoundary
        }
        return ChartPatternEngine.isDisplayEligible(
            detection.status, detection.direction, detection.latestClose, trigger, detection.pattern
        )
    }

    fun detect(
        symbol: String,
        timeframe: String,
        batch: CandleBatch,
        ltp: Double,
        includeAwayFromTrigger: Boolean = false
    ): List<StockDetection> {
        if (batch.candles.size < ChartPatternEngine.MIN_HISTORY_BARS) return emptyList()
        val candlePatterns = CandlestickPatternEngine.detect(
            batch.candles.map {
                CandlestickPatternEngine.Candle(it.timestamp, it.open, it.high, it.low, it.close, it.volume)
            }
        )
        val latestCandlePatterns = candlePatterns.filter { it.endIndex == batch.candles.lastIndex }
        // Pattern lifecycle and scanner eligibility are based exclusively on the
        // latest completed OHLC candle. LTP is carried separately for display and
        // intrabar context; it must never promote a setup into BREAKOUT/BREAKDOWN.
        val livePrice = ltp.takeIf { it.isFinite() && it > 0.0 } ?: batch.candles.last().close
        return ChartPatternEngine.detect(
            batch.candles, timeframe=timeframe, includeAwayFromTrigger=includeAwayFromTrigger
        ).mapNotNull { d ->
            if (!shouldIncludeDetection(d, includeAwayFromTrigger)) null
            else StockDetection(symbol, timeframe, d, livePrice, latestCandlePatterns)
        }
            .groupBy { listOf(it.symbol, it.timeframe, it.detection.pattern.name, it.detection.direction.name, it.detection.status.name).joinToString("|") }
            .values.map { group -> group.maxWithOrNull(
                compareBy<StockDetection> { it.detection.qualityScore }
                    .thenBy { it.detection.detectedTimestamp }
                    .thenBy { -minOf(it.detection.upperDistanceAtr, it.detection.lowerDistanceAtr) }
            )!! }
            .sortedWith(compareByDescending<StockDetection> { it.detection.detectedTimestamp }
                .thenByDescending { it.detection.qualityScore })
    }

    /** Independent latest-bar candlestick opportunities, even when no chart
     * formation exists. Kept separate so they cannot masquerade as chart setups. */
    internal fun applyLiveLifecycle(detection: ChartPatternEngine.Detection, livePrice: Double): ChartPatternEngine.Detection {
        if (!livePrice.isFinite() || livePrice <= 0.0 ||
            detection.status in setOf(
                ChartPatternEngine.Status.BREAKOUT,
                ChartPatternEngine.Status.BREAKDOWN,
                ChartPatternEngine.Status.FAILED_BREAKOUT,
                ChartPatternEngine.Status.FAILED_BREAKDOWN,
                ChartPatternEngine.Status.INVALIDATED
            )) return detection
        val status = if (detection.status == ChartPatternEngine.Status.BREAKOUT ||
            detection.status == ChartPatternEngine.Status.BREAKDOWN) {
            val bullish = detection.status == ChartPatternEngine.Status.BREAKOUT
            val boundary = if (bullish) detection.upperBoundary + detection.upperSlope *
                ((detection.endIndex + 1) - detection.endIndex)
                else detection.lowerBoundary + detection.lowerSlope *
                ((detection.endIndex + 1) - detection.endIndex)
            if (bullish && livePrice <= boundary) ChartPatternEngine.Status.FAILED_BREAKOUT
            else if (!bullish && livePrice >= boundary) ChartPatternEngine.Status.FAILED_BREAKDOWN
            else detection.status
        } else ChartPatternEngine.liveStatus(detection, livePrice)
        return detection.copy(
            status = status,
            latestClose = livePrice,
            upperDistancePct = kotlin.math.abs(detection.upperBoundary - livePrice) / livePrice * 100.0,
            lowerDistancePct = kotlin.math.abs(livePrice - detection.lowerBoundary) / livePrice * 100.0,
            upperDistanceAtr = kotlin.math.abs(detection.upperBoundary - livePrice) / detection.atr,
            lowerDistanceAtr = kotlin.math.abs(livePrice - detection.lowerBoundary) / detection.atr,
            proximityLabel = when (status) {
                ChartPatternEngine.Status.READY_TO_BREAK_OUT -> "Intrabar test of breakout level"
                ChartPatternEngine.Status.READY_TO_BREAK_DOWN -> "Intrabar test of breakdown level"
                else -> detection.proximityLabel
            }
        )
    }

    // Compatibility overload retained for existing callers and regression tests.
    fun confirmationVolumeStats(
        candles: List<ChartPatternEngine.Candle>,
        formationEndIndex: Int,
        direction: ChartPatternEngine.Direction,
        boundary: Double,
        status: ChartPatternEngine.Status
    ): ConfirmationVolumeStats {
        if (formationEndIndex !in candles.indices) return ConfirmationVolumeStats()
        val last = candles.last()
        val detection = ChartPatternEngine.Detection(
            pattern = ChartPatternEngine.PatternType.RECTANGLE, direction = direction, status = status,
            startIndex = 0, endIndex = formationEndIndex,
            startTimestamp = candles.first().timestamp, detectedTimestamp = last.timestamp,
            upperBoundary = if (direction == ChartPatternEngine.Direction.BULLISH) boundary else boundary + 1.0,
            lowerBoundary = if (direction == ChartPatternEngine.Direction.BEARISH) boundary else boundary - 1.0,
            neckline = boundary, latestClose = last.close, atr = 1.0,
            upperDistancePct = 0.0, lowerDistancePct = 0.0, upperDistanceAtr = 0.0,
            lowerDistanceAtr = 0.0, proximityLabel = "", volumeRatio = null, swingPoints = emptyList()
        )
        return confirmationVolumeStats(candles, detection)
    }

    fun detectCandlestick(batch: CandleBatch): List<CandlestickPatternEngine.Detection> {
        if (batch.candles.size < 2) return emptyList()
        val candles = batch.candles.map {
            CandlestickPatternEngine.Candle(it.timestamp, it.open, it.high, it.low, it.close, it.volume)
        }
        return CandlestickPatternEngine.detect(candles).filter { it.endIndex == candles.lastIndex }
    }


    /**
     * Combines the historical endpoint with the current-session intraday
     * endpoint. Upstox historical data may not yet contain today's closed bars;
     * the intraday feed is therefore a source for completed rows as well as the
     * one unfinished row. Timestamp de-duplication makes the merge idempotent.
     */
    fun splitCompletedAndDevelopingRows(
        historicalRows: List<JSONArray>,
        currentSessionRows: List<JSONArray>,
        timeframe: String,
        now: java.time.OffsetDateTime
    ): Pair<List<JSONArray>, List<JSONArray>> {
        // Prefer the current-session feed on duplicate timestamps: it is
        // the fresher OHLC representation of today's candle.
        val merged = (currentSessionRows + historicalRows)
            .withIndex()
            .distinctBy { (_, row) ->
                canonicalTimestampMillis(row.optString(0)) ?: "invalid:${row.optString(0)}"
            }
            .sortedWith(compareBy<IndexedValue<JSONArray>> {
                canonicalTimestampMillis(it.value.optString(0)) ?: Long.MAX_VALUE
            }.thenBy { it.index })
            .map { it.value }
        val completed = merged.filter {
            PatternTimeframeRules.isCompletedRow(it.optString(0), timeframe, now)
        }
        val developing = merged.filterNot {
            PatternTimeframeRules.isCompletedRow(it.optString(0), timeframe, now)
        }
        return completed to developing
    }

    /**
     * Builds a separate provisional series by appending the still-open candle
     * returned by the same Upstox timeframe endpoint. Completed history is
     * retained unchanged; this series must never be used by backtests.
     */
    fun parseDevelopingRows(
        completed: CandleBatch,
        rows: List<JSONArray>,
        timeframe: String,
        now: java.time.OffsetDateTime
    ): CandleBatch? {
        val openRows = rows.filterNot { PatternTimeframeRules.isCompletedRow(it.optString(0), timeframe, now) }
        val candidate = openRows.mapNotNull { row ->
            runCatching {
                val timestamp = canonicalTimestampMillis(row.optString(0))
                    ?: throw IllegalArgumentException("Invalid developing candle timestamp")
                ChartPatternEngine.Candle(
                    timestamp, row.optDouble(1, Double.NaN), row.optDouble(2, Double.NaN),
                    row.optDouble(3, Double.NaN), row.optDouble(4, Double.NaN),
                    row.optDouble(5, 0.0)
                ).takeIf { it.isValid() }
            }.getOrNull()
        }.maxByOrNull { it.timestamp } ?: return null

        // Only the current unfinished period is eligible. Prevent stale open
        // rows from being mistaken for a live candle after a market/session gap.
        val localNow = now.atZoneSameInstant(java.time.ZoneId.of("Asia/Kolkata"))
        val candidateDate = java.time.Instant.ofEpochMilli(candidate.timestamp)
            .atZone(java.time.ZoneId.of("Asia/Kolkata")).toLocalDate()
        val currentDate = localNow.toLocalDate()
        val samePeriod = when (timeframe) {
            "Weekly" -> candidateDate.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)) ==
                currentDate.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
            "Monthly" -> candidateDate.withDayOfMonth(1) == currentDate.withDayOfMonth(1)
            else -> candidateDate == currentDate
        }
        if (!samePeriod || completed.candles.lastOrNull()?.timestamp == candidate.timestamp) return null
        val candles = (completed.candles.filterNot { it.timestamp == candidate.timestamp } + candidate).sortedBy { it.timestamp }
        return CandleBatch(candles, completed.rejectedRows, completed.duplicateRows)
    }

    fun detectDeveloping(
        symbol: String,
        timeframe: String,
        completed: CandleBatch,
        rows: List<JSONArray>,
        now: java.time.OffsetDateTime,
        ltp: Double
    ): List<StockDetection> {
        val provisional = parseDevelopingRows(completed, rows, timeframe, now) ?: return emptyList()
        if (provisional.candles.size < ChartPatternEngine.MIN_HISTORY_BARS) return emptyList()
        return detect(symbol, timeframe, provisional, ltp)
    }

    /**
     * Merge the current quote only into an exchange-supplied developing candle.
     * Completed history is immutable. If no exchange OHLC row exists for the
     * active period, do not fabricate a candle from a single last-traded price.
     */
    fun applyLivePrice(
        completed: CandleBatch,
        developing: CandleBatch?,
        timeframe: String,
        now: java.time.OffsetDateTime,
        ltp: Double?
    ): CandleBatch? {
        if (ltp == null || !ltp.isFinite() || ltp <= 0.0) return developing
        val activeTimestamp = PatternTimeframeRules.activeCandleStartMillis(timeframe, now)
            ?: return developing
        val source = developing ?: return null
        val existing = source.candles.lastOrNull()?.takeIf { candle ->
            candle.timestamp == activeTimestamp
        } ?: return source
        val active = existing.copy(
            high = maxOf(existing.high, ltp),
            low = minOf(existing.low, ltp),
            close = ltp
        )
        val merged = (source.candles.filterNot { it.timestamp == activeTimestamp } + active)
            .sortedBy { it.timestamp }
        return CandleBatch(merged, source.rejectedRows, source.duplicateRows)
    }

    /** Only these four lifecycle states contribute to the Patterns total. */
    internal fun isCountedSetupStatus(status: String): Boolean =
        status.equals("Ready to Break Out", true) ||
            status.equals("Breakout", true) ||
            status.equals("Ready to Break Down", true) ||
            status.equals("Breakdown", true)

    internal fun countedSetupCount(statuses: List<String>): Int =
        statuses.count(::isCountedSetupStatus)

    fun statusLabel(status: ChartPatternEngine.Status): String = when (status) {
        ChartPatternEngine.Status.DETECTED -> "Detected"
        ChartPatternEngine.Status.READY_TO_BREAK_OUT -> "Ready to Break Out"
        ChartPatternEngine.Status.BREAKOUT -> "Breakout"
        ChartPatternEngine.Status.READY_TO_BREAK_DOWN -> "Ready to Break Down"
        ChartPatternEngine.Status.BREAKDOWN -> "Breakdown"
        ChartPatternEngine.Status.FAILED_BREAKOUT -> "Failed breakout"
        ChartPatternEngine.Status.FAILED_BREAKDOWN -> "Failed breakdown"
        ChartPatternEngine.Status.INVALIDATED -> "Invalidated"
    }
}
