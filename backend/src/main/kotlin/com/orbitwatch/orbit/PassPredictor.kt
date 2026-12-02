package com.orbitwatch.orbit

import java.time.Duration
import java.time.Instant
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/** One sample along a pass, as seen from the observer. */
data class SkySample(
    val epochSec: Long,
    val azimuthDeg: Double,
    val elevationDeg: Double,
    val rangeKm: Double,
    val sunlit: Boolean,
)

/** A geometric pass over an observer, before weather and scoring are applied. */
data class RawPass(
    val aos: Instant,
    val tca: Instant,
    val los: Instant,
    val maxElevationDeg: Double,
    val aosAzimuthDeg: Double,
    val tcaAzimuthDeg: Double,
    val losAzimuthDeg: Double,
    val samples: List<SkySample>,
    /** Seconds during which the satellite is sunlit while the observer sky is dark enough (Sun below -6 deg). */
    val visibleSeconds: Int,
    /** True if at least one sample had the satellite in sunlight. */
    val anySunlit: Boolean,
    /** True if at least one sample was taken while the Sun was below -6 degrees. */
    val anyDarkSky: Boolean,
    /** Sun elevation at the observer at closest approach. */
    val sunElevationAtTcaDeg: Double,
    /** Brightest apparent magnitude during the visible part of the pass, or null if never visible. */
    val brightestMagnitude: Double?,
) {
    val durationSec: Long get() = Duration.between(aos, los).seconds
}

/**
 * Finds passes of a satellite over an observer.
 *
 * Strategy: coarse scan at [scanStepSeconds] to find horizon crossings, bisect each crossing to ~1 s,
 * then sample the pass every [sampleStepSeconds] to build the sky track, visibility window and brightness.
 */
class PassPredictor(
    private val scanStepSeconds: Long = 30,
    private val sampleStepSeconds: Long = 10,
) {
    private class Geometry(
        val look: LookAngles,
        val sunlit: Boolean,
        val satEci: Vec3,
        val sunEci: Vec3,
        val jd: Double,
        val gmst: Double,
    )

    fun predict(
        tle: Tle,
        standardMagnitude: Double,
        observer: Observer,
        from: Instant,
        to: Instant,
        minElevationDeg: Double = 10.0,
    ): List<RawPass> {
        val sgp4 = try {
            Sgp4(tle)
        } catch (e: PropagationException) {
            return emptyList()
        }
        val obsEcef = Astro.observerEcef(observer)
        val epochMs = ((tle.epochJd - Tle.UNIX_EPOCH_JD) * Tle.MS_PER_DAY).toLong()

        fun geometryAt(t: Instant): Geometry? {
            val minutes = (t.toEpochMilli() - epochMs) / 60_000.0
            val state = try {
                sgp4.propagate(minutes)
            } catch (e: PropagationException) {
                return null
            }
            val jd = Astro.julianDate(t)
            val gmst = Astro.gmst(jd)
            val ecef = Astro.temeToEcef(state.position, gmst)
            val sun = Astro.sunPosition(jd)
            return Geometry(
                look = Astro.lookAngles(observer, obsEcef, ecef),
                sunlit = Astro.isSunlit(state.position, sun),
                satEci = state.position,
                sunEci = sun,
                jd = jd,
                gmst = gmst,
            )
        }

        fun elevationAt(t: Instant): Double = geometryAt(t)?.look?.elevationDeg ?: -90.0

        /** Bisection for the time at which elevation crosses zero between [lo] (one side) and [hi]. */
        fun refineCrossing(lo: Instant, hi: Instant): Instant {
            var a = lo
            var b = hi
            val aAbove = elevationAt(a) > 0.0
            while (Duration.between(a, b).toMillis() > 1000) {
                val mid = a.plusMillis(Duration.between(a, b).toMillis() / 2)
                if ((elevationAt(mid) > 0.0) == aAbove) a = mid else b = mid
            }
            return b
        }

        val passes = ArrayList<RawPass>()
        var prev = from
        var prevAbove = elevationAt(prev) > 0.0
        var aos: Instant? = if (prevAbove) from else null

        var t = from.plusSeconds(scanStepSeconds)
        while (true) {
            val atEnd = !t.isBefore(to)
            val now = if (atEnd) to else t
            val above = elevationAt(now) > 0.0
            if (!prevAbove && above) {
                aos = refineCrossing(prev, now)
            } else if (prevAbove && !above) {
                val los = refineCrossing(prev, now)
                aos?.let { buildPass(it, los, ::geometryAt, observer, standardMagnitude, minElevationDeg)?.let(passes::add) }
                aos = null
            }
            prev = now
            prevAbove = above
            if (atEnd) break
            t = t.plusSeconds(scanStepSeconds)
        }
        // A pass still in progress at the end of the window is reported up to the window boundary.
        if (prevAbove && aos != null) {
            buildPass(aos, to, ::geometryAt, observer, standardMagnitude, minElevationDeg)?.let(passes::add)
        }
        return passes
    }

    private fun buildPass(
        aos: Instant,
        los: Instant,
        geometryAt: (Instant) -> Geometry?,
        observer: Observer,
        standardMagnitude: Double,
        minElevationDeg: Double,
    ): RawPass? {
        if (!los.isAfter(aos)) return null
        val obsEcef = Astro.observerEcef(observer)

        val samples = ArrayList<SkySample>()
        var maxEl = -90.0
        var tca = aos
        var tcaAz = 0.0
        var visibleSeconds = 0
        var anySunlit = false
        var anyDark = false
        var brightest: Double? = null
        var sunElAtTca = 0.0

        var t = aos
        while (true) {
            val atEnd = !t.isBefore(los)
            val now = if (atEnd) los else t
            val g = geometryAt(now)
            if (g != null) {
                val sunEl = Astro.sunElevationDeg(observer, g.jd, g.gmst)
                val dark = sunEl < -6.0
                samples.add(SkySample(now.epochSecond, g.look.azimuthDeg, g.look.elevationDeg, g.look.rangeKm, g.sunlit))
                if (g.look.elevationDeg > maxEl) {
                    maxEl = g.look.elevationDeg
                    tca = now
                    tcaAz = g.look.azimuthDeg
                    sunElAtTca = sunEl
                }
                if (g.sunlit) anySunlit = true
                if (dark) anyDark = true
                if (g.sunlit && dark && g.look.elevationDeg > 0.0) {
                    visibleSeconds += sampleStepSeconds.toInt()
                    val mag = apparentMagnitude(standardMagnitude, g, observer, obsEcef)
                    if (brightest == null || mag < brightest) brightest = mag
                }
            }
            if (atEnd) break
            t = t.plusSeconds(sampleStepSeconds)
        }
        if (samples.size < 2 || maxEl < minElevationDeg) return null

        val duration = Duration.between(aos, los).seconds.toInt()
        return RawPass(
            aos = aos,
            tca = tca,
            los = los,
            maxElevationDeg = maxEl,
            aosAzimuthDeg = samples.first().azimuthDeg,
            tcaAzimuthDeg = tcaAz,
            losAzimuthDeg = samples.last().azimuthDeg,
            samples = samples,
            visibleSeconds = minOf(visibleSeconds, duration),
            anySunlit = anySunlit,
            anyDarkSky = anyDark,
            sunElevationAtTcaDeg = sunElAtTca,
            brightestMagnitude = brightest,
        )
    }

    private fun apparentMagnitude(standardMag: Double, g: Geometry, observer: Observer, obsEcef: Vec3): Double {
        val obsEci = Astro.ecefToEci(obsEcef, g.gmst)
        val toSun = (g.sunEci - g.satEci).unit()
        val toObserver = (obsEci - g.satEci).unit()
        val phase = acos((toSun dot toObserver).coerceIn(-1.0, 1.0))
        return magnitude(standardMag, g.look.rangeKm, phase)
    }

    companion object {
        /**
         * Apparent magnitude of a diffuse sphere. [standardMagnitude] is defined at 1000 km range and 50% illumination
         * (phase angle 90 degrees), the convention used by satellite observers.
         */
        fun magnitude(standardMagnitude: Double, rangeKm: Double, phaseRad: Double): Double {
            val phaseTerm = sin(phaseRad) + (PI - phaseRad) * cos(phaseRad)
            return standardMagnitude - 15.0 + 5.0 * log10(rangeKm) - 2.5 * log10(phaseTerm.coerceAtLeast(1e-6))
        }
    }
}
