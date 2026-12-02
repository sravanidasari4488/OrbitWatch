package com.orbitwatch.app.ui

import androidx.compose.ui.graphics.Color
import com.orbitwatch.app.ui.theme.OrbitColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val COMPASS = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

/** 8-point compass name for an azimuth in degrees. */
fun formatCompass(azimuthDeg: Double): String {
    val idx = ((((azimuthDeg % 360.0) + 360.0) % 360.0) / 45.0 + 0.5).toInt() % 8
    return COMPASS[idx]
}

fun formatClock(epochSec: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
    DateTimeFormatter.ofPattern("h:mm a", locale).format(Instant.ofEpochSecond(epochSec).atZone(zone))

/** "Today", "Tomorrow" or e.g. "Thu 4 Dec". */
fun formatDayLabel(epochSec: Long, nowSec: Long, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
    val day: LocalDate = Instant.ofEpochSecond(epochSec).atZone(zone).toLocalDate()
    val today: LocalDate = Instant.ofEpochSecond(nowSec).atZone(zone).toLocalDate()
    return when (day) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> DateTimeFormatter.ofPattern("EEE d MMM", locale).format(day)
    }
}

/** "in 2h 5m", "in 12 min", "now" (negative values mean the moment has passed). */
fun formatCountdown(deltaSec: Long): String = when {
    deltaSec <= 0 -> "now"
    deltaSec < 60 -> "in ${deltaSec}s"
    deltaSec < 3600 -> "in ${deltaSec / 60} min"
    deltaSec < 86_400 -> "in ${deltaSec / 3600}h ${(deltaSec % 3600) / 60}m"
    else -> "in ${deltaSec / 86_400}d ${(deltaSec % 86_400) / 3600}h"
}

fun formatDuration(sec: Long): String = if (sec >= 60) "${sec / 60}m ${sec % 60}s" else "${sec}s"

fun scoreColor(score: Int): Color = when {
    score >= 75 -> OrbitColors.Excellent
    score >= 50 -> OrbitColors.Good
    score >= 25 -> OrbitColors.Fair
    score > 0 -> OrbitColors.Poor
    else -> OrbitColors.Invisible
}
