package com.orbitwatch.orbit

import java.time.Instant
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AstroTest {
    @Test
    fun gmstAtJ2000() {
        // GMST at 2000-01-01 12:00 UT1 is 18.697374558 h = 280.46061837 degrees.
        assertEquals(280.46061837, Math.toDegrees(Astro.gmst(2451545.0)), 1e-5)
    }

    @Test
    fun julianDateOfUnixEpoch() {
        assertEquals(2440587.5, Astro.julianDate(Instant.EPOCH), 1e-9)
        assertEquals(2451545.0, Astro.julianDate(Instant.parse("2000-01-01T12:00:00Z")), 1e-9)
    }

    @Test
    fun observerOnEquatorPrimeMeridian() {
        val p = Astro.observerEcef(Observer(0.0, 0.0, 0.0))
        assertEquals(6378.137, p.x, 1e-6)
        assertEquals(0.0, p.y, 1e-6)
        assertEquals(0.0, p.z, 1e-6)
    }

    @Test
    fun observerAtPoleUsesPolarRadius() {
        val p = Astro.observerEcef(Observer(90.0, 0.0, 0.0))
        assertEquals(6356.752, p.z, 1e-2)
    }

    @Test
    fun targetDirectlyAboveIsAtZenith() {
        val o = Observer(35.0, 20.0, 0.0)
        val ecef = Astro.observerEcef(o)
        val target = ecef + ecef.unit() * 400.0
        val look = Astro.lookAngles(o, ecef, target)
        // The geodetic vertical differs slightly from the geocentric radial, so allow a small offset from 90 deg.
        assertTrue(look.elevationDeg > 89.0, "elevation ${look.elevationDeg}")
        assertEquals(400.0, look.rangeKm, 1.0)
    }

    @Test
    fun azimuthConventions() {
        val o = Observer(0.0, 0.0, 0.0)
        val ecef = Astro.observerEcef(o)
        // At lat=lon=0: +Z is north, +Y is east.
        val north = Astro.lookAngles(o, ecef, ecef + Vec3(0.0, 0.0, 500.0))
        val east = Astro.lookAngles(o, ecef, ecef + Vec3(0.0, 500.0, 0.0))
        val south = Astro.lookAngles(o, ecef, ecef + Vec3(0.0, 0.0, -500.0))
        assertEquals(0.0, north.azimuthDeg, 1e-6)
        assertEquals(90.0, east.azimuthDeg, 1e-6)
        assertEquals(180.0, south.azimuthDeg, 1e-6)
        assertEquals(0.0, north.elevationDeg, 1e-6)
    }

    @Test
    fun compassPoints() {
        assertEquals("N", Astro.compass(0.0))
        assertEquals("N", Astro.compass(359.0))
        assertEquals("NE", Astro.compass(45.0))
        assertEquals("S", Astro.compass(181.0))
        assertEquals("NW", Astro.compass(315.0))
    }

    @Test
    fun sunDirectionAtEquinoxesAndSolstice() {
        // March equinox 2000 (~Mar 20 07:35 UT): declination ~ 0.
        val equinox = Astro.sunPosition(Astro.julianDate(Instant.parse("2000-03-20T07:35:00Z")))
        assertTrue(abs(equinox.z / equinox.norm) < 0.005, "z/r = ${equinox.z / equinox.norm}")
        // June solstice: declination ~ +23.44 deg.
        val solstice = Astro.sunPosition(Astro.julianDate(Instant.parse("2000-06-21T01:48:00Z")))
        assertEquals(23.44, Math.toDegrees(Math.asin(solstice.z / solstice.norm)), 0.05)
        // Distance ~1 AU.
        assertEquals(1.0, equinox.norm / Astro.AU_KM, 0.02)
    }

    @Test
    fun sunIsHighAtNoonAndLowAtMidnightOnEquator() {
        // Equinox, Greenwich: solar noon about 12:00 UT, midnight about 00:00 UT.
        val o = Observer(0.0, 0.0, 0.0)
        val noon = Astro.sunElevationDeg(o, Astro.julianDate(Instant.parse("2021-03-20T12:05:00Z")))
        val midnight = Astro.sunElevationDeg(o, Astro.julianDate(Instant.parse("2021-03-20T00:05:00Z")))
        assertTrue(noon > 85.0, "noon elevation $noon")
        assertTrue(midnight < -85.0, "midnight elevation $midnight")
    }

    @Test
    fun earthShadowCylinder() {
        val sun = Vec3(Astro.AU_KM, 0.0, 0.0)
        assertTrue(Astro.isSunlit(Vec3(7000.0, 0.0, 0.0), sun), "day side")
        assertTrue(!Astro.isSunlit(Vec3(-7000.0, 0.0, 0.0), sun), "directly behind Earth")
        assertTrue(Astro.isSunlit(Vec3(-7000.0, 7000.0, 0.0), sun), "behind, but outside the cylinder")
        assertTrue(Astro.isSunlit(Vec3(0.0, 7000.0, 0.0), sun), "terminator")
    }
}
