package com.orbitwatch.app.data.local

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Offline cache of predicted passes. The full [com.orbitwatch.app.data.remote.PassDto] is stored as JSON; the
 * columns we query or sort on are denormalised alongside it.
 */
@Entity(tableName = "passes")
data class PassEntity(
    @PrimaryKey val id: String,
    val noradId: Int,
    val aosEpochSec: Long,
    val losEpochSec: Long,
    val score: Int,
    val json: String,
)

@Dao
interface PassDao {
    @Query("SELECT * FROM passes WHERE losEpochSec > :nowSec ORDER BY aosEpochSec ASC")
    fun observeUpcoming(nowSec: Long): Flow<List<PassEntity>>

    @Query("SELECT * FROM passes WHERE losEpochSec > :nowSec ORDER BY aosEpochSec ASC")
    suspend fun upcoming(nowSec: Long): List<PassEntity>

    @Query("SELECT * FROM passes WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): PassEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<PassEntity>)

    @Query("DELETE FROM passes")
    suspend fun clear()

    @Transaction
    suspend fun replaceAll(items: List<PassEntity>) {
        clear()
        upsertAll(items)
    }
}

@Database(entities = [PassEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun passDao(): PassDao
}
