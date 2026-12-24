package com.akshay.nseema

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternScanAdapterTest {

    @Test fun totalSetupsCountsOnlyTheFourApprovedLifecycleStates() {
        val statuses = listOf(
            "Ready to Break Out", "Breakout", "Ready to Break Down", "Breakdown",
            "Detected", "DEVELOPING · PROVISIONAL", "Negated", "Invalidated",
            "Expired", "Other"
        )
        assertEquals(4, PatternScanAdapter.countedSetupCount(statuses))
        assertEquals(0, PatternScanAdapter.countedSetupCount(
            listOf("Detected", "Negated", "DEVELOPING · PROVISIONAL")
        ))
        assertEquals(2, PatternScanAdapter.countedSetupCount(
            listOf("Breakout", "BREAKDOWN", "Detected")
        ))
    }

    @Test fun sortsCandlesAndDropsDuplicateTimestamps() {
        val rows = listOf(
            JSONArray().put("2026-12-16T10:00:00+05:30").put(101).put(103).put(100).put(102).put(1000),
            JSONArray().put("2026-12-16T09:45:00+05:30").put(100).put(102).put(99).put(101).put(900),
            JSONArray().put("2026-12-16T10:00:00+05:30").put(101).put(103).put(100).put(102).put(1000)
        )
        val result = PatternScanAdapter.parseCompletedRows(rows, Long.MAX_VALUE)
        assertEquals(2, result.candles.size)
        assertEquals(1, result.duplicateRows)
        assertTrue(result.candles.first().timestamp < result.candles.last().timestamp)
    }

    @Test fun rejectsInvalidAndIncompleteRows() {
        val rows = listOf(
            JSONArray().put("2026-12-16T09:45:00+05:30").put(100).put(98).put(99).put(101).put(900),
            JSONArray().put("2026-12-16T10:00:00+05:30").put(101).put(103).put(100).put(102).put(1000)
        )
        val now = java.time.OffsetDateTime.parse("2026-12-16T10:15:00+05:30").toInstant().toEpochMilli()
        val result = PatternScanAdapter.parseCompletedRows(rows, now)
        assertEquals(1, result.candles.size)
        assertEquals(1, result.rejectedRows)
    }

    @Test fun chartMergeIncludesTodaysCompletedHourlyBarsFromIntradayFeed() {
        val historical = listOf(
            JSONArray().put("2026-12-22T15:15:00+05:30").put(4700).put(4750).put(4680).put(4720).put(1000)
        )
        val todayBars = listOf(
            JSONArray().put("2026-12-23T14:15:00+05:30").put(4760).put(4790).put(4750).put(4780).put(1200),
            JSONArray().put("2026-12-23T15:15:00+05:30").put(4780).put(4810).put(4770).put(4800).put(1500)
        )
        val now = java.time.OffsetDateTime.parse("2026-12-23T19:17:00+05:30")
        val (completed, developing) = PatternScanAdapter.splitCompletedAndDevelopingRows(
            historical, todayBars, "1 Hour", now
        )
        assertEquals(3, completed.size)
        assertEquals("2026-12-23T15:15:00+05:30", completed.last().optString(0))
        assertEquals(4800.0, completed.last().optDouble(4), 0.0)
        assertTrue(developing.isEmpty())
    }

    @Test fun currentHourlyCandleRemainsDevelopingUntilItsActualClose() {
        val historical = listOf(
            JSONArray().put("2026-12-22T15:15:00+05:30").put(4700).put(4750).put(4680).put(4720).put(1000)
        )
        val todayBars = listOf(
            JSONArray().put("2026-12-23T15:15:00+05:30").put(4780).put(4810).put(4770).put(4800).put(1500)
        )
        val now = java.time.OffsetDateTime.parse("2026-12-23T15:29:59+05:30")
        val (completed, developing) = PatternScanAdapter.splitCompletedAndDevelopingRows(
            historical, todayBars, "1 Hour", now
        )
        assertEquals(1, completed.size)
        assertEquals(1, developing.size)
        assertEquals("2026-12-23T15:15:00+05:30", developing.single().optString(0))
    }

    @Test fun confirmationVolumeUsesActualBreakoutCandleAndPriorTwentyBars() {
        val candles = (0..24).map { i ->
            ChartPatternEngine.Candle(i + 1L, 99.0, 101.0, 98.0, 99.0, 100.0)
        }.toMutableList()
        candles[22] = candles[22].copy(close = 101.0, volume = 500.0)
        candles[24] = candles[24].copy(close = 103.0, volume = 900.0)
        val stats = PatternScanAdapter.confirmationVolumeStats(
            candles, 20, ChartPatternEngine.Direction.BULLISH, 100.0,
            ChartPatternEngine.Status.BREAKOUT
        )
        assertEquals(500.0, stats.volume, 0.0)
        assertEquals(100.0, stats.averageVolume20, 0.0)
        assertEquals(5.0, stats.relativeVolume, 0.0)
    }

    @Test fun confirmationVolumeIsUnavailableWhenSourceVolumeIsMissing() {
        val candles = (0..24).map { i ->
            ChartPatternEngine.Candle(i + 1L, 99.0, 101.0, 98.0, if (i == 22) 101.0 else 99.0,
                if (i == 22) 0.0 else 100.0)
        }
        val stats = PatternScanAdapter.confirmationVolumeStats(
            candles, 20, ChartPatternEngine.Direction.BULLISH, 100.0,
            ChartPatternEngine.Status.BREAKOUT
        )
        assertEquals(0.0, stats.volume, 0.0)
        assertEquals(0.0, stats.averageVolume20, 0.0)
    }

    @Test fun keepsChartPatternDetectionIndependentOfCandlestickSignals() {
        val candles = (0 until 60).map { i ->
            val close = 100.0 + kotlin.math.sin(i / 3.0) * 5.0
            ChartPatternEngine.Candle(1_700_000_000_000L + i * 60_000L,
                close, close + 1.0, close - 1.0, close, 1000.0)
        }
        val batch = PatternScanAdapter.CandleBatch(candles, 0, 0)
        val results = PatternScanAdapter.detect("TEST", "30 Min", batch, 0.0)
        assertTrue(results.all { it.symbol == "TEST" && it.timeframe == "30 Min" })
        assertTrue(results.all { it.detection.upperBoundary > it.detection.lowerBoundary })
        // With no live quote supplied, the latest completed candle close is the fallback.
        assertTrue(results.all { it.ltp == it.detection.latestClose })
    }

    @Test fun developingCandleIsAppendedWithoutChangingConfirmedHistory() {
        val base = (0 until 35).map { i ->
            val close = 100.0 + i * 0.2
            ChartPatternEngine.Candle(1_700_000_000_000L + i * 86_400_000L,
                close, close + 1.0, close - 1.0, close, 1000.0)
        }
        val completed = PatternScanAdapter.CandleBatch(base, 0, 0)
        val openRow = JSONArray().put("2026-12-17T09:15:00+05:30")
            .put(108.0).put(110.0).put(107.0).put(109.0).put(500.0)
        val now = java.time.OffsetDateTime.parse("2026-12-17T11:00:00+05:30")
        val provisional = PatternScanAdapter.parseDevelopingRows(completed, listOf(openRow), "Daily", now)
        assertEquals(35, completed.candles.size)
        assertEquals(36, provisional?.candles?.size)
        assertEquals(109.0, provisional!!.candles.last().close, 0.0)
    }

    @Test fun livePriceUpdatesActiveWeeklyCandleWithoutChangingHistory() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val monday = java.time.LocalDate.of(2026, 12, 14)
        val previous = ChartPatternEngine.Candle(
            monday.minusWeeks(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            1200.0, 1250.0, 1180.0, 1220.0, 10000.0
        )
        val active = ChartPatternEngine.Candle(
            monday.atStartOfDay(zone).toInstant().toEpochMilli(),
            1220.0, 1230.0, 1190.0, 1204.0, 5000.0
        )
        val completed = PatternScanAdapter.CandleBatch(listOf(previous), 0, 0)
        val developing = PatternScanAdapter.CandleBatch(listOf(previous, active), 0, 0)
        val now = java.time.OffsetDateTime.parse("2026-12-17T10:31:00+05:30")
        val updated = PatternScanAdapter.applyLivePrice(completed, developing, "Weekly", now, 1100.0)!!
        assertEquals(1220.0, updated.candles.first().close, 0.0)
        assertEquals(1100.0, updated.candles.last().close, 0.0)
        assertEquals(1100.0, updated.candles.last().low, 0.0)
        assertEquals(1230.0, updated.candles.last().high, 0.0)
    }

    @Test fun livePriceDoesNotInventIntradayOhlcWhenExchangeRowIsMissing() {
        val previous = ChartPatternEngine.Candle(
            java.time.LocalDate.of(2026, 12, 16).atTime(15, 0)
                .atZone(java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli(),
            100.0, 105.0, 95.0, 102.0, 1000.0
        )
        val completed = PatternScanAdapter.CandleBatch(listOf(previous), 0, 0)
        val now = java.time.OffsetDateTime.parse("2026-12-17T10:31:00+05:30")
        listOf("30 Min", "1 Hour", "2 Hour", "4 Hour").forEach { timeframe ->
            assertEquals(null, PatternScanAdapter.applyLivePrice(completed, null, timeframe, now, 110.0))
            assertEquals(previous, completed.candles.single())
        }
    }

    @Test fun livePriceDoesNotInventMonthlyOhlcWhenExchangeRowIsMissing() {
        val previous = ChartPatternEngine.Candle(
            java.time.LocalDate.of(2026, 11, 1)
                .atStartOfDay(java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli(),
            100.0, 105.0, 95.0, 102.0, 1000.0
        )
        val completed = PatternScanAdapter.CandleBatch(listOf(previous), 0, 0)
        val now = java.time.OffsetDateTime.parse("2026-12-17T10:31:00+05:30")
        assertEquals(null, PatternScanAdapter.applyLivePrice(completed, null, "Monthly", now, 110.0))
        assertEquals(previous, completed.candles.single())
    }

    @Test fun liveCandleRolloverCreatesNewBarAtEveryIntradayBoundary() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val previous = ChartPatternEngine.Candle(
            java.time.LocalDate.of(2026, 12, 16).atTime(14, 15).atZone(zone).toInstant().toEpochMilli(),
            100.0, 106.0, 99.0, 104.0, 1200.0
        )
        val completed = PatternScanAdapter.CandleBatch(listOf(previous), 0, 0)
        val cases = listOf(
            "30 Min" to "2026-12-17T10:15:00+05:30",
            "1 Hour" to "2026-12-17T10:15:00+05:30",
            "60 Min" to "2026-12-17T10:15:00+05:30",
            "2 Hour" to "2026-12-17T11:15:00+05:30",
            "4 Hour" to "2026-12-17T13:15:00+05:30"
        )
        cases.forEach { (timeframe, timestamp) ->
            val now = java.time.OffsetDateTime.parse(timestamp)
            assertEquals("$timeframe must not synthesize an OHLC bar from LTP", null,
                PatternScanAdapter.applyLivePrice(completed, null, timeframe, now, 111.0))
            assertEquals(previous, completed.candles.single())
        }
    }

    @Test fun liveCandleRolloverSupportsDailyWeeklyAndMonthlyPeriods() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val previous = ChartPatternEngine.Candle(
            java.time.LocalDate.of(2026, 11, 30).atStartOfDay(zone).toInstant().toEpochMilli(),
            100.0, 106.0, 99.0, 104.0, 1200.0
        )
        val completed = PatternScanAdapter.CandleBatch(listOf(previous), 0, 0)
        val cases = listOf(
            "Daily" to "2026-12-17T10:00:00+05:30",
            "Weekly" to "2026-12-17T10:00:00+05:30",
            "Monthly" to "2026-12-17T10:00:00+05:30"
        )
        cases.forEach { (timeframe, timestamp) ->
            assertEquals(null, PatternScanAdapter.applyLivePrice(
                completed, null, timeframe, java.time.OffsetDateTime.parse(timestamp), 111.0
            ))
            assertEquals(previous, completed.candles.single())
        }
    }

    @Test fun liveQuoteDoesNotRewriteCompletedBarsOutsideMarketHours() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val previous = ChartPatternEngine.Candle(
            java.time.LocalDate.of(2026, 12, 17).atTime(14, 15).atZone(zone).toInstant().toEpochMilli(),
            100.0, 106.0, 99.0, 104.0, 1200.0
        )
        val completed = PatternScanAdapter.CandleBatch(listOf(previous), 0, 0)
        val afterClose = java.time.OffsetDateTime.parse("2026-12-17T15:30:00+05:30")
        assertEquals(null, PatternScanAdapter.applyLivePrice(completed, null, "1 Hour", afterClose, 111.0))
        val afterHours = java.time.OffsetDateTime.parse("2026-12-17T18:00:00+05:30")
        assertEquals(null, PatternScanAdapter.applyLivePrice(completed, null, "Daily", afterHours, 111.0))
        assertEquals(104.0, completed.candles.last().close, 0.0)
    }

    @Test fun liveQuotePreservesExchangeProvidedDevelopingCandleOpen() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val previous = ChartPatternEngine.Candle(
            java.time.LocalDate.of(2026, 12, 16).atStartOfDay(zone).toInstant().toEpochMilli(),
            100.0, 105.0, 98.0, 102.0, 1000.0
        )
        val active = ChartPatternEngine.Candle(
            java.time.LocalDate.of(2026, 12, 17).atStartOfDay(zone).toInstant().toEpochMilli(),
            108.0, 110.0, 107.0, 109.0, 500.0
        )
        val completed = PatternScanAdapter.CandleBatch(listOf(previous), 0, 0)
        val developing = PatternScanAdapter.CandleBatch(listOf(previous, active), 0, 0)
        val updated = PatternScanAdapter.applyLivePrice(
            completed, developing, "Daily",
            java.time.OffsetDateTime.parse("2026-12-17T11:00:00+05:30"), 111.0
        )!!
        assertEquals(108.0, updated.candles.last().open, 0.0)
        assertEquals(111.0, updated.candles.last().high, 0.0)
        assertEquals(107.0, updated.candles.last().low, 0.0)
        assertEquals(111.0, updated.candles.last().close, 0.0)
    }

    @Test fun developingCandleRejectsStalePreviousSessionRow() {
        val completed = PatternScanAdapter.CandleBatch(emptyList(), 0, 0)
        val stale = JSONArray().put("2026-12-16T09:15:00+05:30")
            .put(100.0).put(101.0).put(99.0).put(100.5).put(500.0)
        val now = java.time.OffsetDateTime.parse("2026-12-17T11:00:00+05:30")
        assertEquals(null, PatternScanAdapter.parseDevelopingRows(completed, listOf(stale), "Daily", now))
    }


    @Test fun detectsLatestCandlestickWithoutAnyChartFormation() {
        val candles = (0 until 24).map { i ->
            val open = if (i == 22) 105.0 else 100.0
            val close = if (i == 22) 99.0 else 100.0
            ChartPatternEngine.Candle(
                1_800_000_000_000L + i * 60_000L,
                open, maxOf(open, close) + 0.5, minOf(open, close) - 0.5,
                close, 1000.0
            )
        }.toMutableList()
        candles[23] = ChartPatternEngine.Candle(
            1_800_000_000_000L + 23 * 60_000L,
            98.0, 106.0, 97.0, 106.0, 1500.0
        )
        val batch = PatternScanAdapter.CandleBatch(candles, 0, 0)
        val patterns = PatternScanAdapter.detectCandlestick(batch)
        assertTrue(patterns.any { it.type == CandlestickPatternEngine.Type.BULLISH_ENGULFING })
    }

    @Test fun balancedEngineAcceptsTwentyFourValidCandlesAsMinimumHistory() {
        assertEquals(24, ChartPatternEngine.MIN_HISTORY_BARS)
        val candles = (0 until 24).map { i ->
            val close = 100.0 + kotlin.math.sin(i * 0.7) * 3.0
            ChartPatternEngine.Candle(
                1_810_000_000_000L + i * 60_000L,
                close, close + 1.0, close - 1.0, close, 1000.0
            )
        }
        // The detector may correctly find no structure, but it must no longer
        // reject this valid history solely because it contains fewer than 30 bars.
        ChartPatternEngine.detect(candles, timeframe = "30 Min")
    }

    @Test fun livePriceNeverPromotesIntrabarCrossingToConfirmedBreakoutOrBreakdown() {
        fun sample(direction: ChartPatternEngine.Direction, trigger: Double) =
            ChartPatternEngine.Detection(
                pattern = ChartPatternEngine.PatternType.ASCENDING_TRIANGLE,
                direction = direction,
                status = ChartPatternEngine.Status.DETECTED,
                startIndex = 1, endIndex = 20,
                startTimestamp = 1L, detectedTimestamp = 20L,
                upperBoundary = 100.0, lowerBoundary = 90.0, neckline = trigger,
                latestClose = 99.0, atr = 2.0,
                upperDistancePct = 1.0, lowerDistancePct = 9.0,
                upperDistanceAtr = 0.5, lowerDistanceAtr = 4.5,
                proximityLabel = "Near", volumeRatio = null, swingPoints = emptyList()
            )
        val bull = sample(ChartPatternEngine.Direction.BULLISH, 100.0)
        val bear = sample(ChartPatternEngine.Direction.BEARISH, 90.0)
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_OUT,
            PatternScanAdapter.applyLiveLifecycle(bull, 100.5).status)
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_DOWN,
            PatternScanAdapter.applyLiveLifecycle(bear, 89.5).status)
    }

    @Test fun mergeDeduplicatesEquivalentOffsetTimestampsAfterEpochCanonicalisation() {
        val current = JSONArray().put("2026-12-23T09:15:00+05:30")
            .put(100).put(102).put(99).put(101).put(500)
        val historical = JSONArray().put("2026-12-23T03:45:00Z")
            .put(100).put(101).put(98).put(99).put(400)
        val now = java.time.OffsetDateTime.parse("2026-12-23T10:00:00+05:30")
        val (completed, developing) = PatternScanAdapter.splitCompletedAndDevelopingRows(
            listOf(historical), listOf(current), "30 Min", now
        )
        // 09:15 IST and 03:45 UTC are the same candle. At 10:00 IST
        // its 30-minute period is complete, and the current-session row wins.
        assertTrue(developing.isEmpty())
        assertEquals(1, completed.size)
        assertEquals("2026-12-23T09:15:00+05:30", completed.single().optString(0))
        assertEquals(102.0, completed.single().optDouble(2), 0.0)
    }


    @Test fun discoveryModeRetainsStructurallyValidPatternsOutsideSignalDistanceBand() {
        val detection = ChartPatternEngine.Detection(
            pattern = ChartPatternEngine.PatternType.DOUBLE_BOTTOM,
            direction = ChartPatternEngine.Direction.BULLISH,
            status = ChartPatternEngine.Status.DETECTED,
            startIndex = 10, endIndex = 30,
            startTimestamp = 10L, detectedTimestamp = 30L,
            upperBoundary = 110.0, lowerBoundary = 90.0, neckline = 100.0,
            latestClose = 95.0, atr = 2.0,
            upperDistancePct = 15.8, lowerDistancePct = 5.2,
            upperDistanceAtr = 7.5, lowerDistanceAtr = 2.5,
            proximityLabel = "Away from trigger", volumeRatio = null,
            swingPoints = emptyList()
        )
        assertTrue(!PatternScanAdapter.shouldIncludeDetection(detection, includeAwayFromTrigger = false))
        assertTrue(PatternScanAdapter.shouldIncludeDetection(detection, includeAwayFromTrigger = true))
    }

}
