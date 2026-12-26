package nl.detussenpartij.tick.core.store.room

import android.database.sqlite.SQLiteBlobTooBigException
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import java.io.ByteArrayOutputStream
import java.util.concurrent.Callable

/**
 * Reading rows that are too large for Android. A query hands its rows over through a window of 2 MB: a larger row is
 * written without a word, and every read that meets it fails ([SQLiteBlobTooBigException]), also for the rows around
 * it. What is in the database must stay readable: a change in the outbox exists nowhere else.
 *
 * The ordinary query always goes first ([orInPieces]), so nobody pays for this who has no such row. Only when it fails
 * are the ordinary rows read apart from the large ones, and those piece by piece.
 */
internal class BigRows(private val db: TickDatabase) {
    /** [read], or [inPieces] when a row turned out too large for it. */
    fun <T> orInPieces(read: () -> T, inPieces: () -> T): T = try {
        read()
    } catch (_: SQLiteBlobTooBigException) {
        // In one transaction: a value must not change between two of its pieces.
        db.runInTransaction(Callable { inPieces() })
    }

    /** The same for a flow of Room on [table]: from the first row that is too large on, this looks after it itself. */
    fun <T> Flow<T>.orInPieces(table: String, read: () -> T, inPieces: () -> T): Flow<T> = catch { e ->
        if (e !is SQLiteBlobTooBigException) throw e
        emitAll(db.invalidationTracker.createFlow(table).conflate().map { orInPieces(read, inPieces) })
    }

    /** `raw` of the tasks for which [where] holds, in no particular order. */
    fun tasks(where: String = "1", vararg args: Any): List<String> =
        strings("SELECT raw FROM tasks WHERE ($where) AND length(raw) <= $ORDINARY", *args) +
            numbers("SELECT rowid FROM tasks WHERE ($where) AND length(raw) > $ORDINARY", *args).mapNotNull { text("tasks", "raw", it) }

    /** The named value [name]. */
    fun meta(name: String): String? = numbers("SELECT rowid FROM meta WHERE name = ?", name).firstOrNull()?.let { text("meta", "value", it) }

    /** Every change, oldest first. */
    fun outbox(): List<OpRow> = (
        db.outbox().upTo(ORDINARY) + db.outbox().shellsAbove(ORDINARY).map { row ->
            row.copy(
                body = text("outbox", "body", row.seq).orEmpty(),
                title = text("outbox", "title", row.seq).orEmpty(),
                task = text("outbox", "task", row.seq),
                asideMessage = text("outbox", "asideMessage", row.seq),
            )
        }
    ).sortedBy { it.seq }

    /** The text in [column] of the row [id] of [table], read piece by piece; null when there is none. */
    private fun text(table: String, column: String, id: Long): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            // Counted in bytes: a character may lie across two pieces, so they are only made into text together.
            val piece = db.query(SimpleSQLiteQuery("SELECT substr(CAST($column AS BLOB), ?, $PIECE) FROM $table WHERE rowid = ?", arrayOf<Any>(out.size() + 1, id)))
                .use { if (it.moveToFirst() && !it.isNull(0)) it.getBlob(0) else null } ?: return null
            out.write(piece, 0, piece.size)
            if (piece.size < PIECE) return out.toString("UTF-8")
        }
    }

    private fun strings(sql: String, vararg args: Any): List<String> =
        db.query(SimpleSQLiteQuery(sql, args)).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    private fun numbers(sql: String, vararg args: Any): List<Long> =
        db.query(SimpleSQLiteQuery(sql, args)).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }

    private companion object {
        /** A row with at most this many characters fits the window, also with four bytes for each of them. */
        const val ORDINARY = 250_000

        /** The size of a piece, in bytes. */
        const val PIECE = 512 * 1024
    }
}
