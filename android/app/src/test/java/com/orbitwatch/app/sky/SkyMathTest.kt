package com.orbitwatch.app.sky

import com.orbitwatch.app.data.remote.SkyPointDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyMathTest {
    private val w = 1080f
    private val h = 2160f
    private val hFov = 62.0

    // Phone held upright (portrait), back camera pointing at the given compass heading, level with the horizon.
    // Row-major device->ENU matrix; derivation: right = heading rotated, up = world up, back-of-phone normal = opposite of heading.
    private fun upright(headingDeg: Double): FloatArray {
        val a = Math.toRadians(headingDeg)
        val fx = Math.sin(a)  // forward (camera) east component
        val fy = Math.cos(a)  // forward north component
        // device x (right) = forward rotated +90 degrees clockwise: (fy, -fx, 0); device y = up; device z = -forward
        return floatArrayOf(
            fy.toFloat(), 0f, (-fx).toFloat(),
            (-fx).toFloat(), 0f, (-fy).toFloat(),
            0f, 1f, 0f,
        )
    }

    @Test
    fun directionVectors() {
        val north = SkyMath.direction(0.0, 0.0)
        assertEquals(0.0, north.x, 1e-9); assertEquals(1.0, north.y, 1e-9); assertEquals(0.0, north.z, 1e-9)
        val east = SkyMath.direction(90.0, 0.0)
        assertEquals(1.0, east.x, 1e-9); assertEquals(0.0, east.y, 1e-9)
        val zenith = SkyMath.direction(123.0, 90.0)
        assertEquals(1.0, zenith.z, 1e-9)
    }

    @Test
    fun uprightPhoneFacingNorthLooksAtNorthHorizon() {
        val basis = SkyMath.basisFromRotationMatrix(upright(0.0))
        val (az, el) = SkyMath.cameraAzEl(basis)
        assertEquals(0.0, az, 1e-6)
        assertEquals(0.0, el, 1e-6)
    }

    @Test
    fun uprightPhoneFacingEast() {
        val (az, el) = SkyMath.cameraAzEl(SkyMath.basisFromRotationMatrix(upright(90.0)))
        assertEquals(90.0, az, 1e-6)
        assertEquals(0.0, el, 1e-6)
    }

    @Test
    fun phoneLyingFlatFaceUpLooksStraightDown() {
        val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val (_, el) = SkyMath.cameraAzEl(SkyMath.basisFromRotationMatrix(identity))
        assertEquals(-90.0, el, 1e-6)
    }

    @Test
    fun targetStraightAheadProjectsToScreenCentre() {
        val basis = SkyMath.basisFromRotationMatrix(upright(40.0))
        val p = SkyMath.project(SkyMath.direction(40.0, 0.0), basis, w, h, hFov)
        assertNotNull(p)
        assertEquals(w / 2, p!!.x, 0.01f)
        assertEquals(h / 2, p.y, 0.01f)
    }

    @Test
    fun targetAtHalfFovLandsOnTheScreenEdge() {
        val basis = SkyMath.basisFromRotationMatrix(upright(0.0))
        val right = SkyMath.project(SkyMath.direction(31.0, 0.0), basis, w, h, hFov)!!
        val left = SkyMath.project(SkyMath.direction(-31.0, 0.0), basis, w, h, hFov)!!
        assertEquals(w, right.x, 0.5f)
        assertEquals(0f, left.x, 0.5f)
    }

    @Test
    fun targetAboveAppearsHigherOnScreen() {
        val basis = SkyMath.basisFromRotationMatrix(upright(0.0))
        val up = SkyMath.project(SkyMath.direction(0.0, 20.0), basis, w, h, hFov)!!
        assertTrue("y=${up.y} should be above centre", up.y < h / 2)
        assertEquals(w / 2, up.x, 0.01f)
    }

    @Test
    fun targetBehindTheCameraIsNotProjected() {
        val basis = SkyMath.basisFromRotationMatrix(upright(0.0))
        assertNull(SkyMath.project(SkyMath.direction(180.0, 0.0), basis, w, h, hFov))
    }

    @Test
    fun azimuthDifferenceTakesTheShortWay() {
        assertEquals(20.0, SkyMath.deltaAzimuth(350.0, 10.0), 1e-9)
        assertEquals(-20.0, SkyMath.deltaAzimuth(10.0, 350.0), 1e-9)
        assertEquals(180.0, SkyMath.deltaAzimuth(0.0, 180.0), 1e-9)
        assertEquals(0.0, SkyMath.deltaAzimuth(123.0, 123.0), 1e-9)
    }

    private fun pt(t: Long, az: Double, el: Double, sunlit: Boolean = true) = SkyPointDto(t, az, el, 1000.0, sunlit)

    @Test
    fun interpolatesBetweenSamplesAndClampsAtTheEnds() {
        val track = listOf(pt(0, 100.0, 0.0), pt(10, 120.0, 10.0), pt(20, 140.0, 0.0))
        val mid = SkyMath.interpolate(track, 5)!!
        assertEquals(110.0, mid.az, 1e-9)
        assertEquals(5.0, mid.el, 1e-9)
        assertEquals(track.first(), SkyMath.interpolate(track, -50))
        assertEquals(track.last(), SkyMath.interpolate(track, 999))
        assertNull(SkyMath.interpolate(emptyList(), 0))
    }

    @Test
    fun interpolationHandlesNorthWraparound() {
        val track = listOf(pt(0, 350.0, 10.0), pt(10, 10.0, 12.0))
        val mid = SkyMath.interpolate(track, 5)!!
        assertEquals(0.0, mid.az % 360.0, 1e-9)
    }

    @Test
    fun pointingHints() {
        assertEquals("On target", SkyMath.pointingHint(100.0, 30.0, 102.0, 32.0))
        assertEquals("Turn right 40°", SkyMath.pointingHint(0.0, 20.0, 40.0, 20.0))
        assertEquals("Turn left 20°, tilt up 30°", SkyMath.pointingHint(10.0, 0.0, 350.0, 30.0))
        assertEquals("Tilt down 15°", SkyMath.pointingHint(0.0, 45.0, 0.0, 30.0))
    }
}
