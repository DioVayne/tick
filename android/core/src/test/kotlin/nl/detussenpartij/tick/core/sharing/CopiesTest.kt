package nl.detussenpartij.tick.core.sharing

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * The copies of a task. What a task says about them is `copies` of `GET /api/tasks` (src/copies.ts), with the cases
 * of test/kopie-groep.test.ts ("copies in GET /api/tasks"); the rules are those of public/copies.js (`amount`,
 * `copyLabel`, `copyHeading`, `ownProgress`) and `currentShare` in public/share.js.
 */
class CopiesTest {
    private fun member(name: String, done: Boolean = false, doneAt: String? = null, progress: Double? = 0.0) = buildJsonObject {
        put("name", name)
        put("done", done)
        if (doneAt == null) put("done_at", JsonNull) else put("done_at", doneAt)
        if (progress == null) put("progress", JsonNull) else put("progress", progress)
    }

    private fun copies(members: List<JsonObject> = emptyList(), pending: List<String> = emptyList(), total: Int = 0, from: String? = null): Pair<String, JsonElement> =
        "copies" to buildJsonObject {
            put("members", JsonArray(members))
            put("pending", JsonArray(pending.map { buildJsonObject { put("name", it) } }))
            put("self", buildJsonObject { put("done", 0); put("total", total) })
            if (from == null) put("from", JsonNull) else put("from", from)
        }

    private fun share(mine: Boolean, vararg members: Triple<String, String, String>): Pair<String, JsonElement> = "share" to buildJsonObject {
        put("owner", buildJsonObject { put("id", if (mine) "u1" else "u2"); put("name", if (mine) "Sam" else "Alex") })
        put("mine", mine)
        put("members", JsonArray(members.mapIndexed { i, (id, name, status) -> buildJsonObject { put("share_id", "s${i + 1}"); put("user_id", id); put("name", name); put("status", status) } }))
    }

    // ---------- reading what the server says ----------

    @Test fun `the copies of a task - only name, done and how far - alleen naam, klaar en voortgang`() {
        val t = task("a", copies(listOf(member("Alex", progress = 0.5), member("Sanne", done = true, doneAt = "2030-01-06T10:00:00.000Z", progress = 1.0)), listOf("Robin"), total = 4)).asTask()
        assertEquals(
            Copies(
                members = listOf(CopyMember("Alex", false, null, 0.5), CopyMember("Sanne", true, Instant.parse("2030-01-06T10:00:00Z"), 1.0)),
                pending = listOf("Robin"),
                selfTotal = 4,
                from = null,
            ),
            Copies.of(t),
        )
        // Nothing to count on the other's copy: no bar, only the name.
        assertNull(Copies.of(task("b", copies(listOf(member("Alex", progress = null)))).asTask())!!.members.single().progress)
    }

    @Test fun `most tasks are nobody's copy, and a subtask never is - groep van een`() {
        assertNull(Copies.of(task("a").asTask()))
        assertNull(Copies.of(task("b", "copies" to JsonNull).asTask()))
        assertNull(Copies.of(task("c", "parent_id" to str("a"), copies(listOf(member("Alex")))).asTask()))
    }

    @Test fun `only an invitation that waits gives copies too - alleen een openstaande uitnodiging geeft ook copies`() {
        assertEquals(Copies(emptyList(), listOf("Alex"), 0, null), Copies.of(task("a", copies(pending = listOf("Alex"))).asTask()))
    }

    @Test fun `who sent you the copy - from`() {
        assertEquals("Alex", Copies.of(task("a", copies(listOf(member("Alex")), from = "Alex")).asTask())!!.from)
        assertNull(Copies.of(task("a", copies(listOf(member("Alex")), from = "")).asTask())!!.from)
    }

    // ---------- the rules of public/copies.js ----------

    @Test fun `how far in words - a little is a quarter already and done is never said from the progress - amount`() {
        assertEquals(0, CopyRules.quarter(0.0))
        assertEquals(25, CopyRules.quarter(0.01))
        assertEquals(25, CopyRules.quarter(0.124))
        assertEquals(25, CopyRules.quarter(0.125))
        assertEquals(25, CopyRules.quarter(0.3))
        assertEquals(50, CopyRules.quarter(0.375))
        assertEquals(50, CopyRules.quarter(0.5))
        assertEquals(75, CopyRules.quarter(0.7))
        assertEquals(75, CopyRules.quarter(0.95))
        assertEquals(75, CopyRules.quarter(1.0))
    }

    @Test fun `the mark on a row - also with, waiting for, or both - copyLabel`() {
        fun mark(members: List<String>, pending: List<String>) = CopyRules.mark(Copies(members.map { CopyMember(it, false, null, null) }, pending, 0, null))
        assertEquals(CopyMark.With("Alex, Sanne"), mark(listOf("Alex", "Sanne"), emptyList()))
        assertEquals(CopyMark.Waiting("Alex"), mark(emptyList(), listOf("Alex")))
        assertEquals(CopyMark.Both("Alex", "Sanne"), mark(listOf("Alex"), listOf("Sanne")))
        // Someone on a shared copy whose group has only invitations they may not see: dots, as the web app writes.
        assertEquals(CopyMark.Waiting("…"), mark(emptyList(), emptyList()))
    }

    @Test fun `the sentence in a task - from whom, sent to whom, or only Copies - copyHeading`() {
        val sent = Copies(listOf(CopyMember("Alex", false, null, null)), listOf("Sanne"), 0, null)
        assertEquals(CopyHeading.SentTo("Alex, Sanne"), CopyRules.heading(sent, null))
        assertEquals(CopyHeading.From("Alex"), CopyRules.heading(sent.copy(from = "Alex"), null))
        // On someone else's shared task that has copies: not yours to have sent.
        val theirs = TaskShare.of(task("a", share(false, Triple("u1", "Sam", "accepted"))).asTask())
        assertEquals(CopyHeading.Plain, CopyRules.heading(sent, theirs))
        val mine = TaskShare.of(task("a", share(true, Triple("u3", "Sanne", "accepted"))).asTask())
        assertEquals(CopyHeading.SentTo("Alex, Sanne"), CopyRules.heading(sent, mine))
        assertEquals(CopyHeading.Plain, CopyRules.heading(Copies(emptyList(), emptyList(), 0, null), null))
    }

    @Test fun `your own progress - the checklist of the notes and the subtasks, the open ones known here - ownProgress`() {
        // Nothing to count.
        assertNull(CopyRules.ownProgress("just a note", selfTotal = 0, openKids = 0))
        // Four subtasks on the server, two still open here: half.
        assertEquals(0.5, CopyRules.ownProgress("", selfTotal = 4, openKids = 2)!!, 0.0001)
        // The checklist counts with them: 1 of 2 lines and 2 of 4 subtasks.
        assertEquals(0.5, CopyRules.ownProgress("- [x] a\n- [ ] b", selfTotal = 4, openKids = 2)!!, 0.0001)
        // A subtask added on this phone that the server does not count yet: the total grows with it.
        assertEquals(0.0, CopyRules.ownProgress("", selfTotal = 1, openKids = 2)!!, 0.0001)
        assertEquals(1.0, CopyRules.ownProgress("", selfTotal = 3, openKids = 0)!!, 0.0001)
    }

    // ---------- who is on a task already, and what a tap can change (share.js) ----------

    @Test fun `how someone is on a task already - shared or a copy, waiting or taken - currentShare`() {
        val t = task(
            "a",
            share(true, Triple("u2", "Alex", "accepted"), Triple("u3", "Sanne", "pending")),
            copies(listOf(member("Robin")), listOf("kim@example.com")),
        ).asTask()
        assertEquals(CurrentShare(ShareMode.SHARED, accepted = true), CopyRules.current(t, "u2", "Alex"))
        assertEquals(CurrentShare(ShareMode.SHARED, accepted = false), CopyRules.current(t, "u3", "Sanne"))
        // Copies only have names (or the address on an open Tick): by name, whatever the capitals.
        assertEquals(CurrentShare(ShareMode.COPY, accepted = true), CopyRules.current(t, "u4", " robin "))
        assertEquals(CurrentShare(ShareMode.COPY, accepted = false), CopyRules.current(t, null, "Kim@Example.com"))
        assertNull(CopyRules.current(t, "u9", "Jesse"))
        // On someone else's task the members are not yours to change.
        val theirs = task("b", share(false, Triple("u1", "Sam", "accepted"), Triple("u3", "Sanne", "accepted"))).asTask()
        assertNull(CopyRules.current(theirs, "u3", "Sanne"))
    }

    @Test fun `the other form stands ready, but a copy that was taken is not shared again - een geaccepteerde kopie wordt niet gedeeld`() {
        assertNull(CopyRules.other(null))
        assertEquals(ShareMode.COPY, CopyRules.other(CurrentShare(ShareMode.SHARED, accepted = false)))
        assertEquals(ShareMode.COPY, CopyRules.other(CurrentShare(ShareMode.SHARED, accepted = true)))
        assertEquals(ShareMode.SHARED, CopyRules.other(CurrentShare(ShareMode.COPY, accepted = false)))
        assertNull(CopyRules.other(CurrentShare(ShareMode.COPY, accepted = true)))
    }

    @Test fun `whom a tap can do something for in each form`() {
        val people = listOf(Person("u2", "Alex"), Person("u3", "Sanne"), Person("u4", "Robin"), Person("u5", "Kim"), Person("u6", "Jesse"))
        val t = task(
            "a",
            share(true, Triple("u2", "Alex", "accepted"), Triple("u3", "Sanne", "pending")),
            copies(listOf(member("Robin")), listOf("Kim")),
        ).asTask()
        // Shared: not who is on it shared already, not who took a copy; someone whose copy waits can get the task shared.
        assertEquals(listOf("Kim", "Jesse"), CopyRules.offer(people, t, ShareMode.SHARED).map { it.name })
        // A copy: who is on it shared (they get a copy instead), not who has or was offered one.
        assertEquals(listOf("Alex", "Sanne", "Jesse"), CopyRules.offer(people, t, ShareMode.COPY).map { it.name })
        // A task in a shared list: who is in the list has it already.
        assertEquals(listOf("Robin", "Kim", "Jesse"), CopyRules.offer(people, task("b").asTask(), ShareMode.COPY, inList = listOf("u2", "u3")).map { it.name })
    }
}
