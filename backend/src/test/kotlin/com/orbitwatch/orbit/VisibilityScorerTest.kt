package com.orbitwatch.orbit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VisibilityScorerTest {
    private fun input(
        maxEl: Double = 70.0,
        mag: Double? = -3.5,
        visible: Int = 240,
        sunEl: Double = -20.0,
        sunlit: Boolean = true,
        dark: Boolean = true,
        cloud: Int? = 0,
    ) = ScoreInput(maxEl, mag, visible, sunEl, sunlit, dark, cloud)

    @Test
    fun perfectPassScoresOneHundred() {
        val r = VisibilityScorer.score(input())
        assertEquals(100, r.score)
        assertEquals("Excellent", r.rating)
    }

    @Test
    fun scoreDropsMonotonicallyWithCloud() {
        val scores = listOf(0, 25, 50, 75, 100).map { VisibilityScorer.score(input(cloud = it)).score }
        assertTrue(scores.zipWithNext().all { (a, b) -> a >= b }, "scores $scores")
        assertEquals(0, scores.last())
    }

    @Test
    fun cloudFactorValues() {
        assertEquals(1.0, VisibilityScorer.cloudFactor(0), 1e-9)
        assertEquals(1.0, VisibilityScorer.cloudFactor(null), 1e-9)
        assertEquals(0.3536, VisibilityScorer.cloudFactor(50), 1e-3)
        assertEquals(0.0, VisibilityScorer.cloudFactor(100), 1e-9)
    }

    @Test
    fun brighterAndHigherIsBetter() {
        val faintLow = VisibilityScorer.score(input(maxEl = 15.0, mag = 3.0, visible = 90)).score
        val brightHigh = VisibilityScorer.score(input(maxEl = 80.0, mag = -3.0, visible = 300)).score
        assertTrue(brightHigh > faintLow)
    }

    @Test
    fun invisiblePassIsZeroWithReason() {
        val shadow = VisibilityScorer.score(input(mag = null, visible = 0, sunlit = false))
        assertEquals(0, shadow.score)
        assertEquals("Not visible", shadow.rating)
        assertTrue(shadow.reason.contains("shadow"))

        val daylight = VisibilityScorer.score(input(mag = null, visible = 0, sunlit = true, dark = false))
        assertEquals(0, daylight.score)
        assertTrue(daylight.reason.contains("too bright"))
    }

    @Test
    fun darknessCurve() {
        assertEquals(1.0, VisibilityScorer.darknessFactor(-30.0), 1e-9)
        assertEquals(1.0, VisibilityScorer.darknessFactor(-18.0), 1e-9)
        assertEquals(0.85, VisibilityScorer.darknessFactor(-12.0), 1e-9)
        assertEquals(0.5, VisibilityScorer.darknessFactor(-6.0), 1e-9)
        assertEquals(0.0, VisibilityScorer.darknessFactor(0.0), 1e-9)
        assertEquals(0.0, VisibilityScorer.darknessFactor(15.0), 1e-9)
    }

    @Test
    fun brightnessCurveIsClamped() {
        assertEquals(1.0, VisibilityScorer.brightnessFactor(-5.0), 1e-9)
        assertEquals(0.0, VisibilityScorer.brightnessFactor(6.0), 1e-9)
        assertEquals(0.0, VisibilityScorer.brightnessFactor(null), 1e-9)
    }

    @Test
    fun ratingBands() {
        assertEquals("Excellent", VisibilityScorer.rating(75))
        assertEquals("Good", VisibilityScorer.rating(74))
        assertEquals("Good", VisibilityScorer.rating(50))
        assertEquals("Fair", VisibilityScorer.rating(25))
        assertEquals("Poor", VisibilityScorer.rating(1))
        assertEquals("Not visible", VisibilityScorer.rating(0))
    }
}
