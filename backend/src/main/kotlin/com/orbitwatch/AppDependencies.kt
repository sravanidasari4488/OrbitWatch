package com.orbitwatch

import com.orbitwatch.auth.AuthService
import com.orbitwatch.auth.JwtService
import com.orbitwatch.auth.PasswordHasher
import com.orbitwatch.clients.CloudCoverProvider
import com.orbitwatch.clients.SpaceWeatherSource
import com.orbitwatch.clients.TleSource
import com.orbitwatch.config.AppConfig
import com.orbitwatch.db.DatabaseFactory
import com.orbitwatch.repo.AlertLogRepository
import com.orbitwatch.repo.DeviceRepository
import com.orbitwatch.repo.RefreshTokenRepository
import com.orbitwatch.repo.SatelliteRepository
import com.orbitwatch.repo.UserRepository
import com.orbitwatch.repo.WatchlistRepository
import com.orbitwatch.service.AlertScheduler
import com.orbitwatch.service.PassService
import com.orbitwatch.service.PushSender
import com.orbitwatch.service.SpaceWeatherService
import com.orbitwatch.service.TleService
import java.time.Clock
import java.time.Duration

/** Manual dependency graph. External integrations are injected so tests can swap in fakes. */
class AppDependencies(
    val config: AppConfig,
    val jwt: JwtService,
    val auth: AuthService,
    val satellites: SatelliteRepository,
    val watchlist: WatchlistRepository,
    val devices: DeviceRepository,
    val tle: TleService,
    val passes: PassService,
    val spaceWeather: SpaceWeatherService,
    val alerts: AlertScheduler,
) {
    companion object {
        fun create(
            config: AppConfig,
            tleSource: TleSource,
            cloud: CloudCoverProvider,
            weather: SpaceWeatherSource,
            push: PushSender,
            clock: Clock = Clock.systemUTC(),
            bcryptCost: Int = 11,
        ): AppDependencies {
            val db = DatabaseFactory.connect(config.db)
            val users = UserRepository(db)
            val refreshTokens = RefreshTokenRepository(db)
            val satellites = SatelliteRepository(db)
            val watchlist = WatchlistRepository(db)
            val devices = DeviceRepository(db)
            val alertLog = AlertLogRepository(db)

            val jwt = JwtService(config.jwt, clock)
            val auth = AuthService(users, refreshTokens, jwt, PasswordHasher(bcryptCost), Duration.ofDays(config.jwt.refreshTtlDays), clock)
            val tle = TleService(satellites, tleSource, config.celestrak, clock)
            val passes = PassService(satellites, cloud, clock)
            val spaceWeather = SpaceWeatherService(weather, clock)
            val alerts = AlertScheduler(
                config.scheduler, devices, watchlist, alertLog, passes, spaceWeather, push, config.defaultSatellites, clock,
            )
            return AppDependencies(config, jwt, auth, satellites, watchlist, devices, tle, passes, spaceWeather, alerts)
        }
    }
}
