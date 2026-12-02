package com.orbitwatch.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class FormatTest {
    private val utc = ZoneOffset.UTC
    // 2026-12-02T10:00:00Z
    private val now = 1_796_205_600L

    @Test
    fun compassNames() {
        assertEquals("N", formatCompass(0.0))
        assertEquals("N", formatCompass(359.9))
        assertEquals("NE", formatCompass(45.0))
        assertEquals("SW", formatCompass(225.0))
        assertEquals("N", formatCompass(-10.0))
    }

    @Test
    fun countdowns() {
        assertEquals("now", formatCountdown(-5))
        assertEquals("in 45s", formatCountdown(45))
        assertEquals("in 12 min", formatCountdown(12 * 60L + 30))
        assertEquals("in 2h 5m", formatCountdown(2 * 3600L + 5 * 60))
        assertEquals("in 1d 3h", formatCountdown(86_400L + 3 * 3600))
    }

    @Test
    fun durations() {
        assertEquals("45s", formatDuration(45))
        assertEquals("8m 20s", formatDuration(500))
    }

    @Test
    fun dayLabels() {
        assertEquals("Today", formatDayLabel(now + 3600, now, utc, Locale.ENGLISH))
        assertEquals("Tomorrow", formatDayLabel(now + 86_400, now, utc, Locale.ENGLISH))
        assertEquals("Fri 4 Dec", formatDayLabel(now + 2 * 86_400, now, utc, Locale.ENGLISH))
    }

    @Test
    fun clock() {
        assertEquals("12:21 AM", formatClock(1_221_956_489L, utc, Locale.US))
        assertEquals("10:00 AM", formatClock(now, utc, Locale.US))
    }
}
