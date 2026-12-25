package com.akshay.nseema

import org.junit.Assert.*
import org.junit.Test

class CandlestickPatternEngineTest {
    private fun c(i:Int,o:Double,h:Double,l:Double,close:Double,volume:Double=1000.0)=
        CandlestickPatternEngine.Candle(1_700_000_000_000L+i*60_000L,o,h,l,close,volume)
    private fun types(vararg candles:CandlestickPatternEngine.Candle)=
        CandlestickPatternEngine.detect(candles.toList()).map{it.type}.toSet()
    private fun downtrend():List<CandlestickPatternEngine.Candle> =
        (0..5).map{val close=110.0-it*2; c(it,close+0.5,close+0.8,close-0.5,close,800.0)}
    private fun uptrend():List<CandlestickPatternEngine.Candle> =
        (0..5).map{val close=100.0+it*2; c(it,close-0.5,close+0.5,close-0.8,close,800.0)}

    @Test fun detectsBullishAndBearishEngulfing() {
        assertTrue(CandlestickPatternEngine.Type.BULLISH_ENGULFING in types(
            c(0,10.0,10.2,8.8,9.0),c(1,8.7,10.5,8.5,10.3)))
        assertTrue(CandlestickPatternEngine.Type.BEARISH_ENGULFING in types(
            c(0,9.0,10.2,8.8,10.0),c(1,10.3,10.5,8.5,8.7)))
    }

    @Test fun distinguishesHammerFromHangingManByTrend() {
        val down=downtrend()+c(6,98.0,99.0,97.8,98.8,2200.0)
        val up=uptrend()+c(6,110.8,114.0,109.8,110.0,2200.0)
        assertTrue(CandlestickPatternEngine.Type.HAMMER in types(*down.toTypedArray()))
        assertTrue(CandlestickPatternEngine.Type.HANGING_MAN in types(*up.toTypedArray()))
    }

    @Test fun distinguishesInvertedHammerFromShootingStarByTrend() {
        val down=downtrend()+c(6,98.0,102.0,97.8,98.8,1800.0)
        val up=uptrend()+c(6,110.8,114.0,109.8,110.0,1800.0)
        assertTrue(CandlestickPatternEngine.Type.INVERTED_HAMMER in types(*down.toTypedArray()))
        assertTrue(CandlestickPatternEngine.Type.SHOOTING_STAR in types(*up.toTypedArray()))
    }

    @Test fun confirmsHammerOnlyAfterFollowingCompletedCandleClosesAboveHigh() {
        val base=downtrend()+c(6,99.0,100.0,98.8,99.5)
        val candidate=base+c(7,98.0,98.2,94.0,98.8)
        val confirmation=candidate+c(8,99.0,103.0,98.8,102.5)
        val hit=CandlestickPatternEngine.detect(confirmation).firstOrNull{
            it.type==CandlestickPatternEngine.Type.HAMMER&&it.confirmation==CandlestickPatternEngine.Confirmation.CONFIRMED
        }
        assertNotNull(hit)
        assertEquals(7,hit!!.startIndex)
        assertEquals(8,hit.endIndex)
        val noConfirm=CandlestickPatternEngine.detect(candidate).filter{it.type==CandlestickPatternEngine.Type.HAMMER}
        assertTrue(noConfirm.none{it.confirmation==CandlestickPatternEngine.Confirmation.CONFIRMED})
    }

    @Test fun detectsMorningAndEveningStars() {
        assertTrue(CandlestickPatternEngine.Type.MORNING_STAR in types(
            c(0,12.0,12.2,9.8,10.0),c(1,10.1,10.4,9.9,10.2),c(2,10.3,11.8,10.2,11.5)))
        assertTrue(CandlestickPatternEngine.Type.EVENING_STAR in types(
            c(0,10.0,12.2,9.8,12.0),c(1,11.9,12.1,11.6,11.8),c(2,11.7,11.8,10.2,10.5)))
    }

    @Test fun detectsPiercingDarkCloudHaramiAndInsideBar() {
        assertTrue(CandlestickPatternEngine.Type.PIERCING_PATTERN in types(
            c(0,12.0,12.2,9.8,10.0),c(1,9.5,11.2,9.3,11.2)))
        assertTrue(CandlestickPatternEngine.Type.DARK_CLOUD_COVER in types(
            c(0,10.0,12.2,9.8,12.0),c(1,12.5,12.7,10.5,10.8)))
        assertTrue(CandlestickPatternEngine.Type.BULLISH_HARAMI in types(
            c(0,12.0,12.2,9.8,10.0),c(1,10.5,10.8,10.2,10.6)))
        assertTrue(CandlestickPatternEngine.Type.INSIDE_BAR in types(
            c(0,10.0,12.0,8.0,11.0),c(1,10.5,11.5,8.5,10.8)))
    }

    @Test fun detectsTweezersAndThreeCandleContinuation() {
        assertTrue(CandlestickPatternEngine.Type.TWEEZER_BOTTOM in types(
            c(0,12.0,12.2,9.0,10.0),c(1,10.0,11.2,9.0,11.0)))
        assertTrue(CandlestickPatternEngine.Type.THREE_WHITE_SOLDIERS in types(
            c(0,10.0,11.2,9.9,11.0),c(1,11.0,12.2,10.9,12.0),c(2,12.0,13.2,11.9,13.0)))
    }

    @Test fun contextScoreUsesTrendVolumeRsiAndSupport() {
        val candles=downtrend().toMutableList()
        candles[5]=candles[5].copy(volume=2500.0)
        candles += c(6,98.0,98.2,94.0,98.8,3000.0)
        val detection=CandlestickPatternEngine.detect(candles).first{it.type==CandlestickPatternEngine.Type.HAMMER}
        assertEquals(CandlestickPatternEngine.Trend.DOWNTREND,detection.trend)
        assertTrue(detection.relativeVolume!!>1.0)
        assertTrue(detection.confidence in 40..100)
        assertTrue(detection.context.contains("RSI"))
    }

    @Test fun rejectsInvalidDataAndIsDeterministic() {
        val valid=listOf(c(0,10.0,10.5,9.5,10.2),c(1,10.2,11.0,10.0,10.8))
        assertEquals(CandlestickPatternEngine.detect(valid),CandlestickPatternEngine.detect(valid))
        assertTrue(CandlestickPatternEngine.detect(listOf(valid[0],valid[1].copy(high=9.0))).isEmpty())
    }
}
