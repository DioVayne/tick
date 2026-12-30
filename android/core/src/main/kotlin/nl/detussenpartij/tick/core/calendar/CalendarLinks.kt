package nl.detussenpartij.tick.core.calendar

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text

/** Where a calendar in Tick comes from: a [device], or an address at [host]. */
data class Via(val device: String?, val host: String)

/** What the phone remembers about its calendars that are in Tick through something else ([LinkPlan]); of one login. */
data class LinkMemory(val links: Map<String, Link> = emptyMap(), val hidden: Set<String> = emptySet(), val taking: Taking? = null, val waiting: Waiting? = null) {
    /**
     * A calendar of this phone was found to be the linked calendar [feed].
     *
     * @property missing so many appointments of it were not in Tick the last time that could be seen, and [since] when.
     */
    data class Link(val feed: String, val name: String, val via: Via, val missing: Int = 0, val since: Long? = null)

    /**
     * "From this phone from now on" is under way for the calendar [cal]: it is ticked and goes to the server, and once
     * it is there the calendar [feed] of the other device goes. Kept, so that it ends well when the app is stopped in
     * between.
     *
     * @property added the calendar was not ticked before: when the other device turns out to be alive the tick goes again.
     * @property refused the server would not remove it, and trying again by itself makes no sense.
     * @property sent since the tap the server said that it has [cal] from this phone. When that is gone later, somebody
     *   unlinked it meanwhile, and taking over is called off.
     */
    data class Taking(val cal: String, val feed: String, val added: Boolean, val tried: Long = 0, val refused: Boolean = false, val sent: Boolean = false)

    /**
     * Somebody went to unlink [feed] on the page Linked calendars, for this phone to take [cal] over as soon as it is gone.
     *
     * @property asked when the server was last asked for this; 0: the next round of the sync asks it.
     */
    data class Waiting(val cal: String, val feed: String, val at: Long, val asked: Long = 0)

    fun text(): String = buildJsonObject {
        put("links", JsonObject(links.mapValues { (_, l) ->
            buildJsonObject {
                put("feed", l.feed)
                put("name", l.name)
                put("device", l.via.device)
                put("host", l.via.host)
                put("missing", l.missing)
                put("since", l.since)
            }
        }))
        put("hidden", JsonArray(hidden.map(::JsonPrimitive)))
        taking?.let { t -> put("taking", buildJsonObject { put("cal", t.cal); put("feed", t.feed); put("added", t.added); put("tried", t.tried); put("refused", t.refused); put("sent", t.sent) }) }
        waiting?.let { w -> put("waiting", buildJsonObject { put("cal", w.cal); put("feed", w.feed); put("at", w.at); put("asked", w.asked) }) }
    }.toString()

    companion object {
        /** What [text] wrote; what cannot be read is left out. */
        fun of(text: String): LinkMemory {
            val o = try {
                TickJson.parseToJsonElement(text) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: return LinkMemory()
            val links = o.child("links").orEmpty().mapNotNull { (cal, el) ->
                val l = el as? JsonObject ?: return@mapNotNull null
                cal to Link(l.text("feed") ?: return@mapNotNull null, l.text("name").orEmpty(), Via(l.text("device"), l.text("host").orEmpty()), l.number("missing")?.toInt() ?: 0, l.number("since")?.toLong())
            }.toMap()
            return LinkMemory(
                links,
                (o["hidden"] as? JsonArray).orEmpty().mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.contentOrNull },
                o.child("taking")?.let { t -> Taking(t.text("cal") ?: return@let null, t.text("feed") ?: return@let null, t.flag("added") == true, t.number("tried")?.toLong() ?: 0, t.flag("refused") == true, t.flag("sent") == true) },
                o.child("waiting")?.let { w -> Waiting(w.text("cal") ?: return@let null, w.text("feed") ?: return@let null, w.number("at")?.toLong() ?: 0, w.number("asked")?.toLong() ?: 0) },
            )
        }
    }
}

/**
 * What is known when the calendars are compared.
 *
 * @property phone the calendars on this phone; null when they could not be read, or may not be.
 * @property ticked the ones that go to Tick from this phone.
 * @property own the linked calendars this login sends itself, by the number of the calendar on this phone; null when
 *   the server has not said that yet (right after the switch-over).
 * @property ownAt when the server said that (ms): a list of before that does not have to name all of them.
 * @property device the name of this phone, as the server gets it.
 * @property loginAt when somebody logged in here (ms); null when that is not known.
 * @property mayUnlink the server lets this login remove the calendar of a silent device (`calendarUnlink`, with the app's own key).
 */
class LinkFacts(
    val now: Long,
    val linked: LinkedCalendars,
    val phone: List<OnPhone>?,
    val ticked: Set<String>,
    val own: Map<String, String>?,
    val device: String,
    val loginAt: Long?,
    val mayUnlink: Boolean,
    val ownAt: Long = 0,
)

/** How somebody takes a calendar over from a device that went silent. */
enum class Take {
    /** One tap: this phone sends it, and the calendar of the other device goes. */
    TAP,

    /** On the page Linked calendars: unlink it there, and this phone takes over. */
    PAGE,
}

/**
 * A calendar of this phone that is, or was, in Tick through something else as well.
 *
 * @property lastAt when it last came in; null when the phone does not know.
 * @property silentDays so many days nothing came; null while it is not silent.
 * @property sinceLogin it comes from a device with the name of this phone and nothing came since somebody logged in here:
 *   most likely an app that was removed.
 * @property take how it can be taken over now; null: not yet, or not needed.
 * @property takeFrom the moment from which one tap can do it, when it stays as silent as it is.
 * @property missing so many appointments of this phone are not in Tick; [apart] when that has been so for a while.
 * @property failed taking over was tried, and the other calendar could not be removed.
 * @property unsent ticked, but Tick does not have it from this phone: not sent yet, or unlinked on the computer.
 * @property taking taking it over is under way.
 */
data class CalendarLink(
    val kind: Kind,
    val feed: String,
    val name: String,
    val via: Via,
    val sameDevice: Boolean = false,
    val lastAt: Long? = null,
    val silentDays: Int? = null,
    val sinceLogin: Boolean = false,
    val take: Take? = null,
    val takeFrom: Long? = null,
    val missing: Int = 0,
    val apart: Boolean = false,
    val failed: Boolean = false,
    val unsent: Boolean = false,
    val taking: Boolean = false,
) {
    enum class Kind {
        /** In Tick through something else, and not from this phone (also when it is ticked: [unsent]). */
        IN,

        /** In Tick through something else, and from this phone too. */
        TWICE,

        /** It was in Tick through something else, and is not any more; and not from this phone either. */
        GONE,
    }
}

/** A linked calendar that went silent and is none of the calendars on this phone (as far as is certain). */
data class StaleCalendar(val feed: String, val name: String, val via: Via, val days: Int)

/** What the Calendar says on top about a linked calendar; [key] is what "Leave it" keeps. */
sealed interface CalendarNotice {
    val key: String

    data class Gone(val cal: String, val link: CalendarLink) : CalendarNotice {
        override val key get() = link.feed
    }

    data class Silent(val name: String, val via: Via, val days: Int, override val key: String) : CalendarNotice

    data class Apart(val name: String, val missing: Int, override val key: String) : CalendarNotice
}

/**
 * Which calendars of this phone are in Tick already, and what is wrong with that: worked out from [LinkFacts] and what
 * was known before ([LinkMemory]). Pure, so every case is tested without a phone or a server.
 *
 * A calendar is only recognised by [SameCalendar], with a fresh answer of the server. Once it was, that is remembered:
 * one appointment that moved does not make it another calendar. But from then on it says how many appointments of this
 * phone are not in Tick, and a calendar that is gone from Tick is asked about: it is never left out in silence.
 */
class LinkPlan private constructor(val rows: Map<String, CalendarLink>, val stale: List<StaleCalendar>, val memory: LinkMemory, val takeNow: String?) {
    /** What the Calendar has to say, the worst first; null: nothing. */
    val notice: CalendarNotice? by lazy {
        val links = rows.entries
        links.firstOrNull { it.value.kind == CalendarLink.Kind.GONE }?.let { CalendarNotice.Gone(it.key, it.value) }
            ?: (links.map { it.value }.filter { it.silentDays != null }.map { CalendarNotice.Silent(it.name, it.via, it.silentDays!!, it.feed) } +
                stale.map { CalendarNotice.Silent(it.name, it.via, it.days, it.feed) } +
                links.map { it.value }.filter { it.apart && it.kind == CalendarLink.Kind.IN }.map { CalendarNotice.Apart(it.name, it.missing, APART + it.feed) })
                .firstOrNull { it.key !in memory.hidden }
    }

    companion object {
        /** An answer of the server older than this says nothing new about which calendar is which. */
        const val FRESH_MS = 3_600_000L

        /** An app that is alive has been heard within this: its job runs every 15 minutes, and the moment lags an hour. */
        const val ALIVE_MS = 3 * 3_600_000L

        /** Appointments of this phone that are not in Tick for longer than this are no matter of waiting any more. */
        const val APART_MS = 3 * 3_600_000L

        /** So long somebody who went to unlink a calendar is waited for. */
        const val WAIT_MS = 86_400_000L

        private const val DAY = 86_400_000L
        private const val APART = "apart:"

        fun of(memory: LinkMemory, facts: LinkFacts): LinkPlan {
            val list = facts.linked.list
            val now = facts.now
            if (list == null) {
                // The server never said: what was known, as it was known.
                val rows = memory.links.mapValues { (cal, l) -> CalendarLink(if (cal in facts.ticked) CalendarLink.Kind.TWICE else CalendarLink.Kind.IN, l.feed, l.name, l.via, l.via.device == facts.device, missing = l.missing) }
                return LinkPlan(rows, emptyList(), memory, null)
            }
            val fresh = now - facts.linked.at in 0..FRESH_MS && now - facts.linked.eventsAt in 0..FRESH_MS
            // Which calendars are sent by this login itself? Until the server said so, those with the name of this phone may be.
            val unsure = facts.own == null && facts.ticked.isNotEmpty()
            val mine = facts.own.orEmpty().values.toSet()
            // Ticked, and as far as is known in Tick from this phone. The phone's own notes are not enough for that: it can
            // be unlinked on the computer, which a list of the server from after those notes shows.
            val ids = list.mapTo(HashSet()) { it.id }
            val sends = facts.ticked.filterTo(HashSet()) { cal ->
                if (facts.own == null) memory.taking?.cal != cal else facts.own[cal]?.let { it in ids || facts.linked.at < facts.ownAt } == true
            }
            val known = memory.links.values.mapTo(HashSet()) { it.feed }
            val others = list.filter { it.id !in mine && (it.id in known || !(unsure && it.device == facts.device)) }
            val byId = others.associateBy { it.id }
            val matches = if (fresh && facts.phone != null) SameCalendar.match(facts.phone, others, facts.linked, now) else emptyMap()
            val phone = facts.phone?.associateBy { it.id }

            // The clock of the server, as far as it can be seen: the phone's own may be behind.
            val clock = maxOf(facts.linked.at, list.maxOfOrNull { it.newest } ?: 0)
            fun silent(newest: Long): Int? = (clock - newest).takeIf { it >= Calendars.SILENT_MS }?.let { (it / DAY).toInt() }

            val links = LinkedHashMap<String, LinkMemory.Link>()
            val rows = LinkedHashMap<String, CalendarLink>()
            for (cal in (phone?.keys ?: memory.links.keys)) {
                val before = memory.links[cal]
                val ticked = cal in facts.ticked
                val taking = memory.taking?.takeIf { it.cal == cal }
                val found = matches[cal]
                val feed = found ?: before?.let { byId[it.feed] }
                if (feed == null) {
                    // It is in Tick from this phone; or nothing was ever known.
                    if (before == null || cal in sends) continue
                    links[cal] = before
                    rows[cal] = CalendarLink(CalendarLink.Kind.GONE, before.feed, before.name, before.via, before.via.device == facts.device, unsent = ticked)
                    continue
                }
                var missing = 0
                if (found == null) {
                    val entry = phone?.get(cal)
                    val seen = if (fresh && entry != null) SameCalendar.missing(entry, feed, facts.linked, now) else null
                    // Both are in Tick and they are not equal any more: that they are twice is no longer certain.
                    if (cal in sends && taking == null && (seen ?: 0) > 0) continue
                    missing = seen ?: before!!.missing
                }
                val since = if (missing > 0) before?.since ?: now else null
                val via = Via(feed.device, feed.host)
                links[cal] = LinkMemory.Link(feed.id, feed.name, via, missing, since)
                val days = silent(feed.newest)
                // The server looks at the whole device. The app only sees its name, so all calendars of that name count.
                val device = list.filter { feed.device != null && it.device == feed.device && it.id !in mine }.maxOfOrNull { it.newest }
                val may = facts.mayUnlink && device != null
                val fell = days == null && feed.device == facts.device && facts.loginAt != null && feed.newest < facts.loginAt && clock - feed.newest >= ALIVE_MS
                rows[cal] = CalendarLink(
                    if (cal in sends) CalendarLink.Kind.TWICE else CalendarLink.Kind.IN, feed.id, feed.name, via, feed.device == facts.device,
                    lastAt = feed.newest.takeIf { it > 0 },
                    silentDays = days,
                    sinceLogin = fell,
                    // Not silent long enough for the server: by hand it can be done at once.
                    take = if (days == null) Take.PAGE.takeIf { fell && cal !in sends } else if (may && silent(device!!) != null) Take.TAP else Take.PAGE,
                    takeFrom = if (days == null && may) device!! + Calendars.SILENT_MS else null,
                    missing = missing,
                    apart = since != null && now - since >= APART_MS,
                    failed = taking?.refused == true,
                    unsent = ticked && cal !in sends,
                    taking = taking != null,
                )
            }
            val told = links.values.mapTo(HashSet()) { it.feed }
            val stale = others.filter { it.id !in told && !(unsure && it.device == facts.device) }
                .mapNotNull { f -> silent(f.newest)?.let { StaleCalendar(f.id, f.name, Via(f.device, f.host), it) } }

            // "Leave it" holds for as long as it goes on; when it starts again it is said again.
            val now1 = rows.values.filter { it.silentDays != null }.map { it.feed } + stale.map { it.feed } + rows.values.filter { it.missing > 0 }.map { APART + it.feed }
            val waiting = memory.waiting?.takeIf { now - it.at in 0..WAIT_MS && it.cal !in sends }
            val takeNow = waiting?.cal?.takeIf { facts.linked.at >= waiting.at && list.none { it.id == waiting.feed } && phone?.containsKey(it) != false }
            return LinkPlan(rows, stale, memory.copy(links = links, hidden = memory.hidden.intersect(now1.toSet()), taking = memory.taking?.takeIf { it.cal in facts.ticked }, waiting = waiting), takeNow)
        }
    }
}
