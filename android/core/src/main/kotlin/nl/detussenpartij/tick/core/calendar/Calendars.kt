package nl.detussenpartij.tick.core.calendar

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.account.SessionValue
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.logic.Appointment
import nl.detussenpartij.tick.logic.Appointments
import nl.detussenpartij.tick.logic.CalendarFeed
import nl.detussenpartij.tick.logic.CalendarSource
import nl.detussenpartij.tick.logic.CalendarTask
import nl.detussenpartij.tick.logic.TaskRepeat
import java.time.Instant

/**
 * The appointments of the linked calendars as the phone has them (`S` in public/agenda.js).
 *
 * @property loaded the server has answered, now or in an earlier run of the app (its last answer is kept on the phone).
 * @property events the appointments, read-only; null when no calendar is linked (or nothing is known yet).
 * @property sources a name and a colour per calendar when there are two or more; else empty.
 * @property at when the answer came (ms).
 * @property calendars how many calendars are linked, those of the phones among them.
 */
data class CalendarState(
    val loaded: Boolean = false,
    val events: List<Appointment>? = null,
    val sources: Map<String, CalendarSource> = emptyMap(),
    val at: Long? = null,
    val calendars: Int = 0,
) {
    /** A calendar is linked. */
    val linked: Boolean get() = events != null

    /** From which calendar [ev] comes; null with one calendar (`sourceOf`). */
    fun sourceOf(ev: Appointment): CalendarSource? = sources[ev.feed]

    /** The place of [source] among the calendars, from 1: for "Calendar 2" when it has no name. */
    fun numberOf(source: CalendarSource): Int = sources.keys.indexOf(source.id) + 1

    companion object {
        val NONE = CalendarState()
    }
}

/**
 * One linked calendar as the server lists it (`list` in the answer of `POST /api/calendar/refresh`): where it comes
 * from and when that last worked. It never says which login sends it, only the name of the device.
 *
 * @property device the device that sends it; null for a calendar that is linked by its address ([host]).
 * @property sentAt when its appointments last came in well (ms): so far ahead they go. Null: never.
 * @property newest the last sign of life of it (ms), as the server itself measures the silence of a device.
 */
data class LinkedCalendar(val id: String, val name: String, val device: String?, val host: String, val sentAt: Long?, val newest: Long)

/**
 * Everything that is known about the linked calendars, to compare with the calendars on this phone.
 *
 * @property list the linked calendars; null when the server never said (only [Calendars.refresh] with `renew` asks it).
 * @property at when the server said that (ms).
 * @property events the appointments per calendar, by [LinkedCalendar.id].
 * @property eventsAt when those came (ms).
 * @property full the server gave as many appointments as it ever gives: the last ones may be missing.
 */
data class LinkedCalendars(
    val list: List<LinkedCalendar>? = null,
    val at: Long = 0,
    val events: Map<String, List<Appointment>> = emptyMap(),
    val eventsAt: Long = 0,
    val full: Boolean = false,
) {
    companion object {
        val NONE = LinkedCalendars()
    }
}

/** How fetching the appointments ended. */
enum class CalendarLoad {
    /** The server answered; what the phone has is fresh. */
    OK,

    /** This Tick has no linked calendars at all (the server answers 404): nothing to show, nothing to ask again. */
    OFF,

    /** No connection: what the phone had stays. */
    OFFLINE,

    /** The server failed or said no: what the phone had stays. */
    FAILED,
}

/** Requests the server has to answer now, each piece of work for one login; see `TickRepository.online`. */
internal interface OnlineCall {
    /** One request. [done] gets the answer, with the login it is of: what is kept of it is written for that login only. */
    suspend operator fun invoke(method: String, path: String, body: JsonObject?, done: suspend SessionMark.(ApiResult.Ok) -> Int): Online

    /** As [invoke], for an answer that can take long: the AI has to think. */
    suspend fun patient(method: String, path: String, done: suspend SessionMark.(ApiResult.Ok) -> Int): Online = invoke(method, path, null, done)

    /** Several steps that belong together: all of them for the login that was there at the start (`Sessions.work`). */
    suspend fun <T> work(block: suspend (SessionMark) -> T): T
}

/**
 * The linked calendars of the feature `calendar`: the server's last answer is kept on the phone, so the Calendar opens
 * at once and also shows the appointments without a connection (the web app keeps them in memory only).
 *
 * The answer is one named value of the store ([KEY]), next to whose account it is: an answer of another account is
 * never shown. Logging out removes it with the rest of the store. Get it with `TickRepository.calendars`.
 */
class Calendars internal constructor(
    private val store: LocalStore,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val online: OnlineCall,
    sessions: Sessions,
) {
    /** What the phone has; a new value only when it really changed, so a refresh that brings nothing new redraws nothing. */
    val state: Flow<CalendarState> =
        combine(store.meta(KEY), store.meta(Meta.OWNER)) { kept, owner -> read(kept, owner) }.distinctUntilChanged().flowOn(io)

    /** The linked calendars with where they come from; see [LinkedCalendars]. */
    val linked: Flow<LinkedCalendars> =
        combine(store.meta(KEY), store.meta(Meta.OWNER)) { kept, owner -> linked(kept, owner) }.distinctUntilChanged().flowOn(io)

    private val last = SessionValue<CalendarLoad?>(sessions, null)

    /**
     * How the last fetch since the app started ended; null before the first. After [CalendarLoad.OFFLINE] or
     * [CalendarLoad.FAILED] what [state] gives may be old, and a screen says so.
     */
    val lastLoad: StateFlow<CalendarLoad?> = last.flow

    /**
     * Fetches the appointments (`loadBusy` in agenda.js). With [renew] the server first fetches the calendars that are
     * out of date itself (`POST /api/calendar/refresh`: opening the screen, pulling down); without, it gives what it
     * has (`GET /api/calendar/events`). Any failure leaves what the phone had.
     */
    suspend fun refresh(renew: Boolean = true): CalendarLoad = online.work { mark ->
        val res = if (renew) online("POST", "/api/calendar/refresh", JsonObject(emptyMap())) { keep(this, it) } else online("GET", "/api/calendar/events", null) { keep(this, it) }
        when (res) {
            is Online.Ok -> CalendarLoad.OK
            Online.Offline -> CalendarLoad.OFFLINE
            is Online.Refused -> if (res.key == "err.not_found") CalendarLoad.OFF else CalendarLoad.FAILED
        }.also { last.set(mark, it) }
    }

    /**
     * Marks every appointment with this [title] as "doesn't count as busy", or takes that back (`setFreeTitle`:
     * `PUT /api/calendar/free`). Only with a connection; the answer is the new state of all appointments.
     */
    suspend fun setFree(title: String, free: Boolean): Online = online("PUT", "/api/calendar/free", buildJsonObject {
        put("title", title)
        put("free", free)
    }) { keep(this, it) }

    /**
     * Removes the linked calendar [id] that another device sent (`DELETE /api/calendar/feeds/:id`). Only a server that
     * says `calendarUnlink` lets the app do that, and only when that device has been silent for two days
     * ([SILENT_MS]); any other time it refuses with `err.calendar_phone_active` and nothing changes. A calendar that is
     * not there (any more) is what was asked for.
     */
    suspend fun unlink(id: String): Online {
        val res = online("DELETE", "/api/calendar/feeds/$id", null) { 1 }
        return if (res is Online.Refused && res.key == "err.not_found") Online.Ok() else res
    }

    private suspend fun keep(mark: SessionMark, res: ApiResult.Ok): Int {
        val whole = res.obj ?: return 0
        if (whole["feeds"] !is JsonArray) return 0
        val answer = JsonObject(whole - "list")
        val now = clock()
        store.write(mark) { tx ->
            val owner = tx.meta(Meta.OWNER) ?: return@write
            val before = parse(tx.meta(KEY))
            // Only a refresh says where the calendars come from; what an earlier one said stays, with when that was.
            val mine = before?.takeIf { it.text("owner") == owner }
            val list = whole["list"] as? JsonArray
            // The same answer again: only the moment moves on, and that at most once a while (a write wakes every reader).
            if (before?.text("owner") == owner && before.child("answer") == answer && (list == null || before["list"] == list) && now - (before.number("at")?.toLong() ?: 0L) < TOUCH_MS) return@write
            tx.setMeta(KEY, buildJsonObject {
                put("owner", owner)
                put("at", now)
                put("answer", answer)
                (list ?: mine?.get("list") as? JsonArray)?.let { put("list", it) }
                (if (list != null) now else mine?.number("listAt")?.toLong())?.let { put("listAt", it) }
            }.toString())
        }
        return 1
    }

    companion object {
        /** The named value of the store the answer is kept under. */
        const val KEY = "calendar"

        /** What the phone has is this old: time to ask again (`STALE_MS`). */
        const val STALE_MS = 15 * 60_000L

        private const val TOUCH_MS = 60_000L

        /** So many appointments the server gives at most (`eventsOf` in src/calendar.ts). */
        const val MAX_EVENTS = 2000

        /**
         * So long without a word a device counts as silent (`PHONE_SILENT_MS` in src/calendar.ts): two days, and the
         * hour the server's moment may lag while nothing in the calendar changed.
         */
        const val SILENT_MS = 49 * 3_600_000L

        /** The kept answer as [linked] gives it; nothing when it is of another account than [owner]. */
        fun linked(kept: String?, owner: String?): LinkedCalendars {
            val o = parse(kept) ?: return LinkedCalendars.NONE
            if (owner == null || o.text("owner") != owner) return LinkedCalendars.NONE
            val answer = o.child("answer") ?: return LinkedCalendars.NONE
            // A calendar that is gone from the newest answer is gone, also when the list is of before that.
            val there = (answer["feeds"] as? JsonArray).orEmpty().mapNotNullTo(HashSet()) { (it as? JsonObject)?.text("id") }
            fun at(f: JsonObject, name: String) = IsoTime.parse(f.text(name))?.toEpochMilli()
            val list = (o["list"] as? JsonArray)?.mapNotNull { el ->
                val f = el as? JsonObject ?: return@mapNotNull null
                val id = f.text("id")?.takeIf { it in there } ?: return@mapNotNull null
                val made = at(f, "created_at") ?: 0
                val ok = at(f, "ok_at")
                val fetched = at(f, "fetched_at")
                if (f.text("source") == "phone") LinkedCalendar(id, f.text("name").orEmpty(), f.text("device").orEmpty(), "", ok, listOfNotNull(ok, fetched, made).max())
                // An address that was fetched well and had nothing new only gets a new `fetched_at` (`storeEvents`).
                else (if (f.text("status") == "ok") listOfNotNull(ok, fetched).maxOrNull() else ok).let { well ->
                    LinkedCalendar(id, f.text("name").orEmpty(), null, f.text("host").orEmpty(), well, well ?: made)
                }
            }
            val events = appointments(answer)
            return LinkedCalendars(list, o.number("listAt")?.toLong() ?: 0, events.groupBy { it.feed }, o.number("at")?.toLong() ?: 0, events.size >= MAX_EVENTS)
        }

        private fun appointments(answer: JsonObject): List<Appointment> = (answer["events"] as? JsonArray).orEmpty().mapNotNull { el ->
            val e = el as? JsonObject ?: return@mapNotNull null
            val start = IsoTime.parse(e.text("start")) ?: return@mapNotNull null
            val end = IsoTime.parse(e.text("end")) ?: return@mapNotNull null
            Appointment(e.text("feed").orEmpty(), e.text("title").orEmpty(), start, end, e.flag("allDay") == true, e.flag("free") == true, info = e.flag("info") == true)
        }

        /** The kept answer as the screens use it; nothing when it is of another account than [owner]. */
        fun read(kept: String?, owner: String?): CalendarState {
            val o = parse(kept) ?: return CalendarState.NONE
            if (owner == null || o.text("owner") != owner) return CalendarState.NONE
            return state(o.child("answer") ?: return CalendarState.NONE, o.number("at")?.toLong())
        }

        /** The server's answer (`feeds`, `events`, `freeTitles`) as the app shows it (`take` in agenda.js). */
        fun state(answer: JsonObject, at: Long?): CalendarState {
            val feeds = (answer["feeds"] as? JsonArray).orEmpty().mapNotNull { el ->
                val f = el as? JsonObject ?: return@mapNotNull null
                CalendarFeed(f.text("id") ?: return@mapNotNull null, f.text("name"), f.number("color"), f.text("color"), f.flag("info") == true)
            }
            val events = appointments(answer)
            val marked = (answer["freeTitles"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            return CalendarState(true, Appointments.take(feeds, events, marked), Appointments.sources(feeds), at, feeds.size)
        }

        private fun parse(json: String?): JsonObject? = try {
            json?.let { TickJson.parseToJsonElement(it) as? JsonObject }
        } catch (_: Exception) {
            null
        }
    }
}

/** A task as the calendar sums see it (`TaskCalendar`): its reminder and its rhythm as moments. */
class TaskOnCalendar(val task: Task) : CalendarTask {
    override val title: String get() = task.title
    override val remindAt: Instant? get() = task.remindAt
    override val done: Boolean get() = task.done
    override val deleted: Boolean get() = task.deleted
    override val condWait: Boolean get() = task.condWait
    override val repeat: TaskRepeat? = task.repeat?.let { TaskRepeat(it.rule, IsoTime.parse(it.start), IsoTime.parse(it.at), it.ownersZone) }
}
