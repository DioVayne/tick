package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Test

/** Whether an account ever had a task (`checkFirstUse` and `addTask` in public/store.js). */
class FirstUseTest {
    private suspend fun Rig.use() = repo.firstUse.first()

    @Test fun `a new account is a beginner until its first task, and gets the tip until a task is opened`() = runBlocking {
        val rig = Rig()
        rig.repo.load()
        assertEquals("nothing is known before the server answered", FirstUse.UNKNOWN, rig.use())
        rig.repo.refresh()
        assertEquals(FirstUse.BEGINNER, rig.use())
        rig.repo.taskOpened()
        assertEquals(FirstUse.BEGINNER, rig.use())
        val id = rig.repo.addTask("Buy milk")!!
        assertEquals(FirstUse.TIP, rig.use())
        rig.repo.refresh()
        assertEquals("a round does not take the tip away", FirstUse.TIP, rig.use())
        rig.repo.taskOpened()
        assertEquals(FirstUse.KNOWN, rig.use())
        rig.repo.addTask("Eggs")
        assertEquals("the tip comes once", FirstUse.KNOWN, rig.use())
        rig.server.tasks.clear()
        rig.repo.refresh()
        assertEquals("$id is gone too: the list was emptied", FirstUse.KNOWN, rig.use())
    }

    @Test fun `somebody with a task, open or only done, is no beginner`() = runBlocking {
        for (known in listOf(task("a"), task("a", "done" to bool(true), "done_at" to str("2030-01-06T09:00:00.000Z")))) {
            val rig = Rig()
            rig.server.put(known)
            rig.repo.refresh()
            assertEquals(FirstUse.KNOWN, rig.use())
            rig.repo.addTask("Another")
            assertEquals(FirstUse.KNOWN, rig.use())
        }
    }

    @Test fun `a first task made elsewhere ends the beginning without a tip`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        rig.server.put(task("a"))
        rig.repo.refresh()
        assertEquals(FirstUse.KNOWN, rig.use())
    }

    @Test fun `without the done tasks, or without a connection, nothing is claimed`() = runBlocking {
        val rig = Rig()
        rig.server.intercept = { if ("done=1" in it.line()) refusal(500, "err.internal") else null }
        rig.repo.refresh()
        assertEquals(FirstUse.UNKNOWN, rig.use())
        val offline = Rig().also { it.server.offline = true }
        offline.repo.refresh()
        assertEquals(FirstUse.UNKNOWN, offline.use())
        offline.repo.addTask("Buy milk")
        assertEquals(FirstUse.KNOWN, offline.use())
    }

    @Test fun `it goes with the data of the account`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        rig.repo.refresh()
        rig.repo.logout(agreed = 99)
        assertEquals(FirstUse.UNKNOWN, rig.use())
    }
}
