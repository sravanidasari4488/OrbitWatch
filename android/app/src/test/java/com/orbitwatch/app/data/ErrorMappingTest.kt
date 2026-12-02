package com.orbitwatch.app.data

import com.orbitwatch.app.ui.settings.parseCoordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ErrorMappingTest {
    @Test
    fun networkFailuresAreFriendly() {
        assertEquals("No connection to the OrbitWatch server", IOException("boom").toUserMessage())
    }

    @Test
    fun userFacingMessagesPassThrough() {
        assertEquals("Set your location to see passes", UserFacingException("Set your location to see passes").toUserMessage())
    }

    @Test
    fun coordinateParsing() {
        val ok = parseCoordinates(" 16.5062 ", "80.6480").getOrThrow()
        assertEquals(16.5062, ok.first, 1e-9)
        assertEquals(80.6480, ok.second, 1e-9)
        assertTrue(parseCoordinates("abc", "1").isFailure)
        assertTrue(parseCoordinates("91", "0").isFailure)
        assertTrue(parseCoordinates("0", "-181").isFailure)
        assertTrue(parseCoordinates("-90", "180").isSuccess)
    }
}
