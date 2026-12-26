package nl.detussenpartij.tick.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackStackTest {
    private val today = Screen.Destination("today")
    private val tasks = Screen.Destination("tasks")
    private fun task(id: String) = Screen.Destination("task", id)

    @Test fun `opens on top and goes back, down to the start screen`() {
        val stack = BackStack(today)
        assertEquals(today, stack.current)
        assertFalse(stack.canGoBack)
        assertFalse("back on the start screen is for the system: it leaves the app", stack.pop())

        stack.push(task("a"))
        stack.push(task("b"))
        assertEquals(task("b"), stack.current)
        assertTrue(stack.canGoBack)

        assertTrue(stack.pop())
        assertEquals(task("a"), stack.current)
        assertTrue(stack.pop())
        assertEquals(today, stack.current)
        assertFalse(stack.pop())
        assertEquals(listOf(today), stack.screens)
    }

    @Test fun `opening the screen that is on top does not stack it twice`() {
        val stack = BackStack(today)
        stack.push(task("a"))
        stack.push(task("a"))
        assertEquals(listOf(today, task("a")), stack.screens)
    }

    @Test fun `the bottom bar switches the start screen and closes what was open`() {
        val stack = BackStack(today)
        stack.push(task("a"))
        stack.switchTo(tasks)
        assertEquals(listOf(tasks), stack.screens)
        assertFalse(stack.canGoBack)
        stack.switchTo(tasks)
        assertEquals(listOf(tasks), stack.screens)
    }

    @Test fun `a screen closes itself wherever it is, and nothing when it is gone`() {
        val stack = BackStack(listOf(tasks, task("a"), task("b")))
        assertTrue(stack.close("task", "a"))
        assertEquals(listOf(tasks, task("b")), stack.screens)
        assertFalse("gone already", stack.close("task", "a"))
        assertEquals(listOf(tasks, task("b")), stack.screens)
        assertTrue(stack.close("task", "b"))
        assertFalse("the last screen stays", stack.close("tasks", null))
        assertEquals(listOf(tasks), stack.screens)
        // Opened twice: the last one, and what then stands twice in a row stands there once.
        val twice = BackStack(listOf(tasks, task("a"), today, task("a")))
        assertTrue(twice.close("today", null))
        assertEquals(listOf(tasks, task("a")), twice.screens)
    }

    @Test fun `going back to a screen closes everything on top of it`() {
        val stack = BackStack(today)
        stack.push(tasks)
        stack.push(task("a"))
        stack.push(task("b"))
        assertTrue(stack.popTo(tasks))
        assertEquals(listOf(today, tasks), stack.screens)
        assertTrue("already on top: nothing to close", stack.popTo(tasks))
        assertFalse("not in the stack: nothing happens", stack.popTo(task("zzz")))
        assertEquals(listOf(today, tasks), stack.screens)
    }

    @Test fun `features navigate by id through the Navigator`() {
        val stack = BackStack(today)
        stack.open("task", "a")
        assertEquals(task("a"), stack.current)
        stack.open("help")
        assertEquals(Screen.Destination("help", null), stack.current)
        assertTrue(stack.back())
        assertTrue(stack.back())
        assertFalse(stack.back())
    }

    @Test fun `the stack survives being saved and restored`() {
        val stack = BackStack(today)
        stack.push(task("a"))
        val saved = BackStack.encode(stack)
        assertEquals("""[{"type":"destination","id":"today"},{"type":"destination","id":"task","arg":"a"}]""", saved)
        assertEquals(stack.screens, BackStack.decode(saved)?.screens)
    }

    @Test fun `a saved stack that cannot be read is dropped, not a crash`() {
        assertNull(BackStack.decode("""[{"type":"gone-in-this-version","id":"x"}]"""))
        assertNull(BackStack.decode("[]"))
        assertNull(BackStack.decode("not json"))
    }

    /** A list that got another name or is gone (`Navigator.replace`): no way back to a screen about the old name. */
    @Test fun `a screen whose list was renamed follows, and one whose list is gone closes`() {
        fun list(name: String) = Screen.Destination("tasks", "list:$name")
        val stack = BackStack(listOf(today, list("Home"), task("a")))
        stack.replace("tasks", "list:Home", "list:House")
        assertEquals(listOf(today, list("House"), task("a")), stack.screens)
        stack.replace("tasks", "list:Garden", "list:Yard")
        assertEquals("not in the stack: nothing happens", listOf(today, list("House"), task("a")), stack.screens)
        stack.replace("tasks", "list:House", null)
        assertEquals(listOf(today, task("a")), stack.screens)

        // Merged into the list that is under it: not twice in a row.
        val merged = BackStack(listOf(list("Work"), list("Home")))
        merged.replace("tasks", "list:Home", "list:Work")
        assertEquals(listOf(list("Work")), merged.screens)

        // The only screen is gone: the stack starts at the same screen without an argument (all tasks).
        val only = BackStack(listOf(list("Home")))
        only.replace("tasks", "list:Home", null)
        assertEquals(listOf(Screen.Destination("tasks")), only.screens)
    }

    @Test fun `the stack does not grow without end, and the start screen stays`() {
        val stack = BackStack(today)
        repeat(5_000) { stack.push(task("t$it")) }
        assertEquals(BackStack.MAX, stack.screens.size)
        assertEquals(today, stack.screens.first())
        assertEquals("the last ones", task("t4999"), stack.current)
        assertTrue(BackStack.encode(stack).length < 10_000)
    }
}
