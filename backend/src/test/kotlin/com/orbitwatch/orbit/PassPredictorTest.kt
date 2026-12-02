package com.orbitwatch.orbit

import java.time.Instant
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PassPredictorTest {
    private val observer = Observer(28.5, -80.6, 0.0)
    private val epoch = Instant.ofEpochSecond(TestData.ISS_EPOCH_SEC)
    private val passes = PassPredictor().predict(
        tle = TestData.iss,
        standardMagnitude = -1.8,
        observer = observer,
        from = epoch,
        to = epoch.plusSeconds(2 * 86_400L),
        minElevationDeg = 10.0,
    )

    @Test
    fun findsTheExpectedNumberOfPasses() {
        // Cross-checked against an independent scan using the reference sgp4 library: 6 passes >= 10 deg in 48 h.
        assertEquals(6, passes.size)
    }

    @Test
    fun firstAndLastPassMatchReference() {
        val first = passes.first()
        assertEquals(620.5 * 60.0, (first.aos.epochSecond - epoch.epochSecond).toDouble(), 90.0)
        assertEquals(27.2, first.maxElevationDeg, 0.5)
        assertEquals(540.0, first.durationSec.toDouble(), 60.0)
        val last = passes.last()
        assertEquals(67.1, last.maxElevationDeg, 0.5)
    }

    @Test
    fun passStructureIsConsistent() {
        var previousLos = epoch
        for (p in passes) {
            assertTrue(p.aos.isBefore(p.tca) || p.aos == p.tca)
            assertTrue(p.tca.isBefore(p.los) || p.tca == p.los)
            assertTrue(p.maxElevationDeg in 10.0..90.0)
            assertTrue(p.durationSec in 60..1200, "duration ${p.durationSec}")
            assertTrue(p.aosAzimuthDeg in 0.0..360.0 && p.losAzimuthDeg in 0.0..360.0)
            assertTrue(p.aos.isAfter(previousLos), "passes must not overlap")
            // Rise and set elevations should be within a fraction of a degree of the horizon.
            assertTrue(p.samples.first().elevationDeg in -0.5..1.5, "AOS el ${p.samples.first().elevationDeg}")
            assertTrue(p.samples.last().elevationDeg in -1.5..1.5, "LOS el ${p.samples.last().elevationDeg}")
            assertTrue(p.samples.maxOf { it.elevationDeg } <= p.maxElevationDeg + 1e-9)
            // The sky track is time-ordered, 10 s apart.
            p.samples.zipWithNext().forEach { (a, b) -> assertTrue(b.epochSec > a.epochSec) }
            previousLos = p.los
        }
    }

    @Test
    fun onlyTheEveningTwilightPassIsVisible() {
        // Reference scan: pass 1 is in daylight, pass 2 is sunlit in dark twilight (Sun about -15 deg),
        // passes 3, 4 and 6 are in Earth's shadow, pass 5 is sunlit but at sunrise/sunset (Sun ~ 0 deg).
        val visible = passes.filter { it.visibleSeconds > 0 }
        assertEquals(1, visible.size)
        val p = visible.single()
        assertTrue(p === passes[1])
        assertEquals(500.0, p.visibleSeconds.toDouble(), 40.0)
        assertTrue(p.brightestMagnitude != null && p.brightestMagnitude!! < 2.0, "mag ${p.brightestMagnitude}")
        assertTrue(p.sunElevationAtTcaDeg in -17.0..-13.0, "sun ${p.sunElevationAtTcaDeg}")

        assertTrue(passes[0].anySunlit && !passes[0].anyDarkSky, "pass 1 is daylight")
        assertTrue(!passes[2].anySunlit && !passes[3].anySunlit && !passes[5].anySunlit, "night passes are eclipsed")
        assertEquals(null, passes[0].brightestMagnitude)
    }

    @Test
    fun passesAreSeparatedByRoughlyAnOrbit() {
        val gaps = passes.zipWithNext().map { (a, b) -> (b.aos.epochSecond - a.aos.epochSecond) / 60.0 }
        assertTrue(gaps.all { it > 85.0 }, "gaps $gaps")
    }

    @Test
    fun minElevationFiltersPasses() {
        val high = PassPredictor().predict(
            TestData.iss, -1.8, observer, epoch, epoch.plusSeconds(2 * 86_400L), minElevationDeg = 40.0,
        )
        assertEquals(2, high.size) // 47.0 and 67.1 deg per the reference scan
        assertTrue(high.all { it.maxElevationDeg >= 40.0 })
    }

    @Test
    fun doesNotThrowWhenPropagatingFarPastEpoch() {
        val result = PassPredictor().predict(
            TestData.iss, -1.8, observer, epoch.plusSeconds(86_400L * 4000), epoch.plusSeconds(86_400L * 4001),
        )
        // Four thousand days past epoch the bstar drag term has decayed the orbit; the predictor must not throw.
        assertTrue(result.all { it.maxElevationDeg >= 10.0 })
    }

    @Test
    fun magnitudeFormula() {
        // At the reference geometry (1000 km, 50% phase) the apparent magnitude equals the standard magnitude.
        assertEquals(-1.8, PassPredictor.magnitude(-1.8, 1000.0, PI / 2), 1e-9)
        // Twice as far is 5*log10(2) = 1.505 magnitudes fainter.
        assertEquals(-1.8 + 1.505, PassPredictor.magnitude(-1.8, 2000.0, PI / 2), 1e-3)
        // A full phase (satellite between observer and Sun, phase ~ 0) is brighter than a thin crescent.
        assertTrue(PassPredictor.magnitude(-1.8, 1000.0, 0.3) < PassPredictor.magnitude(-1.8, 1000.0, 2.8))
    }
}
