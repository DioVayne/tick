package nl.detussenpartij.tick.core.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the screen of one task is opened with. */
class TaskArgTest {
    @Test fun `the id of the task, and whether its reminder picker opens`() {
        assertEquals("t1", TaskArg("t1").arg)
        assertEquals(TaskArg("t1"), TaskArg.parse("t1"))
        val picking = TaskArg("00000000-0000-4000-8000-000000000001", pickWhen = true)
        assertEquals(picking, TaskArg.parse(picking.arg))
        assertEquals(TaskArg("an id with spaces"), TaskArg.parse(TaskArg("an id with spaces").arg))
    }

    @Test fun `nothing to open without an id`() {
        assertNull(TaskArg.parse(null))
        assertNull(TaskArg.parse(""))
        assertNull(TaskArg.parse(TaskArg("", pickWhen = true).arg))
    }
}
