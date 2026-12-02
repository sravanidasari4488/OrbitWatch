package com.orbitwatch.routes

import com.orbitwatch.AppDependencies
import com.orbitwatch.model.DeviceDto
import com.orbitwatch.model.DeviceRegistrationRequest
import com.orbitwatch.model.LoginRequest
import com.orbitwatch.model.RefreshRequest
import com.orbitwatch.model.RegisterRequest
import com.orbitwatch.model.SatelliteDto
import com.orbitwatch.model.UserDto
import com.orbitwatch.model.WatchlistAddRequest
import com.orbitwatch.model.WatchlistResponse
import com.orbitwatch.orbit.Observer
import com.orbitwatch.repo.SatelliteRecord
import com.orbitwatch.service.PassQuery
import com.orbitwatch.service.badRequest
import com.orbitwatch.service.notFound
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.time.Instant
import java.util.UUID

private const val MAX_SATELLITES_PER_QUERY = 40
private const val MAX_DAYS = 7

fun Route.registerRoutes(deps: AppDependencies) {
    get("/") {
        call.respond(mapOf("service" to "orbitwatch", "docs" to "see docs/openapi.yaml", "api" to "/api/v1"))
    }
    get("/health") {
        val count = deps.satellites.count()
        val updated = deps.satellites.lastUpdatedMs()
        call.respond(
            mapOf(
                "status" to "ok",
                "satellites" to count.toString(),
                "catalogueUpdatedAtEpochSec" to (updated?.div(1000)?.toString() ?: "never"),
            ),
        )
    }

    route("/api/v1") {
        authRoutes(deps)
        satelliteRoutes(deps)
        passRoutes(deps)
        spaceWeatherRoutes(deps)
        authenticate("jwt") {
            accountRoutes(deps)
            watchlistRoutes(deps)
            deviceRoutes(deps)
        }
    }
}

// ------------------------------------------------------------------------------------------------

private fun Route.authRoutes(deps: AppDependencies) {
    rateLimit(RateLimitName("auth")) {
        route("/auth") {
            post("/register") {
                val body = call.receive<RegisterRequest>()
                call.respond(HttpStatusCode.Created, deps.auth.register(body.email, body.password))
            }
            post("/login") {
                val body = call.receive<LoginRequest>()
                call.respond(deps.auth.login(body.email, body.password))
            }
            post("/refresh") {
                val body = call.receive<RefreshRequest>()
                call.respond(deps.auth.refresh(body.refreshToken))
            }
        }
    }
}

private fun Route.accountRoutes(@Suppress("UNUSED_PARAMETER") deps: AppDependencies) {
    get("/me") {
        val principal = call.principal<JWTPrincipal>()!!
        call.respond(UserDto(principal.subject!!, principal.payload.getClaim("email").asString() ?: ""))
    }
}

private fun Route.satelliteRoutes(deps: AppDependencies) {
    route("/satellites") {
        get {
            val limit = (call.request.queryParameters["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 200)
            val offset = (call.request.queryParameters["offset"]?.toLongOrNull() ?: 0L).coerceAtLeast(0)
            val list = deps.satellites.search(
                query = call.request.queryParameters["q"],
                category = call.request.queryParameters["category"],
                limit = limit,
                offset = offset,
            )
            call.respond(list.map { it.toDto() })
        }
        get("/{id}") {
            val rec = deps.satellites.find(call.pathInt("id")) ?: throw notFound("Unknown satellite")
            call.respond(rec.toDto())
        }
        get("/{id}/track") {
            val rec = deps.satellites.find(call.pathInt("id")) ?: throw notFound("Unknown satellite")
            val observer = call.observer()
            val from = call.request.queryParameters["from"]?.toLongOrNull()?.let { Instant.ofEpochSecond(it) } ?: Instant.now()
            val duration = (call.request.queryParameters["durationSec"]?.toIntOrNull() ?: 600).coerceIn(10, 3600)
            val step = (call.request.queryParameters["stepSec"]?.toIntOrNull() ?: 10).coerceIn(1, 120)
            call.respond(deps.passes.track(rec, observer, from, duration, step))
        }
    }
}

private fun Route.passRoutes(deps: AppDependencies) {
    // Public, but personalised when a valid token is supplied (uses the user's watchlist).
    authenticate("jwt", optional = true) {
        get("/passes") {
            val q = call.request.queryParameters
            val observer = call.observer()
            val days = (q["days"]?.toIntOrNull() ?: 3).coerceIn(1, MAX_DAYS)
            val minEl = (q["minElevation"]?.toDoubleOrNull() ?: 10.0).coerceIn(0.0, 80.0)
            val from = q["from"]?.toLongOrNull()?.let { Instant.ofEpochSecond(it) } ?: Instant.now()

            val explicit = q["satellites"]
                ?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.distinct()?.takeIf { it.isNotEmpty() }
            val ids = explicit
                ?: call.userId()?.let { uid -> deps.watchlist.list(uid).takeIf { it.isNotEmpty() } }
                ?: deps.config.defaultSatellites
            if (ids.size > MAX_SATELLITES_PER_QUERY) throw badRequest("At most $MAX_SATELLITES_PER_QUERY satellites per request")

            call.respond(
                deps.passes.passes(
                    PassQuery(
                        observer = observer,
                        noradIds = ids,
                        from = from,
                        to = from.plusSeconds(days * 86_400L),
                        minElevationDeg = minEl,
                        includeTrack = q["includeTrack"]?.toBooleanStrictOrNull() ?: true,
                        visibleOnly = q["visibleOnly"]?.toBooleanStrictOrNull() ?: false,
                    ),
                ),
            )
        }
    }
}

private fun Route.watchlistRoutes(deps: AppDependencies) {
    route("/watchlist") {
        get {
            val ids = deps.watchlist.list(call.userId()!!)
            call.respond(WatchlistResponse(deps.satellites.findAll(ids).map { it.toDto() }))
        }
        post {
            val body = call.receive<WatchlistAddRequest>()
            deps.satellites.find(body.noradId) ?: throw notFound("Unknown satellite ${body.noradId}")
            deps.watchlist.add(call.userId()!!, body.noradId)
            val ids = deps.watchlist.list(call.userId()!!)
            call.respond(HttpStatusCode.Created, WatchlistResponse(deps.satellites.findAll(ids).map { it.toDto() }))
        }
        delete("/{id}") {
            val removed = deps.watchlist.remove(call.userId()!!, call.pathInt("id"))
            if (!removed) throw notFound("Satellite is not on your watchlist")
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

private fun Route.deviceRoutes(deps: AppDependencies) {
    route("/devices") {
        post {
            val body = call.receive<DeviceRegistrationRequest>()
            if (body.fcmToken.isBlank() || body.fcmToken.length > 400) throw badRequest("Invalid FCM token")
            if ((body.lat == null) != (body.lon == null)) throw badRequest("Provide both lat and lon, or neither")
            body.lat?.let { if (it !in -90.0..90.0) throw badRequest("lat out of range") }
            body.lon?.let { if (it !in -180.0..180.0) throw badRequest("lon out of range") }
            val row = deps.devices.upsert(call.userId()!!, body.fcmToken, body.lat, body.lon, System.currentTimeMillis())
            call.respond(HttpStatusCode.Created, DeviceDto(row.id.toString(), row.lat, row.lon))
        }
        delete("/{token}") {
            deps.devices.deleteByToken(call.parameters["token"] ?: throw badRequest("Missing token"))
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

private fun Route.spaceWeatherRoutes(deps: AppDependencies) {
    route("/space-weather") {
        get {
            val lat = call.request.queryParameters["lat"]?.toDoubleOrNull()
            if (lat != null && lat !in -90.0..90.0) throw badRequest("lat out of range")
            call.respond(deps.spaceWeather.summary(lat))
        }
        get("/apod") { call.respond(deps.spaceWeather.apod()) }
    }
}

// ------------------------------------------------------------------------------------------------

private fun ApplicationCall.userId(): UUID? =
    principal<JWTPrincipal>()?.subject?.let { runCatching { UUID.fromString(it) }.getOrNull() }

private fun ApplicationCall.pathInt(name: String): Int =
    parameters[name]?.toIntOrNull() ?: throw badRequest("'$name' must be an integer")

private fun ApplicationCall.observer(): Observer {
    val q = request.queryParameters
    val lat = q["lat"]?.toDoubleOrNull() ?: throw badRequest("Query parameter 'lat' is required")
    val lon = q["lon"]?.toDoubleOrNull() ?: throw badRequest("Query parameter 'lon' is required")
    if (lat !in -90.0..90.0) throw badRequest("lat must be between -90 and 90")
    if (lon !in -180.0..180.0) throw badRequest("lon must be between -180 and 180")
    val alt = (q["altKm"]?.toDoubleOrNull() ?: 0.0).coerceIn(-0.5, 9.0)
    return Observer(lat, lon, alt)
}

private fun SatelliteRecord.toDto() = SatelliteDto(noradId, name, category, stdMagnitude, epochSec)
