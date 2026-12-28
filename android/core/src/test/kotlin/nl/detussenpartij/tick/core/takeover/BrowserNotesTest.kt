package nl.detussenpartij.tick.core.takeover

import kotlinx.coroutines.runBlocking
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

    private fun ours(tag: String? = this.tag, since: Long = now - 60 * minute, sync: () -> Unit = {}) = runBlocking {
        BrowserNotes(ledger, { id -> if (id == a) time?.let { ReminderTask(id = a, remindAt = Instant.ofEpochMilli(it)) } else null }, { synced++; sync(); true }, { rang += synced }, { pushes }, { since }, { now }).ours(tag)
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
        for (other in listOf("p#https://tick.example.com/#1share-5", "p#https://tick.example.com/#1overdue-$a", "p#https://tick.example.com/#05", null)) {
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
