package com.orbitwatch.orbit

import kotlin.math.sqrt

/** Minimal immutable 3-vector used by the orbital mechanics code. Units are context dependent (usually km). */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Vec3(x * k, y * k, z * k)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    val norm: Double get() = sqrt(this dot this)
    fun unit(): Vec3 {
        val n = norm
        return if (n == 0.0) this else Vec3(x / n, y / n, z / n)
    }
}
