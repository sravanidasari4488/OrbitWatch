package com.orbitwatch.app.sky

import com.orbitwatch.app.data.remote.SkyPointDto
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * Geometry for the live sky view. Pure Kotlin (no Android types) so it can be unit tested on the JVM.
 *
 * World frame is ENU: x = East, y = North, z = Up - the frame used by Android's rotation-vector sensor.
 * Device frame: x = right edge of the screen, y = top edge of the screen, z = out of the screen toward the viewer.
 * The (virtual) camera looks along -z, i.e. out of the back of the phone.
 */
object SkyMath {
    data class Vec(val x: Double, val y: Double, val z: Double) {
        infix fun dot(o: Vec) = x * o.x + y * o.y + z * o.z
    }

    /** The camera's orientation expressed as three world-frame unit vectors. */
    data class CameraBasis(val right: Vec, val up: Vec, val forward: Vec)

    data class ScreenPoint(val x: Float, val y: Float)

    /** Unit vector toward a sky position given azimuth (clockwise from north) and elevation, both in degrees. */
    fun direction(azimuthDeg: Double, elevationDeg: Double): Vec {
        val az = Math.toRadians(azimuthDeg)
        val el = Math.toRadians(elevationDeg)
        return Vec(sin(az) * cos(el), cos(az) * cos(el), sin(el))
    }

    /**
     * Builds the camera basis from the 3x3 row-major matrix returned by
     * `SensorManager.getRotationMatrixFromVector`, which maps device coordinates to world (ENU) coordinates.
     */
    fun basisFromRotationMatrix(r: FloatArray): CameraBasis {
        require(r.size >= 9) { "rotation matrix needs 9 elements" }
        return CameraBasis(
            right = Vec(r[0].toDouble(), r[3].toDouble(), r[6].toDouble()),   // device +x in world
            up = Vec(r[1].toDouble(), r[4].toDouble(), r[7].toDouble()),      // device +y in world
            forward = Vec(-r[2].toDouble(), -r[5].toDouble(), -r[8].toDouble()), // device -z in world
        )
    }

    /** Where the camera is pointing, as (azimuth 0..360 magnetic, elevation -90..90) in degrees. */
    fun cameraAzEl(b: CameraBasis): Pair<Double, Double> {
        var az = Math.toDegrees(atan2(b.forward.x, b.forward.y))
        if (az < 0) az += 360.0
        val el = Math.toDegrees(asin(b.forward.z.coerceIn(-1.0, 1.0)))
        return az to el
    }

    /**
     * Pinhole projection of a world direction onto the screen, or null when it is behind the camera.
     * [hFovDeg] is the horizontal field of view; the vertical scale uses the same focal length (square pixels).
     */
    fun project(target: Vec, b: CameraBasis, widthPx: Float, heightPx: Float, hFovDeg: Double): ScreenPoint? {
        val z = target dot b.forward
        if (z <= 1e-6) return null
        val x = target dot b.right
        val y = target dot b.up
        val focal = (widthPx / 2.0) / tan(Math.toRadians(hFovDeg / 2.0))
        return ScreenPoint(
            x = (widthPx / 2.0 + x / z * focal).toFloat(),
            y = (heightPx / 2.0 - y / z * focal).toFloat(),
        )
    }

    /** Signed shortest angular difference to - from, in (-180, 180]. */
    fun deltaAzimuth(fromDeg: Double, toDeg: Double): Double {
        var d = (toDeg - fromDeg) % 360.0
        if (d > 180.0) d -= 360.0
        if (d <= -180.0) d += 360.0
        return d
    }

    /** Position along a pass track at [tSec] by linear interpolation; clamps to the ends of the pass. */
    fun interpolate(track: List<SkyPointDto>, tSec: Long): SkyPointDto? {
        if (track.isEmpty()) return null
        if (tSec <= track.first().t) return track.first()
        if (tSec >= track.last().t) return track.last()
        val idx = track.indexOfFirst { it.t >= tSec }
        val a = track[idx - 1]
        val b = track[idx]
        val f = (tSec - a.t).toDouble() / (b.t - a.t).toDouble()
        return SkyPointDto(
            t = tSec,
            az = (a.az + deltaAzimuth(a.az, b.az) * f + 360.0) % 360.0,
            el = a.el + (b.el - a.el) * f,
            rangeKm = a.rangeKm + (b.rangeKm - a.rangeKm) * f,
            sunlit = if (f < 0.5) a.sunlit else b.sunlit,
        )
    }

    /** Plain-language guidance for pointing the phone at a target. */
    fun pointingHint(cameraAz: Double, cameraEl: Double, targetAz: Double, targetEl: Double, tolerance: Double = 6.0): String {
        val dAz = deltaAzimuth(cameraAz, targetAz)
        val dEl = targetEl - cameraEl
        val parts = ArrayList<String>(2)
        if (abs(dAz) >= tolerance) parts.add(if (dAz > 0) "Turn right ${abs(dAz).roundToInt()}°" else "Turn left ${abs(dAz).roundToInt()}°")
        if (abs(dEl) >= tolerance) parts.add(if (dEl > 0) "tilt up ${abs(dEl).roundToInt()}°" else "tilt down ${abs(dEl).roundToInt()}°")
        return if (parts.isEmpty()) "On target" else parts.joinToString(", ").replaceFirstChar { it.uppercase() }
    }
}
