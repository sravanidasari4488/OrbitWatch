package com.orbitwatch.model

import kotlinx.serialization.Serializable

// ---------- Errors ----------

@Serializable
data class ErrorResponse(val code: String, val message: String)

// ---------- Auth ----------

@Serializable
data class RegisterRequest(val email: String, val password: String)

@Serializable
data class LoginRequest(val email: String, val password: String)

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class UserDto(val id: String, val email: String)

@Serializable
data class AuthResponse(
    val accessToken: String,
    val refreshToken: String,
    val expiresInSeconds: Long,
    val user: UserDto,
)

// ---------- Satellites ----------

@Serializable
data class SatelliteDto(
    val noradId: Int,
    val name: String,
    val category: String,
    val stdMagnitude: Double,
    val tleEpochSec: Long,
)

@Serializable
data class SkyPointDto(
    val t: Long,
    val az: Double,
    val el: Double,
    val rangeKm: Double,
    val sunlit: Boolean,
)

@Serializable
data class TrackResponse(
    val noradId: Int,
    val name: String,
    val points: List<SkyPointDto>,
)

// ---------- Passes ----------

@Serializable
data class ObserverDto(val lat: Double, val lon: Double, val altKm: Double = 0.0)

@Serializable
data class ScoreBreakdownDto(
    val brightness: Double,
    val elevation: Double,
    val duration: Double,
    val darkness: Double,
    val cloud: Double,
)

@Serializable
data class PassDto(
    val id: String,
    val noradId: Int,
    val satelliteName: String,
    val aosEpochSec: Long,
    val tcaEpochSec: Long,
    val losEpochSec: Long,
    val durationSec: Long,
    val maxElevationDeg: Double,
    val aosAzimuthDeg: Double,
    val tcaAzimuthDeg: Double,
    val losAzimuthDeg: Double,
    val aosDirection: String,
    val losDirection: String,
    val magnitude: Double? = null,
    val visibleSeconds: Int,
    val sunElevationDeg: Double,
    val cloudCoverPercent: Int? = null,
    val score: Int,
    val rating: String,
    val reason: String = "",
    val breakdown: ScoreBreakdownDto,
    val track: List<SkyPointDto> = emptyList(),
)

@Serializable
data class PassesResponse(
    val observer: ObserverDto,
    val generatedAtEpochSec: Long,
    val weatherAvailable: Boolean,
    val passes: List<PassDto>,
)

// ---------- Watchlist & devices ----------

@Serializable
data class WatchlistAddRequest(val noradId: Int)

@Serializable
data class WatchlistResponse(val satellites: List<SatelliteDto>)

@Serializable
data class DeviceRegistrationRequest(
    val fcmToken: String,
    val lat: Double? = null,
    val lon: Double? = null,
)

@Serializable
data class DeviceDto(val id: String, val lat: Double?, val lon: Double?)

// ---------- Space weather ----------

@Serializable
data class SolarFlareDto(
    val id: String,
    val classType: String,
    val beginTimeEpochSec: Long,
    val peakTimeEpochSec: Long? = null,
    val sourceLocation: String? = null,
    val link: String? = null,
)

@Serializable
data class GeomagneticStormDto(
    val id: String,
    val startTimeEpochSec: Long,
    val maxKp: Double,
    val gScale: String,
    val link: String? = null,
)

@Serializable
data class SpaceWeatherResponse(
    val generatedAtEpochSec: Long,
    val flares: List<SolarFlareDto>,
    val storms: List<GeomagneticStormDto>,
    val auroraLikely: Boolean,
    val auroraNote: String,
    val minKpForAurora: Double? = null,
)

@Serializable
data class ApodDto(
    val title: String,
    val date: String,
    val explanation: String,
    val mediaType: String,
    val url: String,
    val copyright: String? = null,
)
