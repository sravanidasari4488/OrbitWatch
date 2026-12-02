package com.orbitwatch.orbit

import java.time.Instant
import java.time.LocalDate
import kotlin.math.PI

class TleParseException(message: String) : IllegalArgumentException(message)

/**
 * A parsed two-line element set. Angles are stored in radians and the mean motion in radians/minute,
 * which is what the SGP4 propagator expects.
 */
data class Tle(
    val name: String,
    val line1: String,
    val line2: String,
    val noradId: Int,
    val epochJd: Double,
    val bstar: Double,
    val inclination: Double,
    val raan: Double,
    val eccentricity: Double,
    val argOfPerigee: Double,
    val meanAnomaly: Double,
    val meanMotion: Double,
    val revsPerDay: Double,
) {
    val epoch: Instant get() = Instant.ofEpochMilli(((epochJd - UNIX_EPOCH_JD) * MS_PER_DAY).toLong())

    /** Orbital period in minutes. */
    val periodMinutes: Double get() = 1440.0 / revsPerDay

    companion object {
        const val UNIX_EPOCH_JD = 2440587.5
        const val MS_PER_DAY = 86_400_000.0

        fun parse(name: String, line1: String, line2: String): Tle {
            val l1 = line1.trimEnd()
            val l2 = line2.trimEnd()
            if (l1.length < 69 || l2.length < 69) throw TleParseException("TLE lines must be 69 characters")
            if (l1[0] != '1' || l2[0] != '2') throw TleParseException("TLE line numbers are wrong")
            if (!checksumOk(l1) || !checksumOk(l2)) throw TleParseException("TLE checksum mismatch")
            return try {
                val id1 = l1.substring(2, 7).trim().toInt()
                val id2 = l2.substring(2, 7).trim().toInt()
                if (id1 != id2) throw TleParseException("Catalog numbers differ between lines")
                val yy = l1.substring(18, 20).trim().toInt()
                val year = if (yy < 57) 2000 + yy else 1900 + yy
                val dayOfYear = l1.substring(20, 32).trim().toDouble()
                val jd = UNIX_EPOCH_JD + LocalDate.of(year, 1, 1).toEpochDay() + (dayOfYear - 1.0)
                val revs = l2.substring(52, 63).trim().toDouble()
                Tle(
                    name = name.trim().removePrefix("0 ").trim(),
                    line1 = l1,
                    line2 = l2,
                    noradId = id1,
                    epochJd = jd,
                    bstar = parseImplied(l1.substring(53, 61)),
                    inclination = Math.toRadians(l2.substring(8, 16).trim().toDouble()),
                    raan = Math.toRadians(l2.substring(17, 25).trim().toDouble()),
                    eccentricity = ("0." + l2.substring(26, 33).trim()).toDouble(),
                    argOfPerigee = Math.toRadians(l2.substring(34, 42).trim().toDouble()),
                    meanAnomaly = Math.toRadians(l2.substring(43, 51).trim().toDouble()),
                    meanMotion = revs * 2.0 * PI / 1440.0,
                    revsPerDay = revs,
                )
            } catch (e: NumberFormatException) {
                throw TleParseException("Malformed TLE field: ${e.message}")
            }
        }

        /** Parses CelesTrak's 3-line format (name, line 1, line 2), skipping entries that fail to parse. */
        fun parseBulk(text: String): List<Tle> {
            val lines = text.lineSequence().map { it.trimEnd() }.filter { it.isNotBlank() }.toList()
            val out = ArrayList<Tle>()
            var i = 0
            while (i + 2 < lines.size) {
                if (lines[i + 1].startsWith("1 ") && lines[i + 2].startsWith("2 ")) {
                    runCatching { parse(lines[i], lines[i + 1], lines[i + 2]) }.onSuccess { out.add(it) }
                    i += 3
                } else {
                    i += 1
                }
            }
            return out
        }

        /** Parses TLE "assumed decimal point" fields such as ` 11606-4` meaning -0.11606e-4. */
        internal fun parseImplied(field: String): Double {
            val s = field.trim()
            if (s.isEmpty()) return 0.0
            val sign = if (s.startsWith("-")) -1.0 else 1.0
            val body = s.trimStart('+', '-')
            if (body.length < 3) return 0.0
            val mantissa = body.dropLast(2).replace(" ", "")
            val exponent = body.takeLast(2).toInt()
            return sign * ("0.$mantissa").toDouble() * Math.pow(10.0, exponent.toDouble())
        }

        internal fun checksumOk(line: String): Boolean {
            var sum = 0
            for (i in 0 until 68) {
                val c = line[i]
                if (c.isDigit()) sum += c - '0' else if (c == '-') sum += 1
            }
            return sum % 10 == line[68] - '0'
        }
    }
}
