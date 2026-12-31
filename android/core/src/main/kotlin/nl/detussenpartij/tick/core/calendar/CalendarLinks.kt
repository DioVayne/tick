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

/**
 * What the phone remembers about its calendars that are in Tick through something else ([LinkPlan]); of one login.
 *
 * @property mine the linked calendars that this login sent and that the server's last list still names. A calendar that
 *   was just unticked stands in that list until the next one; without this it would be taken for one of another app.
 * @property same the linked calendars that a calendar of this phone was found to be, when there is more than one: for
 *   counting it once without reading the phone's calendar.
 * @property namesakes the calendars of this phone whose name is there more than once.
 */
data class LinkMemory(
    val links: Map<String, Link> = emptyMap(),
    val hidden: Set<String> = emptySet(),
    val taking: Taking? = null,
    val waiting: Waiting? = null,
    val mine: Set<String> = emptySet(),
    val same: Map<String, Set<String>> = emptyMap(),
    val namesakes: Set<String> = emptySet(),
) {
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
        put("hidden", array(hidden))
        put("mine", array(mine))
        put("same", JsonObject(same.mapValues { array(it.value) }))
        put("namesakes", array(namesakes))
        taking?.let { t -> put("taking", buildJsonObject { put("cal", t.cal); put("feed", t.feed); put("added", t.added); put("tried", t.tried); put("refused", t.refused); put("sent", t.sent) }) }
        waiting?.let { w -> put("waiting", buildJsonObject { put("cal", w.cal); put("feed", w.feed); put("at", w.at); put("asked", w.asked) }) }
    }.toString()

    companion object {
        private fun array(of: Set<String>) = JsonArray(of.map(::JsonPrimitive))
        private fun strings(of: Any?): Set<String> = (of as? JsonArray).orEmpty().mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.contentOrNull }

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
                strings(o["hidden"]),
                o.child("taking")?.let { t -> Taking(t.text("cal") ?: return@let null, t.text("feed") ?: return@let null, t.flag("added") == true, t.number("tried")?.toLong() ?: 0, t.flag("refused") == true, t.flag("sent") == true) },
                o.child("waiting")?.let { w -> Waiting(w.text("cal") ?: return@let null, w.text("feed") ?: return@let null, w.number("at")?.toLong() ?: 0, w.number("asked")?.toLong() ?: 0) },
                strings(o["mine"]),
                o.child("same").orEmpty().mapValues { strings(it.value) }.filterValues { it.isNotEmpty() },
                strings(o["namesakes"]),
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
 * @property proof how sure it is that the two are one calendar; less than certain only for [Kind.TWICE].
 * @property missing so many appointments of this phone are not in the other one; [apart] when they have not been in Tick
 *   for a while. With [Kind.TWICE] they are in Tick, from this phone alone.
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
    val proof: Proof = Proof.CERTAIN,
) {
    /**
     * There twice, and this phone's one is the one to take away: the other one is alive. When that one went silent it is
     * the other way around ([take]).
     */
    val mayLeave: Boolean get() = kind == Kind.TWICE && silentDays == null && !sinceLogin && !taking && !failed

    enum class Proof {
        /** Everything was the same ([SameCalendar.match]). */
        CERTAIN,

        /** [SameCalendar.likely]. */
        LIKELY,

        /** Only the name is the same: the appointments are others. */
        NAME,
    }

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
 *
 * One that this phone sends itself is also said to be there twice when that is only likely ([SameCalendar.likely]). That
 * is not remembered: it is worked out anew each time, also without the phone's calendar.
 *
 * @property maybe calendars of this phone that are not sent and not recognised, while another app on this phone sends one
 *   of the same name: said next to the switch and nothing more.
 * @property extra so many linked calendars are there for the second time (or more).
 */
class LinkPlan private constructor(
    val rows: Map<String, CalendarLink>,
    val stale: List<StaleCalendar>,
    val memory: LinkMemory,
    val takeNow: String?,
    val maybe: Map<String, Via> = emptyMap(),
    val extra: Int = 0,
) {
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
            // Ticked, and as far as is known in Tick from this phone. The phone's own notes are not enough for that: it can
            // be unlinked on the computer, which a list of the server from after those notes shows.
            val ids = list.mapTo(HashSet()) { it.id }
            val mine = facts.own.orEmpty().values.toSet() + memory.mine.intersect(ids)
            val sends = facts.ticked.filterTo(HashSet()) { cal ->
                if (facts.own == null) memory.taking?.cal != cal else facts.own[cal]?.let { it in ids || facts.linked.at < facts.ownAt } == true
            }
            val known = memory.links.values.mapTo(HashSet()) { it.feed }
            val others = list.filter { it.id !in mine && (it.id in known || !(unsure && it.device == facts.device)) }
            val byId = others.associateBy { it.id }
            val all = if (fresh && facts.phone != null) SameCalendar.matches(facts.phone, others, facts.linked, now) else null
            val matches = all.orEmpty().mapValues { (_, of) -> of.maxBy { it.newest } }
            val phone = facts.phone?.associateBy { it.id }
            val namesakes = facts.phone?.groupBy { it.name.trim() }?.values?.filter { it.size > 1 }?.flatten()?.mapTo(LinkedHashSet()) { it.id } ?: memory.namesakes
            val owned = facts.own.orEmpty().filterKeys { it in sends }.mapNotNull { (cal, id) -> list.firstOrNull { it.id == id }?.let { cal to it } }.toMap()
            val remembered = memory.links.mapValues { it.value.feed }
            // The one of another calendar already.
            fun taken(id: String, but: String) = matches.any { it.key != but && it.value.id == id } || remembered.any { it.key != but && it.value == id && phone?.containsKey(it.key) != false }
            val likely = SameCalendar.likely(owned, others, facts.linked, now, facts.device, namesakes, remembered)
                .mapValues { (cal, of) -> of.filter { !taken(it.other.id, cal) } }

            // The clock of the server, as far as it can be seen: the phone's own may be behind.
            val clock = maxOf(facts.linked.at, list.maxOfOrNull { it.newest } ?: 0)
            fun silent(newest: Long): Int? = (clock - newest).takeIf { it >= Calendars.SILENT_MS }?.let { (it / DAY).toInt() }

            val links = LinkedHashMap<String, LinkMemory.Link>()
            val rows = LinkedHashMap<String, CalendarLink>()
            for (cal in (phone?.keys ?: (memory.links.keys + owned.keys))) {
                val before = memory.links[cal]
                val ticked = cal in facts.ticked
                val taking = memory.taking?.takeIf { it.cal == cal }
                val found = matches[cal]
                var feed = found ?: before?.let { byId[it.feed] }
                var missing = 0
                if (feed != null && found == null) {
                    val entry = phone?.get(cal)
                    missing = (if (fresh && entry != null) SameCalendar.missing(entry, feed, facts.linked, now) else null) ?: before!!.missing
                }
                var proof = CalendarLink.Proof.CERTAIN
                var keep = true
                // This phone sends it, and that it is there twice is not certain (any more).
                if (cal in sends && taking == null && (feed == null || missing > 0)) {
                    val like = likely[cal].orEmpty().let { of -> of.firstOrNull { it.other.id == feed?.id } ?: of.firstOrNull() } ?: continue
                    proof = if (like.apart) CalendarLink.Proof.NAME else CalendarLink.Proof.LIKELY
                    // It was certain once, and one appointment more does not make it another calendar.
                    keep = like.other.id == feed?.id && !like.apart
                    feed = like.other
                    missing = like.missing
                }
                if (feed == null) {
                    // It is in Tick from this phone; or nothing was ever known.
                    if (before == null || cal in sends) continue
                    links[cal] = before
                    rows[cal] = CalendarLink(CalendarLink.Kind.GONE, before.feed, before.name, before.via, before.via.device == facts.device, unsent = ticked)
                    continue
                }
                // Sent from here they are in Tick, so there is nothing to wait for.
                val since = if (missing > 0 && cal !in sends) before?.since ?: now else null
                val via = Via(feed.device, feed.host)
                if (keep) links[cal] = LinkMemory.Link(feed.id, feed.name, via, missing, since)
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
                    // Not silent long enough for the server: by hand it can be done at once. What is only likely is never
                    // removed with one tap either.
                    take = if (days == null) Take.PAGE.takeIf { fell && cal !in sends } else if (may && silent(device!!) != null && proof == CalendarLink.Proof.CERTAIN) Take.TAP else Take.PAGE,
                    takeFrom = if (days == null && may) device!! + Calendars.SILENT_MS else null,
                    missing = missing,
                    apart = since != null && now - since >= APART_MS,
                    failed = taking?.refused == true,
                    unsent = ticked && cal !in sends,
                    taking = taking != null,
                    proof = proof,
                )
            }
            val told = rows.values.mapTo(HashSet()) { it.feed }
            val stale = others.filter { it.id !in told && !(unsure && it.device == facts.device) }
                .mapNotNull { f -> silent(f.newest)?.let { StaleCalendar(f.id, f.name, Via(f.device, f.host), it) } }

            val maybe = facts.phone.orEmpty().filter { it.id !in facts.ticked && it.id !in rows }.mapNotNull { cal ->
                SameCalendar.sameNameHere(cal, facts.phone.orEmpty(), others, facts.device)?.takeIf { it.id !in told }?.let { cal.id to Via(it.device, it.host) }
            }.toMap()

            // One calendar, more than once in Tick: what was equal, and what this phone sends beside another one.
            val same = (all?.mapValues { (_, of) -> of.mapTo(LinkedHashSet()) { it.id } } ?: memory.same.mapValues { it.value.intersect(ids) }).filterValues { it.size > 1 }
            val groups = (same.keys + rows.keys + owned.keys).map { cal ->
                same[cal].orEmpty() + listOfNotNull(rows[cal]?.feed, owned[cal]?.id) + likely[cal].orEmpty().map { it.other.id }
            }

            // "Leave it" holds for as long as it goes on; when it starts again it is said again.
            val now1 = rows.values.filter { it.silentDays != null }.map { it.feed } + stale.map { it.feed } + rows.values.filter { it.missing > 0 }.map { APART + it.feed }
            val waiting = memory.waiting?.takeIf { now - it.at in 0..WAIT_MS && it.cal !in sends }
            val takeNow = waiting?.cal?.takeIf { facts.linked.at >= waiting.at && list.none { it.id == waiting.feed } && phone?.containsKey(it) != false }
            val kept = memory.copy(
                links = links, hidden = memory.hidden.intersect(now1.toSet()), taking = memory.taking?.takeIf { it.cal in facts.ticked }, waiting = waiting,
                mine = mine, same = same, namesakes = namesakes,
            )
            return LinkPlan(rows, stale, kept, takeNow, maybe, surplus(groups.map { it.intersect(ids) }))
        }

        /** How many fewer there are when all of a group are one, also over groups that have something in common. */
        private fun surplus(groups: List<Set<String>>): Int {
            val merged = ArrayList<Set<String>>()
            for (group in groups) {
                val (touching, apart) = merged.partition { it.any(group::contains) }
                merged.clear()
                merged += apart
                merged += touching.fold(group) { all, one -> all + one }
            }
            return merged.sumOf { (it.size - 1).coerceAtLeast(0) }
        }
    }
}
