package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The buttons of the bottom bar (`ShellNav.bar`): every combination of what is on, on every screen. */
class BottomBarTest {
    private val today = Screen.Destination(Dest.TODAY)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val home = Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)
    private val calendar = Screen.Destination("calendar")
    private val manager = Screen.Destination("manager")

    private class Parts(val today: Boolean, val calendar: Boolean, val manager: Boolean) {
        val pages = listOfNotNull("calendar".takeIf { calendar }, "manager".takeIf { manager })
        val order = listOfNotNull(Dest.TODAY.takeIf { today }, Dest.TASKS) + pages + ShellNav.MORE
        override fun toString() = order.toString()
    }

    private val all = listOf(true, false).flatMap { t -> listOf(true, false).flatMap { c -> listOf(true, false).map { m -> Parts(t, c, m) } } }

    /** The screens there can be with these parts on, each with what lies under it. */
    private fun stacks(p: Parts): List<List<Screen.Destination>> {
        val under = listOf(listOf(tasks), listOf(tasks, home)) + if (p.today) listOf(listOf(today), listOf(tasks, today)) else emptyList()
        val pages = p.pages.map { Screen.Destination(it) } + listOf(Screen.Destination(Dest.TASKS, TaskView.Done.arg), Screen.Destination(Dest.TRASH), Screen.Destination("help"), Screen.Destination(Dest.SETTINGS))
        return under + under.flatMap { u -> pages.map { u + it } } + pages.map(::listOf)
    }

    private fun ShellNav.BarPlan.ids() = left.map { it.id } to right.map { it.id }
    private fun plan(p: Parts, vararg stack: Screen.Destination) = ShellNav.bar(p.today, p.pages, stack.toList())

    @Test fun `on the tasks the eight combinations are the ones that were agreed`() {
        val seen = all.associate { p -> p.toString() to plan(p, tasks).ids().let { (l, r) -> "${l.joinToString()} + ${r.joinToString()}" } }
        assertEquals(
            listOf(
                "today, calendar + manager, more",
                "today, tasks + calendar, more",
                "today, tasks + manager, more",
                "today + more",
                "tasks, calendar + manager, more",
                "calendar + more",
                "manager + more",
                "tasks + more",
            ),
            seen.values.toList(),
        )
    }

    @Test fun `the plus is in the middle on every screen, and nothing that is off comes back`() {
        for (p in all) for (stack in stacks(p)) {
            val plan = ShellNav.bar(p.today, p.pages, stack)
            val at = "$p on $stack"
            assertEquals(at, plan.left.size, plan.right.size)
            assertTrue(at, plan.left.size in 1..2)
            val ids = (plan.left + plan.right).map { it.id }
            assertTrue(at, p.order.containsAll(ids))
            assertEquals("$at: always in the same order", p.order.filter { it in ids }, ids)
            assertEquals("$at: More is the last one", ShellNav.MORE, ids.last())
        }
    }

    @Test fun `no button moves when you go to another screen`() {
        for (p in all) {
            val plans = stacks(p).map { ShellNav.bar(p.today, p.pages, it) }
            // Only the first button may name another screen: the one that two share.
            assertEquals("$p", 1, plans.map { (it.left + it.right).drop(1).map { spot -> spot.id } }.distinct().size)
            assertTrue("$p", plans.map { it.left.first().id }.distinct().size <= 2)
        }
    }

    @Test fun `every screen that is on is one tap from the tasks`() {
        for (p in all) for (list in listOf(tasks, home)) {
            val ids = plan(p, list).let { it.left + it.right }.map { it.id }
            assertEquals("$p", p.order.toSet(), (ids + Dest.TASKS).toSet())
        }
    }

    @Test fun `the button two screens share names the one you are not on, and is never selected`() {
        for (p in all.filter { it.order.size % 2 == 1 }) {
            val (a, b) = p.order
            for (stack in stacks(p)) assertFalse("$p on $stack", ShellNav.bar(p.today, p.pages, stack).left.first().selected)
            fun on(id: String) = plan(p, *listOfNotNull(tasks, Screen.Destination(id).takeIf { id != Dest.TASKS }).toTypedArray()).left.first().id
            assertEquals("$p on $a", b, on(a))
            assertEquals("$p on $b", a, on(b))
        }
    }

    @Test fun `exactly the button of the screen you are on is selected`() {
        for (p in all) for (stack in stacks(p)) {
            val plan = ShellNav.bar(p.today, p.pages, stack)
            val shown = stack.last()
            val here = when {
                ShellNav.isTaskScreen(shown) || shown.id in p.pages -> shown.id
                else -> ShellNav.MORE
            }
            val spots = plan.left + plan.right
            assertEquals("$p on $stack", listOf(here).filter { id -> spots.any { it.id == id } }, spots.filter { it.selected }.map { it.id })
        }
    }

    @Test fun `from a page the button goes back to the screen with tasks underneath`() {
        for (p in all) for (stack in stacks(p)) {
            val under = stack.lastOrNull(ShellNav::isTaskScreen)
            for (spot in ShellNav.bar(p.today, p.pages, stack).let { it.left + it.right }) {
                assertEquals("$p on $stack: ${spot.id}", under.takeIf { !ShellNav.isTaskScreen(stack.last()) && spot.id == under?.id }, spot.back)
            }
        }
        // Shared by Tasks and the Calendar: from a page the list that was open.
        val p = Parts(today = false, calendar = true, manager = false)
        assertEquals(ShellNav.BarSpot(Dest.TASKS, back = home), plan(p, tasks, home, calendar).left.single())
        assertEquals(ShellNav.BarSpot(Dest.TASKS), plan(p, Screen.Destination(Dest.TRASH)).left.single())
        assertNull(plan(p, tasks).left.single().back)
    }

    @Test fun `a round of Tidy up belongs to the button of Tidy up`() {
        val round = Screen.Destination("round")
        val plan = ShellNav.bar(true, listOf("manager"), listOf(tasks, manager, round), here = manager)
        assertEquals(listOf("manager"), (plan.left + plan.right).filter { it.selected }.map { it.id })
    }
}
