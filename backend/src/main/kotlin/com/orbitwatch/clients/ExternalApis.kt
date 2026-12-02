package com.orbitwatch.clients

import com.orbitwatch.config.CelesTrakConfig
import com.orbitwatch.config.NasaConfig
import com.orbitwatch.model.ApodDto
import com.orbitwatch.model.SolarFlareDto
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

class UpstreamException(val service: String, message: String) : RuntimeException("$service: $message")

private val json = Json { ignoreUnknownKeys = true; isLenient = true }

object HttpClients {
    fun create(): HttpClient = HttpClient(CIO) {
        install(HttpTimeout) {
            requestTimeoutMillis = 20_000
            connectTimeoutMillis = 8_000
        }
        expectSuccess = false
    }
}

// ---------------------------------------------------------------------------------------------
// CelesTrak: orbital elements (TLE)
// ---------------------------------------------------------------------------------------------

interface TleSource {
    /** Returns raw 3-line TLE text for a CelesTrak group such as `stations` or `visual`. */
    suspend fun fetchGroup(group: String): String
}

class CelesTrakClient(private val http: HttpClient, private val config: CelesTrakConfig) : TleSource {
    override suspend fun fetchGroup(group: String): String {
        val response = http.get("${config.baseUrl}/NORAD/elements/gp.php") {
            parameter("GROUP", group)
            parameter("FORMAT", "tle")
            header("User-Agent", "OrbitWatch/1.0 (educational project)")
        }
        if (!response.status.isSuccess()) throw UpstreamException("CelesTrak", "HTTP ${response.status.value}")
        return response.bodyAsText()
    }
}

// ---------------------------------------------------------------------------------------------
// Open-Meteo: hourly cloud cover forecast
// ---------------------------------------------------------------------------------------------

/** Hourly total cloud cover (percent). Hour starts are unix seconds, UTC. */
class CloudForecast(private val hourStartSec: LongArray, private val cover: IntArray) {
    /** Mean cloud cover for the hours overlapping [startSec, endSec], or null if the forecast does not reach them. */
    fun averageBetween(startSec: Long, endSec: Long): Int? {
        val values = ArrayList<Int>()
        for (i in hourStartSec.indices) {
            val h0 = hourStartSec[i]
            val h1 = h0 + 3600
            if (h1 > startSec && h0 <= endSec) values.add(cover[i])
        }
        return if (values.isEmpty()) null else values.average().toInt()
    }
}

interface CloudCoverProvider {
    suspend fun forecast(lat: Double, lon: Double): CloudForecast?
}

class OpenMeteoClient(private val http: HttpClient, private val baseUrl: String = "https://api.open-meteo.com") :
    CloudCoverProvider {

    @Serializable
    private data class Response(val hourly: Hourly? = null)

    @Serializable
    private data class Hourly(
        val time: List<Long> = emptyList(),
        @SerialName("cloud_cover") val cloudCover: List<Double?> = emptyList(),
    )

    override suspend fun forecast(lat: Double, lon: Double): CloudForecast? {
        val response = http.get("$baseUrl/v1/forecast") {
            parameter("latitude", lat)
            parameter("longitude", lon)
            parameter("hourly", "cloud_cover")
            parameter("forecast_days", 7)
            parameter("timezone", "GMT")
            parameter("timeformat", "unixtime")
        }
        if (!response.status.isSuccess()) throw UpstreamException("Open-Meteo", "HTTP ${response.status.value}")
        val hourly = json.decodeFromString<Response>(response.bodyAsText()).hourly ?: return null
        val n = minOf(hourly.time.size, hourly.cloudCover.size)
        if (n == 0) return null
        return CloudForecast(
            LongArray(n) { hourly.time[it] },
            IntArray(n) { (hourly.cloudCover[it] ?: 0.0).toInt() },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// NASA: DONKI space weather + APOD
// ---------------------------------------------------------------------------------------------

data class RawStorm(val id: String, val startEpochSec: Long, val maxKp: Double, val link: String?)

interface SpaceWeatherSource {
    suspend fun flares(from: LocalDate, to: LocalDate): List<SolarFlareDto>
    suspend fun storms(from: LocalDate, to: LocalDate): List<RawStorm>
    suspend fun apod(): ApodDto
}

class NasaClient(private val http: HttpClient, private val config: NasaConfig) : SpaceWeatherSource {
    private val log = LoggerFactory.getLogger(NasaClient::class.java)

    @Serializable
    private data class Flr(
        val flrID: String,
        val beginTime: String? = null,
        val peakTime: String? = null,
        val classType: String? = null,
        val sourceLocation: String? = null,
        val link: String? = null,
    )

    @Serializable
    private data class Kp(val observedTime: String? = null, val kpIndex: Double = 0.0)

    @Serializable
    private data class Gst(
        val gstID: String,
        val startTime: String? = null,
        val allKpIndex: List<Kp>? = null,
        val link: String? = null,
    )

    @Serializable
    private data class Apod(
        val title: String = "",
        val date: String = "",
        val explanation: String = "",
        @SerialName("media_type") val mediaType: String = "image",
        val url: String = "",
        val copyright: String? = null,
    )

    private suspend fun getText(path: String, from: LocalDate? = null, to: LocalDate? = null): String {
        val response = try {
            http.get("${config.baseUrl}$path") {
                parameter("api_key", config.apiKey)
                if (from != null) parameter("startDate", from.toString())
                if (to != null) parameter("endDate", to.toString())
            }
        } catch (e: io.ktor.client.plugins.HttpRequestTimeoutException) {
            throw UpstreamException("NASA", "request timed out")
        } catch (e: java.io.IOException) {
            throw UpstreamException("NASA", "network error (${e.javaClass.simpleName})")
        }
        if (response.status == HttpStatusCode.TooManyRequests) throw UpstreamException("NASA", "rate limited (HTTP 429)")
        if (!response.status.isSuccess()) throw UpstreamException("NASA", "HTTP ${response.status.value}")
        return response.bodyAsText()
    }

    override suspend fun flares(from: LocalDate, to: LocalDate): List<SolarFlareDto> {
        val body = getText("/DONKI/FLR", from, to)
        if (body.isBlank()) return emptyList() // DONKI returns an empty body when there are no events
        return json.decodeFromString<List<Flr>>(body).mapNotNull { f ->
            val begin = parseNasaTime(f.beginTime) ?: return@mapNotNull null
            SolarFlareDto(
                id = f.flrID,
                classType = f.classType ?: "?",
                beginTimeEpochSec = begin,
                peakTimeEpochSec = parseNasaTime(f.peakTime),
                sourceLocation = f.sourceLocation,
                link = f.link,
            )
        }
    }

    override suspend fun storms(from: LocalDate, to: LocalDate): List<RawStorm> {
        val body = getText("/DONKI/GST", from, to)
        if (body.isBlank()) return emptyList()
        return json.decodeFromString<List<Gst>>(body).mapNotNull { g ->
            val start = parseNasaTime(g.startTime) ?: return@mapNotNull null
            val maxKp = g.allKpIndex?.maxOfOrNull { it.kpIndex } ?: 0.0
            RawStorm(g.gstID, start, maxKp, g.link)
        }
    }

    override suspend fun apod(): ApodDto {
        val a = json.decodeFromString<Apod>(getText("/planetary/apod"))
        log.debug("APOD fetched: {}", a.title)
        return ApodDto(a.title, a.date, a.explanation, a.mediaType, a.url, a.copyright?.trim())
    }

    companion object {
        private val NASA_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm[:ss]X")

        /** DONKI timestamps look like `2024-05-10T06:27Z` (no seconds), which Instant.parse rejects. */
        fun parseNasaTime(s: String?): Long? =
            s?.let { runCatching { OffsetDateTime.parse(it, NASA_TIME).toEpochSecond() }.getOrNull() }
    }
}