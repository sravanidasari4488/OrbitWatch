package com.orbitwatch.service

import com.orbitwatch.clients.RawStorm
import com.orbitwatch.clients.SpaceWeatherSource
import com.orbitwatch.model.ApodDto
import com.orbitwatch.model.GeomagneticStormDto
import com.orbitwatch.model.SolarFlareDto
import com.orbitwatch.model.SpaceWeatherResponse
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs

class SpaceWeatherService(
    private val source: SpaceWeatherSource,
    private val clock: Clock = Clock.systemUTC(),
) {
    private class Snapshot(val flares: List<SolarFlareDto>, val storms: List<RawStorm>)

    private val cache = TtlCache<String, Snapshot>(Duration.ofMinutes(30), 4)
    private val apodCache = TtlCache<String, ApodDto>(Duration.ofHours(6), 4)

    private suspend fun snapshot(): Snapshot {
        cache.get("recent", clock.instant())?.let { return it }
        val today = LocalDate.now(clock.withZone(ZoneOffset.UTC))
        val from = today.minusDays(3)
        val snap = Snapshot(
            // Flares are a nice-to-have: NASA's FLR endpoint is sometimes down while GST still works.
            flares = try {
                source.flares(from, today).sortedByDescending { it.beginTimeEpochSec }
            } catch (e: com.orbitwatch.clients.UpstreamException) {
                emptyList()
            },
            storms = source.storms(from, today).sortedByDescending { it.startEpochSec },
        )
        cache.put("recent", snap, clock.instant())
        return snap
    }

    /** Recent flares and geomagnetic storms, with an aurora hint for the given latitude (if provided). */
    suspend fun summary(latDeg: Double?): SpaceWeatherResponse {
        val snap = snapshot()
        val storms = snap.storms.map { GeomagneticStormDto(it.id, it.startEpochSec, it.maxKp, gScale(it.maxKp), it.link) }
        val recentCutoff = clock.instant().epochSecond - Duration.ofHours(24).seconds
        val recent = snap.storms.filter { it.startEpochSec >= recentCutoff }
        val strongest = recent.maxOfOrNull { it.maxKp }
        val minKp = latDeg?.let { minKpForAurora(abs(it)) }

        val (likely, note) = when {
            strongest == null -> false to "No geomagnetic storms in the last 24 hours."
            minKp == null -> (strongest >= 5.0) to
                (if (strongest >= 5.0) "Storm level Kp ${fmt(strongest)} - aurora possible at high latitudes." else "Only minor activity (Kp ${fmt(strongest)}).")
            strongest >= minKp -> true to "Kp ${fmt(strongest)} meets the ~Kp ${fmt(minKp)} needed at your latitude - look north (or south) after dark."
            else -> false to "Kp ${fmt(strongest)} is below the ~Kp ${fmt(minKp)} typically needed at your latitude."
        }
        return SpaceWeatherResponse(
            generatedAtEpochSec = clock.instant().epochSecond,
            flares = snap.flares.take(15),
            storms = storms.take(10),
            auroraLikely = likely,
            auroraNote = note,
            minKpForAurora = minKp,
        )
    }

    /** Storms that started within [hours] hours of now, strongest first. */
    suspend fun recentStorms(hours: Long): List<RawStorm> {
        val cutoff = clock.instant().epochSecond - Duration.ofHours(hours).seconds
        return snapshot().storms.filter { it.startEpochSec >= cutoff }.sortedByDescending { it.maxKp }
    }

    suspend fun apod(): ApodDto {
        apodCache.get("apod", clock.instant())?.let { return it }
        return source.apod().also { apodCache.put("apod", it, clock.instant()) }
    }

    companion object {
        /** NOAA G-scale from the 3-hourly planetary Kp index. */
        fun gScale(kp: Double): String = when {
            kp >= 9.0 -> "G5"
            kp >= 8.0 -> "G4"
            kp >= 7.0 -> "G3"
            kp >= 6.0 -> "G2"
            kp >= 5.0 -> "G1"
            else -> "below G1"
        }

        /**
         * Rough minimum Kp for visible aurora by absolute geographic latitude: Kp 1 at 65 degrees rising to
         * Kp 9 at 45 degrees; effectively out of reach below 40 degrees. A guide, not a forecast.
         */
        fun minKpForAurora(absLatDeg: Double): Double = when {
            absLatDeg >= 65.0 -> 1.0
            absLatDeg <= 45.0 -> 9.0 + (45.0 - absLatDeg).coerceAtMost(5.0)
            else -> 9.0 - (absLatDeg - 45.0) * 0.4
        }

        private fun fmt(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else "%.1f".format(v)
    }
}