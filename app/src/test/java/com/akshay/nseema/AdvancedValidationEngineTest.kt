package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedValidationEngineTest {
    private fun bars(size: Int = 500): List<PatternBacktestEngine.Bar> =
        List(size) { i ->
            val close = 100.0 + i * 0.025 + kotlin.math.sin(i * 0.17) * 1.8
            PatternBacktestEngine.Bar(
                timestamp = "2024-%02d-%04d".format((i / 28) + 1, i),
                open = close - 0.08,
                high = close + 0.75 + (i % 3) * 0.04,
                low = close - 0.72 - (i % 4) * 0.03,
                close = close
            )
        }

    private fun trades(rows: List<PatternBacktestEngine.Bar>, count: Int = 40) =
        (0 until count).map { n ->
            val signal = 30 + n * 6
            val exit = signal + 4
            val win = n % 3 != 0
            PatternBacktestEngine.Trade(
                signalTimestamp = rows[signal].timestamp,
                exitTimestamp = rows[exit].timestamp,
                entry = 100.0,
                stop = 99.0,
                target = 102.0,
                favourablePct = if (win) 2.4 else 0.8,
                adversePct = if (win) 0.5 else 1.3,
                outcome = if (win) "WIN" else "LOSS",
                barsHeld = 4,
                signalAtrPct = 1.2,
                grossReturnPct = if (win) 1.2 else -0.8,
                netReturnPct = if (win) 1.0 else -1.0
            )
        }

    @Test fun purgedWalkForwardProducesChronologicalFoldsAndRemovesOverlappingTrainingTrades() {
        val rows = bars()
        val report = AdvancedValidationEngine.evaluate(
            trades(rows), rows, horizonBars = 5, bootstrapIterations = 500, seed = 19
        )
        assertEquals(5, report.folds.size)
        assertTrue(report.folds.all { it.testSamples > 0 })
        assertTrue(report.folds.any { it.purgedTrainingSamples > 0 })
        assertTrue(report.folds.all { it.trainingSamples + it.purgedTrainingSamples >= it.trainingSamples })
        assertNotNull(report.wilsonLowerPct)
        assertNotNull(report.expectancyBootstrapLowerPct)
        assertNotNull(report.deflatedSharpeProbability)
        assertFalse(report.pboAvailable)
    }

    @Test fun frictionStressCannotImproveNetExpectancyAsCostsRise() {
        val rows = bars()
        val report = AdvancedValidationEngine.evaluate(trades(rows), rows, 5, bootstrapIterations = 500)
        assertEquals(4, report.stress.size)
        for (i in 1 until report.stress.size) {
            assertTrue(report.stress[i].expectancyPct!! <= report.stress[i - 1].expectancyPct!!)
        }
    }

    @Test fun dataIntegrityWarningsAreSurfacedAndBootstrapIsReproducible() {
        val rows = bars().toMutableList()
        rows[100] = rows[100].copy(timestamp = rows[99].timestamp)
        rows[150] = rows[150].copy(high = rows[150].low - 1.0)
        val sampleTrades = trades(bars())
        val first = AdvancedValidationEngine.evaluate(sampleTrades, rows, 5, bootstrapIterations = 500, seed = 77)
        val second = AdvancedValidationEngine.evaluate(sampleTrades, rows, 5, bootstrapIterations = 500, seed = 77)
        assertEquals(1, first.duplicateTimestamps)
        assertEquals(1, first.invalidCandles)
        assertEquals(first.expectancyBootstrapLowerPct, second.expectancyBootstrapLowerPct)
        assertTrue(first.status == "DATA QUALITY WARNING")
    }

    @Test fun pboIsNotInventedForOneStrategyConfiguration() {
        val rows = bars()
        val report = AdvancedValidationEngine.evaluate(trades(rows), rows, 5, bootstrapIterations = 500, candidateConfigurations = 1)
        assertFalse(report.pboAvailable)
    }
}
