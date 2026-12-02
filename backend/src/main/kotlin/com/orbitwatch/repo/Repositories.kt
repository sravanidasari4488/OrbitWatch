package com.orbitwatch.repo

import com.orbitwatch.db.AlertLog
import com.orbitwatch.db.Devices
import com.orbitwatch.db.RefreshTokens
import com.orbitwatch.db.Satellites
import com.orbitwatch.db.Users
import com.orbitwatch.db.Watchlist
import com.orbitwatch.db.query
import com.orbitwatch.orbit.Tle
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.SqlExpressionBuilder.like
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.andWhere
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.max
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.upperCase
import org.jetbrains.exposed.sql.upsert
import java.util.UUID

data class UserRow(val id: UUID, val email: String, val passwordHash: String)

class UserRepository(private val db: Database) {
    /** Returns the new user id, or null if the e-mail is already registered. */
    suspend fun create(email: String, passwordHash: String, nowMs: Long): UUID? = db.query {
        val exists = Users.selectAll().where { Users.email eq email }.any()
        if (exists) return@query null
        val id = UUID.randomUUID()
        Users.insert {
            it[Users.id] = id
            it[Users.email] = email
            it[Users.passwordHash] = passwordHash
            it[createdAt] = nowMs
        }
        id
    }

    suspend fun findByEmail(email: String): UserRow? = db.query {
        Users.selectAll().where { Users.email eq email }.singleOrNull()?.toUser()
    }

    suspend fun findById(id: UUID): UserRow? = db.query {
        Users.selectAll().where { Users.id eq id }.singleOrNull()?.toUser()
    }

    private fun org.jetbrains.exposed.sql.ResultRow.toUser() =
        UserRow(this[Users.id], this[Users.email], this[Users.passwordHash])
}

class RefreshTokenRepository(private val db: Database) {
    suspend fun store(tokenHash: String, userId: UUID, expiresAtMs: Long) = db.query {
        RefreshTokens.insert {
            it[RefreshTokens.tokenHash] = tokenHash
            it[RefreshTokens.userId] = userId
            it[expiresAt] = expiresAtMs
        }
        Unit
    }

    /** One-time use: returns the owner if the token is valid and unexpired, and always deletes it (rotation). */
    suspend fun consume(tokenHash: String, nowMs: Long): UUID? = db.query {
        val row = RefreshTokens.selectAll().where { RefreshTokens.tokenHash eq tokenHash }.singleOrNull()
            ?: return@query null
        RefreshTokens.deleteWhere { RefreshTokens.tokenHash eq tokenHash }
        if (row[RefreshTokens.expiresAt] < nowMs) null else row[RefreshTokens.userId]
    }
}

data class SatelliteRecord(
    val noradId: Int,
    val name: String,
    val category: String,
    val stdMagnitude: Double,
    val line1: String,
    val line2: String,
    val epochSec: Long,
) {
    fun toTle(): Tle = Tle.parse(name, line1, line2)
}

class SatelliteRepository(private val db: Database) {
    suspend fun upsertAll(records: List<SatelliteRecord>, nowMs: Long) = db.query {
        records.forEach { r ->
            Satellites.upsert {
                it[noradId] = r.noradId
                it[name] = r.name.take(100)
                it[category] = r.category
                it[line1] = r.line1
                it[line2] = r.line2
                it[epochSec] = r.epochSec
                it[stdMagnitude] = r.stdMagnitude
                it[updatedAt] = nowMs
            }
        }
        Unit
    }

    suspend fun find(noradId: Int): SatelliteRecord? = db.query {
        Satellites.selectAll().where { Satellites.noradId eq noradId }.singleOrNull()?.toRecord()
    }

    suspend fun findAll(ids: Collection<Int>): List<SatelliteRecord> {
        if (ids.isEmpty()) return emptyList()
        return db.query {
            Satellites.selectAll().where { Satellites.noradId inList ids }.map { it.toRecord() }
        }
    }

    suspend fun search(query: String?, category: String?, limit: Int, offset: Long): List<SatelliteRecord> = db.query {
        var q = Satellites.selectAll()
        if (!query.isNullOrBlank()) {
            val pattern = "%" + query.trim().uppercase().replace("%", "").replace("_", "") + "%"
            q = q.andWhere { Satellites.name.upperCase() like pattern }
        }
        if (!category.isNullOrBlank()) q = q.andWhere { Satellites.category eq category }
        q.orderBy(Satellites.name to SortOrder.ASC).limit(limit, offset).map { it.toRecord() }
    }

    suspend fun count(): Long = db.query { Satellites.selectAll().count() }

    suspend fun lastUpdatedMs(): Long? = db.query {
        val newest = Satellites.updatedAt.max()
        Satellites.select(newest).singleOrNull()?.get(newest)
    }

    private fun org.jetbrains.exposed.sql.ResultRow.toRecord() = SatelliteRecord(
        noradId = this[Satellites.noradId],
        name = this[Satellites.name],
        category = this[Satellites.category],
        stdMagnitude = this[Satellites.stdMagnitude],
        line1 = this[Satellites.line1],
        line2 = this[Satellites.line2],
        epochSec = this[Satellites.epochSec],
    )
}

class WatchlistRepository(private val db: Database) {
    suspend fun list(userId: UUID): List<Int> = db.query {
        Watchlist.selectAll().where { Watchlist.userId eq userId }.map { it[Watchlist.noradId] }
    }

    suspend fun add(userId: UUID, noradId: Int) = db.query {
        val exists = Watchlist.selectAll().where { (Watchlist.userId eq userId) and (Watchlist.noradId eq noradId) }.any()
        if (!exists) {
            Watchlist.insert {
                it[Watchlist.userId] = userId
                it[Watchlist.noradId] = noradId
            }
        }
        Unit
    }

    suspend fun remove(userId: UUID, noradId: Int): Boolean = db.query {
        Watchlist.deleteWhere { (Watchlist.userId eq userId) and (Watchlist.noradId eq noradId) } > 0
    }
}

data class DeviceRow(val id: UUID, val userId: UUID, val fcmToken: String, val lat: Double?, val lon: Double?)

class DeviceRepository(private val db: Database) {
    /** Registers a token, or re-assigns it to the current user if it already exists. */
    suspend fun upsert(userId: UUID, token: String, lat: Double?, lon: Double?, nowMs: Long): DeviceRow = db.query {
        val existing = Devices.selectAll().where { Devices.fcmToken eq token }.singleOrNull()
        if (existing != null) {
            val id = existing[Devices.id]
            Devices.update({ Devices.id eq id }) {
                it[Devices.userId] = userId
                it[Devices.lat] = lat
                it[Devices.lon] = lon
                it[updatedAt] = nowMs
            }
            DeviceRow(id, userId, token, lat, lon)
        } else {
            val id = UUID.randomUUID()
            Devices.insert {
                it[Devices.id] = id
                it[Devices.userId] = userId
                it[fcmToken] = token
                it[Devices.lat] = lat
                it[Devices.lon] = lon
                it[updatedAt] = nowMs
            }
            DeviceRow(id, userId, token, lat, lon)
        }
    }

    suspend fun deleteByToken(token: String) = db.query {
        // Remove dependent alert-log rows first to satisfy the foreign key.
        val id = Devices.selectAll().where { Devices.fcmToken eq token }.singleOrNull()?.get(Devices.id)
        if (id != null) {
            AlertLog.deleteWhere { AlertLog.deviceId eq id }
            Devices.deleteWhere { Devices.id eq id }
        }
        Unit
    }

    suspend fun allWithLocation(): List<DeviceRow> = db.query {
        Devices.selectAll()
            .map { DeviceRow(it[Devices.id], it[Devices.userId], it[Devices.fcmToken], it[Devices.lat], it[Devices.lon]) }
            .filter { it.lat != null && it.lon != null }
    }
}

class AlertLogRepository(private val db: Database) {
    /** Returns true if this (device, key) alert had not been recorded yet and is now recorded. */
    suspend fun tryRecord(deviceId: UUID, key: String, nowMs: Long): Boolean = db.query {
        val exists = AlertLog.selectAll().where { (AlertLog.deviceId eq deviceId) and (AlertLog.alertKey eq key) }.any()
        if (exists) {
            false
        } else {
            AlertLog.insert {
                it[AlertLog.deviceId] = deviceId
                it[alertKey] = key
                it[sentAt] = nowMs
            }
            true
        }
    }

    suspend fun purgeOlderThan(cutoffMs: Long) = db.query {
        AlertLog.deleteWhere { AlertLog.sentAt less cutoffMs }
        Unit
    }
}
