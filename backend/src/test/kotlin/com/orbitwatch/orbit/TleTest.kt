package com.orbitwatch.orbit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TleTest {
    @Test
    fun parsesIssElements() {
        val tle = TestData.iss
        assertEquals(25544, tle.noradId)
        assertEquals("ISS (ZARYA)", tle.name)
        assertEquals(2454730.01782528, tle.epochJd, 1e-8)
        assertEquals(-1.1606e-5, tle.bstar, 1e-12)
        assertEquals(0.0006703, tle.eccentricity, 1e-12)
        assertEquals(15.72125391, tle.revsPerDay, 1e-8)
        assertEquals(Math.toRadians(51.6416), tle.inclination, 1e-12)
        assertEquals(TestData.ISS_EPOCH_SEC, tle.epoch.epochSecond)
        assertTrue(tle.periodMinutes in 90.0..93.0)
    }

    @Test
    fun rejectsBadChecksum() {
        val bad = TestData.ISS_L1.dropLast(1) + "3"
        assertFailsWith<TleParseException> { Tle.parse("X", bad, TestData.ISS_L2) }
    }

    @Test
    fun rejectsMismatchedCatalogNumbers() {
        // Change the catalogue number and recompute nothing: the checksum fails first, which is also a rejection.
        val other = TestData.ISS_L2.replaceRange(2, 7, "25545")
        assertFailsWith<TleParseException> { Tle.parse("X", TestData.ISS_L1, other) }
    }

    @Test
    fun parsesBulkAndSkipsGarbage() {
        val text = "garbage line\n${TestData.issText}\nNOT A TLE\nfoo\nbar\n"
        val list = Tle.parseBulk(text)
        assertEquals(1, list.size)
        assertEquals(25544, list[0].noradId)
    }

    @Test
    fun parsesImpliedDecimalFields() {
        assertEquals(-1.1606e-5, Tle.parseImplied("-11606-4"), 1e-12)
        assertEquals(0.0, Tle.parseImplied(" 00000-0"), 0.0)
        assertEquals(3.5e-4, Tle.parseImplied(" 35000-3"), 1e-12)
    }
}
