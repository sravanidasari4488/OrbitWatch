package com.orbitwatch.api

import com.orbitwatch.clients.CloudForecast
import com.orbitwatch.clients.RawStorm
import com.orbitwatch.model.AuthResponse
import com.orbitwatch.model.ErrorResponse
import com.orbitwatch.model.PassesResponse
import com.orbitwatch.model.SatelliteDto
import com.orbitwatch.model.SpaceWeatherResponse
import com.orbitwatch.model.TrackResponse
import com.orbitwatch.model.WatchlistResponse
import com.orbitwatch.orbit.TestData
import com.orbitwatch.orbitWatchModule
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private val json = Json { ignoreUnknownKeys = true }
private suspend inline fun <reified T> HttpResponse.body2(): T = json.decodeFromString(bodyAsText())

class ApplicationTest {
    private val epochSec = TestData.ISS_EPOCH_SEC

    private suspend fun HttpClient.postJson(path: String, body: String, token: String? = null) = post(path) {
        contentType(ContentType.Application.Json)
        if (token != null) header(HttpHeaders.Authorization, "Bearer $token")
        setBody(body)
    }

    private suspend fun HttpClient.register(email: String = "sravani@example.com", password: String = "correct-horse"): AuthResponse {
        val r = postJson("/api/v1/auth/register", """{"email":"$email","password":"$password"}""")
        assertEquals(HttpStatusCode.Created, r.status, r.bodyAsText())
        return r.body2()
    }

    private fun withApp(
        deps: com.orbitwatch.AppDependencies = TestSupport.deps(),
        block: suspend ApplicationTestBuilder.(com.orbitwatch.AppDependencies) -> Unit,
    ) = testApplication {
        application { orbitWatchModule(deps) }
        block(deps)
    }

    @Test
    fun healthEndpointIsPublic() = withApp {
        val r = client.get("/health")
        assertEquals(HttpStatusCode.OK, r.status)
        assertTrue(r.bodyAsText().contains("\"status\":\"ok\""))
    }

    @Test
    fun registerLoginRefreshFlow() = withApp {
        val reg = client.register()
        assertTrue(reg.accessToken.isNotBlank() && reg.refreshToken.isNotBlank())
        assertEquals("sravani@example.com", reg.user.email)

        // Duplicate registration (case-insensitive) is a conflict.
        val dup = client.postJson("/api/v1/auth/register", """{"email":"Sravani@Example.com","password":"correct-horse"}""")
        assertEquals(HttpStatusCode.Conflict, dup.status)

        // Login: right and wrong password.
        val ok = client.postJson("/api/v1/auth/login", """{"email":"sravani@example.com","password":"correct-horse"}""")
        assertEquals(HttpStatusCode.OK, ok.status)
        val bad = client.postJson("/api/v1/auth/login", """{"email":"sravani@example.com","password":"wrong-password"}""")
        assertEquals(HttpStatusCode.Unauthorized, bad.status)
        assertEquals("unauthorized", bad.body2<ErrorResponse>().code)

        // Refresh tokens rotate: the old one stops working.
        val refreshed = client.postJson("/api/v1/auth/refresh", """{"refreshToken":"${reg.refreshToken}"}""")
        assertEquals(HttpStatusCode.OK, refreshed.status)
        val newTokens = refreshed.body2<AuthResponse>()
        assertNotEquals(reg.refreshToken, newTokens.refreshToken)
        val reuse = client.postJson("/api/v1/auth/refresh", """{"refreshToken":"${reg.refreshToken}"}""")
        assertEquals(HttpStatusCode.Unauthorized, reuse.status)
    }

    @Test
    fun registrationValidatesInput() = withApp {
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/api/v1/auth/register", """{"email":"nope","password":"longenough"}""").status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/api/v1/auth/register", """{"email":"a@b.co","password":"short"}""").status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/api/v1/auth/register", "{not json").status)
    }

    @Test
    fun protectedRoutesRequireAToken() = withApp {
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/watchlist").status)
        assertEquals(HttpStatusCode.Unauthorized, client.postJson("/api/v1/devices", """{"fcmToken":"x"}""").status)
        val forged = client.get("/api/v1/watchlist") { header(HttpHeaders.Authorization, "Bearer not.a.jwt") }
        assertEquals(HttpStatusCode.Unauthorized, forged.status)
    }

    @Test
    fun catalogueAndTrack() = withApp { deps ->
        assertEquals(1, deps.tle.refresh())
        val list = client.get("/api/v1/satellites?q=iss").body2<List<SatelliteDto>>()
        assertEquals(listOf(25544), list.map { it.noradId })
        assertEquals(-1.8, list.single().stdMagnitude, 1e-9)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/satellites/1").status)

        val track = client.get("/api/v1/satellites/25544/track?lat=28.5&lon=-80.6&from=$epochSec&durationSec=300&stepSec=60")
            .body2<TrackResponse>()
        assertEquals(6, track.points.size)
        assertTrue(track.points.all { it.az in 0.0..360.0 && it.rangeKm > 300.0 })
    }

    @Test
    fun passesEndpointValidatesAndPredicts() = withApp { deps ->
        deps.tle.refresh()
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/v1/passes").status)
        assertEquals(HttpStatusCode.BadRequest, client.get("/api/v1/passes?lat=95&lon=0").status)

        val r = client.get("/api/v1/passes?lat=28.5&lon=-80.6&from=$epochSec&days=2&satellites=25544&minElevation=10")
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val body = r.body2<PassesResponse>()
        assertEquals(6, body.passes.size)
        assertTrue(!body.weatherAvailable)
        assertEquals(body.passes.map { it.aosEpochSec }, body.passes.map { it.aosEpochSec }.sorted())
        assertTrue(body.passes.all { it.track.isNotEmpty() })

        val best = body.passes.maxBy { it.score }
        assertTrue(best.score > 20, "visible evening pass should score; got ${best.score}")
        assertEquals(1, body.passes.count { it.score > 0 })
        assertTrue(body.passes.filter { it.score == 0 }.all { it.reason.isNotBlank() })

        // visibleOnly and includeTrack=false shrink the payload.
        val slim = client.get("/api/v1/passes?lat=28.5&lon=-80.6&from=$epochSec&days=2&satellites=25544&visibleOnly=true&includeTrack=false")
            .body2<PassesResponse>()
        assertEquals(1, slim.passes.size)
        assertTrue(slim.passes.single().track.isEmpty())
    }

    @Test
    fun cloudCoverIsFactoredIntoTheScore() {
        // 100% cloud for every hour in the forecast.
        val hours = LongArray(24 * 7) { epochSec / 3600 * 3600 - 3600 + it * 3600L }
        val cloudy = FakeCloud(CloudForecast(hours, IntArray(hours.size) { 100 }))
        withApp(TestSupport.deps(cloud = cloudy)) { deps ->
            deps.tle.refresh()
            val body = client.get("/api/v1/passes?lat=28.5&lon=-80.6&from=$epochSec&days=2&satellites=25544")
                .body2<PassesResponse>()
            assertTrue(body.weatherAvailable)
            assertTrue(body.passes.all { it.cloudCoverPercent == 100 })
            assertTrue(body.passes.all { it.score == 0 }, "fully overcast sky means nothing is visible")
        }
    }

    @Test
    fun watchlistLifecycleAndPersonalisedPasses() = withApp { deps ->
        deps.tle.refresh()
        val token = client.register().accessToken

        val empty = client.get("/api/v1/watchlist") { header(HttpHeaders.Authorization, "Bearer $token") }
        assertEquals(0, empty.body2<WatchlistResponse>().satellites.size)

        assertEquals(HttpStatusCode.NotFound, client.postJson("/api/v1/watchlist", """{"noradId":1}""", token).status)
        val added = client.postJson("/api/v1/watchlist", """{"noradId":25544}""", token)
        assertEquals(HttpStatusCode.Created, added.status)
        assertEquals(listOf(25544), added.body2<WatchlistResponse>().satellites.map { it.noradId })
        // Adding twice is idempotent.
        assertEquals(1, client.postJson("/api/v1/watchlist", """{"noradId":25544}""", token).body2<WatchlistResponse>().satellites.size)

        // With a token and no explicit satellites, passes come from the watchlist.
        val passes = client.get("/api/v1/passes?lat=28.5&lon=-80.6&from=$epochSec&days=2") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }.body2<PassesResponse>()
        assertTrue(passes.passes.isNotEmpty() && passes.passes.all { it.noradId == 25544 })

        val del = client.delete("/api/v1/watchlist/25544") { header(HttpHeaders.Authorization, "Bearer $token") }
        assertEquals(HttpStatusCode.NoContent, del.status)
        val again = client.delete("/api/v1/watchlist/25544") { header(HttpHeaders.Authorization, "Bearer $token") }
        assertEquals(HttpStatusCode.NotFound, again.status)
    }

    @Test
    fun deviceRegistration() = withApp {
        val token = client.register().accessToken
        val ok = client.postJson("/api/v1/devices", """{"fcmToken":"abc123","lat":16.5,"lon":80.6}""", token)
        assertEquals(HttpStatusCode.Created, ok.status)
        // Re-registering the same token updates the row rather than failing on the unique index.
        assertEquals(HttpStatusCode.Created, client.postJson("/api/v1/devices", """{"fcmToken":"abc123","lat":17.0,"lon":80.0}""", token).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/api/v1/devices", """{"fcmToken":"abc123","lat":17.0}""", token).status)
        assertEquals(HttpStatusCode.BadRequest, client.postJson("/api/v1/devices", """{"fcmToken":"","lat":1.0,"lon":1.0}""", token).status)
        val del = client.delete("/api/v1/devices/abc123") { header(HttpHeaders.Authorization, "Bearer $token") }
        assertEquals(HttpStatusCode.NoContent, del.status)
    }

    @Test
    fun spaceWeatherAuroraDependsOnLatitude() {
        val now = System.currentTimeMillis() / 1000
        val weather = FakeWeather(storms = listOf(RawStorm("GST-1", now - 3600, 7.0, null)))
        withApp(TestSupport.deps(weather = weather)) {
            val north = client.get("/api/v1/space-weather?lat=55").body2<SpaceWeatherResponse>()
            assertTrue(north.auroraLikely, north.auroraNote)
            assertEquals("G3", north.storms.single().gScale)
            val tropics = client.get("/api/v1/space-weather?lat=16.5").body2<SpaceWeatherResponse>()
            assertTrue(!tropics.auroraLikely, tropics.auroraNote)
            assertEquals(HttpStatusCode.OK, client.get("/api/v1/space-weather/apod").status)
        }
    }
}
