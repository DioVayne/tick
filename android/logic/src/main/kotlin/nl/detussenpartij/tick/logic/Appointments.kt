package nl.detussenpartij.tick.logic

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * An appointment from a linked calendar as the app shows it (`CalBusy` in public/agenda.js): read-only, a title and
 * its times.
 *
 * @property feed the id of the calendar it comes from.
 * @property free it does not count as busy: the calendar itself says "free", the person marked its title in Tick
 *   ([marked]), or it comes from an informational calendar ([info]).
 */
data class Appointment(
    val feed: String,
    val title: String,
    val start: Instant,
    val end: Instant,
    val allDay: Boolean = false,
    val free: Boolean = false,
    val marked: Boolean = false,
    val info: Boolean = false,
)

/**
 * A linked calendar as the server names it next to the appointments. The colour someone picked is a number
 * ([colorNumber], one of the fixed colours) or a text ([colorText], `#rrggbb`); both are given as they came and
 * [Appointments.sources] decides what is valid.
 */
data class CalendarFeed(val id: String, val name: String? = null, val colorNumber: Double? = null, val colorText: String? = null, val info: Boolean = false)

/**
 * From which calendar an appointment comes (`FeedSource` in public/agendagrid.js): its [name] (empty when it has none;
 * the app then says "Calendar 2") and its colour: [number], one of the [Appointments.SOURCE_COLORS] fixed colours, or
 * [hex], a colour of the person's own (`#rrggbb`, lower case). Exactly one of the two is set.
 */
data class CalendarSource(val id: String, val name: String, val number: Int?, val hex: String? = null)

/** An appointment on one of its days: [at] is its start, or the start of the day on a later day. */
data class DayAppointment(val at: Instant, val appointment: Appointment)

/** Which part of one day an appointment takes: what there is to say about its time on that day. */
enum class DayPart {
    /** Every hour of the day: a whole-day appointment, or a day in the middle of one that lasts several days. */
    ALL_DAY,

    /** It starts on this day and goes on after it: "from 14:00". */
    FROM,

    /** It started before this day and ends on it: "until 11:00". */
    UNTIL,

    /** It starts and ends on this day: "14:00–15:00". */
    BETWEEN,
}

/** What a tap on an appointment offers (`busyChoice`). */
enum class BusyChoice {
    /** From an informational calendar: an explanation only (that is a setting of the calendar). */
    FEED,

    /** The calendar itself says "free": an explanation only. */
    INFO,

    /** Marked "doesn't count as busy" in Tick: it can count again. */
    UNMARK,

    /** Busy: it can be marked "doesn't count as busy". */
    MARK,
}

/**
 * Appointments of linked calendars: ports of `take` (public/agenda.js), `feedSources` (public/agendagrid.js) and of
 * `busyByDay`, `busyChoice` and `linkTipShown` (public/calendarview.js). Days follow Tick's time zone.
 */
object Appointments {
    /** So many colours for calendars (`SOURCE_COLORS`); after the last they start again. */
    const val SOURCE_COLORS = 8

    private val HEX = Regex("^#[0-9a-fA-F]{6}$")

    /**
     * The server's answer as the app shows it (`take`): null when no calendar is linked. An appointment of an
     * informational calendar never counts as busy; one whose title is in [freeTitles] (marked in Tick) neither, and
     * can be put back.
     *
     * @param events the appointments as the server gave them: [Appointment.free] and [Appointment.info] as it said.
     */
    fun take(feeds: List<CalendarFeed>, events: List<Appointment>, freeTitles: Collection<String>): List<Appointment>? {
        if (feeds.isEmpty()) return null
        val marked = freeTitles.toSet()
        val infoFeeds = feeds.filter { it.info }.mapTo(HashSet()) { it.id }
        return events.map { e ->
            val info = e.info || e.feed in infoFeeds
            val mine = !info && e.title.isNotEmpty() && e.title in marked
            e.copy(free = e.free || mine || info, marked = mine, info = info)
        }
    }

    /**
     * A name and a colour per linked calendar, in the order they were linked (`feedSources`). With one calendar (or
     * none) nothing: everything comes from the same one and the screen stays as it was. A colour someone picked goes
     * before the automatic one; one that is not valid does not count.
     */
    fun sources(feeds: List<CalendarFeed>?): Map<String, CalendarSource> {
        val out = LinkedHashMap<String, CalendarSource>()
        if (feeds == null || feeds.size < 2) return out
        feeds.forEachIndexed { i, f ->
            val hex = f.colorText?.takeIf { HEX.matches(it) }?.lowercase()
            val picked = f.colorNumber?.takeIf { it % 1.0 == 0.0 && it >= 0 && it < SOURCE_COLORS }?.toInt()
            out[f.id] = CalendarSource(f.id, Js.trim(f.name.orEmpty()), if (hex != null) null else picked ?: (i % SOURCE_COLORS), hex)
        }
        return out
    }

    /**
     * The appointments in [from] up to but not including [to], per day (`busyByDay`). One of several days, or over
     * midnight, stands on every day from its start to its end minus a millisecond (the end is exclusive, also for a
     * whole day), within the range. An appointment without a length counts at its start.
     */
    fun byDay(events: List<Appointment>, from: Instant, to: Instant, zone: ZoneId): Map<LocalDate, List<DayAppointment>> {
        val out = LinkedHashMap<LocalDate, MutableList<DayAppointment>>()
        val first = from.toEpochMilli()
        val end = to.toEpochMilli()
        for (ev in events) {
            val start = ev.start.toEpochMilli()
            val last = minOf(maxOf(start, ev.end.toEpochMilli() - 1), end - 1)
            if (last < first || start >= end) continue
            var ms = maxOf(start, first)
            while (ms <= last) {
                val at = Instant.ofEpochMilli(ms)
                val day = WallClock.parts(at, zone).toLocalDate()
                out.getOrPut(day) { mutableListOf() }.add(DayAppointment(at, ev))
                val next = WallClock.startOfDay(day.plusDays(1), zone).toEpochMilli()
                if (next <= ms) break
                ms = next
            }
        }
        return out
    }

    /**
     * Which part of the day from [dayStart] to [dayEnd] an appointment from [start] to [end] takes (all in ms). The
     * web app writes the start and the end of the whole appointment on each of its days ("14:00–11:00"); here every
     * day says what is true for that day.
     */
    @JvmStatic
    fun part(start: Long, end: Long, dayStart: Long, dayEnd: Long): DayPart = when {
        start <= dayStart && end >= dayEnd -> DayPart.ALL_DAY
        start < dayStart -> DayPart.UNTIL
        end > dayEnd -> DayPart.FROM
        else -> DayPart.BETWEEN
    }

    /**
     * What a tap on [ev] lets the person choose (`busyChoice`), or null: without a title nothing, as it would hold for
     * every appointment without a title.
     */
    fun choice(ev: Appointment): BusyChoice? = when {
        ev.info -> BusyChoice.FEED
        ev.title.isEmpty() -> null
        ev.marked -> BusyChoice.UNMARK
        ev.free -> BusyChoice.INFO
        else -> BusyChoice.MARK
    }

    /**
     * Is the tip "Link your calendar" shown (`linkTipShown`)? Only when the server offers calendars ([on]), has
     * answered ([loaded]: no nagging on a guess while offline), no calendar is linked and the tip was not hidden.
     */
    fun linkTipShown(on: Boolean, loaded: Boolean, linked: Boolean, dismissed: Boolean): Boolean = on && loaded && !linked && !dismissed
}
