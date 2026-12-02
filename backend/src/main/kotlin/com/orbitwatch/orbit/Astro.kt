package com.orbitwatch.orbit

import java.time.Instant
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** A ground observer. Latitude/longitude in degrees (east positive), altitude in km above the WGS-84 ellipsoid. */
data class Observer(val latDeg: Double, val lonDeg: Double, val altKm: Double = 0.0) {
    init {
        require(latDeg in -90.0..90.0) { "latitude out of range" }
        require(lonDeg in -180.0..180.0) { "longitude out of range" }
    }
}

/** Azimuth (0 = north, clockwise), elevation and slant range of a target as seen by an observer. */
data class LookAngles(val azimuthDeg: Double, val elevationDeg: Double, val rangeKm: Double)

/** Coordinate frames, time scales and the low-precision Sun model used for visibility tests. */
object Astro {
    const val EARTH_RADIUS_KM = 6378.137
    private const val FLATTENING = 1.0 / 298.257223563
    private const val E2 = FLATTENING * (2.0 - FLATTENING)
    const val AU_KM = 149_597_870.7
    private const val TWO_PI = 2.0 * PI

    fun julianDate(instant: Instant): Double = Tle.UNIX_EPOCH_JD + instant.toEpochMilli() / Tle.MS_PER_DAY

    /** Greenwich Mean Sidereal Time in radians (IAU-82, UT1 approximated by UTC). */
    fun gmst(jd: Double): Double {
        val t = (jd - 2451545.0) / 36525.0
        val seconds = -6.2e-6 * t * t * t + 0.093104 * t * t +
            (876600.0 * 3600.0 + 8640184.812866) * t + 67310.54841
        val rad = Math.toRadians(seconds / 240.0)
        return rad - TWO_PI * floor(rad / TWO_PI)
    }

    /** Rotates a TEME position into the Earth-fixed frame (polar motion ignored: error < 15 m). */
    fun temeToEcef(r: Vec3, gmst: Double): Vec3 {
        val c = cos(gmst)
        val s = sin(gmst)
        return Vec3(c * r.x + s * r.y, -s * r.x + c * r.y, r.z)
    }

    fun ecefToEci(r: Vec3, gmst: Double): Vec3 {
        val c = cos(gmst)
        val s = sin(gmst)
        return Vec3(c * r.x - s * r.y, s * r.x + c * r.y, r.z)
    }

    /** Geodetic (WGS-84) to Earth-fixed Cartesian coordinates, km. */
    fun observerEcef(o: Observer): Vec3 {
        val lat = Math.toRadians(o.latDeg)
        val lon = Math.toRadians(o.lonDeg)
        val sinLat = sin(lat)
        val n = EARTH_RADIUS_KM / sqrt(1.0 - E2 * sinLat * sinLat)
        return Vec3(
            (n + o.altKm) * cos(lat) * cos(lon),
            (n + o.altKm) * cos(lat) * sin(lon),
            (n * (1.0 - E2) + o.altKm) * sinLat,
        )
    }

    /** Topocentric look angles of an Earth-fixed [target] position from [observer]. */
    fun lookAngles(observer: Observer, observerEcef: Vec3, target: Vec3): LookAngles {
        val lat = Math.toRadians(observer.latDeg)
        val lon = Math.toRadians(observer.lonDeg)
        val rho = target - observerEcef
        val sinLat = sin(lat)
        val cosLat = cos(lat)
        val sinLon = sin(lon)
        val cosLon = cos(lon)
        val south = sinLat * cosLon * rho.x + sinLat * sinLon * rho.y - cosLat * rho.z
        val east = -sinLon * rho.x + cosLon * rho.y
        val up = cosLat * cosLon * rho.x + cosLat * sinLon * rho.y + sinLat * rho.z
        val range = rho.norm
        val el = asin((up / range).coerceIn(-1.0, 1.0))
        var az = atan2(east, -south)
        if (az < 0) az += TWO_PI
        return LookAngles(Math.toDegrees(az), Math.toDegrees(el), range)
    }

    /** Geocentric Sun position (km) in an equatorial-of-date frame. Accuracy about 0.01 degrees (Astronomical Almanac). */
    fun sunPosition(jd: Double): Vec3 {
        val n = jd - 2451545.0
        val meanLon = Math.toRadians((280.460 + 0.9856474 * n) % 360.0)
        val g = Math.toRadians((357.528 + 0.9856003 * n) % 360.0)
        val lambda = meanLon + Math.toRadians(1.915) * sin(g) + Math.toRadians(0.020) * sin(2.0 * g)
        val eps = Math.toRadians(23.439 - 0.0000004 * n)
        val rAu = 1.00014 - 0.01671 * cos(g) - 0.00014 * cos(2.0 * g)
        val r = rAu * AU_KM
        return Vec3(r * cos(lambda), r * cos(eps) * sin(lambda), r * sin(eps) * sin(lambda))
    }

    /** Elevation of the Sun (degrees) above the observer's horizon. Negative values are night. */
    fun sunElevationDeg(observer: Observer, jd: Double, gmst: Double = gmst(jd)): Double {
        val sunEcef = temeToEcef(sunPosition(jd), gmst).unit()
        val lat = Math.toRadians(observer.latDeg)
        val lon = Math.toRadians(observer.lonDeg)
        val up = Vec3(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
        return Math.toDegrees(asin((sunEcef dot up).coerceIn(-1.0, 1.0)))
    }

    /** True when [satEci] is illuminated by the Sun (cylindrical Earth-shadow model). */
    fun isSunlit(satEci: Vec3, sunEci: Vec3): Boolean {
        val sunUnit = sunEci.unit()
        val along = satEci dot sunUnit
        if (along >= 0.0) return true
        val perpendicular = sqrt((satEci dot satEci) - along * along)
        return perpendicular > EARTH_RADIUS_KM
    }

    fun compass(azimuthDeg: Double): String {
        val names = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = (((azimuthDeg % 360.0) + 360.0) % 360.0 / 45.0 + 0.5).toInt() % 8
        return names[idx]
    }
}
