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
        assertTrue(result.parametric.pairedObservations >= 10)
        assertTrue(result.parametric.niftyBeta.isFinite())
        assertTrue(result.parametric.sectorBeta.isFinite())
        assertTrue(result.parametric.niftyCorrelation in -1.0..1.0)
    }

    @Test fun misalignedInvalidFactorRowsAreDroppedAsPairs() {
        val nifty = returns.toMutableList().also { it[4] = Double.NaN }
        val sector = returns.toMutableList().also { it[8] = Double.POSITIVE_INFINITY }
        val result = PatternMonteCarloEngine.run(
            100.0, 105.0, 95.0,
            PatternMonteCarloEngine.MarketContext(returns, nifty, sector),
            paths = 200, horizonBars = 5, seed = 19L
        )
        assertEquals(118, result.parametric.pairedObservations)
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
