package nl.detussenpartij.tick.core.calendar

import nl.detussenpartij.tick.logic.Appointment
import nl.detussenpartij.tick.logic.WallClock
import java.time.LocalDate
import java.time.ZoneId

/** An appointment as the server keeps it: what two calendars are compared by. */
data class Entry(val title: String, val start: Long, val end: Long, val allDay: Boolean)

/**
 * A calendar on this phone, with what this phone would send of it.
 *
 * @property entries its appointments of the coming weeks; null when they could not be read.
 * @property cut there are more than fit in one calendar: what comes after the last of [entries] is not known.
 */
class OnPhone(val id: String, val name: String, val entries: List<Entry>?, val cut: Boolean = false)

/**
 * Is a calendar on this phone the same one as a calendar that is in Tick already through something else? Worked out on
 * the phone, from what the server gives back and what the phone's own calendar says; nothing of it goes anywhere.
 *
 * **A calendar that is wrongly taken for another one would be left out without anybody knowing, and that is worse than
 * a calendar that is there twice.** So what is not certain is "no" (an ordinary switch):
 *
 * - **Everything is equal, both ways**: every appointment in the days that can be compared stands in both, with the
 *   same title, start, end and kind. Not 80 or 90 percent: of two calendars that differ in one appointment, that one
 *   appointment is what somebody would miss.
 * - **There is enough to tell it by** ([PROOF_SAME_NAME], [PROOF_OTHER_NAME]): so many titles that stand in those days
 *   exactly once, with a time. What repeats says little (two people in the same weekly meeting), whole days say little
 *   (public holidays), and an appointment without a title says nothing (a calendar that only shares "busy").
 * - **At least [MIN_DAYS] days** can be compared. How far a calendar in Tick goes depends on when it last came in, and
 *   both sides are cut off at a number of appointments: only what lies before all of those ends counts.
 * - **One to one.** When two calendars on the phone are equal to one in Tick, it is the one with the same name or none.
 */
object SameCalendar {
    /** With the same name: so many titles that stand there once. */
    const val PROOF_SAME_NAME = 3

    /** With another name (an address often has a name of its own): more. */
    const val PROOF_OTHER_NAME = 5

    /** Fewer days than this say too little. */
    const val MIN_DAYS = 14

    /** So far ahead a calendar goes to the server (`WINDOW_DAYS`). */
    const val WINDOW_DAYS = 42

    /** So many appointments of one calendar go to the server (`MAX_EVENTS`). */
    const val MAX_ENTRIES = 500

    private const val DAY = 86_400_000L
    private const val MAX_TITLE = 200
    private const val MAX_NAME = 60

    /** [title] as the server keeps it. */
    fun title(title: String): String = title.trim().take(MAX_TITLE)

    /** [a] as an [Entry]. */
    fun entry(a: Appointment) = Entry(title(a.title), a.start.toEpochMilli(), a.end.toEpochMilli(), a.allDay)

    /**
     * An appointment of whole days as the server keeps it: the phone sends the dates, and the server makes moments of
     * them in the [zone] of the account (`phoneEvent` in src/calendar.ts), so also over a change of the clock.
     */
    fun days(title: String, first: LocalDate, until: LocalDate, zone: ZoneId) =
        Entry(title(title), WallClock.startOfDay(first, zone).toEpochMilli(), WallClock.startOfDay(until, zone).toEpochMilli(), allDay = true)

    /** The moments between which two calendars can be compared: from [from] (ms) to just before [to]. */
    class Span(val from: Long, val to: Long) {
        val days: Long get() = (to - from) / DAY
        fun of(entries: List<Entry>): Map<Entry, Int> = entries.filter { it.start in from until to }.groupingBy { it }.eachCount()
    }

    /**
     * What of [mine] and the linked calendar [other] can be compared, or null when nothing can. Only what still has to
     * begin; up to a day before the end of what was sent ([LinkedCalendar.sentAt]), because the server's moment may lag
     * and whole days begin at another hour in another zone; and up to the last appointment where either side was cut off.
     */
    fun span(mine: OnPhone, other: LinkedCalendar, linked: LinkedCalendars, now: Long): Span? {
        val entries = mine.entries ?: return null
        val sent = other.sentAt ?: return null
        val theirs = linked.events[other.id].orEmpty()
        val from = maxOf(now, linked.eventsAt)
        val to = listOfNotNull(
            minOf(sent, now, linked.eventsAt) + (WINDOW_DAYS - 1) * DAY,
            entries.maxOfOrNull { it.start }.takeIf { mine.cut || entries.size >= MAX_ENTRIES },
            theirs.maxOfOrNull { it.start.toEpochMilli() }.takeIf { theirs.size >= MAX_ENTRIES },
            // The server gives the first ones of all calendars together.
            linked.events.values.maxOfOrNull { all -> all.maxOf { it.start.toEpochMilli() } }.takeIf { linked.full },
        ).min()
        return Span(from, to).takeIf { to > from }
    }

    /** How many appointments of [mine] are not in [other]; null when that cannot be said. */
    fun missing(mine: OnPhone, other: LinkedCalendar, linked: LinkedCalendars, now: Long): Int? {
        val span = span(mine, other, linked, now) ?: return null
        val theirs = span.of(linked.events[other.id].orEmpty().map(::entry))
        return span.of(mine.entries.orEmpty()).entries.sumOf { (entry, n) -> (n - (theirs[entry] ?: 0)).coerceAtLeast(0) }
    }

    fun sameName(mine: OnPhone, other: LinkedCalendar): Boolean = mine.name.trim().take(MAX_NAME).let { it.isNotEmpty() && it == other.name }

    private fun same(mine: OnPhone, other: LinkedCalendar, linked: LinkedCalendars, now: Long): Boolean {
        val span = span(mine, other, linked, now) ?: return false
        if (span.days < MIN_DAYS) return false
        val here = span.of(mine.entries.orEmpty())
        if (here != span.of(linked.events[other.id].orEmpty().map(::entry))) return false
        val once = here.entries.filter { !it.key.allDay && it.key.title.isNotEmpty() }.groupBy({ it.key.title }, { it.value }).count { (_, n) -> n.sum() == 1 }
        return once >= if (sameName(mine, other)) PROOF_SAME_NAME else PROOF_OTHER_NAME
    }

    /** Which calendar in Tick each of [phone] is, of the calendars [others]; one that is not certain is left out. */
    fun match(phone: List<OnPhone>, others: List<LinkedCalendar>, linked: LinkedCalendars, now: Long): Map<String, LinkedCalendar> {
        val pairs = others.flatMap { other ->
            val equal = phone.filter { same(it, other, linked, now) }
            (if (equal.size == 1) equal else equal.filter { sameName(it, other) }.takeIf { it.size == 1 }.orEmpty()).map { it.id to other }
        }
        // In Tick more than once already: the one that came in last.
        return pairs.groupBy({ it.first }, { it.second }).mapValues { (_, all) -> all.maxBy { it.newest } }
    }
}
