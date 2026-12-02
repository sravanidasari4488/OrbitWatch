package com.orbitwatch

import com.orbitwatch.clients.CelesTrakClient
import com.orbitwatch.clients.HttpClients
import com.orbitwatch.clients.NasaClient
import com.orbitwatch.clients.OpenMeteoClient
import com.orbitwatch.clients.UpstreamException
import com.orbitwatch.config.AppConfig
import com.orbitwatch.model.ErrorResponse
import com.orbitwatch.routes.registerRoutes
import com.orbitwatch.service.ApiException
import com.orbitwatch.service.FcmPushSender
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.plugins.ratelimit.RateLimit
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.ContentTransformationException
import io.ktor.server.response.respond
import io.ktor.server.routing.routing
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import kotlin.time.Duration.Companion.minutes

private val log = LoggerFactory.getLogger("com.orbitwatch.Application")

/** Entry point referenced from application.conf. Wires production integrations, then installs the app. */
fun Application.module() {
    val config = AppConfig.from(environment.config)
    val http = HttpClients.create()
    val deps = AppDependencies.create(
        config = config,
        tleSource = CelesTrakClient(http, config.celestrak),
        cloud = OpenMeteoClient(http),
        weather = NasaClient(http, config.nasa),
        push = FcmPushSender.create(config.firebaseCredentialsPath),
    )
    orbitWatchModule(deps, startBackgroundJobs = true)
    monitor.subscribe(ApplicationStopped) { http.close() }
}

fun Application.orbitWatchModule(deps: AppDependencies, startBackgroundJobs: Boolean = false) {
    install(DefaultHeaders) { header("X-Content-Type-Options", "nosniff") }
    install(CallLogging)
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    install(CORS) {
        anyHost() // the mobile client does not need CORS; this keeps browser-based tooling (Swagger UI etc.) working
        allowHeader(HttpHeaders.Authorization)
        allowHeader(HttpHeaders.ContentType)
        allowMethod(HttpMethod.Delete)
    }
    install(RateLimit) {
        register(RateLimitName("auth")) { rateLimiter(limit = 30, refillPeriod = 1.minutes) }
    }
    install(Authentication) {
        jwt("jwt") {
            realm = "orbitwatch"
            verifier(deps.jwt.verifier())
            validate { credential -> if (credential.payload.subject != null) JWTPrincipal(credential.payload) else null }
            challenge { _, _ ->
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("unauthorized", "Missing or invalid access token"))
            }
        }
    }
    install(StatusPages) {
        exception<ApiException> { call, e -> call.respond(e.status, ErrorResponse(e.code, e.message)) }
        exception<BadRequestException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("bad_request", "Malformed request"))
        }
        exception<ContentTransformationException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("bad_request", "Malformed request body"))
        }
        exception<SerializationException> { call, _ ->
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("bad_request", "Malformed request body"))
        }
        exception<UpstreamException> { call, e ->
            log.warn("Upstream failure: {}", e.message)
            call.respond(HttpStatusCode.BadGateway, ErrorResponse("upstream_error", "A data provider is unavailable right now"))
        }
        exception<Throwable> { call, e ->
            log.error("Unhandled error", e)
            call.respond(HttpStatusCode.InternalServerError, ErrorResponse("internal_error", "Something went wrong"))
        }
    }

    routing { registerRoutes(deps) }

    if (startBackgroundJobs) {
        deps.tle.start(this)
        deps.alerts.start(this)
    }
}
