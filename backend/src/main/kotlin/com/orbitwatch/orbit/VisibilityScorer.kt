package com.orbitwatch.orbit

import kotlin.math.pow
import kotlin.math.roundToInt

/** Inputs to the "will I actually see it?" model, all derived from a [RawPass] and a weather forecast. */
data class ScoreInput(
    val maxElevationDeg: Double,
    val brightestMagnitude: Double?,
    val visibleSeconds: Int,
    val sunElevationAtTcaDeg: Double,
    val anySunlit: Boolean,
    val anyDarkSky: Boolean,
    val cloudCoverPercent: Int?,
)

data class ScoreBreakdown(
    val brightness: Double,
    val elevation: Double,
    val duration: Double,
    val darkness: Double,
    val cloud: Double,
)

data class VisibilityScore(
    val score: Int,
    val rating: String,
    val breakdown: ScoreBreakdown,
    /** Human-readable reason when the pass cannot be seen, empty otherwise. */
    val reason: String,
)

/**
 * Turns pass geometry + weather into a single 0-100 visibility score.
 *
 * score = 100 * (0.45 brightness + 0.25 elevation + 0.30 duration) * (0.6 + 0.4 darkness) * cloudFactor
 *
 * A pass with no sunlit, dark-sky samples is hard-gated to 0 and given an explanation. All thresholds are
 * unit-tested in VisibilityScorerTest so they can be tuned with confidence.
 */
object VisibilityScorer {
    const val BRIGHTEST_MAG = -3.5
    const val FAINTEST_MAG = 4.0
    const val FULL_ELEVATION_DEG = 70.0
    const val FULL_DURATION_SEC = 240.0

    fun score(input: ScoreInput): VisibilityScore {
        val cloudFactor = cloudFactor(input.cloudCoverPercent)
        val darkness = darknessFactor(input.sunElevationAtTcaDeg)
        val brightness = brightnessFactor(input.brightestMagnitude)
        val elevation = (input.maxElevationDeg / FULL_ELEVATION_DEG).coerceIn(0.0, 1.0)
        val duration = (input.visibleSeconds / FULL_DURATION_SEC).coerceIn(0.0, 1.0)
        val breakdown = ScoreBreakdown(brightness, elevation, duration, darkness, cloudFactor)

        if (input.visibleSeconds <= 0 || input.brightestMagnitude == null) {
            val reason = when {
                !input.anySunlit -> "Satellite is in Earth's shadow during this pass"
                !input.anyDarkSky -> "Sky is too bright (daylight or twilight)"
                else -> "Satellite is not lit while the sky is dark"
            }
            return VisibilityScore(0, "Not visible", breakdown, reason)
        }

        val base = 0.45 * brightness + 0.25 * elevation + 0.30 * duration
        val raw = 100.0 * base * (0.6 + 0.4 * darkness) * cloudFactor
        val score = raw.roundToInt().coerceIn(0, 100)
        return VisibilityScore(score, rating(score), breakdown, if (cloudFactor < 0.2) "Heavy cloud cover expected" else "")
    }

    fun rating(score: Int): String = when {
        score >= 75 -> "Excellent"
        score >= 50 -> "Good"
        score >= 25 -> "Fair"
        score > 0 -> "Poor"
        else -> "Not visible"
    }

    /** Linear from magnitude +4 (barely visible) to -3.5 (brilliant). */
    fun brightnessFactor(magnitude: Double?): Double {
        if (magnitude == null) return 0.0
        return ((FAINTEST_MAG - magnitude) / (FAINTEST_MAG - BRIGHTEST_MAG)).coerceIn(0.0, 1.0)
    }

    /** Piecewise: Sun at -18 deg (astronomical night) = 1.0, -12 = 0.85, -6 = 0.5, 0 or above = 0. */
    fun darknessFactor(sunElevationDeg: Double): Double = when {
        sunElevationDeg <= -18.0 -> 1.0
        sunElevationDeg <= -12.0 -> 0.85 + (-12.0 - sunElevationDeg) / 6.0 * 0.15
        sunElevationDeg <= -6.0 -> 0.5 + (-6.0 - sunElevationDeg) / 6.0 * 0.35
        sunElevationDeg < 0.0 -> (0.0 - sunElevationDeg) / 6.0 * 0.5
        else -> 0.0
    }

    /** 0% cloud -> 1.0, 50% -> ~0.35, 100% -> 0. Unknown weather is treated as clear but flagged by the caller. */
    fun cloudFactor(cloudCoverPercent: Int?): Double {
        if (cloudCoverPercent == null) return 1.0
        return (1.0 - cloudCoverPercent.coerceIn(0, 100) / 100.0).pow(1.5)
    }
}
