package com.orbitwatch.config

import io.ktor.server.config.ApplicationConfig

data class JwtConfig(
    val secret: String,
    val issuer: String,
    val audience: String,
    val accessTtlMinutes: Long,
    val refreshTtlDays: Long,
)

data class DbConfig(val url: String, val user: String, val password: String)

data class CelesTrakConfig(val baseUrl: String, val refreshHours: Long, val groups: List<String>)

data class NasaConfig(val baseUrl: String, val apiKey: String)

data class SchedulerConfig(
    val enabled: Boolean,
    val tickMinutes: Long,
    val alertScoreThreshold: Int,
    val leadMinutesMin: Long,
    val leadMinutesMax: Long,
    val minElevationDeg: Double,
)

data class AppConfig(
    val jwt: JwtConfig,
    val db: DbConfig,
    val celestrak: CelesTrakConfig,
    val nasa: NasaConfig,
    val scheduler: SchedulerConfig,
    val firebaseCredentialsPath: String,
    val defaultSatellites: List<Int> = listOf(25544, 48274, 20580),
) {
    companion object {
        fun from(c: ApplicationConfig): AppConfig {
            fun s(path: String) = c.property("orbitwatch.$path").getString()
            return AppConfig(
                jwt = JwtConfig(
                    secret = s("jwt.secret"),
                    issuer = s("jwt.issuer"),
                    audience = s("jwt.audience"),
                    accessTtlMinutes = s("jwt.accessTtlMinutes").toLong(),
                    refreshTtlDays = s("jwt.refreshTtlDays").toLong(),
                ),
                db = DbConfig(s("db.url"), s("db.user"), s("db.password")),
                celestrak = CelesTrakConfig(
                    baseUrl = s("celestrak.baseUrl"),
                    refreshHours = s("celestrak.refreshHours").toLong(),
                    groups = c.property("orbitwatch.celestrak.groups").getList(),
                ),
                nasa = NasaConfig(s("nasa.baseUrl"), s("nasa.apiKey")),
                scheduler = SchedulerConfig(
                    enabled = s("scheduler.enabled").toBoolean(),
                    tickMinutes = s("scheduler.tickMinutes").toLong(),
                    alertScoreThreshold = s("scheduler.alertScoreThreshold").toInt(),
                    leadMinutesMin = s("scheduler.leadMinutesMin").toLong(),
                    leadMinutesMax = s("scheduler.leadMinutesMax").toLong(),
                    minElevationDeg = s("scheduler.minElevationDeg").toDouble(),
                ),
                firebaseCredentialsPath = s("push.firebaseCredentialsPath"),
            )
        }
    }
}
