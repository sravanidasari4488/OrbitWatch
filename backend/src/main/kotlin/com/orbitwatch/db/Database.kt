package com.orbitwatch.db

import com.orbitwatch.config.DbConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction
import org.jetbrains.exposed.sql.transactions.transaction

object Users : Table("users") {
    val id = uuid("id")
    val email = varchar("email", 254).uniqueIndex()
    val passwordHash = varchar("password_hash", 100)
    val createdAt = long("created_at")
    override val primaryKey = PrimaryKey(id)
}

object RefreshTokens : Table("refresh_tokens") {
    val tokenHash = varchar("token_hash", 64)
    val userId = uuid("user_id").references(Users.id)
    val expiresAt = long("expires_at")
    override val primaryKey = PrimaryKey(tokenHash)
}

object Satellites : Table("satellites") {
    val noradId = integer("norad_id")
    val name = varchar("name", 100)
    val category = varchar("category", 40)
    val line1 = varchar("line1", 80)
    val line2 = varchar("line2", 80)
    val epochSec = long("epoch_sec")
    val stdMagnitude = double("std_magnitude")
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(noradId)
}

object Watchlist : Table("watchlist") {
    val userId = uuid("user_id").references(Users.id)
    val noradId = integer("norad_id")
    override val primaryKey = PrimaryKey(userId, noradId)
}

object Devices : Table("devices") {
    val id = uuid("id")
    val userId = uuid("user_id").references(Users.id)
    val fcmToken = varchar("fcm_token", 400).uniqueIndex()
    val lat = double("lat").nullable()
    val lon = double("lon").nullable()
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(id)
}

/** De-duplicates push alerts: one row per (device, alert key). */
object AlertLog : Table("alert_log") {
    val deviceId = uuid("device_id").references(Devices.id)
    val alertKey = varchar("alert_key", 120)
    val sentAt = long("sent_at")
    override val primaryKey = PrimaryKey(deviceId, alertKey)
}

object DatabaseFactory {
    fun connect(config: DbConfig): Database {
        val hikari = HikariConfig().apply {
            jdbcUrl = config.url
            username = config.user
            password = config.password
            maximumPoolSize = 8
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_REPEATABLE_READ"
            driverClassName = when {
                config.url.startsWith("jdbc:postgresql") -> "org.postgresql.Driver"
                config.url.startsWith("jdbc:h2") -> "org.h2.Driver"
                else -> error("Unsupported database URL: ${config.url}")
            }
            validate()
        }
        val db = Database.connect(HikariDataSource(hikari))
        transaction(db) {
            SchemaUtils.create(Users, RefreshTokens, Satellites, Watchlist, Devices, AlertLog)
        }
        return db
    }
}

/** Runs [block] in a suspendable IO transaction on [db]. */
suspend fun <T> Database.query(block: suspend org.jetbrains.exposed.sql.Transaction.() -> T): T =
    newSuspendedTransaction(Dispatchers.IO, this) { block() }
