package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartPatternEngineTest {
    private fun candles(closes: List<Double>): List<ChartPatternEngine.Candle> =
        closes.mapIndexed { i, close ->
            ChartPatternEngine.Candle(
                timestamp = 1_700_000_000_000L + i * 60_000L,
                open = close, high = close + 0.5, low = close - 0.5,
                close = close, volume = 1_000.0
            )
        }

    @Test fun engineEligibilityRejectsDistantAndInvalidatedFormations() {
        val detected = ChartPatternEngine.Status.DETECTED
        val invalid = ChartPatternEngine.Status.INVALIDATED
        val bull = ChartPatternEngine.Direction.BULLISH
        val bear = ChartPatternEngine.Direction.BEARISH
        assertTrue(ChartPatternEngine.isDisplayEligible(detected, bull, 99.0, 100.0))
        assertTrue(ChartPatternEngine.isDisplayEligible(detected, bear, 101.0, 100.0))
        assertTrue(!ChartPatternEngine.isDisplayEligible(detected, bull, 94.99, 100.0))
        assertTrue(!ChartPatternEngine.isDisplayEligible(detected, bear, 105.01, 100.0))
        assertTrue(ChartPatternEngine.isDisplayEligible(invalid, bull, 100.0, 100.0))
        assertTrue(!ChartPatternEngine.isDisplayEligible(detected, bull, Double.NaN, 100.0))
    }

    @Test fun onePointFivePercentEligibilityIsDirectionalAndLifecycleAware() {
        val detected = ChartPatternEngine.Status.DETECTED
        val breakout = ChartPatternEngine.Status.BREAKOUT
        val breakdown = ChartPatternEngine.Status.BREAKDOWN
        val invalid = ChartPatternEngine.Status.INVALIDATED
        val bull = ChartPatternEngine.Direction.BULLISH
        val bear = ChartPatternEngine.Direction.BEARISH
        assertTrue(ChartPatternEngine.isDisplayEligible(detected, bull, 99.0, 100.0))
        assertTrue(!ChartPatternEngine.isDisplayEligible(detected, bull, 98.49, 100.0))
        assertTrue(!ChartPatternEngine.isDisplayEligible(detected, bull, 100.5, 100.0))
        assertTrue(ChartPatternEngine.isDisplayEligible(breakout, bull, 100.9, 100.0))
        assertTrue(ChartPatternEngine.isDisplayEligible(breakout, bull, 101.01, 100.0))
        assertTrue(ChartPatternEngine.isDisplayEligible(detected, bear, 101.0, 100.0))
        assertTrue(!ChartPatternEngine.isDisplayEligible(detected, bear, 101.51, 100.0))
        assertTrue(!ChartPatternEngine.isDisplayEligible(detected, bear, 99.5, 100.0))
        assertTrue(ChartPatternEngine.isDisplayEligible(breakdown, bear, 99.1, 100.0))
        assertTrue(ChartPatternEngine.isDisplayEligible(breakdown, bear, 98.99, 100.0))
        assertTrue(ChartPatternEngine.isDisplayEligible(invalid, bull, 100.0, 100.0))
        assertTrue(!ChartPatternEngine.isDisplayEligible(detected, bull, Double.NaN, 100.0))
    }
    @Test fun retestPatternsAreNotRemovedByGenericDirectionalEligibility() {
        val price = 100.0
        val level = 100.0
        listOf(
            ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST,
            ChartPatternEngine.PatternType.BEARISH_RESISTANCE_RETEST,
            ChartPatternEngine.PatternType.BULLISH_BREAKOUT_RETEST,
            ChartPatternEngine.PatternType.BEARISH_BREAKDOWN_RETEST
        ).forEach { pattern ->
            val direction = if (pattern == ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST ||
                pattern == ChartPatternEngine.PatternType.BULLISH_BREAKOUT_RETEST)
                ChartPatternEngine.Direction.BULLISH else ChartPatternEngine.Direction.BEARISH
            assertTrue(ChartPatternEngine.isDisplayEligible(
                ChartPatternEngine.Status.DETECTED, direction, price, level, pattern
            ))
        }
    }

    @Test fun liveCrossingRemainsReadyUntilCompletedCandleConfirms() {
        fun sample(direction: ChartPatternEngine.Direction) = ChartPatternEngine.Detection(
            pattern = ChartPatternEngine.PatternType.ASCENDING_TRIANGLE,
            direction = direction,
            status = ChartPatternEngine.Status.READY_TO_BREAK_OUT,
            startIndex = 1, endIndex = 20,
            startTimestamp = 1L, detectedTimestamp = 20L,
            upperBoundary = 100.0, lowerBoundary = 90.0, neckline = 100.0,
            latestClose = 99.0, atr = 2.0,
            upperDistancePct = 1.0, lowerDistancePct = 9.0,
            upperDistanceAtr = 0.5, lowerDistanceAtr = 4.5,
            proximityLabel = "Near", volumeRatio = null, swingPoints = emptyList()
        )
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_OUT,
            ChartPatternEngine.liveStatus(sample(ChartPatternEngine.Direction.BULLISH), 101.5))
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_DOWN,
            ChartPatternEngine.liveStatus(sample(ChartPatternEngine.Direction.BEARISH).copy(neckline = 90.0), 88.5))
    }

    @Test fun rejectsInvalidOrInsufficientInput() {
        assertTrue(ChartPatternEngine.detect(emptyList()).isEmpty())
        val invalid = candles(List(40) { 100.0 }).toMutableList()
        invalid[10] = invalid[10].copy(high = 90.0)
        assertTrue(ChartPatternEngine.detect(invalid).isEmpty())
    }

    @Test fun atrIsPositiveForValidVolatileSeries() {
        val rows = candles(List(40) { 100.0 + (it % 5) })
        assertTrue(ChartPatternEngine.wilderAtr(rows) > 0.0)
    }

    @Test fun everyDetectionHasAuditableGeometryAndDistances() {
        val values = (0 until 80).map { i -> 100.0 + kotlin.math.sin(i / 3.0) * 5.0 + i * 0.02 }
        val results = ChartPatternEngine.detect(candles(values))
        results.forEach {
            assertTrue(it.startIndex < it.endIndex)
            assertTrue(it.upperBoundary > it.lowerBoundary)
            assertTrue(it.atr > 0.0)
            assertTrue(it.upperDistanceAtr >= 0.0)
            assertTrue(it.lowerDistanceAtr >= 0.0)
            assertEquals(ChartPatternEngine.DETECTOR_VERSION, it.detectorVersion)
        }
    }

    @Test fun lifecycleUsesOnePointFivePercentNecklineWindowAndImmediateCandleConfirmation() {
        assertEquals(ChartPatternEngine.Status.DETECTED,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BULLISH, 98.0, 110.0, 90.0, 2.0, 100.0))
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_OUT,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BULLISH, 99.2, 110.0, 90.0, 2.0, 100.0))
        assertEquals(ChartPatternEngine.Status.BREAKOUT,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BULLISH, 100.6, 110.0, 90.0, 2.0, 100.0, 99.8))
        assertEquals(ChartPatternEngine.Status.BREAKOUT,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BULLISH, 101.01, 110.0, 90.0, 2.0, 100.0, 99.8))
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_DOWN,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BEARISH, 100.8, 110.0, 90.0, 2.0, 100.0))
        assertEquals(ChartPatternEngine.Status.BREAKDOWN,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BEARISH, 99.4, 110.0, 90.0, 2.0, 100.0, 100.2))
        assertEquals(ChartPatternEngine.Status.BREAKDOWN,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BEARISH, 98.99, 110.0, 90.0, 2.0, 100.0, 100.2))
    }

    @Test fun bullishBreakoutPersistsUntilACompletedCloseReturnsBelowNeckline() {
        val rows = candles(List(24) { 99.0 }).toMutableList()
        rows[21] = rows[21].copy(close = 101.0)
        rows[22] = rows[22].copy(close = 102.0)
        rows[23] = rows[23].copy(close = 103.0)
        assertEquals(ChartPatternEngine.Status.BREAKOUT,
            ChartPatternEngine.lifecycleStatus(ChartPatternEngine.Direction.BULLISH, rows, 20,
                103.0, 110.0, 90.0, 2.0, 100.0, 102.0))
        rows[23] = rows[23].copy(close = 99.0)
        rows.add(rows.last().copy(timestamp = rows.last().timestamp + 60_000, open = 99.0, high = 102.0, low = 98.0, close = 101.0))
        assertEquals(ChartPatternEngine.Status.FAILED_BREAKOUT,
            ChartPatternEngine.lifecycleStatus(ChartPatternEngine.Direction.BULLISH, rows, 20,
                101.0, 110.0, 90.0, 2.0, 100.0, 99.0))
    }

    @Test fun bearishBreakdownPersistsUntilACompletedCloseReturnsAboveNeckline() {
        val rows = candles(List(24) { 101.0 }).toMutableList()
        rows[21] = rows[21].copy(close = 99.0)
        rows[22] = rows[22].copy(close = 98.0)
        rows[23] = rows[23].copy(close = 97.0)
        assertEquals(ChartPatternEngine.Status.BREAKDOWN,
            ChartPatternEngine.lifecycleStatus(ChartPatternEngine.Direction.BEARISH, rows, 20,
                97.0, 110.0, 90.0, 2.0, 100.0, 98.0))
        rows[23] = rows[23].copy(close = 101.0)
        rows.add(rows.last().copy(timestamp = rows.last().timestamp + 60_000, open = 101.0, high = 102.0, low = 98.0, close = 99.0))
        assertEquals(ChartPatternEngine.Status.FAILED_BREAKDOWN,
            ChartPatternEngine.lifecycleStatus(ChartPatternEngine.Direction.BEARISH, rows, 20,
                99.0, 110.0, 90.0, 2.0, 100.0, 101.0))
    }

    @Test fun oldBreakdownDoesNotRemainAConfirmedBreakdownOnFollowingCandles() {
        assertEquals(ChartPatternEngine.Status.BREAKDOWN,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BEARISH,
                99.0, 110.0, 90.0, 2.0, 100.0, 100.2))
        // The close is still below the neckline, but the previous completed
        // candle was already below it: this is continuation, not a new event.
        assertEquals(ChartPatternEngine.Status.DETECTED,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BEARISH,
                98.5, 110.0, 90.0, 2.0, 100.0, 99.0))
    }

    @Test fun oldDoubleBottomBreakoutCannotBeResurrectedByLaterNecklineRetest() {
        // Price breaks above the neckline, advances, then returns close to it.
        // That later retest must not be labelled as a fresh double-bottom event.
        val rows = candles(listOf(
            96.0, 97.0, 98.0, 99.0, 101.0, 108.0, 115.0, 118.0, 112.0, 105.0, 100.4
        ))
        assertTrue(ChartPatternEngine.hasStaleNecklineCrossing(
            rows, ChartPatternEngine.Direction.BULLISH, 100.0, 1
        ))
    }

    @Test fun oldDoubleTopBreakdownCannotBeResurrectedByLaterNecklineRetest() {
        val rows = candles(listOf(
            104.0, 103.0, 102.0, 101.0, 99.0, 92.0, 85.0, 82.0, 88.0, 95.0, 99.6
        ))
        assertTrue(ChartPatternEngine.hasStaleNecklineCrossing(
            rows, ChartPatternEngine.Direction.BEARISH, 100.0, 1
        ))
    }

    @Test fun latestCandleNecklineCrossingRemainsAValidFreshEvent() {
        val rows = candles(listOf(96.0, 97.0, 98.0, 99.0, 101.0))
        assertTrue(!ChartPatternEngine.hasStaleNecklineCrossing(
            rows, ChartPatternEngine.Direction.BULLISH, 100.0, 1
        ))
    }

    @Test fun noNecklineCrossingDoesNotExpireAnUnbrokenFormation() {
        val rows = candles(listOf(96.0, 97.0, 98.0, 99.0, 99.4))
        assertTrue(!ChartPatternEngine.hasStaleNecklineCrossing(
            rows, ChartPatternEngine.Direction.BULLISH, 100.0, 1
        ))
    }

    @Test fun readinessThresholdIsOnePointFivePercentForAllTimeframes() {
        listOf("30 Min", "1 Hour", "2 Hour", "4 Hour", "Daily", "Weekly", "Monthly").forEach {
            assertEquals(1.5, ChartPatternEngine.maxReadyDistancePct(it), 0.0001)
        }
    }

    @Test fun oppositeBoundaryWickDoesNotInvalidateUntilCloseBreaksBoundary() {
        val bullishWick = candles(listOf(100.0, 100.0, 100.0, 100.0)).toMutableList()
        bullishWick[3] = bullishWick[3].copy(high = 101.0, low = 88.0, close = 99.0)
        assertTrue(!ChartPatternEngine.isOppositeBoundaryInvalidated(
            ChartPatternEngine.Direction.BULLISH, bullishWick, 1, 110.0, 90.0, 2.0
        ))
        val bearishWick = candles(listOf(100.0, 100.0, 100.0, 100.0)).toMutableList()
        bearishWick[3] = bearishWick[3].copy(high = 112.0, low = 99.0, close = 101.0)
        assertTrue(!ChartPatternEngine.isOppositeBoundaryInvalidated(
            ChartPatternEngine.Direction.BEARISH, bearishWick, 1, 110.0, 90.0, 2.0
        ))
    }

    @Test fun directionalBreakoutThroughExpectedBoundaryDoesNotInvalidateFormation() {
        val bullish = candles(listOf(100.0, 100.0, 100.0, 100.0)).toMutableList()
        bullish[3] = bullish[3].copy(high = 112.0, low = 99.0, close = 111.0)
        assertTrue(!ChartPatternEngine.isOppositeBoundaryInvalidated(
            ChartPatternEngine.Direction.BULLISH, bullish, 1, 110.0, 90.0, 2.0
        ))
        val bearish = candles(listOf(100.0, 100.0, 100.0, 100.0)).toMutableList()
        bearish[3] = bearish[3].copy(high = 101.0, low = 88.0, close = 89.0)
        assertTrue(!ChartPatternEngine.isOppositeBoundaryInvalidated(
            ChartPatternEngine.Direction.BEARISH, bearish, 1, 110.0, 90.0, 2.0
        ))
    }

    @Test fun oppositeBoundaryBreakInvalidatesDirectionalFormation() {
        assertEquals(ChartPatternEngine.Status.INVALIDATED,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BULLISH, 89.99, 110.0, 90.0, 2.0))
        assertEquals(ChartPatternEngine.Status.INVALIDATED,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BEARISH, 110.01, 110.0, 90.0, 2.0))
    }

    @Test fun directionalBreakoutsCannotReceiveOppositeStatus() {
        assertEquals(ChartPatternEngine.Status.BREAKOUT,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BULLISH, 110.01, 110.0, 90.0, 2.0, previousClose = 109.9))
        assertEquals(ChartPatternEngine.Status.BREAKDOWN,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BEARISH, 89.99, 110.0, 90.0, 2.0, previousClose = 90.1))
    }

    @Test fun neutralClassificationChoosesTheNearestBoundary() {
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_DOWN,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.NEUTRAL, 100.0, 101.0, 99.7, 2.0))
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_OUT,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.NEUTRAL, 100.0, 100.3, 90.0, 2.0))
        assertEquals(ChartPatternEngine.Status.DETECTED,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.NEUTRAL, 100.0, 104.0, 96.0, 2.0))
    }

    @Test fun chartDisplayStatusUsesOnlyTheFourApprovedLabels() {
        assertEquals("DETECTED", ChartPatternEngine.displayStatusLabel(
            ChartPatternEngine.Status.DETECTED, ChartPatternEngine.Direction.BULLISH, 2.5, 1.8))
        assertEquals("DETECTED", ChartPatternEngine.displayStatusLabel(
            ChartPatternEngine.Status.DETECTED, ChartPatternEngine.Direction.BEARISH, 2.5, 1.8))
        assertEquals("DETECTED", ChartPatternEngine.displayStatusLabel(
            ChartPatternEngine.Status.DETECTED, ChartPatternEngine.Direction.NEUTRAL, 0.8, 1.2))
        assertEquals("DETECTED", ChartPatternEngine.displayStatusLabel(
            ChartPatternEngine.Status.DETECTED, ChartPatternEngine.Direction.NEUTRAL, 1.2, 0.8))
        assertEquals("PATTERN NEGATED", ChartPatternEngine.displayStatusLabel(
            ChartPatternEngine.Status.INVALIDATED, ChartPatternEngine.Direction.BEARISH, 2.5, 1.8))
        assertEquals("BREAKOUT", ChartPatternEngine.displayStatusLabel(
            ChartPatternEngine.Status.BREAKOUT, ChartPatternEngine.Direction.BULLISH, 0.0, 2.0))
        assertEquals("BREAKDOWN", ChartPatternEngine.displayStatusLabel(
            ChartPatternEngine.Status.BREAKDOWN, ChartPatternEngine.Direction.BEARISH, 2.0, 0.0))
    }

    @Test fun readinessThresholdIsOnePointFivePercentAcrossEverySupportedTimeframe() {
        listOf("30 Min", "60 Min", "1 Hour", "2 Hour", "4 Hour", "Daily", "Weekly", "Monthly").forEach {
            assertEquals(1.5, ChartPatternEngine.maxReadyDistancePct(it), 0.0001)
        }
    }

    @Test fun liveStatusUsesSameOnePointFivePercentWindowAndKeepsIntrabarCrossProvisional() {
        val base = ChartPatternEngine.detect(candles((0 until 80).map {
            100.0 + kotlin.math.sin(it / 3.0) * 5.0
        })).firstOrNull() ?: return
        val daily = base.copy(
            direction = ChartPatternEngine.Direction.BEARISH,
            status = ChartPatternEngine.Status.DETECTED,
            upperBoundary = 110.0, lowerBoundary = 90.0,
            neckline = 100.0, atr = 2.0, timeframe = "Daily"
        )
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_DOWN,
            ChartPatternEngine.liveStatus(daily, 100.8))
        assertEquals(ChartPatternEngine.Status.DETECTED,
            ChartPatternEngine.liveStatus(daily, 101.51))
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_DOWN,
            ChartPatternEngine.liveStatus(daily, 99.9))
        val weekly = daily.copy(timeframe = "Weekly")
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_DOWN,
            ChartPatternEngine.liveStatus(weekly, 100.8))
        val confirmed = daily.copy(status = ChartPatternEngine.Status.BREAKDOWN)
        // A live quote beyond the neckline must not preserve a previous
        // completed-candle breakdown event in the current status.
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_DOWN,
            ChartPatternEngine.liveStatus(confirmed, 99.5))
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_DOWN,
            ChartPatternEngine.liveStatus(confirmed, 98.9))
        val confirmedBullish = daily.copy(direction = ChartPatternEngine.Direction.BULLISH,
            status = ChartPatternEngine.Status.BREAKOUT)
        assertEquals(ChartPatternEngine.Status.READY_TO_BREAK_OUT,
            ChartPatternEngine.liveStatus(confirmedBullish, 101.0))
    }

    @Test fun trendlineRetestIsNotMislabelledAsBreakoutByItsSupportLine() {
        val base = ChartPatternEngine.detect(candles((0 until 80).map {
            100.0 + kotlin.math.sin(it / 3.0) * 5.0
        })).firstOrNull() ?: return
        val retest = base.copy(
            pattern = ChartPatternEngine.PatternType.BULLISH_TRENDLINE_RETEST,
            direction = ChartPatternEngine.Direction.BULLISH,
            status = ChartPatternEngine.Status.DETECTED,
            neckline = 100.0, upperBoundary = 110.0, lowerBoundary = 100.0,
            atr = 2.0
        )
        assertEquals(ChartPatternEngine.Status.DETECTED,
            ChartPatternEngine.liveStatus(retest, 100.5))
        assertTrue(ChartPatternEngine.isRetestPattern(retest.pattern))
    }

    @Test fun invalidClassificationInputsFailClosedToDetected() {
        assertEquals(ChartPatternEngine.Status.DETECTED,
            ChartPatternEngine.classifyStatus(ChartPatternEngine.Direction.BULLISH, 100.0, 90.0, 110.0, 0.0))
    }

    @Test fun detectionDoesNotDependOnFutureBarsBeyondItsInput() {
        val source = candles((0 until 80).map { 100.0 + kotlin.math.sin(it / 3.0) * 5.0 })
        val first = ChartPatternEngine.detect(source)
        val second = ChartPatternEngine.detect(source.take(80))
        assertEquals(first, second)
    }
    private fun structuralCandles(
        baseClose: Double = 115.0,
        special: Map<Int, Pair<Double, Double>>,
        count: Int = 80
    ): List<ChartPatternEngine.Candle> = (0 until count).map { i ->
        val (high, low) = special[i] ?: (baseClose + 0.5 to baseClose - 0.5)
        ChartPatternEngine.Candle(
            timestamp = 1_700_000_000_000L + i * 86_400_000L,
            open = (high + low) / 2.0,
            high = high,
            low = low,
            close = (high + low) / 2.0,
            volume = 1_000.0
        )
    }

    @Test fun doubleBottomOutsideFivePercentEligibilityIsRejected() {
        val rows = structuralCandles(
            baseClose = 100.0,
            special = mapOf(
                35 to (100.0 to 90.0),
                45 to (112.0 to 100.0),
                55 to (100.0 to 90.5)
            )
        )
        val result = ChartPatternEngine.detect(rows)
        val bottom = result.firstOrNull { it.pattern == ChartPatternEngine.PatternType.DOUBLE_BOTTOM }
        assertTrue("A structurally valid but distant formation must be rejected before results", bottom == null)
    }

    @Test fun doubleTopUsesTheLowestInterveningConfirmedTroughAsNeckline() {
        val rows = structuralCandles(
            baseClose = 100.0,
            special = mapOf(
                60 to (120.0 to 115.0),
                66 to (100.4 to 98.0),
                74 to (120.2 to 115.0)
            )
        ).toMutableList().apply {
            // Keep the historical peak-trough-peak geometry intact while
            // placing the latest completed close inside the 1% neckline window.
            val i = lastIndex
            this[i] = this[i].copy(open = 98.5, high = 99.0, low = 98.0, close = 98.5)
        }
        val result = ChartPatternEngine.detect(rows).firstOrNull {
            it.pattern == ChartPatternEngine.PatternType.DOUBLE_TOP
        }
        assertTrue("A valid peak-trough-peak structure should be detected", result != null)
        assertEquals(98.0, result!!.neckline!!, 0.001)
        assertEquals(3, result.swingPoints.size)
        assertTrue(result.swingPoints[0].isHigh && !result.swingPoints[1].isHigh &&
            result.swingPoints[2].isHigh)
    }

    @Test fun doubleTopNegatedByLaterHigherHighIsRejectedFromResults() {
        val rows = structuralCandles(
            baseClose = 100.0,
            special = mapOf(
                60 to (120.0 to 115.0),
                66 to (100.4 to 98.0),
                74 to (120.2 to 115.0),
                78 to (130.0 to 125.0)
            )
        )
        val retained = ChartPatternEngine.detect(rows).firstOrNull {
            it.pattern == ChartPatternEngine.PatternType.DOUBLE_TOP
        }
        assertTrue("A negated formation must never enter scanner results", retained == null)
    }


    @Test fun doubleBottomRejectsUnrelatedTroughsSeparatedByAnOverlongFormation() {
        val rows = structuralCandles(
            baseClose = 100.0,
            special = mapOf(
                25 to (100.0 to 90.0),
                45 to (112.0 to 100.0),
                125 to (100.0 to 90.5)
            ),
            count = 170
        )
        assertTrue("A recent second low must not revive a first low from far outside the formation window",
            ChartPatternEngine.detect(rows).none {
                it.pattern == ChartPatternEngine.PatternType.DOUBLE_BOTTOM
            })
    }

    @Test fun doubleTopRejectsUnrelatedPeaksSeparatedByAnOverlongFormation() {
        val rows = structuralCandles(
            baseClose = 100.0,
            special = mapOf(
                25 to (120.0 to 115.0),
                45 to (100.0 to 98.0),
                125 to (120.2 to 115.0)
            ),
            count = 170
        )
        assertTrue("A recent second peak must not revive a first peak from far outside the formation window",
            ChartPatternEngine.detect(rows).none {
                it.pattern == ChartPatternEngine.PatternType.DOUBLE_TOP
            })
    }

    @Test fun doubleBottomRejectsOuterLowsWhenExtraConfirmedPivotsExistBetweenThem() {
        val rows = structuralCandles(
            baseClose = 100.0,
            special = mapOf(
                30 to (101.0 to 90.0),
                38 to (112.0 to 100.0),
                46 to (105.0 to 96.0),
                54 to (111.5 to 100.0),
                62 to (101.0 to 90.5)
            )
        )
        assertTrue(
            "A multi-swing base must not be stitched into a simple double bottom",
            ChartPatternEngine.detect(rows).none {
                it.pattern == ChartPatternEngine.PatternType.DOUBLE_BOTTOM
            }
        )
    }

    @Test fun doubleBottomRejectsTwoSimilarTroughsWithoutAnInterveningSwingHigh() {
        val rows = structuralCandles(
            baseClose = 100.0,
            special = mapOf(
                35 to (101.0 to 90.0),
                55 to (101.0 to 90.5)
            )
        )
        assertTrue(ChartPatternEngine.detect(rows).none {
            it.pattern == ChartPatternEngine.PatternType.DOUBLE_BOTTOM
        })
    }

    @Test fun ascendingTriangleRequiresFlatRepeatedCeilingAndRisingLows() {
        val rows = structuralCandles(
            baseClose = 115.0,
            special = mapOf(
                35 to (120.0 to 115.0),
                40 to (115.0 to 100.0),
                45 to (120.2 to 115.0),
                50 to (115.0 to 105.0),
                55 to (119.9 to 115.0),
                60 to (115.0 to 110.0)
            )
        ).toMutableList().apply {
            // The structural pivots are historical; latest close represents
            // current proximity and must satisfy the production 1% gate.
            val i = lastIndex
            this[i] = this[i].copy(open = 119.5, high = 120.0, low = 119.0, close = 119.5)
        }
        val triangle = ChartPatternEngine.detect(rows).firstOrNull {
            it.pattern == ChartPatternEngine.PatternType.ASCENDING_TRIANGLE
        }
        assertTrue("Three flat resistance tests and three higher lows should qualify", triangle != null)
        assertTrue(triangle!!.swingPoints.count { it.isHigh } >= 3)
        assertTrue(triangle.swingPoints.count { !it.isHigh } >= 3)
        val lows = triangle.swingPoints.filter { !it.isHigh }
        assertTrue(lows.zipWithNext().all { (a, b) -> b.price > a.price })
        assertTrue(triangle.upperBoundary - triangle.swingPoints.filter { it.isHigh }.maxOf { it.price } < 0.01)
    }

    @Test fun ascendingTriangleRejectsFallingOrFlatSupport() {
        val rows = structuralCandles(
            baseClose = 115.0,
            special = mapOf(
                35 to (120.0 to 114.0),
                40 to (116.0 to 110.0),
                45 to (120.1 to 114.0),
                50 to (116.0 to 105.0),
                55 to (119.9 to 114.0),
                60 to (116.0 to 100.0)
            )
        )
        assertTrue(ChartPatternEngine.detect(rows).none {
            it.pattern == ChartPatternEngine.PatternType.ASCENDING_TRIANGLE
        })
    }

    @Test fun descendingTriangleRequiresFallingHighsAndRepeatedFlatSupport() {
        val rows = structuralCandles(
            baseClose = 115.0,
            special = mapOf(
                35 to (130.0 to 115.0),
                40 to (115.0 to 110.0),
                45 to (125.0 to 115.0),
                50 to (115.0 to 110.1),
                55 to (120.0 to 115.0),
                60 to (115.0 to 109.9)
            )
        ).toMutableList().apply {
            val i = lastIndex
            this[i] = this[i].copy(open = 110.5, high = 111.0, low = 110.0, close = 110.5)
        }
        val result = ChartPatternEngine.detect(rows).firstOrNull {
            it.pattern == ChartPatternEngine.PatternType.DESCENDING_TRIANGLE
        }
        assertTrue("Three falling resistance tests and three flat support tests should qualify", result != null)
        assertTrue(result!!.swingPoints.count { it.isHigh } >= 3)
        assertTrue(result.swingPoints.count { !it.isHigh } >= 3)
        val highs = result.swingPoints.filter { it.isHigh }
        val lows = result.swingPoints.filter { !it.isHigh }
        assertTrue(highs.zipWithNext().all { (a, b) -> b.price < a.price })
        assertTrue(lows.maxOf { it.price } - lows.minOf { it.price } <= result.atr * 1.25)
    }

    @Test fun symmetricalTriangleRequiresConvergingLowerHighsAndHigherLows() {
        val rows = structuralCandles(
            baseClose = 110.0,
            special = mapOf(
                35 to (130.0 to 110.0),
                40 to (110.0 to 90.0),
                45 to (125.0 to 110.0),
                50 to (110.0 to 95.0),
                55 to (120.0 to 110.0),
                60 to (110.0 to 100.0)
            )
        ).toMutableList().apply {
            val i = lastIndex
            this[i] = this[i].copy(open = 119.5, high = 120.0, low = 119.0, close = 119.5)
        }
        val result = ChartPatternEngine.detect(rows).firstOrNull {
            it.pattern == ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE
        }
        assertTrue("Falling highs and rising lows with narrowing range should qualify", result != null)
        val highs = result!!.swingPoints.filter { it.isHigh }
        val lows = result.swingPoints.filter { !it.isHigh }
        assertTrue(highs.zipWithNext().all { (a, b) -> b.price < a.price })
        assertTrue(lows.zipWithNext().all { (a, b) -> b.price > a.price })
        assertTrue(result.upperBoundary > result.lowerBoundary)
    }

    @Test fun rectangleRequiresRepeatedHorizontalResistanceAndSupport() {
        val rows = structuralCandles(
            baseClose = 110.0,
            special = mapOf(
                35 to (120.0 to 110.0),
                40 to (110.0 to 100.0),
                45 to (120.2 to 110.0),
                50 to (110.0 to 100.1),
                55 to (119.9 to 110.0),
                60 to (110.0 to 99.9)
            )
        ).toMutableList().apply {
            val i = lastIndex
            this[i] = this[i].copy(open = 119.5, high = 120.0, low = 119.0, close = 119.5)
        }
        val result = ChartPatternEngine.detect(rows).firstOrNull {
            it.pattern == ChartPatternEngine.PatternType.RECTANGLE
        }
        assertTrue("Repeated reactions at both horizontal boundaries should qualify", result != null)
        assertTrue(result!!.direction == ChartPatternEngine.Direction.NEUTRAL)
        assertTrue(result.swingPoints.count { it.isHigh } >= 3)
        assertTrue(result.swingPoints.count { !it.isHigh } >= 3)
        assertTrue(result.upperBoundary > result.lowerBoundary)
    }

    @Test fun descendingTriangleRejectsRisingOrUnstableSupport() {
        val rows = structuralCandles(
            baseClose = 115.0,
            special = mapOf(
                35 to (120.0 to 105.0),
                40 to (115.0 to 110.0),
                45 to (125.0 to 108.0),
                50 to (115.0 to 113.0),
                55 to (130.0 to 107.0),
                60 to (115.0 to 116.0)
            )
        )
        assertTrue(ChartPatternEngine.detect(rows).none {
            it.pattern == ChartPatternEngine.PatternType.DESCENDING_TRIANGLE
        })
    }

    @Test fun symmetricalTriangleRejectsDivergingBoundaries() {
        val rows = structuralCandles(
            baseClose = 110.0,
            special = mapOf(
                35 to (120.0 to 100.0),
                40 to (110.0 to 105.0),
                45 to (125.0 to 95.0),
                50 to (110.0 to 100.0),
                55 to (130.0 to 90.0),
                60 to (110.0 to 95.0)
            )
        )
        assertTrue(ChartPatternEngine.detect(rows).none {
            it.pattern == ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE
        })
    }

    @Test fun rectangleRejectsClearlySlopingParallelChannel() {
        val rows = structuralCandles(
            baseClose = 110.0,
            special = mapOf(
                35 to (120.0 to 100.0),
                40 to (110.0 to 105.0),
                45 to (125.0 to 105.0),
                50 to (115.0 to 110.0),
                55 to (130.0 to 110.0),
                60 to (120.0 to 115.0)
            )
        )
        assertTrue(ChartPatternEngine.detect(rows).none {
            it.pattern == ChartPatternEngine.PatternType.RECTANGLE
        })
    }

    @Test fun headAndShouldersRequiresFiveAlternatingStructuralPivots() {
        val rows = structuralCandles(
            baseClose = 115.0,
            special = mapOf(
                25 to (121.0 to 115.0),
                35 to (115.0 to 109.0),
                45 to (127.0 to 115.0),
                55 to (115.0 to 110.0),
                65 to (120.5 to 115.0)
            )
        ).toMutableList().apply {
            // Preserve the five historical pivots. The neckline slopes from
            // 109 at bar 35 to 110 at bar 55, so project it to the final bar
            // before positioning the close inside the 1% eligibility window.
            val i = lastIndex
            val projectedNeckline = 110.0 + (i - 55) * (1.0 / 20.0)
            this[i] = this[i].copy(
                open = projectedNeckline,
                high = projectedNeckline + 0.5,
                low = projectedNeckline - 0.5,
                close = projectedNeckline
            )
        }
        val result = ChartPatternEngine.detect(rows).firstOrNull {
            it.pattern == ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS
        }
        assertTrue("A valid five-pivot head-and-shoulders structure should be detected", result != null)
        assertEquals(5, result!!.swingPoints.size)
        assertTrue(result.swingPoints[0].isHigh && !result.swingPoints[1].isHigh &&
            result.swingPoints[2].isHigh && !result.swingPoints[3].isHigh &&
            result.swingPoints[4].isHigh)
        assertTrue(result.swingPoints[2].price > result.swingPoints[0].price)
        assertTrue(result.swingPoints[2].price > result.swingPoints[4].price)
        assertTrue(result.neckline != null)
    }

    @Test fun headAndShouldersRejectsPoorlyAlignedShoulders() {
        val rows = structuralCandles(
            baseClose = 115.0,
            special = mapOf(
                25 to (121.0 to 114.0),
                35 to (116.0 to 109.0),
                45 to (127.0 to 114.0),
                55 to (116.0 to 110.0),
                65 to (111.0 to 115.0)
            )
        )
        assertTrue(ChartPatternEngine.detect(rows).none {
            it.pattern == ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS
        })
    }

    @Test fun inverseHeadAndShouldersOutsideFivePercentEligibilityIsRejected() {
        val rows = structuralCandles(
            baseClose = 115.0,
            special = mapOf(
                25 to (115.0 to 109.0),
                35 to (121.0 to 115.0),
                45 to (115.0 to 98.0),
                55 to (122.0 to 115.0),
                65 to (115.0 to 109.5)
            )
        )
        val result = ChartPatternEngine.detect(rows).firstOrNull {
            it.pattern == ChartPatternEngine.PatternType.INVERSE_HEAD_AND_SHOULDERS
        }
        assertTrue("A valid but more than 5% distant inverse formation must be rejected", result == null)
    }

    @Test fun headAndShouldersRejectsSeverelyAsymmetricFormationDuration() {
        val rows = structuralCandles(
            baseClose = 115.0,
            special = mapOf(
                25 to (121.0 to 115.0),
                30 to (115.0 to 109.0),
                45 to (127.0 to 115.0),
                50 to (115.0 to 110.0),
                90 to (120.5 to 115.0)
            ),
            count = 100
        )
        assertTrue("A severely time-skewed formation must not be labelled head-and-shoulders",
            ChartPatternEngine.detect(rows).none {
                it.pattern == ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS
            })
    }

    @Test fun oneSidedRetestsAcceptRepeatedSameSidePivotsButReversalsDoNot() {
        val lows=listOf(
            ChartPatternEngine.SwingPoint(10,90.0,false,12),
            ChartPatternEngine.SwingPoint(20,90.2,false,22),
            ChartPatternEngine.SwingPoint(30,89.9,false,32)
        )
        assertTrue(ChartPatternEngine.hasValidSwingOrder(ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST,lows))
        assertTrue(ChartPatternEngine.hasValidSwingOrder(ChartPatternEngine.PatternType.BULLISH_TRENDLINE_REVERSAL,lows))
        assertTrue(!ChartPatternEngine.hasValidSwingOrder(ChartPatternEngine.PatternType.DOUBLE_BOTTOM,lows))
    }

    @Test fun cupContourRejectsSharpVAndAcceptsRoundedUBases() {
        val rounded=listOf(110.0,108.0,105.0,102.0,99.0,97.0,96.0,96.5,97.0,99.0,102.0,105.0,108.0,110.0)
        val sharpV=listOf(110.0,109.0,108.0,107.0,106.0,105.0,90.0,105.0,106.0,107.0,108.0,109.0,110.0)
        assertTrue(ChartPatternEngine.hasRoundedCupContour(rounded,96.0,14.0,true))
        assertTrue(!ChartPatternEngine.hasRoundedCupContour(sharpV,90.0,20.0,true))
    }

    @Test fun risingWedgeUsesNormalisedConvergenceAtDifferentPriceLevels() {
        assertTrue(ChartPatternEngine.isRisingWedgeConverging(0.8,1.4,200.0,100.0))
        assertTrue(!ChartPatternEngine.isRisingWedgeConverging(2.0,0.8,200.0,100.0))
    }

    @Test fun fallingWedgeRequiresTheUpperBoundaryToFallMoreSlowly() {
        assertTrue(ChartPatternEngine.isFallingWedgeConverging(-0.8,-1.4,100.0,100.0))
        assertTrue(!ChartPatternEngine.isFallingWedgeConverging(-1.4,-0.8,100.0,100.0))
    }

    @Test fun rejectsDuplicateOrOutOfOrderCandleTimestamps() {
        val duplicate = candles(List(40) { 100.0 + (it % 5) }).toMutableList()
        duplicate[20] = duplicate[20].copy(timestamp = duplicate[19].timestamp)
        assertTrue(ChartPatternEngine.detect(duplicate).isEmpty())

        val outOfOrder = candles(List(40) { 100.0 + (it % 5) }).toMutableList()
        outOfOrder[20] = outOfOrder[20].copy(timestamp = outOfOrder[19].timestamp - 1L)
        assertTrue(ChartPatternEngine.detect(outOfOrder).isEmpty())
    }


    @Test fun swingPivotsRecordWhenTheyBecomeConfirmed() {
        val rows = candles((0 until 70).map { 100.0 + kotlin.math.sin(it / 3.0) * 8.0 })
        val pivots = ChartPatternEngine.confirmedPivots(rows, 2)
        assertTrue(pivots.isNotEmpty())
        assertTrue(pivots.all { it.confirmedIndex >= it.index + 2 })
        assertTrue(pivots.all { it.confirmedIndex <= rows.lastIndex })
    }

    @Test fun swingStructureAlternatesAndSuppressesSubAtrNoise() {
        val rows = (0 until 70).map { i ->
            // Keep each synthetic swing on one side of the candle range.
            // Combining an extreme high and extreme low on the same candle
            // creates an outside bar, which the detector intentionally rejects
            // as an ambiguous two-sided pivot.
            val (high, low) = when (i) {
                12 -> 110.0 to 99.5
                15 -> 111.0 to 99.5
                24 -> 100.0 to 90.0
                30 -> 100.0 to 89.8
                39 -> 110.5 to 99.5
                45 -> 100.0 to 98.5
                54 -> 112.0 to 99.5
                else -> 100.0 to 99.0
            }
            ChartPatternEngine.Candle(
                timestamp = 1_700_000_000_000L + i * 60_000L,
                open = (high + low) / 2.0, high = high, low = low,
                close = (high + low) / 2.0, volume = 1_000.0
            )
        }
        val pivots = ChartPatternEngine.confirmedPivots(rows, 2)
        assertTrue(pivots.size >= 3)
        assertTrue("Swing sequence must alternate high and low",
            pivots.zipWithNext().all { (a, b) -> a.isHigh != b.isHigh })
        assertTrue("More extreme same-side high replaces earlier high", pivots.any { it.index == 15 && it.isHigh })
        assertTrue("More extreme same-side low replaces earlier low", pivots.any { it.index == 30 && !it.isHigh })
    }


    @Test fun confirmedBreakoutPersistsUntilCompletedCloseReturnsBelowNeckline() {
        val bars = listOf(100.0, 100.0, 106.0, 110.0).mapIndexed { i, close ->
            ChartPatternEngine.Candle(1_700_000_000_000L + i * 60_000L,
                close, close + 1.0, close - 1.0, close, 1000.0)
        }
        val held = ChartPatternEngine.lifecycleStatus(
            ChartPatternEngine.Direction.BULLISH, bars, 1, 110.0,
            110.0, 90.0, 2.0, 105.0
        )
        assertEquals(ChartPatternEngine.Status.BREAKOUT, held)
        val failedBars = bars + ChartPatternEngine.Candle(
            1_700_000_000_000L + 4 * 60_000L, 104.0, 106.0, 103.0, 104.0, 1000.0
        )
        val failed = ChartPatternEngine.lifecycleStatus(
            ChartPatternEngine.Direction.BULLISH, failedBars, 1, 104.0,
            110.0, 90.0, 2.0, 105.0
        )
        assertEquals(ChartPatternEngine.Status.FAILED_BREAKOUT, failed)
    }

    @Test fun confirmedBreakdownPersistsUntilCompletedCloseReturnsAboveNeckline() {
        val bars = listOf(100.0, 100.0, 94.0, 90.0, 106.0).mapIndexed { i, close ->
            ChartPatternEngine.Candle(1_700_000_000_000L + i * 60_000L,
                close, close + 1.0, close - 1.0, close, 1000.0)
        }
        val failed = ChartPatternEngine.lifecycleStatus(
            ChartPatternEngine.Direction.BEARISH, bars, 1, 106.0,
            110.0, 90.0, 2.0, 95.0
        )
        assertEquals(ChartPatternEngine.Status.FAILED_BREAKDOWN, failed)
    }


    @Test fun symmetricalTriangleBreakoutRetestThatHoldsRemainsConfirmed() {
        val closes = listOf(100.0, 100.0, 111.0, 110.5, 112.0)
        val bars = closes.mapIndexed { i, close ->
            ChartPatternEngine.Candle(1_700_000_000_000L + i * 60_000L,
                close, close + 1.0, close - 1.0, close, 1000.0)
        }
        assertEquals(ChartPatternEngine.Status.BREAKOUT,
            ChartPatternEngine.lifecycleStatus(ChartPatternEngine.Direction.NEUTRAL,
                bars, 1, 112.0, 110.0, 90.0, 2.0, 110.0))
    }

    @Test fun symmetricalTriangleBreakoutIsFailedWhenCompletedCloseFallsBackInside() {
        val closes = listOf(100.0, 100.0, 111.0, 110.5, 109.8)
        val bars = closes.mapIndexed { i, close ->
            ChartPatternEngine.Candle(1_700_000_000_000L + i * 60_000L,
                close, close + 1.0, close - 1.0, close, 1000.0)
        }
        assertEquals(ChartPatternEngine.Status.FAILED_BREAKOUT,
            ChartPatternEngine.lifecycleStatus(ChartPatternEngine.Direction.NEUTRAL,
                bars, 1, 109.8, 110.0, 90.0, 2.0, 110.0))
    }
    @Test fun lowAmplitudeChoppyPriceActionDoesNotCreateTriangleOrRectangle() {
        val rows = (0 until 110).map { i ->
            val close = 100.0 + kotlin.math.sin(i / 2.0) * 0.02
            ChartPatternEngine.Candle(
                timestamp = 1_700_000_000_000L + i * 86_400_000L,
                open = close, high = close + 0.01, low = close - 0.01,
                close = close, volume = 1_000.0
            )
        }
        val falseStructures = ChartPatternEngine.detect(rows).filter {
            it.pattern in setOf(
                ChartPatternEngine.PatternType.ASCENDING_TRIANGLE,
                ChartPatternEngine.PatternType.DESCENDING_TRIANGLE,
                ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE,
                ChartPatternEngine.PatternType.RECTANGLE
            )
        }
        assertTrue("Small alternating noise must not qualify as a multi-touch structure", falseStructures.isEmpty())
    }

}
