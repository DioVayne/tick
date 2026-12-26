package nl.detussenpartij.tick.core.store.room

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * A task: its complete JSON ([raw], see `Task`) plus the few columns the database itself filters and sorts on. The
 * columns are always derived from [raw] (`RoomStore.row`), never set on their own.
 */
@Entity(tableName = "tasks", indices = [Index("parentId"), Index(value = ["done", "deleted"])])
data class TaskRow(
    @PrimaryKey val id: String,
    val parentId: String?,
    val list: String,
    val done: Boolean,
    val deleted: Boolean,
    val pinned: Boolean,
    val position: Double,
    val doneAt: Long?,
    val remindAt: Long?,
    val raw: String,
)

/** A list as the server gave it, in the server's order ([ord]). */
@Entity(tableName = "lists")
data class ListRow(
    @PrimaryKey val name: String,
    val ord: Int,
    val raw: String,
)

/**
 * A change waiting for the server (`OutboxOp`). [seq] is handed out by SQLite with AUTOINCREMENT, so a number is never
 * used twice, also not after the row is gone: the server trusts that a higher number is a newer change (`x-tick-op`).
 */
@Entity(tableName = "outbox")
data class OpRow(
    @PrimaryKey(autoGenerate = true) val seq: Long,
    val type: String,
    val taskId: String,
    val body: String,
    val at: Long,
    val title: String,
    val task: String?,
    val attempts: Int,
    val firstFailAt: Long?,
    val asideStatus: Int?,
    val asideKey: String?,
    val asideMessage: String?,
    val asideAt: Long?,
)

/** A named value (`Meta`): last sync, the server's settings, the time zone, the device id. */
@Entity(tableName = "meta")
data class MetaRow(
    @PrimaryKey val name: String,
    @ColumnInfo(name = "value") val value: String,
)

// The functions below block: they are only called inside RoomStore.read/write, on a background thread. The flows are
// Room's own: they look again after every write to their table.

@Dao
interface TaskDao {
    @Query("SELECT raw FROM tasks WHERE done = 0 AND deleted = 0")
    fun open(): Flow<List<String>>

    @Query("SELECT raw FROM tasks WHERE done = 1 AND deleted = 0")
    fun done(): Flow<List<String>>

    /** [open] and [done], once. */
    @Query("SELECT raw FROM tasks WHERE done = 0 AND deleted = 0")
    fun openNow(): List<String>

    @Query("SELECT raw FROM tasks WHERE done = 1 AND deleted = 0")
    fun doneNow(): List<String>

    @Query("SELECT raw FROM tasks WHERE id = :id")
    fun raw(id: String): String?

    @Query("SELECT raw FROM tasks WHERE parentId = :parentId")
    fun kids(parentId: String): List<String>

    @Query("SELECT raw FROM tasks")
    fun all(): List<String>

    @Upsert
    fun put(row: TaskRow)

    @Query("DELETE FROM tasks WHERE id = :id")
    fun remove(id: String)

    @Query("DELETE FROM tasks")
    fun clear()
}

@Dao
interface ListDao {
    @Query("SELECT raw FROM lists ORDER BY ord")
    fun flow(): Flow<List<String>>

    @Query("SELECT raw FROM lists ORDER BY ord")
    fun all(): List<String>

    @Upsert
    fun put(rows: List<ListRow>)

    @Query("DELETE FROM lists")
    fun clear()
}

@Dao
interface OutboxDao {
    @Query("SELECT * FROM outbox ORDER BY seq")
    fun flow(): Flow<List<OpRow>>

    @Query("SELECT * FROM outbox ORDER BY seq")
    fun all(): List<OpRow>

    /** The changes of at most [chars] characters; the larger ones without their texts (see `BigRows`). */
    @Query("SELECT * FROM outbox WHERE length(body) + length(title) + ifnull(length(task), 0) + ifnull(length(asideMessage), 0) <= :chars")
    fun upTo(chars: Int): List<OpRow>

    @Query(
        "SELECT seq, type, taskId, '' AS body, at, '' AS title, NULL AS task, attempts, firstFailAt, asideStatus, asideKey, NULL AS asideMessage, asideAt " +
            "FROM outbox WHERE length(body) + length(title) + ifnull(length(task), 0) + ifnull(length(asideMessage), 0) > :chars",
    )
    fun shellsAbove(chars: Int): List<OpRow>

    @androidx.room.Insert
    fun add(row: OpRow): Long

    @androidx.room.Update
    fun update(row: OpRow): Int

    @Query("DELETE FROM outbox WHERE seq = :seq")
    fun remove(seq: Long)

    /** The rows go, the numbering does not start again (AUTOINCREMENT remembers the highest number). */
    @Query("SELECT COUNT(*) FROM outbox")
    fun count(): Int

    @Query("DELETE FROM outbox")
    fun clear()
}

@Dao
interface MetaDao {
    @Query("SELECT value FROM meta WHERE name = :name")
    fun flow(name: String): Flow<String?>

    @Query("SELECT value FROM meta WHERE name = :name")
    fun get(name: String): String?

    @Upsert
    fun put(row: MetaRow)

    @Query("DELETE FROM meta WHERE name = :name")
    fun remove(name: String)

    @Query("DELETE FROM meta")
    fun clear()

    @Query("DELETE FROM meta WHERE name NOT IN (:keep)")
    fun clearBut(keep: List<String>)
}

/**
 * The app's database.
 *
 * **Schema changes.** The schema of every version is written to `android/core/schemas` when the app is built, and
 * committed. A change to an entity is always: raise [VERSION], write a `Migration` from the previous version, add it
 * to [MIGRATIONS], and add a test to `RoomStoreTest` that makes the old database from its exported schema, migrates
 * it and reads it. Never a destructive fallback: the outbox holds changes the server does not have yet.
 */
@Database(entities = [TaskRow::class, ListRow::class, OpRow::class, MetaRow::class], version = TickDatabase.VERSION, exportSchema = true)
abstract class TickDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao
    abstract fun lists(): ListDao
    abstract fun outbox(): OutboxDao
    abstract fun meta(): MetaDao

    companion object {
        const val VERSION = 1
        const val FILE = "tick.db"

        /** Every migration, oldest first. Empty while there is one version. */
        val MIGRATIONS: Array<androidx.room.migration.Migration> = emptyArray()

        /** The database in the app's own storage. Opening the file waits for the first query, on a background thread. */
        fun open(context: Context, file: String = FILE): TickDatabase =
            Room.databaseBuilder(context.applicationContext, TickDatabase::class.java, file).addMigrations(*MIGRATIONS).build()
    }
}
