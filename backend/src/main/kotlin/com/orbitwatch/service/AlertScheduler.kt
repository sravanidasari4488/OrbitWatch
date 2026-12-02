package com.orbitwatch.service

import com.orbitwatch.config.SchedulerConfig
import com.orbitwatch.orbit.Observer
import com.orbitwatch.repo.AlertLogRepository
import com.orbitwatch.repo.DeviceRepository
import com.orbitwatch.repo.DeviceRow
import com.orbitwatch.repo.WatchlistRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Background job that turns predictions into push notifications.
 *
 * Every tick, for every registered device with a location, it looks for high-scoring passes of watched satellites
 * that start in the next few minutes, plus geomagnetic storms strong enough for aurora at the device's latitude.
 * An alert log makes each alert fire at most once per device.
 */
class AlertScheduler(
    private val config: SchedulerConfig,
    private val devices: DeviceRepository,
    private val watchlist: WatchlistRepository,
    private val alertLog: AlertLogRepository,
    private val passes: PassService,
    private val spaceWeather: SpaceWeatherService,
    private val push: PushSender,
    private val defaultSatellites: List<Int>,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val log = LoggerFactory.getLogger(AlertScheduler::class.java)

    fun start(scope: CoroutineScope) {
        if (!config.enabled) {
            log.info("Alert scheduler disabled")
            return
        }
        scope.launch {
            while (true) {
                try {
                    val sent = runOnce(clock.instant())
                    if (sent > 0) log.info("Alert scheduler sent {} notifications", sent)
                    alertLog.purgeOlderThan(clock.millis() - Duration.ofDays(7).toMillis())
                } catch (e: Exception) {
                    log.warn("Alert scheduler tick failed: {}", e.message)
                }
                delay(Duration.ofMinutes(config.tickMinutes).toMillis())
            }
        }
    }

    /** One scheduler pass; returns the number of notifications sent. Public for tests. */
    suspend fun runOnce(now: Instant): Int {
        var sent = 0
        val storms = try {
            spaceWeather.recentStorms(12)
        } catch (e: Exception) {
            log.debug("Space weather unavailable: {}", e.message)
            emptyList()
        }
        for (device in devices.allWithLocation()) {
            sent += alertPasses(device, now)
            sent += alertStorms(device, storms, now)
        }
        return sent
    }

    private suspend fun alertPasses(device: DeviceRow, now: Instant): Int {
        val ids = watchlist.list(device.userId).ifEmpty { defaultSatellites }
        val result = passes.passes(
            PassQuery(
                observer = Observer(device.lat!!, device.lon!!),
                noradIds = ids,
                from = now,
                to = now.plus(Duration.ofMinutes(config.leadMinutesMax + 30)),
                minElevationDeg = config.minElevationDeg,
                includeTrack = false,
                visibleOnly = true,
            ),
        )
        var sent = 0
        val earliest = now.plus(Duration.ofMinutes(config.leadMinutesMin)).epochSecond
        val latest = now.plus(Duration.ofMinutes(config.leadMinutesMax)).epochSecond
        for (p in result.passes) {
            if (p.score < config.alertScoreThreshold || p.aosEpochSec !in earliest..latest) continue
            if (!alertLog.tryRecord(device.id, "PASS:${p.id}", clock.millis())) continue
            val minutes = ((p.aosEpochSec - now.epochSecond) / 60.0).roundToInt().coerceAtLeast(1)
            val mag = p.magnitude?.let { " · mag %.1f".format(it) } ?: ""
            val outcome = push.send(
                token = device.fcmToken,
                title = "🛰️ ${p.satelliteName} rises in ~$minutes min",
                body = "${p.rating} pass (score ${p.score}) · max ${p.maxElevationDeg.roundToInt()}° · " +
                    "${p.aosDirection} → ${p.losDirection}$mag",
                data = mapOf("type" to "pass", "passId" to p.id, "noradId" to p.noradId.toString()),
            )
            if (outcome == PushResult.INVALID_TOKEN) devices.deleteByToken(device.fcmToken)
            if (outcome == PushResult.SENT) sent++
        }
        return sent
    }

    private suspend fun alertStorms(
        device: DeviceRow,
        storms: List<com.orbitwatch.clients.RawStorm>,
        now: Instant,
    ): Int {
        val needed = SpaceWeatherService.minKpForAurora(abs(device.lat!!))
        var sent = 0
        for (s in storms) {
            if (s.maxKp < needed) continue
            if (!alertLog.tryRecord(device.id, "GST:${s.id}", clock.millis())) continue
            val outcome = push.send(
                token = device.fcmToken,
                title = "🌌 Aurora possible tonight",
                body = "Geomagnetic storm ${SpaceWeatherService.gScale(s.maxKp)} (Kp ${s.maxKp}) is strong enough for your latitude.",
                data = mapOf("type" to "storm", "stormId" to s.id),
            )
            if (outcome == PushResult.INVALID_TOKEN) devices.deleteByToken(device.fcmToken)
            if (outcome == PushResult.SENT) sent++
        }
        return sent
    }
}
