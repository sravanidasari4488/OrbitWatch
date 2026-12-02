package com.orbitwatch.app.notifications

import com.orbitwatch.app.data.remote.PassDto
import com.orbitwatch.app.data.remote.ScoreBreakdownDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertRuleTest {
    private val now = 1_000_000L

    private fun pass(score: Int, aosOffset: Long) = PassDto(
        id = "25544-${now + aosOffset}", noradId = 25544, satelliteName = "ISS",
        aosEpochSec = now + aosOffset, tcaEpochSec = now + aosOffset + 240, losEpochSec = now + aosOffset + 480,
        durationSec = 480, maxElevationDeg = 55.0, aosAzimuthDeg = 300.0, tcaAzimuthDeg = 20.0, losAzimuthDeg = 110.0,
        aosDirection = "NW", losDirection = "SE", score = score, rating = "Good",
        breakdown = ScoreBreakdownDto(0.5, 0.5, 0.5, 0.5, 0.5),
    )

    @Test
    fun goodPassFiresTenMinutesBeforeRise() {
        assertEquals(3600L - 600L, alertDelaySeconds(pass(70, 3600), now))
    }

    @Test
    fun passStartingSoonFiresImmediately() {
        assertEquals(0L, alertDelaySeconds(pass(70, 300), now))
    }

    @Test
    fun tooLateOrTooWeakIsSkipped() {
        assertNull(alertDelaySeconds(pass(70, 60), now))   // under two minutes away
        assertNull(alertDelaySeconds(pass(70, -300), now)) // already started
        assertNull(alertDelaySeconds(pass(59, 3600), now)) // below the score threshold
    }

    @Test
    fun customThresholdIsRespected() {
        assertEquals(1200L - 600L, alertDelaySeconds(pass(40, 1200), now, minScore = 40))
    }
}
