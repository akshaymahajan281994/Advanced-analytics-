package com.akshay.nseema

import java.time.OffsetDateTime
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PatternTimeframeRulesTest {
    private val now = OffsetDateTime.parse("2026-12-17T12:00:00+05:30")

    @Test fun timeframeIntervalsAndCacheKeysAreCanonical() {
        assertEquals(PatternTimeframeRules.Spec("minutes", 30, "minutes_30"), PatternTimeframeRules.spec("30 Min"))
        assertEquals(PatternTimeframeRules.spec("1 Hour"), PatternTimeframeRules.spec("60 Min"))
        assertEquals(PatternTimeframeRules.Spec("hours", 2, "hours_2"), PatternTimeframeRules.spec("2 Hour"))
        assertEquals(PatternTimeframeRules.Spec("hours", 4, "hours_4"), PatternTimeframeRules.spec("4 Hour"))
        assertEquals("weeks", PatternTimeframeRules.cacheUnit("Weekly"))
        assertEquals("months", PatternTimeframeRules.cacheUnit("Monthly"))
    }

    @Test fun readinessWindowIsOnePointFivePercentForEverySupportedTimeframe() {
        listOf("30 Min", "1 Hour", "60 Min", "2 Hour", "4 Hour", "Daily", "Weekly", "Monthly").forEach {
            assertEquals(1.5, ChartPatternEngine.maxReadyDistancePct(it), 0.0)
        }
    }

    @Test fun lookbackWindowsMatchEachPatternTimeframe() {
        val today = LocalDate.of(2026, 12, 17)
        assertEquals(today.minusDays(89), PatternTimeframeRules.lookbackStart("30 Min", today))
        assertEquals(today.minusDays(89), PatternTimeframeRules.lookbackStart("1 Hour", today))
        assertEquals(today.minusYears(3), PatternTimeframeRules.lookbackStart("Weekly", today))
        assertEquals(today.minusYears(10), PatternTimeframeRules.lookbackStart("Monthly", today))
        assertEquals(today.minusYears(3), PatternTimeframeRules.lookbackStart("Daily", today))
    }

    @Test fun activeCandleStartTracksEveryIntradayIntervalBoundary() {
        val cases = listOf(
            "30 Min" to "2026-12-17T13:45:00+05:30",
            "1 Hour" to "2026-12-17T13:15:00+05:30",
            "60 Min" to "2026-12-17T13:15:00+05:30",
            "2 Hour" to "2026-12-17T13:15:00+05:30",
            "4 Hour" to "2026-12-17T13:15:00+05:30"
        )
        cases.forEach { (label, expected) ->
            val actual = PatternTimeframeRules.activeCandleStartMillis(
                label, OffsetDateTime.parse("2026-12-17T14:00:00+05:30")
            )
            val expectedMillis = OffsetDateTime.parse(expected).toInstant().toEpochMilli()
            assertEquals("$label active candle start", expectedMillis, actual)
        }
    }

    @Test fun activeCalendarCandleStartSupportsDailyWeeklyAndMonthly() {
        val now = OffsetDateTime.parse("2026-12-17T11:00:00+05:30")
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val expected = mapOf(
            "Daily" to LocalDate.of(2026, 12, 17),
            "Weekly" to LocalDate.of(2026, 12, 14),
            "Monthly" to LocalDate.of(2026, 12, 1)
        )
        expected.forEach { (label, date) ->
            val millis = PatternTimeframeRules.activeCandleStartMillis(label, now)
            assertEquals(date.atStartOfDay(zone).toInstant().toEpochMilli(), millis)
        }
    }

    @Test fun noActiveCandleOutsideNseTradingSession() {
        listOf(
            "2026-12-17T09:14:59+05:30",
            "2026-12-17T15:30:00+05:30",
            "2026-12-19T11:00:00+05:30"
        ).forEach { timestamp ->
            assertEquals(null, PatternTimeframeRules.activeCandleStartMillis(
                "1 Hour", OffsetDateTime.parse(timestamp)
            ))
            assertEquals(null, PatternTimeframeRules.activeCandleStartMillis(
                "Daily", OffsetDateTime.parse(timestamp)
            ))
            assertEquals(null, PatternTimeframeRules.activeCandleStartMillis(
                "Weekly", OffsetDateTime.parse(timestamp)
            ))
            assertEquals(null, PatternTimeframeRules.activeCandleStartMillis(
                "Monthly", OffsetDateTime.parse(timestamp)
            ))
        }
    }

    @Test fun todaysDailyCandleBecomesCompletedOnlyAfterNseClose() {
        assertFalse(PatternTimeframeRules.isCompletedRow(
            "2026-12-23", "Daily", OffsetDateTime.parse("2026-12-23T15:29:59+05:30")
        ))
        assertTrue(PatternTimeframeRules.isCompletedRow(
            "2026-12-23", "Daily", OffsetDateTime.parse("2026-12-23T15:30:00+05:30")
        ))
    }

    @Test fun currentWeeklyCandleCompletesAfterFridayClose() {
        assertFalse(PatternTimeframeRules.isCompletedRow(
            "2026-12-21", "Weekly", OffsetDateTime.parse("2026-12-25T15:29:59+05:30")
        ))
        assertTrue(PatternTimeframeRules.isCompletedRow(
            "2026-12-21", "Weekly", OffsetDateTime.parse("2026-12-25T15:30:00+05:30")
        ))
    }

    @Test fun currentMonthlyCandleCompletesAfterLastWeekdayClose() {
        assertFalse(PatternTimeframeRules.isCompletedRow(
            "2026-12-01", "Monthly", OffsetDateTime.parse("2026-12-30T15:29:59+05:30")
        ))
        assertTrue(PatternTimeframeRules.isCompletedRow(
            "2026-12-01", "Monthly", OffsetDateTime.parse("2026-12-31T15:30:00+05:30")
        ))
    }

    @Test fun intradayBarsAreAcceptedOnlyAtOrAfterTheirExactClose() {
        assertFalse(PatternTimeframeRules.isCompletedRow("2026-12-17T11:30:00+05:30", "30 Min",
            OffsetDateTime.parse("2026-12-17T11:59:59+05:30")))
        assertTrue(PatternTimeframeRules.isCompletedRow("2026-12-17T11:30:00+05:30", "30 Min", now))
        assertFalse(PatternTimeframeRules.isCompletedRow("2026-12-17T11:00:00+05:30", "1 Hour",
            OffsetDateTime.parse("2026-12-17T11:59:59+05:30")))
        assertTrue(PatternTimeframeRules.isCompletedRow("2026-12-17T11:00:00+05:30", "1 Hour", now))
        assertFalse(PatternTimeframeRules.isCompletedRow("not-a-timestamp", "4 Hour", now))
    }

    @Test fun finalIntradayBarCompletesAtNseSessionCloseForEveryIntradayTimeframe() {
        val afterClose = OffsetDateTime.parse("2026-12-17T15:31:00+05:30")
        assertTrue(PatternTimeframeRules.isCompletedRow("2026-12-17T15:00:00+05:30", "30 Min", afterClose))
        assertTrue(PatternTimeframeRules.isCompletedRow("2026-12-17T15:00:00+05:30", "1 Hour", afterClose))
        assertTrue(PatternTimeframeRules.isCompletedRow("2026-12-17T14:00:00+05:30", "2 Hour", afterClose))
        assertTrue(PatternTimeframeRules.isCompletedRow("2026-12-17T13:00:00+05:30", "4 Hour", afterClose))
        val beforeClose = OffsetDateTime.parse("2026-12-17T15:29:59+05:30")
        assertFalse(PatternTimeframeRules.isCompletedRow("2026-12-17T15:00:00+05:30", "1 Hour", beforeClose))
    }

    @Test fun officialNseHolidayCalendarControlsTradingDaysAndWeeklyClose() {
        PatternTimeframeRules.clearMarketCalendarForTests()
        val calendar = org.json.JSONObject("""{
          "status":"success",
          "data":[
            {"date":"2026-12-25","holiday_type":"TRADING_HOLIDAY",
             "closed_exchanges":["NSE"],"open_exchanges":[]},
            {"date":"2026-12-31","holiday_type":"SPECIAL_TIMING",
             "closed_exchanges":[],"open_exchanges":[
               {"exchange":"NSE","start_time":1798688700000,"end_time":1798702200000}
             ]}
          ]
        }""")
        assertTrue(PatternTimeframeRules.installMarketCalendar(calendar))
        assertFalse(PatternTimeframeRules.isNseTradingDay(LocalDate.of(2026, 12, 25)))
        assertTrue(PatternTimeframeRules.isNseTradingDay(LocalDate.of(2026, 12, 24)))
        assertEquals(null, PatternTimeframeRules.activeCandleStartMillis(
            "Daily", OffsetDateTime.parse("2026-12-25T11:00:00+05:30")
        ))
        assertFalse(PatternTimeframeRules.isCompletedRow(
            "2026-12-21", "Weekly", OffsetDateTime.parse("2026-12-24T15:29:59+05:30")
        ))
        assertTrue(PatternTimeframeRules.isCompletedRow(
            "2026-12-21", "Weekly", OffsetDateTime.parse("2026-12-24T15:30:00+05:30")
        ))
    }

    @Test fun specialNseSessionCloseControlsDailyAndMonthlyCompletion() {
        PatternTimeframeRules.clearMarketCalendarForTests()
        val calendar = org.json.JSONObject("""{
          "status":"success",
          "data":[
            {"date":"2026-12-31","holiday_type":"SPECIAL_TIMING",
             "closed_exchanges":[],"open_exchanges":[
               {"exchange":"NSE","start_time":1798688700000,"end_time":1798702200000}
             ]}
          ]
        }""")
        assertTrue(PatternTimeframeRules.installMarketCalendar(calendar))
        assertFalse(PatternTimeframeRules.isCompletedRow(
            "2026-12-31", "Daily", OffsetDateTime.parse("2026-12-31T12:59:59+05:30")
        ))
        assertTrue(PatternTimeframeRules.isCompletedRow(
            "2026-12-31", "Daily", OffsetDateTime.parse("2026-12-31T13:00:00+05:30")
        ))
        assertTrue(PatternTimeframeRules.isCompletedRow(
            "2026-12-01", "Monthly", OffsetDateTime.parse("2026-12-31T13:00:00+05:30")
        ))
    }

    @Test fun dailyWeeklyAndMonthlyBarsMustHaveFullyElapsed() {
        assertTrue(PatternTimeframeRules.isCompletedRow("2026-12-16", "Daily", now))
        assertFalse(PatternTimeframeRules.isCompletedRow("2026-12-17", "Daily", now))
        assertTrue(PatternTimeframeRules.isCompletedRow("2026-12-07", "Weekly", now))
        assertFalse(PatternTimeframeRules.isCompletedRow("2026-12-14", "Weekly", now))
        assertTrue(PatternTimeframeRules.isCompletedRow("2026-11-01", "Monthly", now))
        assertFalse(PatternTimeframeRules.isCompletedRow("2026-12-01", "Monthly", now))
    }
}
