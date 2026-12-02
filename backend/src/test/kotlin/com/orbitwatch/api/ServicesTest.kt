package com.orbitwatch.api

import com.orbitwatch.clients.CloudForecast
import com.orbitwatch.clients.NasaClient
import com.orbitwatch.service.SpaceWeatherService
import com.orbitwatch.service.TtlCache
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServicesTest {
    @Test
    fun parsesDonkiTimestampsWithoutSeconds() {
        assertEquals(1715322420L, NasaClient.parseNasaTime("2024-05-10T06:27Z"))
        assertEquals(1715322420L + 5, NasaClient.parseNasaTime("2024-05-10T06:27:05Z"))
        assertNull(NasaClient.parseNasaTime("garbage"))
        assertNull(NasaClient.parseNasaTime(null))
    }

    @Test
    fun cloudForecastAveragesOverlappingHours() {
        val f = CloudForecast(longArrayOf(0, 3600, 7200, 10800), intArrayOf(10, 20, 60, 100))
        assertEquals(20, f.averageBetween(3700, 3800))      // inside hour 2
        assertEquals(40, f.averageBetween(3700, 7300))      // spans hours 2 and 3 -> (20+60)/2
        assertNull(f.averageBetween(99_999, 100_500))       // beyond the forecast
    }

    @Test
    fun gScaleThresholds() {
        assertEquals("below G1", SpaceWeatherService.gScale(4.67))
        assertEquals("G1", SpaceWeatherService.gScale(5.0))
        assertEquals("G3", SpaceWeatherService.gScale(7.33))
        assertEquals("G5", SpaceWeatherService.gScale(9.0))
    }

    @Test
    fun auroraLatitudeGuide() {
        assertEquals(1.0, SpaceWeatherService.minKpForAurora(70.0), 1e-9)
        assertEquals(5.0, SpaceWeatherService.minKpForAurora(55.0), 1e-9)
        assertEquals(9.0, SpaceWeatherService.minKpForAurora(45.0), 1e-9)
        assert(SpaceWeatherService.minKpForAurora(16.5) > 9.0) // effectively unreachable in the tropics
    }

    @Test
    fun ttlCacheExpiresAndEvicts() {
        val cache = TtlCache<String, Int>(Duration.ofSeconds(10), maxEntries = 2)
        val t0 = Instant.parse("2024-01-01T00:00:00Z")
        cache.put("a", 1, t0)
        assertEquals(1, cache.get("a", t0.plusSeconds(5)))
        assertNull(cache.get("a", t0.plusSeconds(11)))
        cache.put("a", 1, t0); cache.put("b", 2, t0); cache.put("c", 3, t0)
        assertNull(cache.get("a", t0), "oldest entry is evicted past the size cap")
        assertEquals(3, cache.get("c", t0))
    }
}
