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

    data class ConfirmationVolumeStats(
        val volume: Double = 0.0,
        val averageVolume20: Double = 0.0,
        val relativeVolume: Double = 0.0
    )

    /** Volume of the actual first completed neckline-crossing candle and the
     * average of up to 20 completed candles immediately before that event. */
    fun confirmationVolumeStats(
        candles: List<ChartPatternEngine.Candle>,
        formationEndIndex: Int,
        direction: ChartPatternEngine.Direction,
        trigger: Double,
        status: ChartPatternEngine.Status
    ): ConfirmationVolumeStats {
        if (!trigger.isFinite() || trigger <= 0.0 || formationEndIndex !in candles.indices)
            return ConfirmationVolumeStats()
        val confirmationIndex = when (status) {
            ChartPatternEngine.Status.BREAKOUT -> (formationEndIndex + 1 until candles.size)
                .firstOrNull { candles[it].close > trigger }
            ChartPatternEngine.Status.BREAKDOWN -> (formationEndIndex + 1 until candles.size)
                .firstOrNull { candles[it].close < trigger }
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
                val timestamp = runCatching {
                    java.time.OffsetDateTime.parse(timestampText).toInstant().toEpochMilli()
                }.getOrElse {
                    java.time.LocalDate.parse(timestampText.take(10))
                        .atStartOfDay(java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
                }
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

    fun detect(
        symbol: String,
        timeframe: String,
        batch: CandleBatch,
        ltp: Double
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
        return ChartPatternEngine.detect(batch.candles, timeframe=timeframe).mapNotNull { d ->
            val trigger = d.neckline?.takeIf { it.isFinite() && it > 0.0 } ?: when (d.direction) {
                ChartPatternEngine.Direction.BULLISH -> d.upperBoundary
                ChartPatternEngine.Direction.BEARISH -> d.lowerBoundary
                ChartPatternEngine.Direction.NEUTRAL -> if (kotlin.math.abs(d.upperBoundary-d.latestClose) <=
                    kotlin.math.abs(d.latestClose-d.lowerBoundary)) d.upperBoundary else d.lowerBoundary
            }
            if (!ChartPatternEngine.isDisplayEligible(d.status, d.direction, d.latestClose, trigger)) null
            else StockDetection(symbol, timeframe, d, livePrice, latestCandlePatterns)
        }
            .groupBy { listOf(it.symbol, it.timeframe, it.detection.pattern.name, it.detection.direction.name, it.detection.status.name).joinToString("|") }
            .values.map { group -> group.maxWithOrNull(
                compareBy<StockDetection> { it.detection.qualityScore }
                    .thenBy { it.detection.detectedTimestamp }
                    .thenBy { -minOf(it.detection.upperDistanceAtr, it.detection.lowerDistanceAtr) }
            )!! }
            .sortedWith(compareBy<StockDetection> {
                minOf(it.detection.upperDistanceAtr, it.detection.lowerDistanceAtr)
            }.thenByDescending { it.detection.qualityScore }
             .thenByDescending { it.detection.detectedTimestamp })
    }

    /** Independent latest-bar candlestick opportunities, even when no chart
     * formation exists. Kept separate so they cannot masquerade as chart setups. */
    internal fun applyLiveLifecycle(detection: ChartPatternEngine.Detection, livePrice: Double): ChartPatternEngine.Detection {
        if (!livePrice.isFinite() || livePrice <= 0.0 || detection.status in setOf(ChartPatternEngine.Status.INVALIDATED, ChartPatternEngine.Status.FAILED_BREAKOUT, ChartPatternEngine.Status.FAILED_BREAKDOWN)) return detection
        if (ChartPatternEngine.isRetestPattern(detection.pattern)) return detection.copy(
            status = ChartPatternEngine.Status.DETECTED,
            latestClose = livePrice,
            upperDistancePct = (detection.upperBoundary - livePrice) / livePrice * 100.0,
            lowerDistancePct = (livePrice - detection.lowerBoundary) / livePrice * 100.0,
            upperDistanceAtr = (detection.upperBoundary - livePrice) / detection.atr,
            lowerDistanceAtr = (livePrice - detection.lowerBoundary) / detection.atr
        )
        val trigger = detection.neckline?.takeIf { it.isFinite() && it > 0.0 } ?: when (detection.direction) {
            ChartPatternEngine.Direction.BULLISH -> detection.upperBoundary
            ChartPatternEngine.Direction.BEARISH -> detection.lowerBoundary
            ChartPatternEngine.Direction.NEUTRAL -> return detection
        }
        if (trigger <= 0.0) return detection
        val distancePct = (livePrice - trigger) / trigger * 100.0
        val status = when (detection.direction) {
            ChartPatternEngine.Direction.BULLISH -> when {
                distancePct >= 0.0 && distancePct <= ChartPatternEngine.MAX_READY_DISTANCE_PCT -> ChartPatternEngine.Status.BREAKOUT
                distancePct < 0.0 && distancePct >= -ChartPatternEngine.MAX_READY_DISTANCE_PCT -> ChartPatternEngine.Status.READY_TO_BREAK_OUT
                else -> ChartPatternEngine.Status.DETECTED
            }
            ChartPatternEngine.Direction.BEARISH -> when {
                distancePct <= 0.0 && distancePct >= -ChartPatternEngine.MAX_READY_DISTANCE_PCT -> ChartPatternEngine.Status.BREAKDOWN
                distancePct > 0.0 && distancePct <= ChartPatternEngine.MAX_READY_DISTANCE_PCT -> ChartPatternEngine.Status.READY_TO_BREAK_DOWN
                else -> ChartPatternEngine.Status.DETECTED
            }
            ChartPatternEngine.Direction.NEUTRAL -> detection.status
        }
        return detection.copy(
            status = status,
            latestClose = livePrice,
            upperDistancePct = (detection.upperBoundary - livePrice) / livePrice * 100.0,
            lowerDistancePct = (livePrice - detection.lowerBoundary) / livePrice * 100.0,
            upperDistanceAtr = (detection.upperBoundary - livePrice) / detection.atr,
            lowerDistanceAtr = (livePrice - detection.lowerBoundary) / detection.atr,
            proximityLabel = when (status) {
                ChartPatternEngine.Status.BREAKOUT -> "Live breakout"
                ChartPatternEngine.Status.BREAKDOWN -> "Live breakdown"
                ChartPatternEngine.Status.READY_TO_BREAK_OUT -> "Within 1% of breakout"
                ChartPatternEngine.Status.READY_TO_BREAK_DOWN -> "Within 1% of breakdown"
                else -> detection.proximityLabel
            }
        )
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
            .distinctBy { it.optString(0) }
            .sortedBy { it.optString(0) }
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
                val timestamp = runCatching {
                    java.time.OffsetDateTime.parse(row.optString(0)).toInstant().toEpochMilli()
                }.getOrElse {
                    java.time.LocalDate.parse(row.optString(0).take(10))
                        .atStartOfDay(java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
                }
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
     * Merge the current quote into the one active market-period candle.
     * Completed history is immutable. If Upstox has not supplied the developing
     * bar yet, the first observed live trade seeds its open/high/low/close;
     * it is never fabricated from the previous period's close.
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
        val source = developing ?: completed
        val existing = source.candles.lastOrNull()?.takeIf { candle ->
            candle.timestamp == activeTimestamp
        }
        val active = if (existing != null) {
            existing.copy(
                high = maxOf(existing.high, ltp),
                low = minOf(existing.low, ltp),
                close = ltp
            )
        } else {
            // No OHLC row for this period yet: seed it with the first observed
            // quote. The real opening price is retained whenever Upstox provides
            // the developing OHLC row.
            ChartPatternEngine.Candle(
                timestamp = activeTimestamp,
                open = ltp,
                high = ltp,
                low = ltp,
                close = ltp,
                volume = 0.0
            )
        }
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
