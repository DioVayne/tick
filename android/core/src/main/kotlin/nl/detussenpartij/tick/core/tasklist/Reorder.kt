package nl.detussenpartij.tick.core.tasklist

/**
 * Dragging a row to another place, as the web app allows it (`taskList` in public/render.js): a top-level task moves
 * among the top-level tasks and takes its subtasks along, a subtask moves among the subtasks of its parent, and a
 * pinned task only changes places with pinned ones (and the other way round). Pure, so it is tested without a screen.
 */
object Reorder {
    /**
     * The part of the list a row moves within; rows only change places with rows of the same part. Null: the row
     * does not move (ticked, or a subtask that stands on its own because its parent is not on the screen).
     */
    fun part(row: RowModel): String? = when {
        row.checked || row.pending -> null
        row.sub -> "sub:" + row.task.parentId
        row.task.parentId != null -> null
        row.pinned -> "pinned"
        else -> "open"
    }

    /** The rows that move together with the row [id]: itself and, for a top-level task, the subtasks drawn under it. */
    fun block(rows: List<RowModel>, id: String): IntRange? {
        val at = rows.indexOfFirst { it.id == id }
        if (at < 0) return null
        if (rows[at].sub) return at..at
        var end = at
        while (end + 1 < rows.size && rows[end + 1].sub) end++
        return at..end
    }

    /**
     * [rows] with the row [id] (and what moves with it) on the other side of the row [other]: past it when it stood
     * before it, before it otherwise. Null when the two are not of one part.
     */
    fun swap(rows: List<RowModel>, id: String, other: String): List<RowModel>? {
        val a = rows.firstOrNull { it.id == id } ?: return null
        val b = rows.firstOrNull { it.id == other } ?: return null
        val part = part(a)
        if (id == other || part == null || part != part(b)) return null
        val mine = block(rows, id) ?: return null
        val theirs = block(rows, other) ?: return null
        val moving = rows.slice(mine)
        val rest = rows.filterIndexed { i, _ -> i !in mine }
        val anchor = rest.indexOfFirst { it.id == other }
        val at = if (mine.first < theirs.first) anchor + (theirs.last - theirs.first + 1) else anchor
        return edges(rest.subList(0, at) + moving + rest.subList(at, rest.size))
    }

    /** The row [id] one place down (or up) in its part: what a screen reader's "Move down" does. Null at the edge. */
    fun step(rows: List<RowModel>, id: String, down: Boolean): List<RowModel>? {
        val part = rows.firstOrNull { it.id == id }?.let(::part) ?: return null
        val peers = rows.filter { part(it) == part }.map { it.id }
        val other = peers.getOrNull(peers.indexOf(id) + if (down) 1 else -1) ?: return null
        return swap(rows, id, other)
    }

    /**
     * The positions of the rows of the same part just before and just after the row [id], as [rows] stand now (null:
     * none on that side). `Positions.between` makes the new position of them.
     */
    fun neighbours(rows: List<RowModel>, id: String): Pair<Double?, Double?> {
        val part = rows.firstOrNull { it.id == id }?.let(::part) ?: return null to null
        val peers = rows.filter { part(it) == part }
        val at = peers.indexOfFirst { it.id == id }
        return peers.getOrNull(at - 1)?.task?.position to peers.getOrNull(at + 1)?.task?.position
    }

    // The corners of the cards follow the new order: the last subtask closes the card of its parent.
    private fun edges(rows: List<RowModel>): List<RowModel> = rows.mapIndexed { i, r ->
        val subNext = rows.getOrNull(i + 1)?.sub == true
        val edge = if (r.sub) (if (subNext) Edge.Middle else Edge.Last) else (if (subNext) Edge.First else Edge.Only)
        if (edge == r.edge) r else r.copy(edge = edge)
    }
}
