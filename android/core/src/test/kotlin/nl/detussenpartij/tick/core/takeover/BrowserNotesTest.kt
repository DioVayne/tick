package nl.detussenpartij.tick.core.takeover

import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.notify.ReminderLedger
import nl.detussenpartij.tick.core.testing.uuid
import nl.detussenpartij.tick.logic.ReminderPlan
import nl.detussenpartij.tick.logic.ReminderTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** Which notifications of the browser the app says itself after the switch-over: nobody gets a reminder twice, and none is lost. */
class BrowserNotesTest {
    private val now = 1_900_000_000_000L
    private val minute = 60_000L
    private val a = uuid(1)
    private val tag = "p#https://tick.example.com/#1$a"

    private class Ledger(var shown: Map<String, Long> = emptyMap(), override var enabled: Boolean = true, override var quietAt: Long = 0) : ReminderLedger {
        override fun all() = shown
        override fun add(key: String, at: Long) = Unit
        override fun replace(entries: Map<String, Long>) = Unit
    }

    private val ledger = Ledger()
    private var time: Long? = null
    private var pushes = false
    private var synced = 0
    private val rang = ArrayList<Int>()
    private fun key(at: Long) = ReminderPlan.key(a, Instant.ofEpochMilli(at)) to at

    private val sam = Account("https://tick.example.com", "tick_sam", "u1")
    private val alex = Account("https://tick.example.com", "tick_alex", "u2")
    private val accounts = MemoryAccountStore(sam, browser = "https://tick.example.com|u1")
    private var sessions = Sessions(accounts)

    private fun notes(since: Long = now - 60 * minute, sync: () -> Unit = {}) = BrowserNotes(
        ledger, { id -> if (id == a) time?.let { ReminderTask(id = a, remindAt = Instant.ofEpochMilli(it)) } else null }, { synced++; sync(); true }, { rang += synced },
        { pushes }, { since }, { sessions.current() }, accounts::browserOwner, { _, show -> show() }, {}, { now },
    )

    private fun shown(tag: String? = this.tag, since: Long = now - 60 * minute, sync: () -> Unit = {}): Boolean {
        var shown = false
        runBlocking { notes(since, sync).handOver(tag) { true.also { shown = it } } }
        return shown
    }

    private fun ours(tag: String? = this.tag, since: Long = now - 60 * minute, sync: () -> Unit = {}) = !shown(tag, since, sync)

    private val share = "p#https://tick.example.com/#1share-5"

    private fun loggedIn(account: Account?, browser: String? = "https://tick.example.com|u1") {
        if (account == null) accounts.clearLogin() else accounts.save(account)
        accounts.browser = browser
        sessions = Sessions(accounts)
    }

    @Test fun `nobody logged in - nothing is shown, and nothing asked`() {
        loggedIn(null)
        for (one in listOf(tag, share, null)) assertEquals(one, false, shown(one))
        assertEquals("no round for nobody", 0, synced)
    }

    @Test fun `only for the account the old app had, and only as long as that login lasts`() {
        assertEquals(true, shown(share))
        loggedIn(alex)
        assertEquals("Alex on the same Tick", false, shown(share))
        assertEquals(false, shown())
        loggedIn(sam, browser = null)
        assertEquals("logged out in between", false, shown(share))
        loggedIn(sam.copy(userId = ""), browser = "https://tick.example.com|")
        assertEquals("a login that never said whose it is, and never ended", true, shown(share))
        loggedIn(sam, browser = "https://tick.example.com|")
        assertEquals(false, shown(share))
    }

    @Test fun `only from the Tick of the login, and not from one that looks like it`() {
        for (other in listOf(
            "p#https://tick.example.com.evil.org/#1share-5", "p#https://tick.example.com:8443/#1share-5", "p#http://tick.example.com/#1share-5", "p#https://example.com/#1share-5",
            "p#https://sam@tick.example.com/#1share-5", "p#https://example.com/#1p#https://tick.example.com/#1share-5", "p#https://example.com/?https://tick.example.com/#1$a",
        )) assertEquals(other, false, shown(other))
        loggedIn(sam.copy(base = "https://tick.example.com:8443"), "https://tick.example.com:8443|u1")
        assertEquals(false, shown(share))
        assertEquals(true, shown("p#https://tick.example.com:8443/#1share-5"))
    }

    @Test fun `a notification without a name, or in a form that is not known, is not shown`() {
        for (p in listOf(true, false)) for (odd in listOf(null, "", a, "share-5", "n#https://tick.example.com/#1share-5", "p#", "p##1", "p#tick.example.com#1share-5")) {
            pushes = p
            assertEquals("$odd", false, shown(odd))
        }
    }

    @Test fun `somebody who logs out while the app is still asking does not get it shown`() {
        assertEquals(false, shown(share, sync = { sessions.end(mayReturn = false) }))
        loggedIn(sam)
        assertEquals("ended by the server", false, shown(share, sync = { sessions.end(mayReturn = true) }))
        loggedIn(sam)
        assertEquals("and somebody else came", false, shown(share, sync = {
            sessions.end(mayReturn = false)
            sessions.forget()
            sessions.begin(alex)
        }))
        loggedIn(sam)
        assertEquals("the same person, with a new key", true, shown(share, sync = { sessions.renew(sessions.current()!!, sam.copy(token = "tick_new")) }))
    }

    @Test fun `it is shown under the login - an end waits for it, and takes it away after that`() {
        val mark = sessions.current()!!
        var held: Boolean? = null
        runBlocking {
            notes().handOver(share) {
                kotlin.concurrent.thread { sessions.end(mayReturn = false) }.join(300)
                held = mark.live
                true
            }
        }
        assertEquals(true, held)
    }

    @Test fun `a reminder the app rang or is about to ring is its own`() {
        time = now
        assertEquals("due now, the alarm may be a moment late", true, ours())
        time = null
        ledger.shown = mapOf(key(now - 40 * minute))
        assertEquals("rang while the phone was out of reach of the push", true, ours())
        assertEquals("it asks the server first, then rings what is due, and only then decides", listOf(1, 2), rang)
    }

    @Test fun `a reminder of before the takeover was the server's, and is shown`() {
        ledger.shown = mapOf(key(now - 2 * minute))
        assertEquals(false, ours(since = now - minute))
    }

    @Test fun `a task moved elsewhere a moment ago is known after the fetch`() {
        time = now - 20 * minute
        ledger.shown = mapOf(key(now - 20 * minute))
        assertEquals(true, ours(sync = { time = now }))
        time = null
        ledger.shown = emptyMap()
        assertEquals("a task this phone does not know: the browser's is all there is", false, ours())
    }

    @Test fun `with reminders switched off in the app, or none at this time, the browser's is shown`() {
        time = now
        ledger.enabled = false
        assertEquals(false, ours())
        ledger.enabled = true
        time = now + 24 * 60 * minute
        assertEquals(false, ours())
    }

    @Test fun `everything else is shown until the phone has an address of its own for pushes`() {
        time = now
        for (other in listOf("p#https://tick.example.com/#1share-5", "p#https://tick.example.com/#1overdue-$a", "p#https://tick.example.com/#05")) {
            pushes = false
            assertEquals(other, false, ours(other))
            pushes = true
            assertEquals(other, true, ours(other))
        }
    }

    @Test fun `only the plain id of a task is the tag of a reminder`() {
        assertEquals(a, BrowserNotes.taskOf(tag))
        assertEquals(a, BrowserNotes.taskOf(a))
        assertNull(BrowserNotes.taskOf("p#https://tick.example.com/#1overdue-$a"))
        assertNull(BrowserNotes.taskOf("p#https://tick.example.com/#1$a-x"))
        assertNull(BrowserNotes.taskOf(""))
    }
}
