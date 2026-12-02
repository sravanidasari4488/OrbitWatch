package com.orbitwatch.api

import com.orbitwatch.AppDependencies
import com.orbitwatch.clients.CloudCoverProvider
import com.orbitwatch.clients.CloudForecast
import com.orbitwatch.clients.RawStorm
import com.orbitwatch.clients.SpaceWeatherSource
import com.orbitwatch.clients.TleSource
import com.orbitwatch.config.AppConfig
import com.orbitwatch.config.CelesTrakConfig
import com.orbitwatch.config.DbConfig
import com.orbitwatch.config.JwtConfig
import com.orbitwatch.config.NasaConfig
import com.orbitwatch.config.SchedulerConfig
import com.orbitwatch.model.ApodDto
import com.orbitwatch.model.SolarFlareDto
import com.orbitwatch.orbit.TestData
import com.orbitwatch.service.PushResult
import com.orbitwatch.service.PushSender
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

class FakeTleSource(private val groups: Map<String, String> = mapOf("stations" to TestData.issText)) : TleSource {
    override suspend fun fetchGroup(group: String): String = groups[group] ?: error("no such group $group")
}

class FakeCloud(var forecast: CloudForecast? = null) : CloudCoverProvider {
    override suspend fun forecast(lat: Double, lon: Double): CloudForecast? = forecast
}

class FakeWeather(var storms: List<RawStorm> = emptyList(), var flares: List<SolarFlareDto> = emptyList()) : SpaceWeatherSource {
    override suspend fun flares(from: LocalDate, to: LocalDate) = flares
    override suspend fun storms(from: LocalDate, to: LocalDate) = storms
    override suspend fun apod() = ApodDto("Test Nebula", "2008-09-20", "A nebula.", "image", "https://example.com/x.jpg", null)
}

class RecordingPush(var result: PushResult = PushResult.SENT) : PushSender {
    data class Sent(val token: String, val title: String, val body: String, val data: Map<String, String>)

    val sent = mutableListOf<Sent>()
    override suspend fun send(token: String, title: String, body: String, data: Map<String, String>): PushResult {
        sent.add(Sent(token, title, body, data))
        return result
    }
}

object TestSupport {
    fun config() = AppConfig(
        jwt = JwtConfig("test-secret-test-secret-test-secret-1234", "orbitwatch-test", "orbitwatch-app-test", 60, 30),
        db = DbConfig("jdbc:h2:mem:${UUID.randomUUID()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", ""),
        celestrak = CelesTrakConfig("http://unused.invalid", 6, listOf("stations")),
        nasa = NasaConfig("http://unused.invalid", "TEST"),
        scheduler = SchedulerConfig(
            enabled = true, tickMinutes = 5, alertScoreThreshold = 40,
            leadMinutesMin = 5, leadMinutesMax = 15, minElevationDeg = 10.0,
        ),
        firebaseCredentialsPath = "",
    )

    fun deps(
        clock: Clock = Clock.systemUTC(),
        cloud: FakeCloud = FakeCloud(),
        weather: FakeWeather = FakeWeather(),
        push: RecordingPush = RecordingPush(),
    ): AppDependencies = AppDependencies.create(
        config = config(),
        tleSource = FakeTleSource(),
        cloud = cloud,
        weather = weather,
        push = push,
        clock = clock,
        bcryptCost = 4,
    )
}
