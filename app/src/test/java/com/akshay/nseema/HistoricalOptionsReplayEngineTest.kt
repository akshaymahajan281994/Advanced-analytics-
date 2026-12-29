package com.akshay.nseema

import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoricalOptionsReplayEngineTest {
    @Test
    fun openPositionsSettleAtExpiryIntrinsicValue() {
        val start = LocalDate.parse("2024-01-01")
        val underlying = (0 until 90).map { index ->
            val close = if (index < 50) 100.0 else 100.0 + (index - 49) * 0.8
            OptionCandle(
                timestamp = start.plusDays(index.toLong()).toString() + "T15:30:00+05:30",
                open = close,
                high = close + 0.5,
                low = close - 0.5,
                close = close,
                volume = 1000.0
            )
        }
        val strikes = listOf(90.0, 95.0, 100.0, 105.0, 110.0, 115.0, 120.0)
        val contracts = strikes.flatMap { strike ->
            listOf("CE", "PE").map { right ->
                val key = "$right:$strike"
                HistoricalOptionsReplayEngine.ContractSeries(
                    key = key,
                    right = right,
                    strike = strike,
                    lotSize = 1,
                    candles = underlying.map { bar ->
                        OptionCandle(bar.timestamp, 5.0, 5.2, 4.8, 5.0, 100.0)
                    }
                )
            }
        }

        val summary = HistoricalOptionsReplayEngine.replay(
            expiry = "2024-03-30",
            timeframe = "INTRADAY",
            underlyingInput = underlying,
            contractInput = contracts,
            quantityLots = 1,
            targetRiskMultiple = 1000.0,
            stopRiskMultiple = 1000.0,
            maxHoldBars = 1000
        )

        assertFalse("Synthetic test should generate at least one EMA-cross trade", summary.trades.isEmpty())
        assertTrue(
            "Every position still open at expiry must settle using intrinsic value",
            summary.trades.all { it.exitReason.contains("EXPIRY SETTLEMENT") }
        )
    }

    @Test
    fun replayReportsActualOptionCoverage() {
        val start = LocalDate.parse("2024-01-01")
        val bars = (0 until 60).map { index ->
            val close = 100.0 + index * 0.1
            OptionCandle(start.plusDays(index.toLong()).toString(), close, close + 1, close - 1, close)
        }
        val contract = HistoricalOptionsReplayEngine.ContractSeries(
            "CE:100", "CE", 100.0, 1,
            bars.map { OptionCandle(it.timestamp, 2.0, 2.2, 1.8, 2.0) }
        )
        val summary = HistoricalOptionsReplayEngine.replay(
            "2024-03-01", "POSITIONAL", bars, listOf(contract)
        )

        assertTrue(summary.coverageNote.contains("valid option candles"))
        assertTrue(summary.coverageNote.contains("synchronized contracts"))
    }
}
