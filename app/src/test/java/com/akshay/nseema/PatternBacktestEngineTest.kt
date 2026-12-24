package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternBacktestEngineTest {
    private fun bars(size: Int = 40): MutableList<PatternBacktestEngine.Bar> =
        MutableList(size) { i ->
            PatternBacktestEngine.Bar("2026-01-%02d".format(i + 1), 100.0, 101.0, 99.0, 100.0)
        }

    @Test fun exitsAtFirstBarrierAndStopsMeasuringExcursionsThere() {
        val rows = bars()
        rows[11] = rows[11].copy(high = 106.0, low = 99.0)
        rows[12] = rows[12].copy(high = 150.0, low = 50.0)
        val result = PatternBacktestEngine.run(rows, 5, roundTripCostPct = 0.20) { i ->
            if (i == 10) PatternBacktestEngine.Levels(100.0, 95.0, 105.0, true) else null
        }
        val trade = result.trades.single()
        assertEquals("WIN", trade.outcome)
        assertEquals(6.0, trade.favourablePct, 1e-9)
        assertEquals(1.0, trade.adversePct, 1e-9)
        assertEquals(4.8, trade.netReturnPct, 1e-9)
        assertEquals(11, trade.barsHeld + 10)
    }

    @Test fun favourableTargetGapReceivesOpeningPriceImprovement() {
        val rows = bars()
        rows[12] = rows[12].copy(open = 108.0, high = 109.0, low = 107.0, close = 108.5)
        val result = PatternBacktestEngine.run(rows, 5) { i ->
            if (i == 10) PatternBacktestEngine.Levels(100.0, 95.0, 105.0, true) else null
        }
        assertEquals(7.8, result.trades.single().netReturnPct, 1e-9)
    }

    @Test fun shortTargetGapReceivesOpeningPriceImprovement() {
        val rows = bars()
        rows[12] = rows[12].copy(open = 90.0, high = 92.0, low = 89.0, close = 90.5)
        val result = PatternBacktestEngine.run(rows, 5) { i ->
            if (i == 10) PatternBacktestEngine.Levels(100.0, 105.0, 95.0, false) else null
        }
        assertEquals(9.8, result.trades.single().netReturnPct, 1e-9)
    }

    @Test fun performanceMetricsUseNetReturnsAfterCosts() {
        val rows = bars(50)
        rows[11] = rows[11].copy(high = 106.0, low = 99.0)
        rows[22] = rows[22].copy(open = 90.0, high = 92.0, low = 89.0, close = 91.0)
        val result = PatternBacktestEngine.run(rows, 5, minimumSignalGapBars = 5) { i ->
            when (i) {
                10 -> PatternBacktestEngine.Levels(100.0, 95.0, 105.0, true)
                20 -> PatternBacktestEngine.Levels(100.0, 95.0, 105.0, true)
                else -> null
            }
        }
        assertEquals(2, result.sampleCount)
        assertTrue(result.expectancyPct != null)
        assertTrue(result.maxDrawdownPct != null && result.maxDrawdownPct >= 0.0)
        assertTrue(result.profitFactor != null && result.profitFactor > 0.0)
    }

    @Test fun sameCandleStopAndTargetUsesConservativeStopFirst() {
        val rows = bars()
        rows[11] = rows[11].copy(high = 106.0, low = 94.0)
        val result = PatternBacktestEngine.run(rows, 5) { i ->
            if (i == 10) PatternBacktestEngine.Levels(100.0, 95.0, 105.0, true) else null
        }
        assertEquals("LOSS", result.trades.single().outcome)
        assertTrue(result.trades.single().netReturnPct < 0.0)
    }

    @Test fun adverseStopGapUsesOpeningPrice() {
        val rows = bars()
        rows[12] = rows[12].copy(open = 90.0, high = 92.0, low = 89.0, close = 91.0)
        val result = PatternBacktestEngine.run(rows, 5) { i ->
            if (i == 10) PatternBacktestEngine.Levels(100.0, 95.0, 110.0, true) else null
        }
        assertEquals(-10.2, result.trades.single().netReturnPct, 1e-9)
    }

    @Test fun unresolvedTradeIsMarkedToHorizonCloseAfterCosts() {
        val rows = bars()
        rows[15] = rows[15].copy(close = 102.0, high = 103.0, low = 101.0)
        val result = PatternBacktestEngine.run(rows, 5) { i ->
            if (i == 10) PatternBacktestEngine.Levels(100.0, 95.0, 110.0, true) else null
        }
        val trade = result.trades.single()
        assertEquals("TIME_EXIT", trade.outcome)
        assertEquals(1.8, trade.netReturnPct, 1e-9)
        assertEquals(5, trade.barsHeld)
    }

    @Test fun shortTradeReturnIsMeasuredInTradeDirection() {
        val rows = bars()
        rows[11] = rows[11].copy(low = 94.0, high = 100.0)
        val result = PatternBacktestEngine.run(rows, 5) { i ->
            if (i == 10) PatternBacktestEngine.Levels(100.0, 105.0, 95.0, false) else null
        }
        assertEquals("WIN", result.trades.single().outcome)
        assertEquals(4.8, result.trades.single().netReturnPct, 1e-9)
    }
    private fun variedBars(size: Int): List<PatternBacktestEngine.Bar> =
        List(size) { i ->
            val close = 100.0 + kotlin.math.sin(i * 0.31) * 2.0 + i * 0.015
            PatternBacktestEngine.Bar(
                timestamp = "2025-01-%04d".format(i + 1),
                open = close - 0.15,
                high = close + 0.9 + (i % 3) * 0.05,
                low = close - 0.9 - (i % 4) * 0.04,
                close = close
            )
        }

    @Test fun adaptiveWalkForwardKeepsChronologicalTrainingAndUntouchedTestSamples() {
        val rows = variedBars(1_200)
        val result = PatternBacktestEngine.runAdaptive(
            bars = rows,
            maxHorizonBars = 6,
            bullish = true,
            minimumSignalGapBars = 7
        ) { signalIndex -> signalIndex % 8 == 0 }

        assertTrue(result.trainingSamples >= PatternBacktestEngine.MIN_ADAPTIVE_TRAINING)
        assertTrue(result.testSamples >= PatternBacktestEngine.MIN_ADAPTIVE_TEST)
        assertTrue(result.sufficientlyTested)
        assertTrue(result.purgedTrainingSamples > 0)
        assertEquals(6, result.embargoBars)
        assertTrue(result.targetAtrMultiple != null && result.targetAtrMultiple > 0.0)
        assertTrue(result.stopAtrMultiple != null && result.stopAtrMultiple > 0.0)
        assertTrue(result.horizons.isNotEmpty())
        result.horizons.forEach { horizon ->
            val total = (horizon.targetPctOfAll ?: 0.0) +
                (horizon.stopPctOfAll ?: 0.0) +
                horizon.unresolved.toDouble() / result.testSamples * 100.0
            assertEquals(100.0, total, 1e-6)
        }
    }

    @Test fun adaptiveWalkForwardReportsInsufficientSamplesInsteadOfReliableOdds() {
        val result = PatternBacktestEngine.runAdaptive(
            bars = variedBars(180),
            maxHorizonBars = 6,
            bullish = true,
            minimumSignalGapBars = 7
        ) { signalIndex -> signalIndex % 8 == 0 }

        assertTrue(!result.sufficientlyTested)
        assertTrue(result.trainingSamples < PatternBacktestEngine.MIN_ADAPTIVE_TRAINING ||
            result.testSamples < PatternBacktestEngine.MIN_ADAPTIVE_TEST)
    }

    @Test fun incompleteTailHorizonsAreExcludedFromTradeStatistics() {
        val rows = bars(40)
        val result = PatternBacktestEngine.run(rows, 5) { i ->
            if (i == 37) PatternBacktestEngine.Levels(100.0, 95.0, 105.0, true) else null
        }
        assertEquals(0, result.sampleCount)
    }

    @Test fun adaptiveCalibrationExcludesRightCensoredTailSignals() {
        val rows = variedBars(120)
        val result = PatternBacktestEngine.runAdaptive(
            bars = rows,
            maxHorizonBars = 10,
            bullish = true,
            minimumSignalGapBars = 1
        ) { signalIndex -> signalIndex >= 110 }
        assertEquals(0, result.trainingSamples)
        assertEquals(0, result.testSamples)
    }

    @Test fun monteCarloUsesRequestedPathCountAndIsReproducible() {
        val rows = variedBars(180)
        val first = PatternBacktestEngine.runMonteCarlo(
            bars = rows,
            bullish = true,
            horizonBars = 12,
            entryPrice = rows.last().close,
            targetPrice = rows.last().close * 1.04,
            stopPrice = rows.last().close * 0.96,
            pathCountPerModel = 100_000,
            seed = 12345
        )!!
        val second = PatternBacktestEngine.runMonteCarlo(
            bars = rows,
            bullish = true,
            horizonBars = 12,
            entryPrice = rows.last().close,
            targetPrice = rows.last().close * 1.04,
            stopPrice = rows.last().close * 0.96,
            pathCountPerModel = 100_000,
            seed = 12345
        )!!

        assertEquals(200_000, first.totalPaths)
        assertEquals(100_000, first.historicalPaths)
        assertEquals(100_000, first.statisticalPaths)
        assertEquals(200_000, first.targetFirst + first.stopFirst + first.unresolved)
        assertEquals(100.0, first.targetProbabilityPct + first.stopProbabilityPct +
            first.unresolvedProbabilityPct, 1e-9)
        assertEquals(first.targetProbabilityPct, second.targetProbabilityPct, 0.0)
        assertEquals(first.stopProbabilityPct, second.stopProbabilityPct, 0.0)
        assertEquals(first.expectedReturnPct, second.expectedReturnPct, 0.0)
        assertEquals(100_000, first.historicalModel.paths)
        assertEquals(100_000, first.garchModel.paths)
        assertEquals(100.0, first.historicalModel.targetProbabilityPct + first.historicalModel.stopProbabilityPct + first.historicalModel.unresolvedProbabilityPct, 1e-9)
        assertEquals(100.0, first.garchModel.targetProbabilityPct + first.garchModel.stopProbabilityPct + first.garchModel.unresolvedProbabilityPct, 1e-9)
        assertEquals(first.historicalModel.p1TerminalReturnPct, second.historicalModel.p1TerminalReturnPct, 0.0)
        assertEquals(first.garchModel.p99TerminalReturnPct, second.garchModel.p99TerminalReturnPct, 0.0)
        assertTrue(first.historicalModel.p1TerminalReturnPct <= first.historicalModel.p50TerminalReturnPct)
        assertTrue(first.historicalModel.p50TerminalReturnPct <= first.historicalModel.p99TerminalReturnPct)
        assertTrue(first.garchModel.p1TerminalReturnPct <= first.garchModel.p50TerminalReturnPct)
        assertTrue(first.garchModel.p50TerminalReturnPct <= first.garchModel.p99TerminalReturnPct)
    }

    @Test fun monteCarloExposesUnresolvedDistributionTailRiskAndSamplingIntervals() {
        val rows = variedBars(260)
        val result = PatternBacktestEngine.runMonteCarlo(
            bars = rows, bullish = true, horizonBars = 20,
            entryPrice = rows.last().close,
            targetPrice = rows.last().close * 1.50,
            stopPrice = rows.last().close * 0.50,
            pathCountPerModel = 1_000, seed = 77
        ) ?: error("Expected Monte Carlo result")
        listOf(result.historicalModel, result.garchModel).forEach { model ->
            assertEquals(model.paths, model.targetFirst + model.stopFirst + model.unresolved)
            assertTrue(model.p5TerminalReturnPct <= model.p95TerminalReturnPct)
            assertTrue(model.cvar5TerminalReturnPct <= model.p5TerminalReturnPct)
            assertTrue(model.cvar1TerminalReturnPct <= model.p1TerminalReturnPct)
            assertTrue(model.cvar1TerminalReturnPct <= model.cvar5TerminalReturnPct)
            assertTrue(model.targetProbabilityLower95Pct <= model.targetProbabilityUpper95Pct)
            assertTrue(model.stopProbabilityLower95Pct <= model.stopProbabilityUpper95Pct)
            assertTrue(model.unresolvedAverageReturnPct != null)
            assertTrue(model.unresolvedMedianReturnPct != null)
            assertTrue(model.unresolvedP5ReturnPct!! <= model.unresolvedP95ReturnPct!!)
            assertTrue(model.unresolvedProfitablePct!! in 0.0..100.0)
        }
    }

    @Test fun monteCarloKeepsExtendedOutcomesSeparateAndUsesChronologicalHoldout() {
        val rows = variedBars(300)
        val result = PatternBacktestEngine.runMonteCarlo(
            bars = rows, bullish = true, horizonBars = 8,
            entryPrice = rows.last().close,
            targetPrice = rows.last().close * 1.80,
            stopPrice = rows.last().close * 0.20,
            pathCountPerModel = 500, seed = 2026
        ) ?: error("Expected Monte Carlo result")
        listOf(result.historicalModel, result.garchModel).forEach { model ->
            assertEquals(model.unresolved, model.extendedTargetFirst +
                model.extendedStopFirst + model.extendedStillUnresolved)
            assertEquals(16, model.extendedHorizonBars)
        }
        assertTrue(result.calibrationTrainingBars > 0)
        assertTrue(result.calibrationHoldoutBars > 0)
        assertEquals(rows.size - 1, result.calibrationTrainingBars +
            result.calibrationHoldoutBars)
        assertTrue(result.trainingVolatilityPct > 0.0)
        assertTrue(result.holdoutVolatilityPct >= 0.0)
        assertTrue(result.holdoutVolatilityRatio.isFinite())
        assertTrue(result.holdoutWithinP5P95Pct in 0.0..100.0)
        assertTrue(result.holdoutWithinP1P99Pct in 0.0..100.0)
        assertTrue(result.holdoutPositiveReturnPct in 0.0..100.0)
    }

    @Test fun monteCarloRefusesInsufficientHistoryAndInvalidBarriers() {
        val rows = variedBars(35)
        assertEquals(null, PatternBacktestEngine.runMonteCarlo(
            rows, true, 10, rows.last().close, rows.last().close * 1.04,
            rows.last().close * 0.96, pathCountPerModel = 10_000
        ))
        assertEquals(null, PatternBacktestEngine.runMonteCarlo(
            variedBars(100), true, 10, 100.0, 95.0, 105.0, pathCountPerModel = 10_000
        ))
    }

}