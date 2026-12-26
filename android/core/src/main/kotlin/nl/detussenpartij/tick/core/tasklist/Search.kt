package nl.detussenpartij.tick.core.tasklist

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.DoneSearch
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.logic.Markdown

/** Searching in the tasks on the phone, as `matches` and `render` in public/render.js do it. */
object TaskSearch {
    /** What is looked for: the typed text without spaces around it, in small letters. Empty: no search. */
    fun needle(query: String): String = query.trim().lowercase()

    /** The title or the notes contain [needle] (capitals aside). */
    fun matches(t: Task, needle: String): Boolean {
        if (t.title.lowercase().contains(needle)) return true
        // The notes are inside the task's JSON: only read them when the text can be in there at all. JSON writes a
        // few characters differently (quotes, backslashes, line ends); a search with those reads every task.
        if (needle.none { it == '"' || it == '\\' || it < ' ' } && !t.raw.lowercase().contains(needle)) return false
        return t.description.lowercase().contains(needle)
    }

    /**
     * What a row shows of the notes in a search (`snippet` in public/render.js): the piece around the first hit, with
     * "…" where text was left out, or the first line when the hit is elsewhere. Null without notes.
     */
    fun note(t: Task, needle: String): String? {
        val first = t.note ?: return null
        val plain = Markdown.plainText(t.description)
        val at = plain.lowercase().indexOf(needle)
        if (at < 0) return first
        val start = (at - 20).coerceIn(0, plain.length)
        val end = (start + Task.NOTE_MAX).coerceAtMost(plain.length)
        return (if (start > 0) "…" else "") + plain.substring(start, end).replace(SPACES, " ") + (if (end < plain.length) "…" else "")
    }

    /** Where [needle] stands in [text], to mark it (`highlight`). None when small letters take another number of characters. */
    fun hits(text: String, needle: String): List<IntRange> {
        val lower = text.lowercase()
        if (needle.isEmpty() || lower.length != text.length) return emptyList()
        return generateSequence(lower.indexOf(needle)) { lower.indexOf(needle, it + needle.length) }.takeWhile { it >= 0 }.map { it until it + needle.length }.toList()
    }

    private val SPACES = Regex("\\s+")

    /** The tasks among [tasks] that match; a subtask that matches brings its parent along. All of them without a needle. */
    fun open(tasks: List<Task>, needle: String): List<Task> {
        if (needle.isEmpty()) return tasks
        val hit = HashSet<String>()
        for (t in tasks) if (matches(t, needle)) {
            hit += t.id
            t.parentId?.let { hit += it }
        }
        return tasks.filter { it.id in hit }
    }

    /**
     * The done tasks the server found that go under the open ones: done, in [list] (when one is chosen), and not on
     * the screen already ([shown]: the open rows and what was ticked a moment ago).
     */
    fun done(hits: List<Task>, shown: Set<String>, list: String?): List<Task> =
        hits.filter { it.done && it.id !in shown && (list == null || it.list == list) }
}

/**
 * The done tasks found for a search (`state.doneHits` in public/store.js).
 *
 * @property query the text they were asked for, and [list] the list (null: all lists).
 * @property more the last page was full: "More results" fetches the next; [loadingMore] while that runs.
 */
@Immutable
data class DoneHits(
    val query: String = "",
    val list: String? = null,
    val status: Status = Status.NONE,
    val tasks: List<Task> = emptyList(),
    val more: Boolean = false,
    val loadingMore: Boolean = false,
) {
    enum class Status {
        /** Nothing is being searched. */
        NONE,
        LOADING,
        OK,

        /** The server failed: the screen says so and offers to try again (never "nothing found"). */
        ERROR,

        /** No connection: only the open tasks were searched. */
        OFFLINE,
    }
}

/**
 * Asks the server for the done tasks that match while the user types (`wantDoneHits` and `searchDone` in store.js):
 * one request per pause in typing, and the answer to an older question never replaces that to a newer one.
 *
 * @param fetch `TickRepository.searchDone`.
 * @param pauseMs how long the typing has to rest before a request goes out.
 */
class DoneSearcher(
    private val scope: CoroutineScope,
    private val fetch: suspend (query: String, list: String?, offset: Int) -> DoneSearch,
    private val pauseMs: Long = PAUSE_MS,
) {
    private val state = MutableStateFlow(DoneHits())
    private var seq = 0
    private var job: Job? = null

    val hits: StateFlow<DoneHits> = state

    /**
     * The done tasks for [query] in [list] are wanted. An empty query ends the search. With [atOnce] the request does
     * not wait for a pause in typing: the text was not typed just now (the search opened with it).
     */
    @Synchronized
    fun want(query: String, list: String? = null, atOnce: Boolean = false) {
        val q = query.trim()
        val now = state.value
        if (q.isEmpty()) {
            seq++
            job?.cancel()
            if (now != DoneHits()) state.value = DoneHits()
            return
        }
        if (now.query == q && now.list == list && now.status != DoneHits.Status.NONE) return
        state.value = DoneHits(q, list, DoneHits.Status.LOADING)
        start(more = false, pause = !atOnce)
    }

    /** "More results": the next page under what is there. */
    @Synchronized
    fun more() {
        val now = state.value
        if (now.status == DoneHits.Status.OK && now.more) start(more = true, pause = false)
    }

    /** "Try again" after a failure, and after a refresh of the screen: the same question once more. */
    @Synchronized
    fun again() {
        val now = state.value
        if (now.status == DoneHits.Status.NONE || now.status == DoneHits.Status.LOADING) return
        start(more = now.loadingMore && now.status == DoneHits.Status.ERROR, pause = false)
    }

    private fun start(more: Boolean, pause: Boolean) {
        val mine = ++seq
        job?.cancel()
        val before = state.value
        val kept = if (more) before.tasks else emptyList()
        state.value = before.copy(status = DoneHits.Status.LOADING, tasks = if (more) kept else before.tasks.takeIf { !pause }.orEmpty(), loadingMore = more)
        job = scope.launch {
            if (pause && pauseMs > 0) delay(pauseMs)
            val res = fetch(before.query, before.list, kept.size)
            answer(mine, before, kept, more, res)
        }
    }

    @Synchronized
    private fun answer(mine: Int, asked: DoneHits, kept: List<Task>, more: Boolean, res: DoneSearch) {
        if (mine != seq) return // a slow answer to an old question
        state.value = when (res) {
            is DoneSearch.Page -> DoneHits(asked.query, asked.list, DoneHits.Status.OK, (kept + res.tasks).distinctBy { it.id }, res.more)
            DoneSearch.Offline -> DoneHits(asked.query, asked.list, DoneHits.Status.OFFLINE, kept, more = more && asked.more)
            DoneSearch.Failed -> DoneHits(asked.query, asked.list, DoneHits.Status.ERROR, kept, more = more && asked.more, loadingMore = more)
        }
    }

    companion object {
        /** As the web app: a quarter of a second without a key. */
        const val PAUSE_MS = 250L
    }
}

/** A search screen, ready to draw: the open tasks that match, under them the done ones the server found, and the tray. */
@Immutable
data class SearchModel(val open: List<RowModel>, val done: List<RowModel>, val tray: List<TrayItem>)
