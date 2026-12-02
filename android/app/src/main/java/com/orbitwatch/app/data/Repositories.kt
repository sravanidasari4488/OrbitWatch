package com.orbitwatch.app.data

import com.orbitwatch.app.data.local.PassDao
import com.orbitwatch.app.data.local.PassEntity
import com.orbitwatch.app.data.local.SessionStore
import com.orbitwatch.app.data.local.Tokens
import com.orbitwatch.app.data.remote.ApodDto
import com.orbitwatch.app.data.remote.AuthApi
import com.orbitwatch.app.data.remote.CredentialsRequest
import com.orbitwatch.app.data.remote.DeviceRegistrationRequest
import com.orbitwatch.app.data.remote.ErrorResponse
import com.orbitwatch.app.data.remote.OrbitApi
import com.orbitwatch.app.data.remote.PassDto
import com.orbitwatch.app.data.remote.SatelliteDto
import com.orbitwatch.app.data.remote.SpaceWeatherResponse
import com.orbitwatch.app.data.remote.WatchlistAddRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** A failure with a message that is safe to show to the user. */
class UserFacingException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Maps transport and HTTP errors to friendly messages, using the backend's error envelope when present. */
fun Throwable.toUserMessage(json: Json = Json { ignoreUnknownKeys = true }): String = when (this) {
    is UserFacingException -> message ?: "Something went wrong"
    is HttpException -> {
        val body = runCatching { response()?.errorBody()?.string() }.getOrNull()
        val parsed = body?.let { runCatching { json.decodeFromString<ErrorResponse>(it) }.getOrNull() }
        parsed?.message?.takeIf { it.isNotBlank() } ?: when (code()) {
            401 -> "Please sign in again"
            429 -> "Too many requests - try again in a minute"
            in 500..599 -> "The server is having trouble. Try again soon"
            else -> "Request failed (${code()})"
        }
    }
    is IOException -> "No connection to the OrbitWatch server"
    else -> message ?: "Something went wrong"
}

@Singleton
class AuthRepository @Inject constructor(
    private val authApi: AuthApi,
    private val session: SessionStore,
) {
    suspend fun login(email: String, password: String) {
        val r = authApi.login(CredentialsRequest(email.trim(), password))
        session.saveSession(Tokens(r.accessToken, r.refreshToken), r.user.email)
    }

    suspend fun register(email: String, password: String) {
        val r = authApi.register(CredentialsRequest(email.trim(), password))
        session.saveSession(Tokens(r.accessToken, r.refreshToken), r.user.email)
    }

    suspend fun logout() = session.clearSession()
    suspend fun continueAsGuest() = session.continueAsGuest()
}

@Singleton
class PassRepository @Inject constructor(
    private val api: OrbitApi,
    private val dao: PassDao,
    private val session: SessionStore,
    private val json: Json,
) {
    /** Upcoming passes from the local cache; emits again whenever a refresh rewrites it. */
    fun observeUpcoming(nowSec: Long = System.currentTimeMillis() / 1000): Flow<List<PassDto>> =
        dao.observeUpcoming(nowSec).map { rows -> rows.map { json.decodeFromString<PassDto>(it.json) } }

    suspend fun upcoming(nowSec: Long = System.currentTimeMillis() / 1000): List<PassDto> =
        dao.upcoming(nowSec).map { json.decodeFromString<PassDto>(it.json) }

    suspend fun byId(id: String): PassDto? = dao.byId(id)?.let { json.decodeFromString<PassDto>(it.json) }

    /**
     * Fetches fresh predictions for the saved location and replaces the cache. The server personalises the result
     * to the user's watchlist when a token is attached. Throws on network failure so callers can fall back to cache.
     */
    suspend fun refresh(days: Int = 3, minElevation: Double = 10.0): Int {
        val loc = session.currentLocation() ?: throw UserFacingException("Set your location to see passes")
        val response = api.passes(lat = loc.lat, lon = loc.lon, days = days, minElevation = minElevation)
        dao.replaceAll(
            response.passes.map {
                PassEntity(it.id, it.noradId, it.aosEpochSec, it.losEpochSec, it.score, json.encodeToString(PassDto.serializer(), it))
            },
        )
        session.markRefreshed(response.generatedAtEpochSec)
        return response.passes.size
    }
}

@Singleton
class WatchlistRepository @Inject constructor(private val api: OrbitApi) {
    suspend fun load(): List<SatelliteDto> = api.watchlist().satellites
    suspend fun add(noradId: Int): List<SatelliteDto> = api.addToWatchlist(WatchlistAddRequest(noradId)).satellites
    suspend fun remove(noradId: Int) { api.removeFromWatchlist(noradId) }
    /** Free-text name search; with a blank query, suggests the space stations. */
    suspend fun search(query: String): List<SatelliteDto> =
        if (query.isBlank()) api.satellites(category = "station") else api.satellites(query = query.trim())
}

@Singleton
class SpaceWeatherRepository @Inject constructor(private val api: OrbitApi) {
    suspend fun summary(lat: Double?): SpaceWeatherResponse = api.spaceWeather(lat)
    suspend fun apod(): ApodDto = api.apod()
}

@Singleton
class DeviceRepository @Inject constructor(private val api: OrbitApi, private val session: SessionStore) {
    /** Tells the backend which FCM token and location to alert. Requires a signed-in user. */
    suspend fun register(fcmToken: String) {
        val loc = session.currentLocation()
        api.registerDevice(DeviceRegistrationRequest(fcmToken, loc?.lat, loc?.lon))
    }
}
