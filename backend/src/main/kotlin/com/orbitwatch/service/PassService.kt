package com.orbitwatch.service

import com.orbitwatch.clients.CloudCoverProvider
import com.orbitwatch.clients.CloudForecast
import com.orbitwatch.model.ObserverDto
import com.orbitwatch.model.PassDto
import com.orbitwatch.model.PassesResponse
import com.orbitwatch.model.ScoreBreakdownDto
import com.orbitwatch.model.SkyPointDto
import com.orbitwatch.model.TrackResponse
import com.orbitwatch.orbit.Astro
import com.orbitwatch.orbit.Observer
import com.orbitwatch.orbit.PassPredictor
import com.orbitwatch.orbit.PropagationException
import com.orbitwatch.orbit.RawPass
import com.orbitwatch.orbit.ScoreInput
import com.orbitwatch.orbit.Sgp4
import com.orbitwatch.orbit.Tle
import com.orbitwatch.orbit.VisibilityScorer
import com.orbitwatch.repo.SatelliteRecord
import com.orbitwatch.repo.SatelliteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

data class PassQuery(
    val observer: Observer,
    val noradIds: List<Int>,
    val from: Instant,
    val to: Instant,
    val minElevationDeg: Double = 10.0,
    val includeTrack: Boolean = true,
    val visibleOnly: Boolean = false,
)

class PassService(
    private val satellites: SatelliteRepository,
    private val cloud: CloudCoverProvider,
    private val clock: Clock = Clock.systemUTC(),
    private val predictor: PassPredictor = PassPredictor(),
) {
    private val log = LoggerFactory.getLogger(PassService::class.java)
    private val weatherCache = TtlCache<String, CloudForecast>(Duration.ofMinutes(45), 200)
    private val resultCache = TtlCache<String, PassesResponse>(Duration.ofMinutes(5), 200)

    suspend fun passes(query: PassQuery): PassesResponse {
        // Round to ~100 m: indistinguishable for pass prediction and makes caching effective.
        val observer = query.observer.copy(
            latDeg = round3(query.observer.latDeg),
            lonDeg = round3(query.observer.lonDeg),
        )
        val key = "${observer.latDeg}|${observer.lonDeg}|${query.noradIds.sorted()}|${query.from.epochSecond / 300}|" +
            "${query.to.epochSecond / 300}|${query.minElevationDeg}|${query.includeTrack}|${query.visibleOnly}"
        resultCache.get(key, clock.instant())?.let { return it }

        val records = satellites.findAll(query.noradIds)
        val forecast = loadForecast(observer)

        val passes = coroutineScope {
            records.map { rec ->
                async(Dispatchers.Default) { computeFor(rec, observer, query, forecast) }
            }.awaitAll().flatten()
        }.sortedBy { it.aosEpochSec }

        val response = PassesResponse(
            observer = ObserverDto(observer.latDeg, observer.lonDeg, observer.altKm),
            generatedAtEpochSec = clock.instant().epochSecond,
            weatherAvailable = forecast != null,
            passes = passes,
        )
        resultCache.put(key, response, clock.instant())
        return response
    }

    /** A dense az/el track for one satellite, e.g. to drive a live sky view. */
    suspend fun track(
        rec: SatelliteRecord,
        observer: Observer,
        from: Instant,
        durationSec: Int,
        stepSec: Int,
    ): TrackResponse = withContext(Dispatchers.Default) {
        val tle = rec.toTle()
        val sgp4 = try {
            Sgp4(tle)
        } catch (e: PropagationException) {
            throw badRequest("Satellite ${rec.noradId} cannot be propagated: ${e.message}")
        }
        val obsEcef = Astro.observerEcef(observer)
        val epochMs = ((tle.epochJd - Tle.UNIX_EPOCH_JD) * Tle.MS_PER_DAY).toLong()
        val points = ArrayList<SkyPointDto>()
        var offset = 0
        while (offset <= durationSec) {
            val t = from.plusSeconds(offset.toLong())
            try {
                val state = sgp4.propagate((t.toEpochMilli() - epochMs) / 60_000.0)
                val jd = Astro.julianDate(t)
                val ecef = Astro.temeToEcef(state.position, Astro.gmst(jd))
                val look = Astro.lookAngles(observer, obsEcef, ecef)
                val sunlit = Astro.isSunlit(state.position, Astro.sunPosition(jd))
                points.add(SkyPointDto(t.epochSecond, look.azimuthDeg.r1(), look.elevationDeg.r1(), look.rangeKm.r1(), sunlit))
            } catch (e: PropagationException) {
                log.debug("track propagation failed at {}: {}", t, e.message)
            }
            offset += stepSec
        }
        TrackResponse(rec.noradId, rec.name, points)
    }

    private suspend fun loadForecast(observer: Observer): CloudForecast? {
        val key = "%.1f|%.1f".format(observer.latDeg, observer.lonDeg)
        weatherCache.get(key, clock.instant())?.let { return it }
        return try {
            cloud.forecast(observer.latDeg, observer.lonDeg)?.also { weatherCache.put(key, it, clock.instant()) }
        } catch (e: Exception) {
            log.warn("Cloud forecast unavailable: {}", e.message)
            null
        }
    }

    private fun computeFor(
        rec: SatelliteRecord,
        observer: Observer,
        query: PassQuery,
        forecast: CloudForecast?,
    ): List<PassDto> {
        val tle = try {
            rec.toTle()
        } catch (e: Exception) {
            log.warn("Skipping satellite {}: bad TLE ({})", rec.noradId, e.message)
            return emptyList()
        }
        return predictor
            .predict(tle, rec.stdMagnitude, observer, query.from, query.to, query.minElevationDeg)
            .map { toDto(rec, it, forecast, query.includeTrack) }
            .filter { !query.visibleOnly || it.score > 0 }
    }

    private fun toDto(rec: SatelliteRecord, p: RawPass, forecast: CloudForecast?, includeTrack: Boolean): PassDto {
        val cloudPct = forecast?.averageBetween(p.aos.epochSecond, p.los.epochSecond)
        val result = VisibilityScorer.score(
            ScoreInput(
                maxElevationDeg = p.maxElevationDeg,
                brightestMagnitude = p.brightestMagnitude,
                visibleSeconds = p.visibleSeconds,
                sunElevationAtTcaDeg = p.sunElevationAtTcaDeg,
                anySunlit = p.anySunlit,
                anyDarkSky = p.anyDarkSky,
                cloudCoverPercent = cloudPct,
            ),
        )
        return PassDto(
            id = "${rec.noradId}-${p.aos.epochSecond}",
            noradId = rec.noradId,
            satelliteName = rec.name,
            aosEpochSec = p.aos.epochSecond,
            tcaEpochSec = p.tca.epochSecond,
            losEpochSec = p.los.epochSecond,
            durationSec = p.durationSec,
            maxElevationDeg = p.maxElevationDeg.r1(),
            aosAzimuthDeg = p.aosAzimuthDeg.r1(),
            tcaAzimuthDeg = p.tcaAzimuthDeg.r1(),
            losAzimuthDeg = p.losAzimuthDeg.r1(),
            aosDirection = Astro.compass(p.aosAzimuthDeg),
            losDirection = Astro.compass(p.losAzimuthDeg),
            magnitude = p.brightestMagnitude?.r1(),
            visibleSeconds = p.visibleSeconds,
            sunElevationDeg = p.sunElevationAtTcaDeg.r1(),
            cloudCoverPercent = cloudPct,
            score = result.score,
            rating = result.rating,
            reason = result.reason,
            breakdown = ScoreBreakdownDto(
                brightness = result.breakdown.brightness.r2(),
                elevation = result.breakdown.elevation.r2(),
                duration = result.breakdown.duration.r2(),
                darkness = result.breakdown.darkness.r2(),
                cloud = result.breakdown.cloud.r2(),
            ),
            track = if (includeTrack) {
                p.samples.map { SkyPointDto(it.epochSec, it.azimuthDeg.r1(), it.elevationDeg.r1(), it.rangeKm.r1(), it.sunlit) }
            } else {
                emptyList()
            },
        )
    }

    private fun round3(v: Double) = (v * 1000.0).roundToInt() / 1000.0
    private fun Double.r1() = (this * 10.0).roundToInt() / 10.0
    private fun Double.r2() = (this * 100.0).roundToInt() / 100.0
}
