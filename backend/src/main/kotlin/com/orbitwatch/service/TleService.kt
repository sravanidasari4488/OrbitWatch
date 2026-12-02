package com.orbitwatch.service

import com.orbitwatch.clients.TleSource
import com.orbitwatch.config.CelesTrakConfig
import com.orbitwatch.orbit.Tle
import com.orbitwatch.repo.SatelliteRecord
import com.orbitwatch.repo.SatelliteRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration

/**
 * Approximate "standard magnitudes" (brightness at 1000 km range, 50% illuminated) for well-known objects.
 * Everything else defaults to a faint magnitude typical of rocket bodies and small satellites.
 */
object SatelliteCatalog {
    const val ISS = 25544
    const val TIANGONG = 48274
    const val HUBBLE = 20580
    const val DEFAULT_STD_MAG = 4.0

    private val known = mapOf(
        ISS to -1.8,
        TIANGONG to -0.5,
        HUBBLE to 2.2,
    )

    fun stdMagnitude(noradId: Int): Double = known[noradId] ?: DEFAULT_STD_MAG

    fun categoryForGroup(group: String): String = when (group.lowercase()) {
        "stations" -> "station"
        "visual" -> "bright"
        else -> group.lowercase()
    }
}

/** Keeps the satellite catalogue in the database fresh from CelesTrak. */
class TleService(
    private val repo: SatelliteRepository,
    private val source: TleSource,
    private val config: CelesTrakConfig,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val log = LoggerFactory.getLogger(TleService::class.java)

    /** Downloads every configured group and upserts the result. Returns the number of satellites stored. */
    suspend fun refresh(): Int {
        val seen = HashSet<Int>()
        val records = ArrayList<SatelliteRecord>()
        for (group in config.groups) {
            val text = try {
                source.fetchGroup(group)
            } catch (e: Exception) {
                log.warn("TLE group '{}' failed: {}", group, e.message)
                continue
            }
            for (tle in Tle.parseBulk(text)) {
                if (!seen.add(tle.noradId)) continue // first group wins (stations before generic bright objects)
                records.add(
                    SatelliteRecord(
                        noradId = tle.noradId,
                        name = tle.name,
                        category = SatelliteCatalog.categoryForGroup(group),
                        stdMagnitude = SatelliteCatalog.stdMagnitude(tle.noradId),
                        line1 = tle.line1,
                        line2 = tle.line2,
                        epochSec = tle.epoch.epochSecond,
                    ),
                )
            }
        }
        if (records.isNotEmpty()) repo.upsertAll(records, clock.millis())
        log.info("TLE refresh stored {} satellites", records.size)
        return records.size
    }

    /** Refreshes when the catalogue is empty or older than the configured interval. */
    suspend fun ensureFresh() {
        val last = repo.lastUpdatedMs()
        val stale = last == null || clock.millis() - last > Duration.ofHours(config.refreshHours).toMillis()
        if (stale) refresh()
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            while (true) {
                try {
                    ensureFresh()
                } catch (e: Exception) {
                    log.warn("TLE refresh failed: {}", e.message)
                }
                delay(Duration.ofMinutes(30).toMillis())
            }
        }
    }
}
