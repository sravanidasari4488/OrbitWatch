package com.orbitwatch.orbit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Reference vectors were generated with the `sgp4` Python package (Brandon Rhodes' port of Vallado's reference
 * implementation) for [TestData.iss]. Our implementation matched it to ~1e-10 km when cross-checked.
 */
class Sgp4Test {
    private val sgp4 = Sgp4(TestData.iss)
    private val tol = 1e-5 // km

    private fun check(t: Double, r: Triple<Double, Double, Double>, v: Triple<Double, Double, Double>) {
        val s = sgp4.propagate(t)
        assertEquals(r.first, s.position.x, tol, "x @ $t")
        assertEquals(r.second, s.position.y, tol, "y @ $t")
        assertEquals(r.third, s.position.z, tol, "z @ $t")
        assertEquals(v.first, s.velocity.x, 1e-8, "vx @ $t")
        assertEquals(v.second, s.velocity.y, 1e-8, "vy @ $t")
        assertEquals(v.third, s.velocity.z, 1e-8, "vz @ $t")
    }

    @Test
    fun matchesReferenceAtEpoch() = check(
        0.0,
        Triple(4083.902463520656, -993.6319996058096, 5243.603665370765),
        Triple(2.512837295156162, 7.259888524980963, -0.5837785365057586),
    )

    @Test
    fun matchesReferenceAfter60Minutes() = check(
        60.0,
        Triple(-4133.794277857076, -4683.1646974651, -2526.66187094238),
        Triple(2.443896933304947, -5.007590779918752, 5.298596989870338),
    )

    @Test
    fun matchesReferenceAfter6Hours() = check(
        360.0,
        Triple(2748.401544598741, -3564.8924045783733, 4992.448308873714),
        Triple(4.342862050164389, 6.063045163748943, 1.9277717102596412),
    )

    @Test
    fun matchesReferenceAfter1Day() = check(
        1440.0,
        Triple(-3199.1193019953403, -5925.83889519452, -104.28388301035332),
        Triple(4.160900126061046, -2.3408666910921148, 6.034239787489029),
    )

    @Test
    fun orbitalRadiusAndSpeedArePhysical() {
        for (t in listOf(0.0, 10.0, 45.0, 90.0, 500.0, 2000.0)) {
            val s = sgp4.propagate(t)
            assertEquals(6780.0, s.position.norm, 60.0, "radius @ $t")
            assertEquals(7.66, s.velocity.norm, 0.1, "speed @ $t")
        }
    }

    @Test
    fun rejectsDeepSpaceOrbits() {
        // A 12-hour (Molniya-like) orbit is outside the near-earth model.
        val l1 = "1 99999U 24001A   24001.50000000  .00000000  00000-0  00000-0 0  9998"
        val l2 = "2 99999  63.4000 100.0000 7000000 270.0000  10.0000  2.00600000    10"
        val tle = Tle(
            name = "MOLNIYA-LIKE", line1 = l1, line2 = l2, noradId = 99999, epochJd = 2460311.0, bstar = 0.0,
            inclination = Math.toRadians(63.4), raan = 1.0, eccentricity = 0.7, argOfPerigee = 4.7, meanAnomaly = 0.2,
            meanMotion = 2.006 * 2 * Math.PI / 1440.0, revsPerDay = 2.006,
        )
        assertFailsWith<PropagationException> { Sgp4(tle) }
    }
}
