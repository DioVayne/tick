package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Kotlin side of [Lists]: its types. What the rules give is in ListsGoldenTest. */
class ListsTest {
    private data class Task(override val id: String, override val list: String, override val done: Boolean = false, override val parentId: String? = null) : ListTask

    private data class Sharing(val owner: String)

    @Test fun `the sidebar - Inbox first, then by name, with the id and the sharing of the server`() {
        val server = listOf(ServerList("Boodschappen", "L1", Sharing("Sam")), ServerList<Sharing>("Archief", "L2"))
        val tasks = listOf(Task("1", "werk"), Task("2", "Werk"), Task("3", "Werk", parentId = "2"), Task("4", "Inbox", done = true))
        assertEquals(
            listOf(
                ListEntry<Sharing>("Inbox", 0),
                ListEntry<Sharing>("Archief", 0, "L2"),
                ListEntry("Boodschappen", 0, "L1", Sharing("Sam")),
                ListEntry<Sharing>("Nieuw", 0),
                ListEntry<Sharing>("Werk", 2),
                ListEntry<Sharing>("werk", 1),
            ),
            Lists.mergeLists(server, tasks, extra = listOf("Nieuw")),
        )
    }

    @Test fun `a change to a list gives copies of the tasks it touches`() {
        val tasks = listOf(Task("1", "Thuis"), Task("2", "Werk", parentId = "1"), Task("3", "Werk"))
        val move = { t: Task, list: String -> t.copy(list = list) }
        assertEquals(listOf(Task("1", "Huis"), tasks[1], tasks[2]), Lists.applyListOp(tasks, ListOp.Rename("Thuis", "Huis"), move))
        assertEquals(listOf(Task("1", "Inbox"), tasks[1], tasks[2]), Lists.applyListOp(tasks, ListOp.Delete("Thuis", deleteTasks = false), move))
        assertEquals(listOf(tasks[2]), Lists.applyListOp(tasks, ListOp.Delete("Thuis", deleteTasks = true), move))
    }

    @Test fun `the pill of a task opens its list, unless you are in it`() {
        val names = listOf("Inbox", "Werk")
        assertEquals("Werk", Lists.pillTarget(" werk", names, ListView(list = null)))
        assertNull(Lists.pillTarget("werk", names, ListView(list = "WERK")))
        assertEquals("Werk", Lists.pillTarget("werk", names, ListView(list = "Werk", showToday = true)))
        assertNull(Lists.pillTarget("Wérk", names, ListView(list = null)))
    }

    @Test fun `colours - one for each list, none for the Inbox`() {
        val names = listOf("Inbox", "Werk", "Thuis", "Boodschappen")
        val colors = Lists.colors(names)
        assertEquals(listOf("Boodschappen", "Thuis", "Werk"), colors.keys.toList())
        assertEquals(3, colors.values.toSet().size)
        for (name in names) assertEquals(colors[name], Lists.color(name, names))
        assertNull(Lists.color(" Inbox ", names))
        // Fourteen lists: fourteen colours. The fifteenth shares one.
        val many = List(15) { "Lijst ${it + 1}" }
        assertEquals(Lists.COLORS.toSet(), Lists.colors(many.take(14)).values.toSet())
        assertEquals(14, Lists.colors(many).values.toSet().size)
    }
}
