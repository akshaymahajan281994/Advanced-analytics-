package com.akshay.nseema

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FnoDecisionEngineTest {
    @Test fun classifiesPriceAndOiTogether() {
        assertEquals(FnoDecisionEngine.PositionSignal.LONG_BUILDUP, FnoDecisionEngine.classifyPosition(1.0, 100.0))
        assertEquals(FnoDecisionEngine.PositionSignal.SHORT_BUILDUP, FnoDecisionEngine.classifyPosition(-1.0, 100.0))
        assertEquals(FnoDecisionEngine.PositionSignal.SHORT_COVERING, FnoDecisionEngine.classifyPosition(1.0, -100.0))
        assertEquals(FnoDecisionEngine.PositionSignal.LONG_UNWINDING, FnoDecisionEngine.classifyPosition(-1.0, -100.0))
        assertEquals(FnoDecisionEngine.PositionSignal.UNCLASSIFIED, FnoDecisionEngine.classifyPosition(0.01, 100.0))
    }

    @Test fun profilesKeepIntradayAndPositionalSeparate() {
        val intraday = FnoDecisionEngine.profile(FnoDecisionEngine.Horizon.INTRADAY)
        val positional = FnoDecisionEngine.profile(FnoDecisionEngine.Horizon.POSITIONAL)
        assertTrue(intraday.primaryTimeframes.contains("5m"))
        assertTrue(!intraday.primaryTimeframes.contains("Daily"))
        assertTrue(positional.primaryTimeframes.contains("Daily"))
        assertTrue(positional.confirmationTimeframes.contains("Weekly"))
    }

    @Test fun insufficientInputsNeverForceDirection() {
        val report = FnoDecisionEngine.analyse(
            JSONArray(), 100.0, FnoDecisionEngine.Horizon.INTRADAY,
            FnoDecisionEngine.CandleContext(trendScore = 80.0)
        )
        assertEquals(FnoDecisionEngine.Direction.INSUFFICIENT_DATA, report.direction)
        assertEquals(null, report.evidenceScore)
        assertTrue(report.warnings.isNotEmpty())
    }

    @Test fun directionRequiresMultipleIndependentEvidenceGroups() {
        val report = FnoDecisionEngine.analyse(
            JSONArray(), 100.0, FnoDecisionEngine.Horizon.POSITIONAL,
            FnoDecisionEngine.CandleContext(
                trendScore = 85.0, momentumScore = 75.0, volumeConfirmation = 80.0,
                sectorScore = 70.0, indexScore = 75.0, atr = 2.0,
                realisedVolatilityAnnual = 25.0
            )
        )
        assertEquals(FnoDecisionEngine.Direction.BULLISH, report.direction)
        assertEquals(5, report.dataCoverage)
        assertTrue(report.scenarios.isNotEmpty())
    }

    @Test fun neutralAndConflictingEvidenceDoesNotCreateTradeDirection() {
        val report = FnoDecisionEngine.analyse(
            JSONArray(), 100.0, FnoDecisionEngine.Horizon.INTRADAY,
            FnoDecisionEngine.CandleContext(
                trendScore = 85.0, momentumScore = 80.0, volumeConfirmation = 75.0,
                sectorScore = 20.0, indexScore = 15.0
            )
        )
        assertEquals(FnoDecisionEngine.Direction.CONFLICTED, report.direction)
        assertTrue(report.contracts.isEmpty())
    }
}
