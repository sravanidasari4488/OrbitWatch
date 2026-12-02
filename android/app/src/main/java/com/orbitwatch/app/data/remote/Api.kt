package com.orbitwatch.app.data.remote

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/** Unauthenticated endpoints. Kept on a separate client so token refresh can never recurse into itself. */
interface AuthApi {
    @POST("auth/register")
    suspend fun register(@Body body: CredentialsRequest): AuthResponse

    @POST("auth/login")
    suspend fun login(@Body body: CredentialsRequest): AuthResponse

    @POST("auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest): AuthResponse
}

interface OrbitApi {
    @GET("passes")
    suspend fun passes(
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
        @Query("days") days: Int = 3,
        @Query("minElevation") minElevation: Double = 10.0,
        @Query("satellites") satellites: String? = null,
        @Query("visibleOnly") visibleOnly: Boolean = false,
        @Query("includeTrack") includeTrack: Boolean = true,
    ): PassesResponse

    @GET("satellites")
    suspend fun satellites(
        @Query("q") query: String? = null,
        @Query("category") category: String? = null,
        @Query("limit") limit: Int = 40,
    ): List<SatelliteDto>

    @GET("watchlist")
    suspend fun watchlist(): WatchlistResponse

    @POST("watchlist")
    suspend fun addToWatchlist(@Body body: WatchlistAddRequest): WatchlistResponse

    @DELETE("watchlist/{id}")
    suspend fun removeFromWatchlist(@Path("id") noradId: Int): Response<Unit>

    @POST("devices")
    suspend fun registerDevice(@Body body: DeviceRegistrationRequest): DeviceDto

    @GET("space-weather")
    suspend fun spaceWeather(@Query("lat") lat: Double?): SpaceWeatherResponse

    @GET("space-weather/apod")
    suspend fun apod(): ApodDto
}
