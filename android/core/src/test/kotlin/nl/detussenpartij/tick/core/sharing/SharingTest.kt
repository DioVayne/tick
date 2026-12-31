package nl.detussenpartij.tick.core.sharing

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncRound
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sharing in the data layer. What a task and a list say about who shares them is `shareInfo` and `listSharing` of the
 * server (src/shares.ts, src/sharedlists.ts) as public/share.js and public/sharedlist.js read it; the rules are
 * `shareNames`, `shareLabel` (public/trash.js), `claimControl`, `doneInList` and `drawRail` (public/detail.js). The
 * requests are those of share.js, sharedlist.js and `listAction` in public/store.js, against the routes that
 * test/shares.test.ts and test/shared-lists.test.ts cover. Keeping the answers on the phone is the app's own.
 */
class SharingTest {
    private fun obj(text: String) = TickJson.parseToJsonElement(text) as JsonObject
    private fun person(id: String, name: String) = buildJsonObject { put("id", id); put("name", name) }
    private fun share(mine: Boolean, owner: JsonObject, vararg members: Triple<String, String, String>) = buildJsonObject {
        put("owner", owner)
        put("mine", mine)
        put("members", JsonArray(members.mapIndexed { i, (id, name, status) -> buildJsonObject { put("share_id", "s${i + 1}"); put("user_id", id); put("name", name); put("status", status) } }))
    }
    private val sam = person("u1", "Sam")
    private val alex = person("u2", "Alex")
    private val inList = "shared_list" to str("sl1")

    // ---------- reading what the server says ----------

    @Test fun `a shared task names its owner and the others with the state of their invitation`() {
        val mine = TaskShare.of(task("a", "share" to share(true, sam, Triple("u2", "Alex", "accepted"), Triple("u3", "Sanne", "pending"))).asTask())!!
        assertTrue(mine.mine)
        assertEquals(Person("u1", "Sam"), mine.owner)
        assertEquals(listOf(ShareMember("s1", "u2", "Alex", true), ShareMember("s2", "u3", "Sanne", false)), mine.members)
        assertNull(TaskShare.of(task("b").asTask()))
        assertNull(TaskShare.of(task("c", "share" to JsonNull).asTask()))
    }

    @Test fun `a shared list names its owner, its members and its own notifications`() {
        val list = TaskList.fromJson(obj("""{"name":"Trip","id":"l1","open":2,"shared":{"id":"sl1","mine":false,"owner":{"id":"u2","name":"Alex"},
            "members":[{"user_id":"u1","name":"Sam","status":"accepted"},{"user_id":"u3","name":"Sanne","status":"pending"}],"notify_done":true}}"""))!!
        val shared = ListShare.of(list)!!
        assertEquals("sl1", shared.id)
        assertFalse(shared.mine)
        assertEquals("Alex", shared.owner.name)
        assertEquals(listOf(ListMember("u1", "Sam", true), ListMember("u3", "Sanne", false)), shared.members)
        assertTrue(shared.notifyDone)
        assertNull(ListShare.of(TaskList.fromJson(obj("""{"name":"Home","id":"l2","open":0,"shared":null}"""))))
        assertNull(ListShare.of(null))
    }

    // ---------- the rules (no screen, no server) ----------

    @Test fun `the sentence names the owner on someone else's task and everyone but yourself - shareNames`() {
        val theirs = TaskShare.of(task("a", "share" to share(false, alex, Triple("u1", "Sam", "accepted"), Triple("u3", "Sanne", "accepted"))).asTask())!!
        assertEquals(listOf("Alex", "Sanne"), ShareRules.names(theirs, "u1"))
        val mine = TaskShare.of(task("b", "share" to share(true, sam, Triple("u2", "Alex", "pending"))).asTask())!!
        assertEquals(listOf("Alex"), ShareRules.names(mine, "u1"))
    }

    @Test fun `the mark on a row - who joined, who it waits for, or whose task it is - shareLabel`() {
        fun mark(mine: Boolean, vararg m: Triple<String, String, String>) = ShareRules.mark(TaskShare.of(task("a", "share" to share(mine, if (mine) sam else alex, *m)).asTask())!!)
        assertEquals(ShareMark.With("Alex"), mark(true, Triple("u2", "Alex", "accepted"), Triple("u3", "Sanne", "pending")))
        assertEquals(ShareMark.Waiting("Alex, Sanne"), mark(true, Triple("u2", "Alex", "pending"), Triple("u3", "Sanne", "pending")))
        assertEquals(ShareMark.With("Alex"), mark(false, Triple("u1", "Sam", "accepted")))
        assertNull(mark(true))
    }

    @Test fun `the line Together with - not on a subtask, not in a shared list, on a completed task only when shared - drawRail`() {
        assertTrue(ShareRules.shareShown(task("a").asTask()))
        assertFalse(ShareRules.shareShown(task("b", "parent_id" to str("a")).asTask()))
        assertFalse(ShareRules.shareShown(task("c", inList).asTask()))
        // In a shared list only the owner of the list has the line (to send someone outside it a copy), while the task is open.
        assertTrue(ShareRules.shareShown(task("c", inList).asTask(), listMine = true))
        assertFalse(ShareRules.shareShown(task("c", inList).asTask(), listMine = false))
        assertFalse(ShareRules.shareShown(task("c", inList, "done" to bool(true)).asTask(), listMine = true))
        assertFalse(ShareRules.shareShown(task("d", "done" to bool(true)).asTask()))
        assertTrue(ShareRules.shareShown(task("e", "done" to bool(true), "share" to share(true, sam, Triple("u2", "Alex", "accepted"))).asTask()))
        // Only the owner invites and removes people; a task that is not shared yet is your own.
        assertTrue(ShareRules.owner(task("a").asTask()))
        assertFalse(ShareRules.owner(task("f", "share" to share(false, alex, Triple("u1", "Sam", "accepted"))).asTask()))
    }

    @Test fun `whose name a task of a shared list is on - claimControl`() {
        assertEquals(Claim.Free, ShareRules.claim(task("a", inList).asTask(), "u1"))
        assertEquals(Claim.Mine, ShareRules.claim(task("a", inList, "claimed_by" to sam).asTask(), "u1"))
        assertEquals(Claim.Other("Alex"), ShareRules.claim(task("a", inList, "claimed_by" to alex).asTask(), "u1"))
        // Not outside a shared list, not on a subtask, not on a completed task.
        assertNull(ShareRules.claim(task("a").asTask(), "u1"))
        assertNull(ShareRules.claim(task("b", inList, "parent_id" to str("a")).asTask(), "u1"))
        assertNull(ShareRules.claim(task("c", inList, "done" to bool(true)).asTask(), "u1"))
    }

    @Test fun `on someone else's name only that person ticks it, and a subtask goes with its parent - claimedByOther`() {
        val theirs = task("a", inList, "claimed_by" to alex).asTask()
        val kid = task("b", "parent_id" to str("a")).asTask()
        assertEquals("Alex", ShareRules.lockedBy(theirs, null, "u1"))
        assertEquals("Alex", ShareRules.lockedBy(kid, theirs, "u1"))
        // Alex himself ticks it; a task on nobody's name is anyone's.
        assertNull(ShareRules.lockedBy(theirs, null, "u2"))
        assertNull(ShareRules.lockedBy(kid, theirs, "u2"))
        assertNull(ShareRules.lockedBy(task("a", inList).asTask(), null, "u1"))
        assertNull(ShareRules.lockedBy(kid, task("a", inList).asTask(), "u1"))
    }

    @Test fun `notify me for one task only where the list does not notify already - watchable`() {
        val t = task("a", inList, "watch" to bool(true)).asTask()
        assertTrue(ShareRules.watchable(t, listNotifies = false))
        assertFalse(ShareRules.watchable(t, listNotifies = true))
        assertFalse(ShareRules.watchable(task("b").asTask(), listNotifies = false))
        assertTrue(ShareRules.watched(t))
        assertFalse(ShareRules.watched(task("b").asTask()))
    }

    @Test fun `the block Ticked off - the server's completed tasks and what was ticked here since, newest first - doneInList`() {
        fun done(id: String, at: String, vararg more: Pair<String, kotlinx.serialization.json.JsonElement>) =
            task(id, "list" to str("Trip"), "done" to bool(true), "done_at" to str(at), inList, *more).asTask()
        val server = listOf(done("a", "2030-01-02T10:00:00.000Z"), done("b", "2030-01-03T10:00:00.000Z"), done("x", "2030-01-03T10:00:00.000Z", "list" to str("Other")))
        val here = listOf(done("c", "2030-01-04T10:00:00.000Z"), done("kid", "2030-01-04T11:00:00.000Z", "parent_id" to str("c")), task("plain", "list" to str("Trip"), "done" to bool(true)).asTask())
        // "b" was opened again on this phone: it is among the open tasks, so not in the block.
        assertEquals(listOf("c", "a"), ShareRules.doneInList("Trip", server, here, openIds = setOf("b")).map { it.id })
        assertEquals("Alex" to java.time.Instant.parse("2030-01-02T10:00:00Z"), ShareRules.doneBy(done("a", "2030-01-02T10:00:00.000Z", "done_by" to alex)))
    }

    @Test fun `who an invitation goes to - what was typed wins over the chip, as in the share dialog`() {
        assertEquals("to" to "alex@example.com", ShareRules.who(Person("u2", "Alex"), " alex@example.com "))
        assertEquals("to_user" to "u2", ShareRules.who(Person("u2", "Alex"), ""))
        assertNull(ShareRules.who(null, "  "))
        assertEquals(listOf(Person("u3", "Sanne")), ShareRules.offer(listOf(Person("u2", "Alex"), Person("u3", "Sanne")), listOf("u2")))
    }

    // ---------- what is kept on the phone ----------

    /** A Tick with two other accounts, one invitation of each kind and a shared list with a completed task. */
    private class World(var people: String = """[{"id":"u2","name":"Alex"},{"id":"u3","name":"Sanne"}]""") {
        var invites = """[{"id":"i1","mode":"shared","created_at":"2030-01-07T08:00:00.000Z","from":{"name":"Alex"},"task":{"title":"Book the cabin","description":"","remind_at":null,"subtasks":0}}]"""
        var listInvites = """[{"id":"sl9","name":"Camping","from":{"name":"Sanne"},"open":4}]"""
        var done = """[{"id":"d1","user_id":"u2","title":"Beach towels","description":"","list":"Trip","parent_id":null,"position":1,"remind_at":null,"notified":false,
            "done":true,"done_at":"2030-01-06T10:00:00.000Z","pinned":false,"deleted_at":null,"location":null,"location_notified":false,"repeat":null,"shared_list":"sl1","done_by":{"id":"u3","name":"Sanne"}}]"""
        var sharedList = false
        var refuse: HttpResponse? = null

        fun answer(line: String): HttpResponse? = when {
            line == "GET /api/shares/people" -> json(people)
            line == "GET /api/shares/incoming" -> json(invites)
            line == "GET /api/shared-lists/incoming" -> json(listInvites)
            line == "GET /api/tasks?shared_done=1" -> json(done)
            line == "GET /api/lists" && sharedList -> json("""[{"name":"Inbox","id":"l0","open":0,"shared":null},{"name":"Trip","id":"l1","open":0,
                "shared":{"id":"sl1","mine":true,"owner":{"id":"u1","name":"Sam"},"members":[{"user_id":"u2","name":"Alex","status":"accepted"}],"notify_done":false}}]""")
            line.startsWith("GET ") -> null
            line.contains("/api/shares") || line.contains("/api/shared-lists") -> refuse ?: json("""{"ok":true}""", if (line.startsWith("POST /api/share")) 201 else 200)
            else -> null
        }
    }

    private fun rig(world: World = World()) = Rig().also { rig ->
        rig.server.intercept = { r -> world.answer(r.line()) }
        runBlocking { rig.repo.refresh() }
        rig.transport.clear()
    }

    private suspend fun Rig.sharing() = repo.sharing.state.first()

    @Test fun `a refresh keeps the invitations, the people and the completed tasks of the shared lists - load in store js`() = runBlocking {
        val world = World().apply { sharedList = true }
        val rig = rig(world)
        assertEquals(SharingState.NONE, rig.sharing())
        assertEquals(Online.Ok(), rig.repo.sharing.refresh())
        assertEquals(listOf("GET /api/shares/people", "GET /api/shares/incoming", "GET /api/shared-lists/incoming", "GET /api/tasks?shared_done=1"), rig.transport.lines())
        val s = rig.sharing()
        assertTrue(s.loaded)
        assertEquals(listOf(TaskInvite("i1", "Alex", "Book the cabin", copy = false)), s.invites)
        assertEquals(listOf(ListInvite("sl9", "Sanne", "Camping", 4)), s.listInvites)
        assertEquals(listOf(Person("u2", "Alex"), Person("u3", "Sanne")), s.people)
        assertEquals(listOf("Beach towels"), s.sharedDone.map { it.title })
        assertEquals("Sanne", ShareRules.doneBy(s.sharedDone.single()).first)
        // Kept in the store: another start of the app reads it without the server, and never for another account.
        val kept = rig.store.read { it.meta(Sharing.KEY) to it.meta(Sharing.DONE_KEY) }
        val owner = rig.store.read { it.meta(Meta.OWNER) }
        val again = Sharing.read(kept.first, kept.second, owner)
        assertEquals(s.copy(sharedDone = emptyList()), again.copy(sharedDone = emptyList()))
        assertEquals(listOf("d1"), again.sharedDone.map { it.id })
        assertEquals(SharingState.NONE, Sharing.read(kept.first, kept.second, owner + "x"))
        assertEquals(SharingState.NONE, Sharing.read(kept.first, kept.second, null))
    }

    @Test fun `without a shared list the completed tasks are not asked for, and without a connection what the phone had stays`() = runBlocking {
        val rig = rig()
        rig.repo.sharing.refresh()
        assertEquals(listOf("GET /api/shares/people", "GET /api/shares/incoming", "GET /api/shared-lists/incoming"), rig.transport.lines())
        val before = rig.sharing()
        rig.server.offline = true
        assertEquals(Online.Offline, rig.repo.sharing.refresh())
        assertEquals(before, rig.sharing())
    }

    @Test fun `a round of the sync fetches the invitations again, but not within a moment and not when it did not fetch tasks`() = runBlocking {
        val rig = rig()
        val sharing = rig.repo.sharing
        sharing.afterRound(SyncRound(SyncResult.Ok, Parts.NONE, rig.now))
        sharing.afterRound(SyncRound(SyncResult.Offline, Parts.ALL, rig.now))
        assertEquals(emptyList<String>(), rig.transport.lines())
        sharing.afterRound(SyncRound(SyncResult.Ok, Parts.TASKS, rig.now))
        assertEquals(3, rig.transport.lines().size)
        // A moment later: nothing. After that the invitations again; the people only once an hour.
        rig.now += 5_000
        sharing.afterRound(SyncRound(SyncResult.Ok, Parts.TASKS, rig.now))
        assertEquals(3, rig.transport.lines().size)
        rig.now += Sharing.FRESH_MS
        rig.transport.clear()
        sharing.afterRound(SyncRound(SyncResult.Ok, Parts.TASKS, rig.now))
        assertEquals(listOf("GET /api/shares/incoming", "GET /api/shared-lists/incoming"), rig.transport.lines())
        rig.now += Sharing.PEOPLE_MS
        rig.transport.clear()
        sharing.afterRound(SyncRound(SyncResult.Ok, Parts.TASKS, rig.now))
        assertEquals("GET /api/shares/people", rig.transport.lines().first())
    }

    @Test fun `a Tick for one person - only the people are asked for, and the features hear there is nobody to share with`() = runBlocking {
        val world = World(people = "[]").apply { invites = "[]"; listInvites = "[]" }
        val rig = rig(world)
        // Until the server answered nothing is known: sharing stays away.
        assertFalse(rig.repo.serverConfig.first().flag(Sharing.FLAG))
        rig.repo.sharing.refresh(force = false)
        assertEquals(listOf("GET /api/shares/people"), rig.transport.lines())
        assertTrue(rig.sharing().loaded)
        assertFalse(rig.repo.serverConfig.first().flag(Sharing.FLAG))
        // Someone else got an account: from the next answer on there is someone to share with.
        world.people = """[{"id":"u2","name":"Alex"}]"""
        rig.repo.sharing.refresh()
        assertTrue(rig.repo.serverConfig.first().flag(Sharing.FLAG))
        // The other answers of the server are still there.
        assertTrue(rig.repo.serverConfig.first().flag("voiceTasks"))
    }

    @Test fun `an open Tick shares by e-mail address - there is always someone to share with`() {
        val kept = """{"owner":"u1","at":1,"peopleAt":1,"people":[]}"""
        assertFalse(Sharing.possible(kept, """{"openSignup":false}""", "u1"))
        assertTrue(Sharing.possible(kept, """{"openSignup":true}""", "u1"))
        assertTrue(Sharing.possible("""{"owner":"u1","people":[],"invites":[{"id":"i1"}]}""", null, "u1"))
        assertFalse(Sharing.possible("""{"owner":"u1","people":[{"id":"u2","name":"Alex"}]}""", null, "u9"))
        assertFalse(Sharing.possible(null, """{"openSignup":true}""", "u1"))
    }

    @Test fun `a server that does not know the route is not asked every round`() = runBlocking {
        val rig = Rig().also { runBlocking { it.repo.refresh() }; it.transport.clear() }
        assertTrue(rig.repo.sharing.refresh(force = false) is Online.Refused)
        rig.repo.sharing.refresh(force = false)
        assertEquals(listOf("GET /api/shares/people"), rig.transport.lines())
        assertFalse(rig.sharing().loaded)
    }

    // ---------- a shared task: every change needs the server (share.js) ----------

    @Test fun `inviting someone to a task - POST api shares with mode shared, then the tasks and the invitations again - inviteToTask`() = runBlocking {
        val rig = rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.transport.clear()
        assertEquals(Invited.Done(Invited.Change.SENT), rig.repo.sharing.invite("a", "to_user" to "u2"))
        val post = rig.transport.requests.first()
        assertEquals("POST /api/shares", post.line())
        assertEquals(obj("""{"task_id":"a","mode":"shared","to_user":"u2"}"""), obj(post.body!!))
        val after = rig.transport.lines().drop(1)
        assertTrue(after.toString(), "GET /api/tasks" in after && "GET /api/shares/incoming" in after)
        // Typed: a name or an e-mail address goes as `to`.
        rig.repo.sharing.invite("a", "to" to "sanne@example.com")
        assertEquals("sanne@example.com", obj(rig.transport.requests.last { it.method == "POST" }.body!!).text("to"))
    }

    @Test fun `a refused invitation gives the server's reason and changes nothing, and without a connection nothing is sent`() = runBlocking {
        val world = World()
        val rig = rig(world)
        world.refuse = refusal(404, "err.share_user_unknown", "There is no account with that name or email address.")
        assertEquals(
            Invited.Failed(Online.Refused("err.share_user_unknown", "There is no account with that name or email address.")),
            rig.repo.sharing.invite("a", "to" to "nobody"),
        )
        assertEquals(listOf("POST /api/shares"), rig.transport.lines())
        rig.server.offline = true
        assertEquals(Invited.Failed(Online.Offline), rig.repo.sharing.invite("a", "to_user" to "u2"))
    }

    // ---------- a copy of their own (test/delen-omzetten.test.ts, the share dialog of public/share.js) ----------

    @Test fun `a copy is asked for with mode copy`() = runBlocking {
        val rig = rig()
        assertEquals(Invited.Done(Invited.Change.SENT), rig.repo.sharing.invite("a", "to_user" to "u2", ShareMode.COPY))
        assertEquals(obj("""{"task_id":"a","mode":"copy","to_user":"u2"}"""), obj(rig.transport.requests.first().body!!))
    }

    @Test fun `an invitation that waits gets the other form - een openstaande uitnodiging als gedeeld wordt een kopie-uitnodiging`() = runBlocking {
        val world = World()
        val rig = rig(world)
        world.refuse = json("""{"id":"s1","mode":"copy","status":"pending","changed":"mode"}""")
        assertEquals(Invited.Done(Invited.Change.MODE), rig.repo.sharing.invite("a", "to_user" to "u2", ShareMode.COPY))
        // The tasks are fetched again: the mark on the row changes from "Waiting for" to "Copy, waiting for".
        assertTrue("GET /api/tasks" in rig.transport.lines())
    }

    @Test fun `someone who joined gets a copy only after a yes - een geaccepteerde gedeelde taak vraagt eerst om bevestiging`() = runBlocking {
        val world = World()
        val rig = rig(world)
        world.refuse = refusal(428, Sharing.CONFIRM_KEY, "Make it a copy?")
        assertEquals(Invited.Confirm, rig.repo.sharing.invite("a", "to_user" to "u2", ShareMode.COPY))
        assertEquals(listOf("POST /api/shares"), rig.transport.lines())
        // With the yes: `convert`, and the server says it made the copy.
        world.refuse = json("""{"ok":true,"changed":"copy"}""")
        rig.transport.clear()
        assertEquals(Invited.Done(Invited.Change.COPY), rig.repo.sharing.invite("a", "to_user" to "u2", ShareMode.COPY, convert = true))
        assertEquals(obj("""{"task_id":"a","mode":"copy","to_user":"u2","convert":true}"""), obj(rig.transport.requests.first().body!!))
    }

    @Test fun `what the server refuses about a copy is said in its words - dezelfde vorm nog eens blijft een 409`() = runBlocking {
        val world = World()
        val rig = rig(world)
        world.refuse = refusal(409, "err.copy_exists", "Alex already has a copy of this task.")
        assertEquals(Invited.Failed(Online.Refused("err.copy_exists", "Alex already has a copy of this task.")), rig.repo.sharing.invite("a", "to_user" to "u2", ShareMode.COPY))
    }

    @Test fun `accepting, declining and ending a share`() = runBlocking {
        val rig = rig()
        rig.repo.sharing.accept("i1")
        rig.repo.sharing.decline("i 2")
        rig.repo.sharing.stop("s1")
        assertEquals(listOf("POST /api/shares/i1/accept", "POST /api/shares/i%202/decline", "DELETE /api/shares/s1"), rig.transport.writes())
    }

    @Test fun `an invitation that is gone says so - err share_gone`() = runBlocking {
        val world = World()
        val rig = rig(world)
        world.refuse = refusal(410, "err.share_gone", "This task no longer exists.")
        assertEquals(Online.Refused("err.share_gone", "This task no longer exists."), rig.repo.sharing.accept("i1"))
    }

    // ---------- a shared list ----------

    @Test fun `taking a task on shows at once and waits without a connection - claim in store js`() = runBlocking {
        val rig = rig()
        rig.server.put(task("a", inList))
        rig.repo.refresh()
        rig.server.offline = true
        rig.repo.sharing.claim("a", true)
        assertEquals("u1", rig.repo.task("a")!!.json.child("claimed_by")?.text("id"))
        assertEquals(Claim.Mine, ShareRules.claim(rig.repo.task("a")!!, "u1"))
        assertEquals(1, rig.state().waiting)
        rig.server.offline = false
        rig.transport.clear()
        rig.repo.refresh()
        val patch = rig.transport.requests.first { it.method == "PATCH" }
        assertEquals("PATCH /api/tasks/a", patch.line())
        assertEquals(true, obj(patch.body!!).flag("claimed"))
        // Letting go again.
        rig.repo.sharing.claim("a", false)
        assertEquals(Claim.Free, ShareRules.claim(rig.repo.task("a")!!, "u1"))
    }

    @Test fun `notify me for one task is a queued change too - watchTask`() = runBlocking {
        val rig = rig()
        rig.server.put(task("a", inList))
        rig.repo.refresh()
        rig.transport.clear()
        rig.repo.sharing.watch("a", true)
        assertTrue(ShareRules.watched(rig.repo.task("a")!!))
        assertEquals(true, obj(rig.transport.requests.first { it.method == "PATCH" }.body!!).flag("watch"))
    }

    @Test fun `inviting to a list, answering, removing, leaving and the list's notifications - listAction in store js`() = runBlocking {
        val rig = rig()
        val sharing = rig.repo.sharing
        assertEquals(Online.Ok(1), sharing.shareList("Trip", "to" to "Sanne"))
        assertEquals(obj("""{"name":"Trip","to":"Sanne"}"""), obj(rig.transport.requests.first().body!!))
        sharing.acceptList("sl9")
        sharing.declineList("sl9")
        sharing.removeMember("sl1", "u2")
        // Leaving is removing yourself.
        sharing.leaveList("sl1")
        sharing.setNotify("sl1", true)
        assertEquals(
            listOf(
                "POST /api/shared-lists", "POST /api/shared-lists/sl9/accept", "POST /api/shared-lists/sl9/decline",
                "DELETE /api/shared-lists/sl1/members/u2", "DELETE /api/shared-lists/sl1/members/u1", "PATCH /api/shared-lists/sl1/me",
            ),
            rig.transport.writes(),
        )
        assertEquals(obj("""{"notify_done":true}"""), obj(rig.transport.requests.last { it.method == "PATCH" }.body!!))
    }

    @Test fun `the owner cannot leave - the server's reason comes back`() = runBlocking {
        val world = World()
        val rig = rig(world)
        world.refuse = refusal(400, "err.shared_list_owner_leave", "The owner cannot leave the list. Delete it instead.")
        assertEquals("err.shared_list_owner_leave", (rig.repo.sharing.leaveList("sl1") as Online.Refused).key)
    }

    @Test fun `logging out removes what was kept`() = runBlocking {
        val rig = rig()
        rig.repo.sharing.refresh()
        assertTrue(rig.sharing().loaded)
        rig.repo.logout(agreed = 99)
        assertNull(rig.store.read { it.meta(Sharing.KEY) })
        assertNull(rig.store.read { it.meta(Meta.OWNER) })
        assertEquals(SharingState.NONE, rig.sharing())
    }

    // ---------- reporting and blocking (a public Tick; public/report.js, src/reports.ts, src/blocks.ts) ----------

    private fun reportRig(answer: (String) -> HttpResponse? = { null }) = Rig().also { rig ->
        val world = World()
        rig.server.intercept = { r ->
            val line = r.line()
            answer(line) ?: when (line) {
                "POST /api/reports" -> json("""{"ok":true}""", 201)
                "POST /api/blocks" -> json("""{"ok":true}""")
                else -> world.answer(line)
            }
        }
        runBlocking { rig.repo.refresh() }
        rig.transport.clear()
    }

    @Test fun `reporting a shared task sends the task, the reason, the note and the block, with the app's key`() = runBlocking {
        val rig = reportRig()
        assertEquals(Online.Ok(1), rig.repo.sharing.report(ReportTarget.task("t1"), "spam", "  keeps sending me things  ", block = true))
        val sent = rig.transport.requests.single { it.line() == "POST /api/reports" }
        assertEquals("""{"task_id":"t1","reason":"spam","note":"keeps sending me things","block":true}""", sent.body)
        assertEquals("Bearer tick_test", sent.headers["Authorization"])
        // What the server did (the sharing ended for the reporter) is fetched right after.
        assertTrue(rig.transport.lines().any { it.startsWith("GET /api/tasks") })
    }

    @Test fun `the note is cut to what the server keeps and a reason the server does not know is not sent`() = runBlocking {
        val rig = reportRig()
        rig.repo.sharing.report(ReportTarget.task("t1"), "other", "x".repeat(900), block = false)
        val body = rig.transport.requests.single { it.line() == "POST /api/reports" }.body!!
        assertTrue(body.contains("\"note\":\"" + "x".repeat(500) + "\""))
        assertTrue(body.contains("\"block\":false"))
        rig.transport.clear()
        assertEquals(Online.Refused("err.report_reason", null), rig.repo.sharing.report(ReportTarget.task("t1"), "because", "", block = true))
        assertEquals(emptyList<String>(), rig.transport.lines())
        assertEquals(listOf("spam", "inappropriate", "illegal", "other"), Sharing.REPORT_REASONS)
    }

    @Test fun `an attachment, a list and an invitation are named as the server asks`() = runBlocking {
        for ((target, field) in listOf(ReportTarget.attachment("x1") to "attachment_id", ReportTarget.list("x1") to "list_id", ReportTarget.invite("x1") to "share_id")) {
            val rig = reportRig()
            assertEquals(Online.Ok(1), rig.repo.sharing.report(target, "illegal", "", block = false))
            assertEquals("""{"$field":"x1","reason":"illegal","note":"","block":false}""", rig.transport.requests.single { it.line() == "POST /api/reports" }.body)
            assertEquals(Online.Ok(1), rig.repo.sharing.block(target))
            assertEquals("""{"$field":"x1"}""", rig.transport.requests.single { it.line() == "POST /api/blocks" }.body)
        }
    }

    @Test fun `a note is not cut in the middle of an emoji`() = runBlocking {
        val rig = reportRig()
        rig.repo.sharing.report(ReportTarget.task("t1"), "other", "x".repeat(499) + "\uD83C\uDFE0", block = false)
        assertTrue(rig.transport.requests.single { it.line() == "POST /api/reports" }.body!!.contains("\"note\":\"" + "x".repeat(499) + "\""))
    }

    /** `reportableAttachment` in public/report.js. */
    @Test fun `someone else's attachment can be reported in a task that is really shared`() {
        fun task(more: String) = Task.fromJson(TickJson.parseToJsonElement("""{"id":"t1","title":"Tent","list":"Camping"$more}""") as JsonObject)!!
        fun share(mine: Boolean, status: String) = ""","share":{"owner":{"id":"${if (mine) "u1" else "u2"}","name":"Sam"},"mine":$mine,"members":[{"share_id":"s1","user_id":"u3","name":"Sanne","status":"$status"}]}"""
        fun can(more: String, by: String? = "u2", lists: List<String> = emptyList()) = ReportRules.attachment(task(more), by, "u1", lists)
        assertTrue("a task of someone else", can(share(false, "accepted")))
        assertTrue("your own, that someone joined", can(share(true, "accepted")))
        assertFalse("your own, nobody joined yet", can(share(true, "pending")))
        assertFalse("not shared", can(""))
        assertFalse("your own file", can(share(false, "accepted"), by = "u1"))
        assertFalse("nobody knows whose", can(share(false, "accepted"), by = null))
        assertTrue("in a shared list", can(""","shared_list":"sl1"""", lists = listOf("Camping")))
        assertFalse("a list this phone does not have", can(""","shared_list":"sl1""""))
        assertFalse("a subtask whose task is not here", ReportRules.attachment(null, "u2", "u1", emptyList()))
    }

    @Test fun `blocking only sends the task and nothing else`() = runBlocking {
        val rig = reportRig()
        assertEquals(Online.Ok(1), rig.repo.sharing.block(ReportTarget.task("t1")))
        assertEquals("""{"task_id":"t1"}""", rig.transport.requests.single { it.line() == "POST /api/blocks" }.body)
    }

    @Test fun `a Tick that is not public, your own task and no connection are said as they are`() = runBlocking {
        val closed = reportRig { line -> if (line == "POST /api/reports" || line == "POST /api/blocks") refusal(404, "err.not_found", "Not found") else null }
        assertEquals(Online.Refused("err.not_found", "Not found"), closed.repo.sharing.report(ReportTarget.task("t1"), "spam", "", true))
        assertEquals(Online.Refused("err.not_found", "Not found"), closed.repo.sharing.block(ReportTarget.task("t1")))
        val own = reportRig { line -> if (line == "POST /api/reports") refusal(400, "err.report_own", "You cannot report your own task") else null }
        assertEquals(Online.Refused("err.report_own", "You cannot report your own task"), own.repo.sharing.report(ReportTarget.task("t1"), "spam", "", true))
        val off = reportRig()
        off.server.offline = true
        assertEquals(Online.Offline, off.repo.sharing.report(ReportTarget.task("t1"), "spam", "", true))
        assertEquals(Online.Offline, off.repo.sharing.block(ReportTarget.task("t1")))
    }

    /** Ordinary rounds fetch the settings once an hour (SyncEngineTest), so the phone can think for so long that the Tick is closed. */
    @Test fun `a Tick that was opened a moment ago - the first refusal of a name corrects the phone, once`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        var open = true
        rig.server.intercept = { r ->
            when {
                r.line() == "GET /config.js" -> json("""export default {"timeZone":"Europe/Amsterdam","userId":"u1","userName":"Sam","openSignup":$open};""")
                r.method == "POST" && ("/api/shares" in r.url || "/api/shared-lists" in r.url) -> refusal(400, "err.share_email_needed")
                else -> null
            }
        }
        suspend fun known() = TickJson.parseToJsonElement(rig.store.read { it.meta(Meta.WEB_CONFIG) }!!).let { (it as JsonObject).flag("openSignup") == true }
        rig.engine.sync(Parts.ALL)
        assertFalse("an ordinary round leaves the settings of this hour", known())
        rig.transport.clear()
        assertTrue(rig.repo.sharing.invite("a", "to" to "Alex") is Invited.Failed)
        assertTrue("the refusal says so", known())
        assertEquals("POST /api/shares", rig.transport.lines().first())
        // With the settings the app asks for the map without a login, as long as the Tick has none (OpenMap); all at once, in any order.
        assertEquals(listOf("GET /api/config", "GET /api/hello", "GET /config.js"), rig.transport.lines().drop(1).sorted())
        rig.transport.clear()
        rig.repo.sharing.invite("a", "to" to "Alex")
        assertEquals("known by now: nothing extra", listOf("POST /api/shares"), rig.transport.lines())
        open = false
        rig.repo.refresh()
        assertFalse("pull to refresh always fetches them", known())
        rig.repo.sharing.shareList("Home", "to" to "Alex")
        open = true
        rig.repo.sharing.shareList("Home", "to" to "Alex")
        assertTrue("a list too", known())
    }
}
