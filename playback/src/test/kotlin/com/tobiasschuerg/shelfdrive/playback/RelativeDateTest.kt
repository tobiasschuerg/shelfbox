package com.tobiasschuerg.shelfdrive.playback

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class RelativeDateTest {

    private val zone = ZoneId.of("Europe/Berlin")
    private val now = millis(2026, 10, 12, 8, 0)

    @Test
    fun `labels days relative to today`() {
        assertEquals(RelativeDate.Today, RelativeDate.of(millis(2026, 10, 12, 0, 5), now, zone))
        assertEquals(RelativeDate.Today, RelativeDate.of(millis(2026, 10, 12, 20, 0), now, zone))
        assertEquals(RelativeDate.Yesterday, RelativeDate.of(millis(2026, 10, 11, 23, 59), now, zone))
        assertEquals(RelativeDate.ThisWeek(LocalDate.of(2026, 10, 6)), RelativeDate.of(millis(2026, 10, 6, 12, 0), now, zone))
        assertEquals(RelativeDate.ThisYear(LocalDate.of(2026, 10, 5)), RelativeDate.of(millis(2026, 10, 5, 12, 0), now, zone))
        assertEquals(RelativeDate.Older(LocalDate.of(2025, 12, 31)), RelativeDate.of(millis(2025, 12, 31, 12, 0), now, zone))
    }

    private fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()
}
