package com.astra.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import android.content.Context
import kotlinx.coroutines.flow.Flow

/** kind: ASTRO | STARTRAIL | TIMELAPSE | NIGHT.  state: PLANNED | RUNNING | PAUSED | DONE | CANCELED | FAILED | STOPPED */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: String,
    val state: String,
    val createdMs: Long,
    val updatedMs: Long,
    val folder: String,            // relative public folder, e.g. Download/ASTRA/Sessions/<name>
    val metaJson: String,
    val message: String = "",
)

/** kind: LIGHTS | CALIB | TIMELAPSE | MONITOR | WAIT.  state: PLANNED | RUNNING | DONE | SKIPPED | FAILED */
@Entity(tableName = "tasks", indices = [Index("sessionId")])
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val idx: Int,
    val kind: String,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val state: String,
    val paramsJson: String,
    val enabled: Boolean = true,
    val framesDone: Int = 0,
    val framesPlanned: Int = 0,
    val message: String = "",
)

/** kind: L (light) | D (dark) | F (flat) | B (bias) | T (timelapse frame) */
@Entity(tableName = "frames", indices = [Index("sessionId"), Index("taskId")])
data class FrameEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val taskId: Long,
    val idx: Int,
    val kind: String,
    val rawPath: String?,          // relative public path of the DNG
    val jpegPath: String?,
    val exposureNs: Long,
    val iso: Int,
    val tsMs: Long,
    val level: Float,              // sky / scene level 0..1
    val stars: Int,
    val hfr: Float,
    val clip: Float,
    val rawBytes: Long = 0,
)

/** kind: STACK | TRAIL | VIDEO | MASTER | REPORT */
@Entity(tableName = "outputs", indices = [Index("sessionId")])
data class OutputEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val kind: String,
    val path: String,
    val createdMs: Long,
    val note: String = "",
)

@Dao
interface SessionDao {
    @Insert suspend fun insert(s: SessionEntity): Long
    @Update suspend fun update(s: SessionEntity)
    @Query("SELECT * FROM sessions ORDER BY createdMs DESC") fun all(): Flow<List<SessionEntity>>
    @Query("SELECT * FROM sessions ORDER BY createdMs DESC") suspend fun list(): List<SessionEntity>
    @Query("SELECT * FROM sessions WHERE id = :id") suspend fun get(id: Long): SessionEntity?
    @Query("SELECT * FROM sessions WHERE id = :id") fun watch(id: Long): Flow<SessionEntity?>
    @Query("SELECT * FROM sessions WHERE state IN ('RUNNING','PAUSED')") suspend fun active(): List<SessionEntity>
    @Query("DELETE FROM sessions WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface TaskDao {
    @Insert suspend fun insert(t: TaskEntity): Long
    @Update suspend fun update(t: TaskEntity)
    @Query("SELECT * FROM tasks WHERE sessionId = :sid ORDER BY idx") suspend fun forSession(sid: Long): List<TaskEntity>
    @Query("SELECT * FROM tasks WHERE sessionId = :sid ORDER BY idx") fun watch(sid: Long): Flow<List<TaskEntity>>
    @Query("DELETE FROM tasks WHERE sessionId = :sid") suspend fun deleteFor(sid: Long)
}

@Dao
interface FrameDao {
    @Insert suspend fun insert(f: FrameEntity): Long
    @Query("SELECT * FROM frames WHERE sessionId = :sid AND kind = :kind ORDER BY idx") suspend fun byKind(sid: Long, kind: String): List<FrameEntity>
    @Query("SELECT COUNT(*) FROM frames WHERE sessionId = :sid AND kind = :kind") suspend fun count(sid: Long, kind: String): Int
    @Query("SELECT COUNT(*) FROM frames WHERE sessionId = :sid AND kind = :kind") fun watchCount(sid: Long, kind: String): Flow<Int>
    @Query("SELECT DISTINCT kind FROM frames WHERE sessionId = :sid") suspend fun kinds(sid: Long): List<String>
    @Query("SELECT COUNT(*) FROM frames WHERE taskId = :tid") suspend fun countTask(tid: Long): Int
    @Query("SELECT * FROM frames WHERE taskId = :tid ORDER BY idx DESC LIMIT 1") suspend fun lastForTask(tid: Long): FrameEntity?
    @Query("SELECT * FROM frames WHERE taskId = :tid AND kind = :kind ORDER BY idx DESC LIMIT 1") suspend fun lastForTaskByKind(tid: Long, kind: String): FrameEntity?
    @Query("SELECT * FROM frames WHERE sessionId = :sid ORDER BY tsMs") suspend fun allFor(sid: Long): List<FrameEntity>
    @Query("DELETE FROM frames WHERE sessionId = :sid") suspend fun deleteFor(sid: Long)
    @Query("UPDATE frames SET rawPath = NULL WHERE sessionId = :sid") suspend fun forgetRaw(sid: Long)
}

@Dao
interface OutputDao {
    @Insert suspend fun insert(o: OutputEntity): Long
    @Query("SELECT * FROM outputs WHERE sessionId = :sid ORDER BY createdMs DESC") suspend fun forSession(sid: Long): List<OutputEntity>
    @Query("SELECT * FROM outputs WHERE sessionId = :sid ORDER BY createdMs DESC") fun watch(sid: Long): Flow<List<OutputEntity>>
    @Query("SELECT * FROM outputs ORDER BY createdMs DESC LIMIT 60") fun recent(): Flow<List<OutputEntity>>
    @Query("DELETE FROM outputs WHERE sessionId = :sid") suspend fun deleteFor(sid: Long)
}

@Database(entities = [SessionEntity::class, TaskEntity::class, FrameEntity::class, OutputEntity::class], version = 1, exportSchema = false)
abstract class AstraDb : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun tasks(): TaskDao
    abstract fun frames(): FrameDao
    abstract fun outputs(): OutputDao

    companion object {
        @Volatile private var inst: AstraDb? = null
        fun get(ctx: Context): AstraDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, AstraDb::class.java, "astra.db")
                .fallbackToDestructiveMigration().build().also { inst = it }
        }
    }
}
