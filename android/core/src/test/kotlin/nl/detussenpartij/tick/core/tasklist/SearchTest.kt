package nl.detussenpartij.tick.core.tasklist

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.core.data.DoneSearch
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.num
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Searching: the open tasks on the phone as public/render.js filters them (`matches`, and the block in `render`), and
 * the done ones from the server as public/store.js asks for them (`wantDoneHits`, `searchDone`). Tests with a
 * counterpart in `test/zoeken-store.test.ts` name it.
 */
class SearchTest {
    private val now = Instant.parse("2030-01-09T11:00:00Z").toEpochMilli()
    private val c = RowContext(TaskTimes(ZoneId.of("Europe/Amsterdam"), "en"), now, listOf("Inbox", "Home", "Work"), "u1")
    private fun t(id: String, title: String, vararg more: Pair<String, JsonElement>): Task = task(id, "title" to str(title), *more).asTask()
    private fun done(id: String, title: String, list: String = "Inbox") = t(id, title, "list" to str(list), "done" to bool(true), "done_at" to str("2030-01-08T10:00:00.000Z"))

    private val open = listOf(
        t("a", "Pay the RENT", "position" to num(1)),
        t("b", "Call Sam", "position" to num(2), "description" to str("About the \"rent\" increase\nand the garden")),
        t("c", "Shopping", "position" to num(3), "list" to str("Home")),
        t("c1", "Oat milk", "parent_id" to str("c"), "list" to str("Home"), "position" to num(1)),
        t("c2", "Bread", "parent_id" to str("c"), "list" to str("Home"), "position" to num(2)),
        t("d", "Garden", "position" to num(4), "list" to str("Home")),
    )

    /** `matches` in render.js: title or notes, capitals aside. */
    @Test fun `a task matches on its title or its notes, capitals aside`() {
        assertEquals("rent", TaskSearch.needle("  Rent "))
        assertEquals(listOf("a", "b"), TaskSearch.open(open, "rent").map { it.id })
        assertEquals("notes with a quote and a line end", listOf("b"), TaskSearch.open(open, "\"rent\" increase\nand").map { it.id })
        assertEquals("the name of a field is not text", emptyList<String>(), TaskSearch.open(open, "position").map { it.id })
        assertEquals("no search: everything", open, TaskSearch.open(open, ""))
    }

    /** `render` in render.js: "Een subtaak die matcht, neemt haar parent mee" (and a parent does not bring its other subtasks). */
    @Test fun `a subtask that matches brings its parent, not its siblings`() {
        assertEquals(listOf("c", "c1"), TaskSearch.open(open, "milk").map { it.id })
        assertEquals("the parent alone", listOf("c"), TaskSearch.open(open, "shopping").map { it.id })
        val rows = TaskRows.search(TaskView.All, open, emptyList(), emptyMap(), DoneHits(), "milk", c).open
        assertEquals(listOf("c" to Edge.First, "c1" to Edge.Last), rows.map { it.id to it.edge })
        assertEquals("the counter still counts both subtasks", 2, rows.first().subTotal)
    }

    /** The lines after `wantDoneHits()` in `render`: done hits of this question, not what is on the screen already, in the list. */
    @Test fun `the done tasks the server found stand under the open ones, for this question and this list only`() {
        val hits = DoneHits("Garden ", null, DoneHits.Status.OK, listOf(done("x", "Garden chairs", "Home"), done("y", "Garden party", "Work"), open.last()))
        val all = TaskRows.search(TaskView.All, open, emptyList(), emptyMap(), hits, "garden", c)
        assertEquals(listOf("b", "d"), all.open.map { it.id })
        assertEquals(listOf("x", "y"), all.done.map { it.id })
        assertTrue(all.done.all { it.checked })
        val home = TaskRows.search(TaskView.OneList("Home"), open, emptyList(), emptyMap(), hits, "garden", c)
        assertEquals(listOf("d"), home.open.map { it.id })
        assertEquals(listOf("x"), home.done.map { it.id })
        assertEquals("hits of an older question are not shown", emptyList<String>(), TaskRows.search(TaskView.All, open, emptyList(), emptyMap(), hits, "gard", c).done.map { it.id })
        assertEquals("no search: the list as it is", open.size, TaskRows.search(TaskView.All, open, emptyList(), emptyMap(), DoneHits(), "", c).open.size)
    }

    /** `renderToday` in render.js: only Today's own tasks are searched, never the done ones. */
    @Test fun `a search from Today only looks at Today`() {
        val today = listOf(
            t("late", "Pay the rent", "remind_at" to str("2030-01-07T08:00:00.000Z")),
            t("soon", "Rent a van", "remind_at" to str("2030-01-09T15:00:00.000Z")),
            t("other", "Call Sam", "remind_at" to str("2030-01-09T16:00:00.000Z")),
            t("later", "Rent next month", "remind_at" to str("2030-02-01T08:00:00.000Z")),
        )
        val hits = DoneHits("rent", null, DoneHits.Status.OK, listOf(done("x", "Rent paid")))
        val m = TaskRows.search(TaskView.Today, today, emptyList(), emptyMap(), hits, "rent", c)
        assertEquals(listOf("late", "soon"), m.open.map { it.id })
        assertEquals(emptyList<RowModel>(), m.done)
    }

    // ---------- asking the server ----------

    private class Server {
        val asked = ArrayList<Triple<String, String?, Int>>()
        var answer: suspend (String, String?, Int) -> DoneSearch = { _, _, _ -> DoneSearch.Page(emptyList(), false) }
        val fetch: suspend (String, String?, Int) -> DoneSearch = { q, list, offset ->
            asked += Triple(q, list, offset)
            answer(q, list, offset)
        }
    }

    private fun searcher(server: Server, pauseMs: Long = 0) = DoneSearcher(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), server.fetch, pauseMs)

    /** `snippet` and `highlight` in public/render.js. */
    @Test fun `a row shows the notes around the hit, and where the text stands`() {
        fun note(text: String, q: String) = TaskSearch.note(task("a", "description" to str(text)).asTask(), q)
        assertEquals("the hit is in the title", "Bring the slip", note("Bring the slip\nand a pen", "parcel"))
        assertEquals("Bring it and a pen", note("Bring it\nand a pen", "pen"))
        assertEquals("20 letters before the hit", "…ring the slip and a pen", note("Bring the slip\nand a pen", "pen"))
        val long = "one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen"
        val at = long.indexOf("eight")
        assertEquals("…" + long.substring(at - 20, at + 40) + "…", note(long, "eight"))
        assertEquals(null, note("", "x"))
        assertEquals(listOf(0..1, 5..6), TaskSearch.hits("Over over", "ov"))
        assertEquals(emptyList<IntRange>(), TaskSearch.hits("Over", ""))
    }

    /** Mirrors 'één gericht verzoek, met de gekozen lijst; geen hele laadronde'. */
    @Test fun `one question per search text and list`() {
        val server = Server().apply { answer = { q, _, _ -> DoneSearch.Page(listOf(done("x", "$q paid")), false) } }
        val s = searcher(server)
        s.want(" rent ", "Home")
        s.want("rent", "Home")
        assertEquals(listOf(Triple("rent", "Home", 0)), server.asked)
        assertEquals(DoneHits("rent", "Home", DoneHits.Status.OK, listOf(done("x", "rent paid"))), s.hits.value)
        s.want("rent", null)
        assertEquals(2, server.asked.size)
        s.want("  ")
        assertEquals("an empty search ends it", DoneHits(), s.hits.value)
    }

    /** Mirrors 'een 503 geeft status error, geen lege "niets gevonden"-uitkomst' and 'offline: status offline'. */
    @Test fun `a failure is not an empty answer, and trying again asks again`() {
        val server = Server().apply { answer = { _, _, _ -> DoneSearch.Failed } }
        val s = searcher(server)
        s.want("rent")
        assertEquals(DoneHits.Status.ERROR, s.hits.value.status)
        server.answer = { _, _, _ -> DoneSearch.Offline }
        s.again()
        assertEquals(DoneHits.Status.OFFLINE, s.hits.value.status)
        server.answer = { _, _, _ -> DoneSearch.Page(listOf(done("x", "Rent")), false) }
        s.again()
        assertEquals(DoneHits.Status.OK, s.hits.value.status)
        assertEquals(listOf("x"), s.hits.value.tasks.map { it.id })
        assertEquals(3, server.asked.size)
    }

    /** Mirrors 'een trage oude vraag zet geen treffers over de nieuwe heen'. */
    @Test fun `a slow answer to an old question does not replace the new one`() = runBlocking {
        val slow = CompletableDeferred<DoneSearch>()
        val server = Server().apply { answer = { q, _, _ -> if (q == "re") slow.await() else DoneSearch.Page(listOf(done("new", "Rent")), false) } }
        val s = searcher(server)
        s.want("re")
        assertEquals(DoneHits.Status.LOADING, s.hits.value.status)
        s.want("rent")
        slow.complete(DoneSearch.Page(listOf(done("old", "Read")), false))
        assertEquals("rent", s.hits.value.query)
        assertEquals(listOf("new"), s.hits.value.tasks.map { it.id })
    }

    /** Mirrors '50 treffers: er is meer; Meer resultaten haalt de volgende pagina met offset'. */
    @Test fun `more results fetches the next page under what is there`() {
        val pages = mapOf(0 to DoneSearch.Page((1..3).map { done("a$it", "Rent $it") }, more = true), 3 to DoneSearch.Page(listOf(done("b1", "Rent 4")), more = false))
        val server = Server().apply { answer = { _, _, offset -> pages.getValue(offset) } }
        val s = searcher(server)
        s.want("rent")
        assertTrue(s.hits.value.more)
        s.more()
        assertEquals(listOf("a1", "a2", "a3", "b1"), s.hits.value.tasks.map { it.id })
        assertFalse(s.hits.value.more)
        s.more()
        assertEquals("nothing more to fetch", listOf(0, 3), server.asked.map { it.third })
        // A page that fails keeps what was there, and trying again asks for that page.
        val t = searcher(Server().also { it.answer = { _, _, offset -> if (offset == 0) pages.getValue(0) else DoneSearch.Failed } })
        t.want("rent")
        t.more()
        assertEquals(DoneHits.Status.ERROR, t.hits.value.status)
        assertEquals(3, t.hits.value.tasks.size)
    }

    /** Mirrors 'wantDoneHits wacht op het typen: … één verzoek per letter, en alleen dat verzoek' (the pause is shorter here). */
    @Test fun `typing on within the pause asks once, for the last text`() = runBlocking {
        val server = Server()
        val s = DoneSearcher(CoroutineScope(SupervisorJob() + Dispatchers.Default), server.fetch, pauseMs = 150)
        s.want("r")
        delay(20)
        s.want("re")
        delay(20)
        s.want("ren")
        assertEquals(DoneHits.Status.LOADING, s.hits.value.status)
        delay(600)
        assertEquals(listOf(Triple("ren", null, 0)), server.asked)
        assertEquals(DoneHits.Status.OK, s.hits.value.status)
        // A search that opens with its text does not wait.
        s.want("rent", "Home", atOnce = true)
        delay(60)
        assertEquals(Triple("rent", "Home", 0), server.asked.last())
    }

    /** Mirrors 'een gewone verversing tijdens het zoeken ververst ook de afgeronde treffers'. */
    @Test fun `a refresh while searching fetches the done hits again`() {
        var n = 0
        val server = Server().apply { answer = { _, _, _ -> DoneSearch.Page(listOf(done("x${++n}", "Rent")), false) } }
        val s = searcher(server)
        s.again()
        assertEquals("nothing is searched: nothing to refresh", 0, server.asked.size)
        s.want("rent")
        s.again()
        assertEquals(listOf("x2"), s.hits.value.tasks.map { it.id })
    }
}
