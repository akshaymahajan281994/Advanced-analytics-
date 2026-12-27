package com.akshay.nseema

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StockIntelligenceTest {
    @Test fun marketRegimeUsesValidBreadthAndNeutralBand() {
        val bullish = StockIntelligence.marketRegime(listOf(1.1 to 1.0, 1.2 to 1.0, 1.3 to 1.0, 0.9 to 1.0))
        assertEquals(StockIntelligence.Regime.BULLISH, bullish.regime)
        assertEquals(75.0, bullish.bullishBreadthPct, 1e-9)
        val mixed = StockIntelligence.marketRegime(listOf(1.1 to 1.0, 0.9 to 1.0))
        assertEquals(StockIntelligence.Regime.MIXED, mixed.regime)
    }

    @Test fun missingFactorIsExcludedAndWeightsAreRenormalized() {
        val result = StockIntelligence.score(
            StockIntelligence.Factors(80.0, null, 70.0, 60.0, 50.0, 90.0)
        )
        assertEquals(82, result.availableWeight)
        assertEquals(69, result.total)
        assertEquals(82, result.coveragePct)
        assertFalse(result.breakdown.containsKey("Relative strength"))
    }

    @Test fun directionalEmaScoreRewardsBullishAlignmentAndPricePosition() {
        val bullish = StockIntelligence.emaTrendScore(
            close = 120.0, ema20 = 115.0, ema50 = 110.0, ema200 = 100.0,
            goldenCross = true, deathCross = false,
            breakoutConfirmed = true, breakdownConfirmed = false,
            relativeVolume = 2.0, bullish = true
        )
        val bearish = StockIntelligence.emaTrendScore(
            close = 120.0, ema20 = 115.0, ema50 = 110.0, ema200 = 100.0,
            goldenCross = true, deathCross = false,
            breakoutConfirmed = true, breakdownConfirmed = false,
            relativeVolume = 2.0, bullish = false
        )
        assertTrue(bullish.total > bearish.total)
        assertEquals(100, bullish.coveragePct)
        assertEquals(100, bullish.breakdown["EMA alignment"])
    }

    @Test fun directionalEmaScoreExcludesMissingInputsAndRewardsBearishStructure() {
        val bearish = StockIntelligence.emaTrendScore(
            close = 80.0, ema20 = 85.0, ema50 = 90.0, ema200 = 100.0,
            goldenCross = false, deathCross = true,
            breakoutConfirmed = false, breakdownConfirmed = true,
            relativeVolume = null, bullish = false
        )
        assertEquals(100, bearish.total)
        assertEquals(100, bearish.coveragePct)
        assertFalse(bearish.breakdown.containsKey("Relative volume"))
    }

    @Test fun noEmaHistoryProducesNoMisleadingScore() {
        val result = StockIntelligence.emaTrendScore(
            close = 100.0, ema20 = null, ema50 = null, ema200 = null,
            goldenCross = false, deathCross = false,
            breakoutConfirmed = false, breakdownConfirmed = false,
            relativeVolume = null, bullish = true
        )
        assertEquals(0, result.total)
        assertEquals(0, result.coveragePct)
    }

    @Test fun horizonRulesRejectInsufficientSetupAndData() {
        val result = StockIntelligence.assess(
            StockIntelligence.Horizon.SWING, 90, 35.0, 2.0,
            trendAligned = true, confirmedSetup = false, dataAvailable = true
        )
        assertFalse(result.eligible)
        assertTrue(result.reasons.contains("No confirmed setup"))
    }

    @Test fun allSixFactorsProduceFullCoverageAndClampOutOfRangeValues() {
        val result = StockIntelligence.score(
            StockIntelligence.Factors(120.0, -10.0, 70.0, 60.0, 50.0, 90.0)
        )
        assertEquals(100, result.availableWeight)
        assertEquals(100, result.coveragePct)
        assertEquals(61, result.total)
        assertEquals(100, result.breakdown["Trend"])
        assertEquals(0, result.breakdown["Relative strength"])
    }

    @Test fun nonFiniteHorizonInputsAreRejected() {
        val result = StockIntelligence.assess(
            StockIntelligence.Horizon.INTRADAY, 90, Double.NaN, Double.NaN,
            trendAligned = true, confirmedSetup = true, dataAvailable = true
        )
        assertFalse(result.eligible)
        assertTrue(result.reasons.contains("Intraday trend strength below threshold"))
        assertTrue(result.reasons.contains("Intraday participation not confirmed"))
    }

    @Test fun intradayRequiresDirectionalTrendAlignment() {
        val result = StockIntelligence.assess(
            StockIntelligence.Horizon.INTRADAY, 90, 30.0, 2.0,
            trendAligned = false, confirmedSetup = true, dataAvailable = true
        )
        assertFalse(result.eligible)
        assertTrue(result.reasons.contains("Intraday trend is mixed or unavailable"))
    }

    @Test fun marketRegimeUsesSixtyPercentDirectionalThreshold() {
        val atThreshold = StockIntelligence.marketRegime(
            listOf(1.1 to 1.0, 1.2 to 1.0, 0.9 to 1.0, 0.8 to 1.0, 1.0 to 1.0)
        )
        assertEquals(StockIntelligence.Regime.MIXED, atThreshold.regime)
        val aboveThreshold = StockIntelligence.marketRegime(
            listOf(1.1 to 1.0, 1.2 to 1.0, 1.3 to 1.0, 0.8 to 1.0, 0.9 to 1.0)
        )
        assertEquals(StockIntelligence.Regime.BULLISH, aboveThreshold.regime)
    }

    @Test fun allMissingFactorsProduceZeroCoverageRatherThanFalseConfidence() {
        val result = StockIntelligence.score(
            StockIntelligence.Factors(null, null, null, null, null, null)
        )
        assertEquals(0, result.total)
        assertEquals(0, result.availableWeight)
        assertEquals(0, result.coveragePct)
        assertTrue(result.breakdown.isEmpty())
    }

    @Test fun emptyOrInvalidBreadthIsUnavailableAndMixed() {
        val result = StockIntelligence.marketRegime(
            listOf(Double.NaN to 10.0, 100.0 to 0.0, -1.0 to 10.0)
        )
        assertEquals(StockIntelligence.Regime.MIXED, result.regime)
        assertEquals(0, result.sampleSize)
    }

    private fun horizonFrame(label:String,signal:String="Bullish",candles:Int=250,adx:Double=28.0,rv:Double=1.8,setup:Boolean=true,ema20:Double=110.0,ema50:Double=105.0,ema200:Double=100.0,close:Double=115.0)=
        StockIntelligence.HorizonFrame(label,signal,candles,close,ema20,ema50,ema200,adx,rv,setup,false)

    @Test fun intradayUsesPrimarySetupAndSeparateConfirmationRatherThanAveraging() {
        val result=StockIntelligence.assessIntraday(
            horizonFrame("30 Min",setup=true),horizonFrame("1 Hour"),
            horizonFrame("2 Hour"),horizonFrame("4 Hour")
        )
        assertTrue(result.eligible)
        assertEquals("BULLISH",result.direction)
        assertEquals(100,result.coveragePct)
    }

    @Test fun horizonEngineRejectsEma200WarmupEvenWhenFiftyCandlesExist() {
        val result=StockIntelligence.assessIntraday(
            horizonFrame("30 Min",candles=119),horizonFrame("1 Hour",candles=250),
            horizonFrame("2 Hour",candles=250),horizonFrame("4 Hour",candles=250)
        )
        assertFalse(result.eligible)
        assertTrue(result.reasons.any{it.contains("250 completed candles")})
    }

    @Test fun horizonEngineRequiresDirectionMatchedBearishBreakdown() {
        val bearish=horizonFrame("Daily",signal="Bearish",setup=false,ema20=90.0,ema50=95.0,ema200=100.0)
        val weekly=horizonFrame("Weekly",signal="Bearish",setup=false,ema20=90.0,ema50=95.0,ema200=100.0)
        val result=StockIntelligence.assessSwing(bearish,weekly)
        assertFalse(result.eligible)
        assertTrue(result.reasons.any{it.contains("direction-matched confirmed breakout/breakdown",ignoreCase=true)})
    }

    @Test fun swingUsesDailyVolumeAndWeeklyConfirmationWithoutAveraging() {
        val daily=horizonFrame("Daily",rv=0.8)
        val weekly=horizonFrame("Weekly",rv=2.0,setup=false)
        val result=StockIntelligence.assessSwing(daily,weekly)
        assertTrue(result.reasons.any{it.contains("Daily relative volume")})
        assertFalse(result.reasons.any{it.contains("direction-matched confirmed setup",ignoreCase=true)})
    }

    @Test fun positionalUsesWeeklyAsPrimaryAndMonthlyAsConfirmation() {
        val weekly=horizonFrame("Weekly",setup=true)
        val monthly=horizonFrame("Monthly",setup=false,rv=0.1)
        val result=StockIntelligence.assessPositional(weekly,monthly)
        assertTrue(result.eligible)
        assertEquals(100,result.coveragePct)
    }

    @Test fun swingWeeklyConfirmationNeedsOnlyFiftyTwoCandlesAndEma50() {
        val daily=horizonFrame("Daily",candles=250,setup=true)
        val weekly=horizonFrame("Weekly",candles=52,setup=false,ema200=Double.NaN)
        val result=StockIntelligence.assessSwing(daily,weekly)
        assertTrue(result.reasons.joinToString(),result.eligible)
    }

    @Test fun positionalMonthlyConfirmationNeedsOnlyTwentyFourCandlesAndEma20() {
        val weekly=horizonFrame("Weekly",candles=104,setup=true,ema200=Double.NaN)
        val monthly=horizonFrame("Monthly",candles=24,setup=false,ema50=Double.NaN,ema200=Double.NaN)
        val result=StockIntelligence.assessPositional(weekly,monthly)
        assertTrue(result.reasons.joinToString(),result.eligible)
    }

    @Test fun missingTwoHourAndFourHourContextDoesNotBlockIntradaySetup() {
        val result=StockIntelligence.assessIntraday(
            horizonFrame("30 Min"),horizonFrame("1 Hour"),
            horizonFrame("2 Hour",candles=20,ema50=Double.NaN,ema200=Double.NaN),
            horizonFrame("4 Hour",candles=20,ema50=Double.NaN,ema200=Double.NaN)
        )
        assertTrue(result.reasons.joinToString(),result.eligible)
    }

    @Test fun positionalGateRequiresHigherScoreAndTrendAlignment() {
        val result = StockIntelligence.assess(
            StockIntelligence.Horizon.POSITIONAL, 72, 30.0, 1.0,
            trendAligned = false, confirmedSetup = true, dataAvailable = true
        )
        assertFalse(result.eligible)
        assertTrue(result.reasons.any { it.contains("score below 75") })
        assertTrue(result.reasons.any { it.contains("not aligned") })
    }

    @Test fun emaScoreIsUnavailableWhenEmaHistoryIsMissingEvenWithVolume() {
        val result = StockIntelligence.emaTrendScore(
            close = 100.0, ema20 = null, ema50 = null, ema200 = null,
            goldenCross = false, deathCross = false,
            breakoutConfirmed = false, breakdownConfirmed = false,
            relativeVolume = 2.0, bullish = true
        )
        assertEquals(0, result.total)
        assertEquals(0, result.availableWeight)
        assertEquals(0, result.coveragePct)
    }

    @Test fun horizonScoreIncludesMissingConfirmedSetupAsZeroWeightContribution() {
        val daily = horizonFrame("Daily", setup = false)
        val weekly = horizonFrame("Weekly", setup = false)
        val result = StockIntelligence.assessSwing(daily, weekly)
        assertEquals(100, result.coveragePct)
        assertEquals(64, result.qualityScore)
        assertTrue(result.reasons.any { it.contains("No direction-matched confirmed") })
    }

    @Test fun intradayContextConflictIsReportedAsWarningNotEligibilityReason() {
        val result = StockIntelligence.assessIntraday(
            horizonFrame("30 Min"),
            horizonFrame("1 Hour"),
            horizonFrame("2 Hour", ema20=90.0, ema50=95.0, ema200=100.0, close=80.0),
            horizonFrame("4 Hour")
        )
        assertTrue(result.warnings.any { it.contains("context conflicts") })
        assertFalse(result.reasons.any { it.contains("context conflicts") })
    }
}
