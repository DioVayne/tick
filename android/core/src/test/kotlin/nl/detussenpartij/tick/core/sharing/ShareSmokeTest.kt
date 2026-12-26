package nl.detussenpartij.tick.core.sharing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.testing.JvmTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Sharing against a real Tick server with two accounts, each on a "phone" of its own (the real transport, login, sync
 * and outbox; only the database is the one in memory, as in `ServerSmokeTest`). It shares a task from the first
 * account to the second and sees it arrive, and walks through every request the app makes for sharing with the key
 * of the app: a route that refused that key (403) would fail here. Skipped unless the environment says where the
 * server is and who the two are:
 *
 * - `TICK_SMOKE_BASE`: the address of a **local** `wrangler dev` (never a live Tick)
 * - `TICK_SMOKE_EMAIL`, `TICK_SMOKE_PASSWORD`: the first account
 * - `TICK_SMOKE_EMAIL2`, `TICK_SMOKE_PASSWORD2`: a second account on the same server
 *
 * How to start such a server with two accounts: "Sharing" under "Native app" in ARCHITECTURE.md. The test logs in
 * twice; the server allows five logins a minute.
 */
class ShareSmokeTest {
    private val base = System.getenv("TICK_SMOKE_BASE").orEmpty()
    private val email = System.getenv("TICK_SMOKE_EMAIL").orEmpty()
    private val password = System.getenv("TICK_SMOKE_PASSWORD").orEmpty()
    private val email2 = System.getenv("TICK_SMOKE_EMAIL2").orEmpty()
    private val password2 = System.getenv("TICK_SMOKE_PASSWORD2").orEmpty()

    /** One phone: its own account, its own copy of the tasks, its own outbox. */
    private class Phone(device: String) {
        private val api = Api(JvmTransport())
        private val accounts = MemoryAccountStore()
        private val sessions = Sessions(accounts)
        private val store = MemoryStore()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val engine = SyncEngine(api, sessions, store)
        val repo = TickRepository(sessions, store, engine, Login(api, Login.deviceName(device)), scope)
        val sharing get() = repo.sharing

        // As the app wires it (TickCore): what sharing keeps is fetched again after a round of the sync.
        init { engine.onRound = { repo.sharing.afterRound(it) } }

        suspend fun login(origin: String, email: String, password: String): Account {
            val login = repo.loginWithPassword(origin, email, password)
            assertTrue("login of $email failed: $login", login is LoginResult.Ok)
            return (login as LoginResult.Ok).account
        }

        /** Everything sent and fetched; nothing may wait or be set aside. */
        suspend fun settled() {
            assertEquals(SyncResult.Ok, repo.refresh())
            val state = repo.syncState.first { !it.syncing }
            assertEquals("changes still waiting", 0, state.waiting)
            assertEquals("changes set aside: ${state.aside}", 0, state.aside.size)
            assertNull(state.errorKey)
        }

        suspend fun kept(): SharingState = repo.sharing.state.first()
        suspend fun open(id: String): Task? = repo.openTasks.first().firstOrNull { it.id == id }
        suspend fun list(name: String) = repo.lists.first().firstOrNull { it.name == name }
        fun close() = scope.cancel()
    }

    /** The server said yes: not refused (a 403 for the app's key would be a refusal), not offline. */
    private fun ok(what: String, res: Online) = assertTrue("$what: $res", res is Online.Ok)

    /** The server took the invitation, as [change] says: sent, the other form, or a copy made of a shared task. */
    private fun sent(what: String, res: Invited, change: Invited.Change = Invited.Change.SENT) = assertEquals(what, Invited.Done(change), res)

    @Test fun `a task shared from one account arrives at the other, and every request for sharing is allowed with the app's key`() = runBlocking {
        assumeTrue("set TICK_SMOKE_BASE, _EMAIL, _PASSWORD, _EMAIL2 and _PASSWORD2 to run this against a local server", base.isNotEmpty() && email2.isNotEmpty())
        val sam = Phone("Smoke one")
        val alex = Phone("Smoke two")
        try {
            val origin = (sam.repo.checkAddress(base) as AddressCheck.Ok).base
            val a = sam.login(origin, email, password)
            val b = alex.login(origin, email2, password2)
            sam.settled()
            alex.settled()

            // --- who there is to share with (GET /api/shares/people), and that the app knows sharing is possible ---
            ok("people", sam.sharing.refresh())
            val other = sam.kept().people.firstOrNull { it.id == b.userId }
            assertNotNull("the second account is among the people of the first: ${sam.kept().people}", other)
            ok("people of the second", alex.sharing.refresh())
            val first = alex.kept().people.first { it.id == a.userId }
            assertTrue("sharing is offered", sam.repo.serverConfig.first().flag(Sharing.FLAG))

            // --- a task goes from the first to the second (POST /api/shares, to_user) ---
            val stamp = System.currentTimeMillis()
            val title = "Smoke share $stamp"
            val id = sam.repo.addTask(title)!!
            sam.settled()
            sent("invite", sam.sharing.invite(id, ShareRules.who(other, "")!!))
            val waiting = TaskShare.of(sam.open(id)!!)!!
            assertTrue("the first account's own task", waiting.mine)
            assertEquals(listOf(b.userId to false), waiting.members.map { it.userId to it.accepted })
            assertEquals(ShareMark.Waiting(other!!.name), ShareRules.mark(waiting))

            // --- it arrives at the second as an invitation (GET /api/shares/incoming), not yet as a task ---
            ok("incoming", alex.sharing.refresh())
            val invite = alex.kept().invites.single { it.title == title }
            assertEquals(first.name, invite.from)
            assertFalse(invite.copy)
            assertNull("not among the tasks before the answer", alex.open(id))

            // --- accept (POST /api/shares/:id/accept): the task is there, with whose it is ---
            ok("accept", alex.sharing.accept(invite.id))
            val arrived = alex.open(id)
            assertNotNull("the shared task arrived at the second account", arrived)
            assertEquals(title, arrived!!.title)
            val theirs = TaskShare.of(arrived)!!
            assertFalse(theirs.mine)
            assertEquals(a.userId, theirs.owner.id)
            assertEquals(ShareMark.With(first.name), ShareRules.mark(theirs))
            assertTrue(alex.kept().invites.none { it.id == invite.id })
            sam.settled()
            assertEquals("the first sees who joined", ShareMark.With(other.name), ShareRules.mark(TaskShare.of(sam.open(id)!!)!!))

            // --- ticking counts for everyone ---
            alex.repo.setDone(id)
            alex.settled()
            sam.settled()
            assertNull(sam.open(id))
            assertTrue("done at the first too", sam.repo.recentlyDone.first().any { it.id == id })
            sam.repo.undoDone(id)
            sam.settled()
            alex.settled()
            assertNotNull("open again at both", alex.open(id))

            // --- the second leaves (DELETE /api/shares/:id with their own share) ---
            val mine = TaskShare.of(alex.open(id)!!)!!.members.first { it.userId == b.userId }
            ok("leave", alex.sharing.stop(mine.shareId))
            assertNull("gone at the second", alex.open(id))
            sam.settled()
            assertNull("nobody on it any more", TaskShare.of(sam.open(id)!!)?.members?.takeIf { it.isNotEmpty() })

            // --- by what was typed (to), declined (POST …/decline), then again and withdrawn by the owner ---
            sent("invite by address", sam.sharing.invite(id, ShareRules.who(null, email2)!!))
            ok("incoming again", alex.sharing.refresh())
            ok("decline", alex.sharing.decline(alex.kept().invites.single { it.title == title }.id))
            sent("invite once more", sam.sharing.invite(id, ShareRules.who(other, "")!!))
            ok("withdraw", sam.sharing.stop(TaskShare.of(sam.open(id)!!)!!.members.single().shareId))
            ok("nothing waits", alex.sharing.refresh())
            assertTrue(alex.kept().invites.none { it.title == title })

            // --- a copy of their own (POST /api/shares with mode copy): the second gets a task of their own ---
            val copyTitle = "Smoke copy $stamp"
            val original = sam.repo.addTask(copyTitle)!!
            sam.repo.addTask("Smoke copy step $stamp", parentId = original)
            sam.settled()
            sent("offer a copy", sam.sharing.invite(original, ShareRules.who(other, "")!!, ShareMode.COPY))
            val offered = Copies.of(sam.open(original)!!)
            assertEquals("the first sees who the copy waits for", listOf(other.name), offered?.pending)
            assertEquals(CopyMark.Waiting(other.name), CopyRules.mark(offered!!))
            assertNull("a copy that waits is not a share on the task", TaskShare.of(sam.open(original)!!)?.members?.takeIf { it.isNotEmpty() })
            ok("the copy arrives as an invitation", alex.sharing.refresh())
            val copyInvite = alex.kept().invites.single { it.title == copyTitle }
            assertTrue("said to be a copy", copyInvite.copy)
            // The invitation that waits can still become the shared task, and a copy again (the other form).
            sent("change to shared", sam.sharing.invite(original, ShareRules.who(other, "")!!, ShareMode.SHARED), Invited.Change.MODE)
            sent("and back to a copy", sam.sharing.invite(original, ShareRules.who(other, "")!!, ShareMode.COPY), Invited.Change.MODE)
            ok("the invitation again", alex.sharing.refresh())
            ok("take the copy", alex.sharing.accept(alex.kept().invites.single { it.title == copyTitle }.id))
            alex.settled()
            assertNull("the original itself did not go to the second", alex.open(original))
            val copy = alex.repo.openTasks.first().single { it.title == copyTitle }
            assertEquals("the copy names who sent it", first.name, Copies.of(copy)?.from)
            assertEquals(CopyHeading.From(first.name), CopyRules.heading(Copies.of(copy)!!, TaskShare.of(copy)))
            sam.settled()
            val taken = Copies.of(sam.open(original)!!)!!
            assertEquals("the first sees who took a copy", listOf(other.name), taken.members.map { it.name })
            assertEquals(CopyMark.With(other.name), CopyRules.mark(taken))
            assertEquals(CopyHeading.SentTo(other.name), CopyRules.heading(taken, null))
            assertEquals("the subtask went along, nothing of it done", 0.0, taken.members.single().progress!!, 0.0001)
            // The second ticks the copy: the first sees that, and their own stays open.
            alex.repo.setDone(copy.id)
            alex.settled()
            sam.settled()
            assertNotNull("the first's own task is still open", sam.open(original))
            assertTrue("done at the other", Copies.of(sam.open(original)!!)!!.members.single().done)
            // Who took a copy is not offered one again.
            val again = sam.sharing.invite(original, ShareRules.who(other, "")!!, ShareMode.COPY)
            assertTrue("a second copy is refused: $again", again is Invited.Failed && (again.why as? Online.Refused)?.key == "err.copy_exists")

            // --- someone who joined a shared task gets a copy instead, after a yes (428, then convert) ---
            val turnTitle = "Smoke turn $stamp"
            val turn = sam.repo.addTask(turnTitle)!!
            sam.settled()
            sent("share it first", sam.sharing.invite(turn, ShareRules.who(other, "")!!))
            ok("the invitation", alex.sharing.refresh())
            ok("join", alex.sharing.accept(alex.kept().invites.single { it.title == turnTitle }.id))
            sam.settled()
            assertEquals(CurrentShare(ShareMode.SHARED, accepted = true), CopyRules.current(sam.open(turn)!!, other.id, other.name))
            assertEquals("the server asks first", Invited.Confirm, sam.sharing.invite(turn, ShareRules.who(other, "")!!, ShareMode.COPY))
            sent("with the yes", sam.sharing.invite(turn, ShareRules.who(other, "")!!, ShareMode.COPY, convert = true), Invited.Change.COPY)
            assertNull("nobody on the task itself any more", TaskShare.of(sam.open(turn)!!)?.members?.takeIf { it.isNotEmpty() })
            assertEquals(listOf(other.name), Copies.of(sam.open(turn)!!)!!.members.map { it.name })
            alex.settled()
            assertNull("the shared task is gone at the second", alex.open(turn))
            assertEquals("and a copy of their own is there", first.name, Copies.of(alex.repo.openTasks.first().single { it.title == turnTitle })?.from)

            // --- a shared list (POST /api/shared-lists), its invitation and its answer ---
            val name = "Smoke list $stamp"
            val item = sam.repo.addTask("Smoke item $stamp", list = name)!!
            sam.settled()
            ok("share the list", sam.sharing.shareList(name, ShareRules.who(other, "")!!))
            val shared = ListShare.of(sam.list(name)!!)!!
            assertTrue(shared.mine)
            assertEquals(listOf(b.userId to false), shared.members.map { it.userId to it.accepted })
            ok("list invitations", alex.sharing.refresh())
            val listInvite = alex.kept().listInvites.single { it.name == name }
            assertEquals(first.name, listInvite.from)
            assertEquals(1, listInvite.open)
            ok("accept the list", alex.sharing.acceptList(listInvite.id))
            assertFalse("someone else's list", ListShare.of(alex.list(name)!!)!!.mine)
            assertTrue("its task is the second's too", ShareRules.inSharedList(alex.open(item)!!))

            // --- take it on (PATCH claimed, through the outbox): the first sees whose it is and cannot tick it ---
            alex.sharing.claim(item, true)
            alex.settled()
            assertEquals(Claim.Mine, ShareRules.claim(alex.open(item)!!, b.userId))
            sam.settled()
            assertEquals(Claim.Other(other.name), ShareRules.claim(sam.open(item)!!, a.userId))
            sam.repo.setDone(item)
            sam.settled()
            assertNotNull("on someone else's name: not ticked", sam.open(item))
            sam.sharing.watch(item, true)
            sam.settled()
            assertTrue(ShareRules.watched(sam.open(item)!!))

            // --- ticked by the second: under the list of the first, with who did it ---
            alex.repo.setDone(item)
            alex.settled()
            ok("ticked off", sam.sharing.refresh())
            sam.settled()
            val done = ShareRules.doneInList(name, sam.kept().sharedDone, sam.repo.recentlyDone.first(), emptySet()).single { it.id == item }
            assertEquals(other.name, ShareRules.doneBy(done).first)
            assertNotNull(ShareRules.doneBy(done).second)

            // --- notify when ticked off (PATCH /api/shared-lists/:id/me) and Clear (POST /api/lists/clear-done) ---
            ok("notify", sam.sharing.setNotify(shared.id, true))
            assertTrue(ListShare.of(sam.list(name)!!)!!.notifyDone)
            ok("clear", sam.repo.clearDone(name, listOf(item)))
            assertTrue(sam.kept().sharedDone.none { it.id == item })

            // --- the second leaves the list; invited again, declined; invited again, withdrawn by the owner ---
            ok("leave the list", alex.sharing.leaveList(shared.id))
            assertNull("the list is gone at the second", alex.list(name)?.let { ListShare.of(it) })
            ok("share the list again", sam.sharing.shareList(name, ShareRules.who(null, email2)!!))
            ok("list invitations again", alex.sharing.refresh())
            ok("decline the list", alex.sharing.declineList(alex.kept().listInvites.single { it.name == name }.id))
            ok("share the list once more", sam.sharing.shareList(name, ShareRules.who(other, "")!!))
            ok("remove the member", sam.sharing.removeMember(shared.id, b.userId))
            ok("nothing waits for the second", alex.sharing.refresh())
            assertTrue(alex.kept().listInvites.none { it.name == name })
        } finally {
            sam.close()
            alex.close()
        }
    }
}
