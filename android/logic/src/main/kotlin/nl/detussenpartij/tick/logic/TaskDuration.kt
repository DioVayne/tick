package nl.detussenpartij.tick.logic

/**
 * How long a task takes ("aiduration"): estimated by the server with AI, chosen by hand, or neither, and then half an
 * hour. A port of the rules of public/aiduration.js (`durationOf`, `minutesText`, `QUICK`); the words are the app's.
 */
object TaskDuration {
    /** The feature of the app that shows it, and the server's yes in `/api/config` and `/config.js`. */
    const val FEATURE = "aiduration"
    const val SERVER_FLAG = "aiDuration"

    /** The fields of a task it is in, and what the second one says. */
    const val MINUTES = "duration_min"
    const val SOURCE = "duration_source"
    const val BY_AI = "ai"
    const val BY_USER = "user"

    /** The times to tap in the task screen, in minutes. */
    val QUICK = listOf(5, 15, 30, 60, 120)

    /** How long a task takes; [estimated] by AI, chosen by the [user], or neither: the standard time. */
    data class Length(val minutes: Int, val estimated: Boolean, val user: Boolean)

    /** `durationOf`: what the two fields of a task say. */
    fun of(minutes: Int?, source: String?): Length {
        val m = minutes?.takeIf { it > 0 } ?: return Length(CalendarLink.EVENT_MINUTES, estimated = false, user = false)
        return Length(m, estimated = source == BY_AI, user = source == BY_USER)
    }

    enum class Unit { MINUTES, HOUR, HOURS }

    /** A length as it is said: "45" minutes, "1" hour, "1.5" hours. */
    data class Amount(val number: String, val unit: Unit)

    /** `minutesText`: under an hour in minutes, from there in hours with at most one decimal behind [decimal]. */
    fun amount(minutes: Int, decimal: Char): Amount {
        if (minutes < 60) return Amount(minutes.toString(), Unit.MINUTES)
        // Tenths of an hour, a half one upwards, as `toLocaleString` with one decimal.
        val tenths = (minutes + 3) / 6
        val number = if (tenths % 10 == 0) (tenths / 10).toString() else "${tenths / 10}$decimal${tenths % 10}"
        return Amount(number, if (minutes == 60) Unit.HOUR else Unit.HOURS)
    }
}

/**
 * The kind of an old task in Tidy up with AI ("aimanager"): a port of public/aisort.js. Small and big come from how
 * long the task takes, unclear from the server's list; a length chosen by hand wins from "unclear".
 */
object AiSort {
    /** At most this many minutes is small, … */
    const val SMALL_MAX = 15

    /** … and from this many it is big. What is in between has no kind: it is only in "Just everything". */
    const val BIG_MIN = 60

    /** The kinds in the order of their cards. */
    enum class Kind { SMALL, BIG, UNCLEAR }

    /** What is counted: a task by its id and how long it takes. */
    interface Sortable {
        val id: String
        val durationMin: Int?
        val durationSource: String?
    }

    /** `kindOf`; null for half an hour, and for what was not sorted yet. */
    fun kind(task: Sortable, unclear: Set<String>): Kind? {
        if (task.durationSource != TaskDuration.BY_USER && task.id in unclear) return Kind.UNCLEAR
        val m = task.durationMin?.takeIf { it > 0 } ?: return null
        return if (m <= SMALL_MAX) Kind.SMALL else if (m >= BIG_MIN) Kind.BIG else null
    }

    /** How many old tasks there are of each kind, and with a length in between ([half]). */
    data class Counts(val small: Int = 0, val big: Int = 0, val unclear: Int = 0, val half: Int = 0) {
        fun of(kind: Kind): Int = when (kind) {
            Kind.SMALL -> small
            Kind.BIG -> big
            Kind.UNCLEAR -> unclear
        }

        /** The kinds there is a task of (`kindsPresent`). */
        val present: List<Kind> get() = Kind.entries.filter { of(it) > 0 }
    }

    /** `countKinds`. */
    fun count(tasks: Iterable<Sortable>, unclear: Set<String>): Counts {
        var out = Counts()
        for (t in tasks) out = when (kind(t, unclear)) {
            Kind.SMALL -> out.copy(small = out.small + 1)
            Kind.BIG -> out.copy(big = out.big + 1)
            Kind.UNCLEAR -> out.copy(unclear = out.unclear + 1)
            null -> if ((t.durationMin ?: 0) > 0) out.copy(half = out.half + 1) else out
        }
        return out
    }
}
