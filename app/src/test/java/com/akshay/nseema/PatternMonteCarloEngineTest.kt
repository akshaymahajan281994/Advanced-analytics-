package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternMonteCarloEngineTest {
    private val returns = List(120) { i ->
        val cycle = (i % 9 - 4) * 0.0015
        cycle + if (i % 17 == 0) -0.008 else 0.0
    }

    @Test fun reportsTwoIndependentMethodsAndAllVolatilityScenarios() {
        val result = PatternMonteCarloEngine.run(
            100.0, 105.0, 95.0,
            PatternMonteCarloEngine.MarketContext(returns, returns, returns),
            paths = 500, horizonBars = 10, seed = 7L
        )
        assertEquals("Historical block resampling", result.historicalBlock.method)
        assertEquals("Parametric return model", result.parametric.method)
        assertEquals(500, result.historicalBlock.paths)
        assertEquals(3, result.historicalBlock.scenarios.size)
        assertTrue(result.parametric.niftyInputUsed)
        assertTrue(result.parametric.sectorInputUsed)
    }

    @Test fun factorModelKeepsOriginalRowAlignmentWhenInvalidStockReturnsAreFiltered() {
        val stock = listOf(Double.NaN, 0.010, -0.006, 0.014, -0.009, 0.008,
            -0.004, 0.012, -0.007, 0.006, -0.003, 0.011)
        val nifty = listOf(0.020, 0.008, -0.004, 0.012, -0.011, 0.006,
            -0.002, 0.010, -0.009, 0.004, -0.001, 0.009)
        val sector = listOf(-0.010, 0.006, -0.008, 0.011, -0.005, 0.009,
            -0.003, 0.007, -0.006, 0.005, -0.002, 0.008)
        val aligned = PatternMonteCarloEngine.run(
            100.0, 105.0, 95.0,
            PatternMonteCarloEngine.MarketContext(stock, nifty, sector),
            paths = 200, horizonBars = 5, seed = 19L
        )
        val clean = PatternMonteCarloEngine.run(
            100.0, 105.0, 95.0,
            PatternMonteCarloEngine.MarketContext(stock.drop(1), nifty.drop(1), sector.drop(1)),
            paths = 200, horizonBars = 5, seed = 19L
        )
        assertEquals(clean.parametric.niftyBeta, aligned.parametric.niftyBeta, 1e-12)
        assertEquals(clean.parametric.sectorBeta, aligned.parametric.sectorBeta, 1e-12)
        assertEquals(clean.parametric.pairedObservations, aligned.parametric.pairedObservations)
    }

    @Test fun simulationIsReproducibleForSameSeed() {
        val input = PatternMonteCarloEngine.MarketContext(returns)
        val a = PatternMonteCarloEngine.run(100.0, 105.0, 95.0, input, 300, 5, 3, 123L)
        val b = PatternMonteCarloEngine.run(100.0, 105.0, 95.0, input, 300, 5, 3, 123L)
        assertEquals(a, b)
    }

    @Test fun validatesInputsAndRetainsCrossingAndInsideStatistics() {
        val result = PatternMonteCarloEngine.run(
            100.0, 101.0, 99.0, PatternMonteCarloEngine.MarketContext(returns),
            300, 10, 3, 4L
        )
        val stats = result.historicalBlock.scenarios.getValue(PatternMonteCarloEngine.Scenario.CURRENT).crossing
        assertTrue(stats.upperTouch >= 0)
        assertTrue(stats.lowerTouch >= 0)
        assertTrue(stats.remainsInsideAtEnd >= 0)
        assertFalse(result.limitations.isEmpty())
    }
}
