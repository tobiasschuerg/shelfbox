package com.tobiasschuerg.shelfdrive.playback

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** How far back a date is, for labels like "Today", "Yesterday", "Monday" or "3 Oct". */
sealed interface RelativeDate {
    data object Today : RelativeDate
    data object Yesterday : RelativeDate

    /** Within the last week, shown as the weekday. */
    data class ThisWeek(val date: LocalDate) : RelativeDate

    data class ThisYear(val date: LocalDate) : RelativeDate
    data class Older(val date: LocalDate) : RelativeDate

    companion object {
        fun of(epochMillis: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): RelativeDate {
            val date = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val days = ChronoUnit.DAYS.between(date, today)
            return when {
                days <= 0 -> Today // also episodes scheduled for later today
                days == 1L -> Yesterday
                days < 7 -> ThisWeek(date)
                date.year == today.year -> ThisYear(date)
                else -> Older(date)
            }
        }
    }
}
