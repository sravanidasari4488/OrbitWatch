package com.orbitwatch.api

import com.orbitwatch.clients.RawStorm
import com.orbitwatch.service.PushResult
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AlertSchedulerTest {
    // The visible evening ISS pass for 28.5N, 80.6W starts at 1221956489 (reference scan).
    private val passAos = 1_221_956_489L

    private fun clockAt(sec: Long) = Clock.fixed(Instant.ofEpochSecond(sec), ZoneOffset.UTC)

    @Test
    fun sendsOnePassAlertAndDeduplicates() = runBlocking {
        val push = RecordingPush()
        val deps = TestSupport.deps(clock = clockAt(passAos - 10 * 60), push = push)
        deps.tle.refresh()
        val user = deps.auth.register("alerts@example.com", "correct-horse")
        deps.devices.upsert(java.util.UUID.fromString(user.user.id), "token-1", 28.5, -80.6, 0L)

        val now = Instant.ofEpochSecond(passAos - 10 * 60)
        assertEquals(1, deps.alerts.runOnce(now))
        val msg = push.sent.single()
        assertEquals("token-1", msg.token)
        assertTrue(msg.title.contains("ISS"), msg.title)
        assertEquals("pass", msg.data["type"])
        assertTrue(msg.data["passId"]!!.startsWith("25544-"), msg.data.toString())

        // A second tick must not repeat the same alert.
        assertEquals(0, deps.alerts.runOnce(now.plusSeconds(300)))
        assertEquals(1, push.sent.size)
    }

    @Test
    fun noAlertWhenPassIsOutsideTheLeadWindow() = runBlocking {
        val push = RecordingPush()
        val deps = TestSupport.deps(clock = clockAt(passAos - 3 * 3600), push = push)
        deps.tle.refresh()
        val user = deps.auth.register("early@example.com", "correct-horse")
        deps.devices.upsert(java.util.UUID.fromString(user.user.id), "token-2", 28.5, -80.6, 0L)
        assertEquals(0, deps.alerts.runOnce(Instant.ofEpochSecond(passAos - 3 * 3600)))
        assertTrue(push.sent.isEmpty())
    }

    @Test
    fun stormAlertOnlyAtLatitudesWhereAuroraIsPlausible() = runBlocking {
        val push = RecordingPush()
        val now = Instant.ofEpochSecond(1_700_000_000)
        val weather = FakeWeather(storms = listOf(RawStorm("GST-9", now.epochSecond - 3600, 7.0, null)))
        val deps = TestSupport.deps(clock = Clock.fixed(now, ZoneOffset.UTC), weather = weather, push = push)
        deps.tle.refresh()
        val user = deps.auth.register("aurora@example.com", "correct-horse")
        val uid = java.util.UUID.fromString(user.user.id)
        deps.devices.upsert(uid, "north", 60.0, 10.0, 0L)
        deps.devices.upsert(uid, "south-india", 16.5, 80.6, 0L)

        deps.alerts.runOnce(now)
        val storms = push.sent.filter { it.data["type"] == "storm" }
        assertEquals(listOf("north"), storms.map { it.token })
    }

    @Test
    fun invalidTokensAreRemoved() = runBlocking {
        val push = RecordingPush(PushResult.INVALID_TOKEN)
        val deps = TestSupport.deps(clock = clockAt(passAos - 10 * 60), push = push)
        deps.tle.refresh()
        val user = deps.auth.register("stale@example.com", "correct-horse")
        deps.devices.upsert(java.util.UUID.fromString(user.user.id), "dead-token", 28.5, -80.6, 0L)
        deps.alerts.runOnce(Instant.ofEpochSecond(passAos - 10 * 60))
        assertTrue(deps.devices.allWithLocation().isEmpty(), "unregistered token should be deleted")
    }
}
