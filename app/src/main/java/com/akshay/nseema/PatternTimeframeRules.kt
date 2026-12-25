package com.akshay.nseema

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Single source of truth for chart-pattern timeframe API intervals, cache keys,
 * lookback windows and candle-completion rules.
 */
internal object PatternTimeframeRules {
    private val marketZone: ZoneId = ZoneId.of("Asia/Kolkata")
    @Volatile private var nseClosedDates: Set<LocalDate> = emptySet()
    @Volatile private var nseSpecialCloses: Map<LocalDate, java.time.LocalTime> = emptyMap()
    @Volatile private var calendarYear: Int? = null

    /** Installs the official Upstox market-holidays response for its published year. */
    fun installMarketCalendar(response: org.json.JSONObject): Boolean {
        return try {
            if (response.optString("status") != "success") return false
            val data = response.optJSONArray("data") ?: return false
            val closed = mutableSetOf<LocalDate>()
            val special = mutableMapOf<LocalDate, java.time.LocalTime>()
            var year: Int? = null
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val date = runCatching { LocalDate.parse(item.optString("date")) }.getOrNull() ?: continue
                if (year == null) year = date.year
                val closedExchanges = item.optJSONArray("closed_exchanges")
                val nseClosed = closedExchanges != null &&
                    (0 until closedExchanges.length()).any { closedExchanges.optString(it) == "NSE" }
                if (nseClosed) closed += date
                val open = item.optJSONArray("open_exchanges")
                if (open != null) for (j in 0 until open.length()) {
                    val exchange = open.optJSONObject(j) ?: continue
                    if (exchange.optString("exchange") != "NSE") continue
                    val endMillis = exchange.optLong("end_time", 0L)
                    if (endMillis > 0L) {
                        val close = java.time.Instant.ofEpochMilli(endMillis).atZone(marketZone).toLocalTime()
                        if (close != java.time.LocalTime.of(15, 30)) special[date] = close
                    }
                }
            }
            if (year == null) return false
            nseClosedDates = closed
            nseSpecialCloses = special
            calendarYear = year
            true
        } catch (_: Exception) { false }
    }

    fun clearMarketCalendarForTests() {
        nseClosedDates = emptySet()
        nseSpecialCloses = emptyMap()
        calendarYear = null
    }

    fun isNseTradingDay(date: LocalDate): Boolean =
        date.dayOfWeek != java.time.DayOfWeek.SATURDAY &&
            date.dayOfWeek != java.time.DayOfWeek.SUNDAY &&
            !(calendarYear == date.year && date in nseClosedDates)

    private fun sessionClose(date: LocalDate): java.time.LocalTime =
        if (calendarYear == date.year) nseSpecialCloses[date] ?: java.time.LocalTime.of(15, 30)
        else java.time.LocalTime.of(15, 30)

    private fun lastTradingDay(start: LocalDate, end: LocalDate): LocalDate {
        var date = end
        while (date >= start && !isNseTradingDay(date)) date = date.minusDays(1)
        return date
    }

    data class Spec(val unit: String, val interval: Int, val cacheUnit: String)

    fun spec(label: String): Spec = when (label) {
        "30 Min" -> Spec("minutes", 30, "minutes_30")
        "60 Min", "1 Hour" -> Spec("hours", 1, "hours_1")
        "2 Hour" -> Spec("hours", 2, "hours_2")
        "4 Hour" -> Spec("hours", 4, "hours_4")
        "Weekly" -> Spec("weeks", 1, "weeks")
        "Monthly" -> Spec("months", 1, "months")
        else -> Spec("days", 1, "days")
    }

    fun cacheUnit(label: String): String = spec(label).cacheUnit

    fun lookbackStart(label: String, today: LocalDate): LocalDate = when (label) {
        "Weekly" -> today.minusYears(3)
        "Monthly" -> today.minusYears(10)
        "30 Min", "60 Min", "1 Hour", "2 Hour", "4 Hour" -> today.minusDays(89)
        else -> today.minusYears(3)
    }

    /**
     * Start timestamp of the currently forming NSE candle, or null outside
     * regular trading hours. Intraday buckets are anchored to 09:15 and the
     * final bucket is naturally truncated by the 15:30 session boundary.
     */
    fun activeCandleStartMillis(label: String, now: OffsetDateTime): Long? {
        val local = now.atZoneSameInstant(marketZone)
        val date = local.toLocalDate()
        val time = local.toLocalTime()
        val close = sessionClose(date)
        if (!isNseTradingDay(date) ||
            time.isBefore(java.time.LocalTime.of(9, 15)) ||
            !time.isBefore(close)) return null

        val minutes = when (label) {
            "30 Min" -> 30L
            "1 Hour", "60 Min" -> 60L
            "2 Hour" -> 120L
            "4 Hour" -> 240L
            else -> 0L
        }
        val periodStart = when (label) {
            "Weekly" -> date.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
            "Monthly" -> date.withDayOfMonth(1)
            else -> date
        }
        val start = if (minutes > 0L) {
            val elapsed = java.time.Duration.between(java.time.LocalTime.of(9, 15), time).toMinutes()
            java.time.LocalTime.of(9, 15).plusMinutes((elapsed / minutes) * minutes)
        } else java.time.LocalTime.MIDNIGHT
        return periodStart.atTime(start).atZone(marketZone).toInstant().toEpochMilli()
    }

    /**
     * Upstox intraday candles carry an offset-aware start timestamp. A bar is
     * complete at its exact end time; the still-forming bar is never analysed.
     * Daily/weekly/monthly bars are accepted only after their full calendar
     * period has elapsed in the Indian market timezone.
     */
    fun isCompletedRow(timestamp: String, label: String, now: OffsetDateTime): Boolean {
        return try {
            when (label) {
                "30 Min", "60 Min", "1 Hour", "2 Hour", "4 Hour" -> {
                    val start = OffsetDateTime.parse(timestamp)
                    val minutes = when (label) {
                        "30 Min" -> 30L
                        "2 Hour" -> 120L
                        "4 Hour" -> 240L
                        else -> 60L
                    }
                    val localStart = start.atZoneSameInstant(marketZone)
                    val date = localStart.toLocalDate()
                    if (!isNseTradingDay(date)) return false
                    val marketClose = date.atTime(sessionClose(date)).atZone(marketZone).toOffsetDateTime()
                    // Final intraday bar follows the exchange's published NSE
                    // close, including special sessions, not a nominal interval.
                    val scheduledEnd = start.plusMinutes(minutes)
                    val effectiveEnd = if (scheduledEnd.isAfter(marketClose)) marketClose else scheduledEnd
                    !effectiveEnd.isAfter(now)
                }
                "Weekly" -> {
                    val date = LocalDate.parse(timestamp.take(10))
                    val localNow = now.atZoneSameInstant(marketZone)
                    val weekEnd = date.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY))
                    val finalTradingDay = lastTradingDay(date, weekEnd)
                    if (finalTradingDay < date) true else {
                        val weeklyClose = finalTradingDay.atTime(sessionClose(finalTradingDay)).atZone(marketZone)
                        !localNow.isBefore(weeklyClose)
                    }
                }
                "Monthly" -> {
                    val date = LocalDate.parse(timestamp.take(10))
                    val localNow = now.atZoneSameInstant(marketZone)
                    val lastTrading = lastTradingDay(date.withDayOfMonth(1), date.withDayOfMonth(date.lengthOfMonth()))
                    if (lastTrading < date.withDayOfMonth(1)) true else {
                        val monthClose = lastTrading.atTime(sessionClose(lastTrading)).atZone(marketZone)
                        !localNow.isBefore(monthClose)
                    }
                }
                else -> {
                    val date = LocalDate.parse(timestamp.take(10))
                    val localNow = now.atZoneSameInstant(marketZone)
                    val today = localNow.toLocalDate()
                    date.isBefore(today) || (date == today &&
                        isNseTradingDay(today) &&
                        !localNow.toLocalTime().isBefore(sessionClose(today)))
                }
            }
        } catch (_: Exception) {
            false
        }
    }
}
