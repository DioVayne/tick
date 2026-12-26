package nl.detussenpartij.tick.core.sync

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The repeat rules of `:logic` behind the data layer: a ticked repeating task moves on at once, on the phone. */
class LogicRepeatEngineTest {
    private val amsterdam = ZoneId.of("Europe/Amsterdam")
    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test fun `the next time of a rhythm, written as the server writes it`() {
        // Monday 7 January 2030, 09:00 in Amsterdam, every week.
        assertEquals("2030-01-14T08:00:00.000Z", LogicRepeatEngine.next("FREQ=WEEKLY", "2030-01-07T08:00:00.000Z", ms("2030-01-07T08:00:00Z"), amsterdam))
        // Daily keeps the time on the clock across the change to summer time (31 March 2030).
        assertEquals("2030-03-31T07:00:00.000Z", LogicRepeatEngine.next("FREQ=DAILY", "2030-03-29T08:00:00.000Z", ms("2030-03-30T08:00:00Z"), amsterdam))
    }

    @Test fun `no next time when the rhythm has ended, or when the rule or the start cannot be read`() {
        assertNull(LogicRepeatEngine.next("FREQ=DAILY;UNTIL=20300108T000000Z", "2030-01-07T08:00:00.000Z", ms("2030-01-09T08:00:00Z"), amsterdam))
        assertNull(LogicRepeatEngine.next("EVERY NOW AND THEN", "2030-01-07T08:00:00.000Z", ms("2030-01-07T08:00:00Z"), amsterdam))
        assertNull(LogicRepeatEngine.next("FREQ=DAILY", "not a time", ms("2030-01-07T08:00:00Z"), amsterdam))
    }

    @Test fun `the app's data layer uses these rules unless it is told otherwise`() {
        assertSame(LogicRepeatEngine, TickCore.Setup().repeatEngine)
    }

    @Test fun `ticking a repeating task moves it to its next time at once, and Undo puts it back`() = runBlocking {
        val rig = Rig(repeat = LogicRepeatEngine)
        val every = buildJsonObject {
            put("rule", "FREQ=DAILY")
            put("start", "2030-01-07T09:00:00.000Z")
            put("at", "2030-01-07T09:00:00.000Z")
        }
        rig.store.write { it.putTask(task("r", "remind_at" to str("2030-01-07T09:00:00.000Z"), "repeat" to every).asTask()) }
        rig.server.offline = true

        rig.repo.setDone("r")
        val moved = rig.repo.task("r")!!
        assertFalse("it stays open", moved.done)
        assertEquals(Instant.parse("2030-01-08T09:00:00Z"), moved.remindAt)
        assertEquals("2030-01-08T09:00:00.000Z", moved.repeat?.at)
        assertTrue(rig.open().any { it.id == "r" })

        rig.repo.undoDone("r")
        assertEquals(Instant.parse("2030-01-07T09:00:00Z"), rig.repo.task("r")!!.remindAt)
    }
}
