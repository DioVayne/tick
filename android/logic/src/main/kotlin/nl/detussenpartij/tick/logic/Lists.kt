package nl.detussenpartij.tick.logic

/** What the list rules need to know about a task. The app's task model implements this. */
interface ListTask {
    val id: String

    /** The name of its list, as written. */
    val list: String
    val done: Boolean

    /** `parent_id`, or null for a task that is not a subtask. */
    val parentId: String?
}

/**
 * A list as the server gives it: its name, its fixed id (for bookmarks) when it has one, and for a shared list what
 * the server says about the sharing (owner, members, notifications): [shared] is the app's own type for that.
 */
data class ServerList<S>(val name: String, val id: String? = null, val shared: S? = null)

/** A list in the sidebar: its name, how many tasks are open in it (subtasks too), and [id] and [shared] of [ServerList]. */
data class ListEntry<S>(val name: String, val open: Int, val id: String? = null, val shared: S? = null)

/** Where the app is, as far as [Lists.pillTarget] needs it: the open list (null: none), or one of the other screens. */
data class ListView(val list: String?, val showDone: Boolean = false, val showTrash: Boolean = false, val showToday: Boolean = false)

/** A change to a list that also changes its tasks, see [Lists.applyListOp]. */
sealed interface ListOp {
    /** `list-rename`. */
    data class Rename(val from: String, val to: String) : ListOp

    /** `list-delete`: the tasks go to the Inbox, or go too when [deleteTasks]. */
    data class Delete(val name: String, val deleteTasks: Boolean) : ListOp
}

/**
 * The rules for lists: a port of public/lists.js. A list is its name; "werk " and "Werk" are the same list for the
 * person ([sameName]: capitals and spaces around it do not count, accents do), but tasks are counted, renamed and
 * deleted by the exact name. Names are compared and sorted as in the PWA, see [Collation].
 *
 * The JavaScript sorts in the language of the app; for nl and en that is one and the same order, so there is no
 * language to give here.
 *
 * Copied from the JavaScript on purpose:
 * - "inbox" in small letters is a list of its own next to "Inbox" in [mergeLists] and has a colour in [color]: only
 *   the exact name "Inbox" (after spaces around it) is the Inbox there.
 * - [applyListOp] with a deleted list takes the subtasks of its tasks along, but not the subtasks of those.
 * - A name that is in `names` twice takes two colours in turn in [color], and gets the second.
 */
object Lists {
    const val INBOX = "Inbox"

    /**
     * The colours a list can have, around the colour wheel and readable on light and on dark. A list has no colour of
     * its own: its name picks one, see [color].
     */
    val COLORS: List<String> = listOf(
        "#e5484d", "#f76b15", "#e8a317", "#d9c62b", "#8bc34a", "#2e9d4f", "#12a594",
        "#00b8d9", "#378add", "#5b5bd6", "#a36bf0", "#d6409f", "#f49ac1", "#a1745a",
    )

    /** Shares nothing with 14, so every colour gets its turn. */
    private const val STEP = 5

    /** The name of a list as it is kept (`normName`): without spaces around it, and no name is the Inbox. */
    fun normName(name: String?): String = Js.trim(name.orEmpty()).ifEmpty { INBOX }

    /** Are these the same list for the person (`sameName`)? Capitals and spaces around the name do not count, accents do. */
    fun sameName(a: String, b: String): Boolean = Collation.compareAccent(Js.trim(a), Js.trim(b)) == 0

    /** The way an existing list is written (`findList`), or null when there is no such list. */
    fun findList(names: List<String>, name: String): String? = names.firstOrNull { sameName(it, name) }

    /**
     * Which list a tap on the list pill of a task opens (`pillTarget`), or null: then the pill is only a label. Only a
     * list the person has in the sidebar (own, or shared with them), and not the list they are already in.
     * @param name the list of the task
     * @param names the lists of the person
     */
    fun pillTarget(name: String, names: List<String>, view: ListView): String? {
        val known = findList(names, name) ?: return null
        if (!view.showDone && !view.showTrash && !view.showToday && view.list != null && sameName(view.list, known)) return null
        return known
    }

    /** Capitals do not count for the order, but with the same letters the order is fixed ("Werk" before "werk"). */
    private val byName = Comparator<String> { a, b -> Collation.compareBase(a, b).let { if (it != 0) it else a.compareTo(b) } }

    /**
     * All lists with their number of open tasks, subtasks too (`mergeLists`): the Inbox first, the rest by name.
     * [server] also knows lists with only finished tasks; [extra] are new lists the server has not given back yet. The
     * counting is done on the tasks here, which are ahead of the server. A list the server does not know has no id.
     */
    fun <S> mergeLists(server: List<ServerList<S>>, tasks: List<ListTask>, extra: List<String>): List<ListEntry<S>> {
        val open = HashMap<String, Int>()
        for (t in tasks) if (!t.done) open[t.list] = (open[t.list] ?: 0) + 1
        // The last one with that name wins, as in a JavaScript Map; an empty id is no id.
        val ids = HashMap<String, String>()
        val shared = HashMap<String, S>()
        for (l in server) {
            if (!l.id.isNullOrEmpty()) ids[l.name] = l.id
            if (l.shared != null) shared[l.name] = l.shared
        }
        val names = LinkedHashSet<String>()
        server.mapTo(names) { it.name }
        tasks.mapTo(names) { it.list }
        names += extra
        names -= INBOX
        return (listOf(INBOX) + names.sortedWith(byName)).map { ListEntry(it, open[it] ?: 0, ids[it], shared[it]) }
    }

    /**
     * The tasks after a change to a list (`applyListOp`); a new list of tasks. Renaming touches only exactly that list;
     * [withList] gives a copy of a task in another list.
     */
    fun <T : ListTask> applyListOp(tasks: List<T>, op: ListOp, withList: (T, String) -> T): List<T> = when (op) {
        is ListOp.Rename -> tasks.map { if (it.list == op.from) withList(it, op.to) else it }
        is ListOp.Delete ->
            if (!op.deleteTasks) {
                tasks.map { if (it.list == op.name) withList(it, INBOX) else it }
            } else {
                // The subtasks of a deleted task go too.
                val gone = tasks.filter { it.list == op.name }.mapTo(HashSet()) { it.id }
                tasks.filter { it.id !in gone && it.parentId !in gone }
            }
    }

    /** The place on the colour wheel a name asks for. */
    private fun slotOf(name: String): Int {
        val s = Js.trim(name).lowercase()
        var h = 0L
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            h = (h * 31 + cp) and 0xFFFFFFFFL
            i += Character.charCount(cp)
        }
        return (h % COLORS.size).toInt()
    }

    /**
     * The colour per list name (`colorMap`). All lists together decide who gets which: sorted by name, so the same
     * every time. A name asks for a place on the wheel; when another list has it, it moves on to a free one (five
     * further: far from the neighbours), so that lists share a colour only when there are more lists than colours.
     */
    fun colors(names: List<String>): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val used = HashSet<Int>()
        for (name in names.filter { normName(it) != INBOX }.sortedWith(byName)) {
            if (used.size == COLORS.size) used.clear() // more lists than colours: round again
            var slot = slotOf(name)
            while (slot in used) slot = (slot + STEP) % COLORS.size
            used += slot
            map[name] = COLORS[slot]
        }
        return map
    }

    /**
     * The colour of a list given all list names (`listColor`), as `#rrggbb`; null for the Inbox (grey). For many
     * lists at once, take [colors] once.
     */
    fun color(name: String, names: List<String>): String? {
        if (normName(name) == INBOX) return null
        return colors(if (name in names) names else names + name)[name] ?: COLORS[slotOf(name)]
    }
}
