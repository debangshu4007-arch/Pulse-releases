package com.deb.pulse.train.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * One table for every training document (exercise, folder, routine, workout, profile, and the local-only ACTIVE
 * workout). Each row is the entity as JSON plus the fields sync needs. Room is the source of truth; cloud sync and
 * JSON backups move these rows around with last-write-wins on [updatedAt].
 */
@Entity(tableName = "docs", primaryKeys = ["kind", "id"], indices = [Index("kind")])
data class DocRow(
    val kind: String,
    val id: String,
    val updatedAt: Long,
    val deleted: Boolean,
    val sortKey: Long,
    val json: String,
)

@Dao
interface DocDao {
    @Query("SELECT * FROM docs WHERE kind = :kind AND deleted = 0 ORDER BY sortKey DESC")
    fun observe(kind: String): Flow<List<DocRow>>

    @Query("SELECT * FROM docs WHERE kind = :kind AND id = :id")
    suspend fun get(kind: String, id: String): DocRow?

    @Query("SELECT * FROM docs WHERE kind IN (:kinds)")
    suspend fun allOf(kinds: List<String>): List<DocRow>

    @Upsert
    suspend fun upsert(rows: List<DocRow>)

    @Query("DELETE FROM docs WHERE kind = :kind AND id = :id")
    suspend fun hardDelete(kind: String, id: String)
}

@Database(entities = [DocRow::class], version = 1, exportSchema = true)
abstract class TrainDb : RoomDatabase() {
    abstract fun docs(): DocDao

    companion object {
        @Volatile private var inst: TrainDb? = null
        fun get(ctx: Context): TrainDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, TrainDb::class.java, "train.db").build().also { inst = it }
        }
    }
}
