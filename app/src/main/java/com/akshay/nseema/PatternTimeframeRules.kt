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

    // NSE Capital Market segment weekday holidays for 2026 (NSE circular
    // NSE/CMTR/71775, as amended by the 15-Jan-2026 election holiday notice).
    // Callers can supply refreshed dates to avoid baking future calendars into
    // the app release.
    private val nseHolidays2026 = setOf(
        LocalDate.parse("2026-01-15"), LocalDate.parse("2026-01-26"),
        LocalDate.parse("2026-03-03"), LocalDate.parse("2026-03-26"),
        LocalDate.parse("2026-03-31"), LocalDate.parse("2026-04-03"),
        LocalDate.parse("2026-04-14"), LocalDate.parse("2026-05-01"),
        LocalDate.parse("2026-05-28"), LocalDate.parse("2026-06-26"),
        LocalDate.parse("2026-09-14"), LocalDate.parse("2026-10-02"),
        LocalDate.parse("2026-10-20"), LocalDate.parse("2026-11-10"),
        LocalDate.parse("2026-11-24"), LocalDate.parse("2026-12-25")
    )

    fun isTradingDay(date: LocalDate, holidays: Set<LocalDate> = nseHolidays2026): Boolean =
        date.dayOfWeek != java.time.DayOfWeek.SATURDAY &&
            date.dayOfWeek != java.time.DayOfWeek.SUNDAY && date !in holidays

    fun previousTradingDay(date: LocalDate, holidays: Set<LocalDate> = nseHolidays2026): LocalDate {
        var day = date
        while (!isTradingDay(day, holidays)) day = day.minusDays(1)
        return day
    }

    fun nextTradingDay(date: LocalDate, holidays: Set<LocalDate> = nseHolidays2026): LocalDate {
        var day = date
        while (!isTradingDay(day, holidays)) day = day.plusDays(1)
        return day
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
        if (!isTradingDay(date) ||
            time.isBefore(java.time.LocalTime.of(9, 15)) ||
            !time.isBefore(java.time.LocalTime.of(15, 30))) return null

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
                    if (!isTradingDay(localStart.toLocalDate())) return false
                    val sessionClose = localStart.toLocalDate().atTime(15, 30).atZone(marketZone).toOffsetDateTime()
                    // NSE's final intraday bar is truncated at 15:30, not at
                    // the nominal 16:00/17:15 end of a 1h/2h/4h interval.
                    val scheduledEnd = start.plusMinutes(minutes)
                    val effectiveEnd = if (scheduledEnd.isAfter(sessionClose)) sessionClose else scheduledEnd
                    !effectiveEnd.isAfter(now)
                }
                "Weekly" -> {
                    val date = LocalDate.parse(timestamp.take(10))
                    val localNow = now.atZoneSameInstant(marketZone)
                    val weekEnd = date.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SUNDAY))
                    val lastTradingDay = previousTradingDay(weekEnd)
                    val weekClose = lastTradingDay.atTime(15, 30).atZone(marketZone)
                    !localNow.isBefore(weekClose)
                }
                "Monthly" -> {
                    val date = LocalDate.parse(timestamp.take(10))
                    val localNow = now.atZoneSameInstant(marketZone)
                    val monthEnd = date.withDayOfMonth(date.lengthOfMonth())
                    val lastTradingDay = previousTradingDay(monthEnd)
                    val monthClose = lastTradingDay.atTime(15, 30).atZone(marketZone)
                    !localNow.isBefore(monthClose)
                }
                else -> {
                    val date = LocalDate.parse(timestamp.take(10))
                    val localNow = now.atZoneSameInstant(marketZone)
                    val today = localNow.toLocalDate()
                    date.isBefore(today) || (date == today &&
                        isTradingDay(today) &&
                        !localNow.toLocalTime().isBefore(java.time.LocalTime.of(15, 30)))
                }
            }
        } catch (_: Exception) {
            false
        }
    }
}
