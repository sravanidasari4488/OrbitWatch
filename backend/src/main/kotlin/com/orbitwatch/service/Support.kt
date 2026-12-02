package com.orbitwatch.service

import io.ktor.http.HttpStatusCode
import java.time.Duration
import java.time.Instant

/** Error that maps directly onto an HTTP response (see StatusPages in Application.kt). */
class ApiException(val status: HttpStatusCode, val code: String, override val message: String) : RuntimeException(message)

fun badRequest(message: String) = ApiException(HttpStatusCode.BadRequest, "bad_request", message)
fun notFound(message: String) = ApiException(HttpStatusCode.NotFound, "not_found", message)
fun unauthorized(message: String) = ApiException(HttpStatusCode.Unauthorized, "unauthorized", message)
fun conflict(message: String) = ApiException(HttpStatusCode.Conflict, "conflict", message)

/** Tiny thread-safe TTL cache with a size cap (oldest entries evicted first). */
class TtlCache<K : Any, V : Any>(private val ttl: Duration, private val maxEntries: Int = 500) {
    private class Entry<V>(val value: V, val expiresAt: Instant)

    private val map = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: K, now: Instant = Instant.now()): V? {
        val e = map[key] ?: return null
        if (e.expiresAt.isBefore(now)) {
            map.remove(key)
            return null
        }
        return e.value
    }

    @Synchronized
    fun put(key: K, value: V, now: Instant = Instant.now()) {
        map[key] = Entry(value, now.plus(ttl))
    }
}
