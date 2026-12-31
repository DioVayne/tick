package nl.detussenpartij.tick

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.calendar.CalendarLink
import nl.detussenpartij.tick.core.calendar.CalendarLoad
import nl.detussenpartij.tick.core.calendar.Entry
import nl.detussenpartij.tick.core.calendar.LinkFacts
import nl.detussenpartij.tick.core.calendar.LinkMemory
import nl.detussenpartij.tick.core.calendar.LinkPlan
import nl.detussenpartij.tick.core.calendar.OnPhone
import nl.detussenpartij.tick.core.calendar.SameCalendar
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.data.TickRepository
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId

/**
 * The calendars of this phone that are in Tick already through something else (another phone, the old app, an address):
 * reads what [LinkPlan] needs, keeps what it remembers, and takes a calendar over from a device that went silent.
 *
 * The appointments of all calendars on the phone are read for this, also of the ones that are not ticked. That stays on
 * the phone: what goes to the server is only what [PhoneCal] sends, the ticked ones. All of it for the login of the
 * moment it starts, and off the main thread.
 */
internal object PhoneCalLinks {
    private const val TAG = "Tick"

    /** The server's yes to removing the calendar of a silent device (`calendarUnlink` in `/config.js`). */
    const val UNLINK_FLAG = "calendarUnlink"

    /** Opening the page asks the server again when what the phone has is older than this. */
    const val STALE_MS = 5 * 60_000L

    /** What did not work is tried again by itself at most this often. */
    private const val AGAIN_MS = 14 * 60_000L

    private val ownRounds = MutableStateFlow(0)
    private val rounds = MutableStateFlow(0)

    /** Goes up when the server said that other calendars are of this login than before: time to compare again. */
    val ownChanges: StateFlow<Int> = ownRounds.asStateFlow()

    /** Goes up when something else is remembered or [ownChanges] does: what [known] says may be different. */
    val changes: StateFlow<Int> = rounds.asStateFlow()

    /** See [ownChanges]; from [Prefs]. */
    fun ownChanged() {
        ownRounds.update { it + 1 }
        rounds.update { it + 1 }
    }

    /** One change of what is remembered at a time. */
    private val lock = Mutex()

    private suspend fun <T> ours(context: Context, work: suspend (Context) -> T): T {
        val app = context.applicationContext
        return withContext(Dispatchers.IO) { withContext(LegacyTasks.mark(app)) { work(app) } }
    }

    private fun memory(c: Context) = LinkMemory.of(Prefs.phoneCalsLinks(c))

    private fun ticked(c: Context): Set<String> = PhoneCalPlan.split(Prefs.phoneCals(c))

    /** Which linked calendars this login sends; null when the server did not say that for the ticks of now. */
    private fun own(c: Context): Map<String, String>? {
        val own = try {
            JSONObject(Prefs.phoneCalsOwn(c) ?: return null).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
        } catch (_: JSONException) {
            return null
        }
        return own.takeIf { Prefs.phoneCalsDirty(c) || own.keys.containsAll(ticked(c)) }
    }

    /** The calendars on the phone, with the appointments as the server would keep them; null when they cannot be read. */
    private fun phone(c: Context, zone: ZoneId): List<OnPhone>? {
        if (!PhoneCal.permitted(c)) return null
        return try {
            PhoneCal.all(c).map { cal -> OnPhone(cal.id, cal.name, cal.events.map { entry(it, zone) }, cut = cal.events.size >= PhoneCalPlan.MAX_EVENTS) }
        } catch (e: Exception) {
            Log.w(TAG, "Agenda's van de telefoon vergelijken mislukt: ${e.javaClass.simpleName}")
            null
        }
    }

    /** What [PhoneCalPlan.event] made for the server, as the server keeps it. */
    internal fun entry(e: JSONObject, zone: ZoneId): Entry =
        if (e.getBoolean("allDay")) SameCalendar.days(e.getString("title"), LocalDate.parse(e.getString("start")), LocalDate.parse(e.getString("end")), zone)
        else Entry(SameCalendar.title(e.getString("title")), e.getLong("start"), e.getLong("end"), false)

    private suspend fun facts(c: Context, repo: TickRepository, now: Long, phone: List<OnPhone>?) = LinkFacts(
        now = now,
        linked = repo.calendars.linked.first(),
        phone = phone,
        ticked = ticked(c),
        own = own(c),
        device = DeviceStatus.deviceName(Build.MANUFACTURER, Build.MODEL),
        loginAt = Prefs.phoneCalsLogin(c).takeIf { it > 0 },
        // A key of the app itself: a login from the old app may not do it (`sessionOrApp` in src/guards.ts).
        mayUnlink = repo.serverConfig.first().flag(UNLINK_FLAG) && repo.appLogin.value,
        ownAt = Prefs.phoneCalsSent(c),
    )

    /** What was known the last time: at once, without reading an appointment or asking the server. */
    suspend fun known(context: Context, repo: TickRepository, now: Long): LinkPlan = ours(context) { c -> LinkPlan.of(memory(c), facts(c, repo, now, null)) }

    /**
     * Compares the calendars of the phone with what the phone has of the server, and remembers the outcome. Asks the
     * server nothing. [onlyKnown]: does nothing with calendars that were never recognised, and then does not read the
     * phone's calendar at all (the Calendar, which only says what is wrong).
     */
    suspend fun check(context: Context, repo: TickRepository, now: Long, onlyKnown: Boolean = false): LinkPlan = ours(context) { c ->
        val zone = repo.timeZone.first()
        val phone = if (onlyKnown && memory(c).links.isEmpty()) null else phone(c, zone)
        val plan = lock.withLock {
            val before = memory(c)
            LinkPlan.of(before, facts(c, repo, now, phone)).also {
                if (it.memory != before) {
                    Prefs.setPhoneCalsLinks(c, it.memory.text())
                    rounds.update { n -> n + 1 }
                }
            }
        }
        // Unlinked on the page Linked calendars, by somebody who wanted this phone to take over: it does, now.
        // To the end, also when the screen looks anew meanwhile: sending alone makes it do that ([ownChanges]).
        val cal = plan.takeNow
        if (cal == null) plan else withContext(NonCancellable) {
            if (!use(c, cal)) return@withContext plan
            PhoneCal.sync(c)
            repo.calendars.refresh()
            lock.withLock { LinkPlan.of(memory(c), facts(c, repo, now, phone)) }
        }
    }

    /**
     * Asks the server again where the calendars come from, when what the phone has is older than [maxAge] (0: always).
     * At most one request.
     */
    suspend fun renew(context: Context, repo: TickRepository, now: Long, maxAge: Long = STALE_MS) = ours(context) { c ->
        val linked = repo.calendars.linked.first()
        if (memory(c).waiting != null) askWaiting(c, repo, now)
        else if (linked.list == null || now - linked.at !in 0 until maxAge) repo.calendars.refresh()
    }

    /** Ticks [cal], in one step with forgetting that somebody was waiting for it. False: there are ten already. */
    private suspend fun use(c: Context, cal: String): Boolean = lock.withLock {
        val on = ticked(c)
        val room = cal in on || on.size < PhoneCalPlan.MAX_CALENDARS
        Prefs.setPhoneCalsAndLinks(c, PhoneCalPlan.join(if (room) on + cal else on), memory(c).copy(waiting = null).text())
        room
    }

    private suspend fun change(context: Context, how: (LinkMemory) -> LinkMemory) = ours(context) { c -> lock.withLock { Prefs.setPhoneCalsLinks(c, how(memory(c)).text()) } }

    /** "Leave it": [key] ([nl.detussenpartij.tick.core.calendar.CalendarNotice.key]) is not said on the Calendar any more. */
    suspend fun hide(context: Context, key: String) = change(context) { it.copy(hidden = it.hidden + key) }

    /** "Leave it" for a calendar that fell away: it is an ordinary calendar again. */
    suspend fun forget(context: Context, cal: String) = change(context) { it.copy(links = it.links - cal, waiting = null) }

    /**
     * "No longer from this phone": unticks [cal], in one step with forgetting that this phone would take it over, so
     * nothing ticks it again by itself. The other one stays. Sending it is up to the caller ([LegacyPhone.sendPhoneCals]).
     *
     * Only when the server says at this very moment that the other one, [feed], is there: what the page shows may be a
     * few minutes old, and when the other app was just removed this phone's one is the last.
     */
    suspend fun leave(context: Context, repo: TickRepository, cal: String, feed: String): Left = ours(context) { c ->
        if (repo.calendars.refresh() != CalendarLoad.OK) return@ours Left.NOT_ASKED
        if (repo.calendars.linked.first().list.orEmpty().none { it.id == feed }) return@ours Left.LAST
        lock.withLock {
            val memory = memory(c)
            Prefs.setPhoneCalsAndLinks(c, PhoneCalPlan.join(ticked(c) - cal), memory.copy(taking = memory.taking?.takeIf { it.cal != cal }, waiting = memory.waiting?.takeIf { it.cal != cal }).text())
        }
        Left.DONE
    }

    /** How "No longer from this phone" went. */
    enum class Left {
        /** This phone's one is unticked, and the other one is there. */
        DONE,

        /** The other one is gone already, so this one stays. */
        LAST,

        /** The server could not be asked; nothing changed. */
        NOT_ASKED,
    }

    /** Somebody goes to unlink [link] on the page Linked calendars, for this phone to take [cal] over. */
    suspend fun waitFor(context: Context, cal: String, link: CalendarLink, now: Long) = change(context) { it.copy(waiting = LinkMemory.Waiting(cal, link.feed, now)) }

    /**
     * Back from the page Linked calendars. That page lies over the settings of the calendars, so those do not notice it
     * themselves. When a calendar is waited for ([waitFor]) the server has to say where the calendars come from now:
     * only that answer lets this phone take over (see [check], by the screen under the page). Without an answer the
     * next round of the sync asks it. Otherwise the appointments are enough. One request.
     */
    suspend fun backFromPage(context: Context, repo: TickRepository, now: Long) = ours(context) { c ->
        if (memory(c).waiting == null) repo.calendars.refresh(renew = false) else askWaiting(c, repo, now)
    }

    /** Asks the server for the calendar that is waited for, and keeps when; without a connection it was not asked. */
    private suspend fun askWaiting(c: Context, repo: TickRepository, now: Long) {
        val asked = if (repo.calendars.refresh() == CalendarLoad.OFFLINE) 0 else now
        change(c) { m -> m.copy(waiting = m.waiting?.copy(asked = asked)) }
    }

    /** How taking over went. */
    enum class Taken {
        /** This phone sends it, and the calendar of the other device is gone. */
        DONE,

        /** There are ten calendars of this phone in Tick already; nothing changed. */
        TOO_MANY,

        /** It could not be sent now. The tick stays; it is sent, and only then the other one goes, at the next refresh. */
        NOT_SENT,

        /** This phone sends it, but there was no answer to removing the other one: tried again by itself. */
        LATER,

        /** The other device turned out to be alive: a tick that was set for this is gone again. */
        AWAKE,

        /** Unticked by hand or unlinked meanwhile: the other one stays. */
        CALLED_OFF,

        /** The server would not remove it. It is there twice, and the page says so and keeps offering it. */
        REFUSED,
    }

    /**
     * "From this phone from now on": first this phone sends [cal], and only when that is in Tick the calendar [feed] of
     * the other device goes. What has to happen is written down in one step with the tick, so an app that is stopped
     * anywhere in between does the rest at the next refresh ([afterSync]).
     */
    suspend fun take(context: Context, repo: TickRepository, cal: String, feed: String): Taken = ours(context) { c ->
        lock.withLock {
            val on = ticked(c)
            if (cal !in on && on.size >= PhoneCalPlan.MAX_CALENDARS) return@ours Taken.TOO_MANY
            val before = memory(c)
            val added = before.taking?.takeIf { it.cal == cal && it.feed == feed }?.added ?: (cal !in on)
            val memory = before.copy(taking = LinkMemory.Taking(cal, feed, added), waiting = null).text()
            if (cal in on) Prefs.setPhoneCalsLinks(c, memory) else Prefs.setPhoneCalsAndLinks(c, PhoneCalPlan.join(on + cal), memory)
            finish(c, repo)
        }.also { repo.calendars.refresh() }
    }

    /**
     * Does what [LinkMemory.Taking] says. The calendar of the other device only goes when the server has said in this
     * very attempt that it has the one of this phone: what the phone noted earlier does not count, because it can be
     * unlinked on the computer meanwhile. So at worst a calendar is there twice, with a warning, and never not at all.
     */
    private suspend fun finish(c: Context, repo: TickRepository): Taken {
        var taking = memory(c).taking ?: return Taken.DONE
        fun keep(t: LinkMemory.Taking?) = Prefs.setPhoneCalsLinks(c, memory(c).copy(taking = t).text())
        // Unticked by hand, or unlinked on the computer after it was sent: the other one stays.
        fun off() = Taken.CALLED_OFF.also { keep(null) }
        if (taking.cal !in ticked(c)) return off()
        // As an ordinary sending when the ticks did not change, so what else was unlinked on the computer stays away.
        var there = PhoneCal.send(c, true) ?: return Taken.NOT_SENT
        if (taking.cal !in there) {
            // The ticks were changed by hand just now, or it was sent before and is gone since.
            if (Prefs.phoneCalsDirty(c) || taking.sent) return off()
            // Unlinked before the tap, and the tap asks for it: ticked anew, which does bring it back.
            val on = ticked(c)
            if (on.size >= PhoneCalPlan.MAX_CALENDARS) return off()
            taking = taking.copy(added = true)
            Prefs.setPhoneCalsAndLinks(c, PhoneCalPlan.join(on + taking.cal), memory(c).copy(taking = taking).text())
            there = PhoneCal.send(c, true) ?: return Taken.NOT_SENT
            if (taking.cal !in there) return off()
        }
        if (taking.cal !in ticked(c)) return off()
        taking = taking.copy(sent = true)
        keep(taking)
        val res = repo.calendars.unlink(taking.feed)
        return when {
            // What is remembered of the other one goes when the server's list shows this phone's own (LinkPlan).
            res is Online.Ok || (res is Online.Refused && res.key == "err.calendar_this_phone") -> Taken.DONE.also { keep(null) }
            res is Online.Refused && res.key == "err.calendar_phone_active" -> {
                if (taking.added) {
                    // Only ticked for this: it goes again, so nothing stays doubled. When that cannot be sent now, the
                    // next refresh does it, as with every tick that is taken away.
                    Prefs.setPhoneCalsAndLinks(c, PhoneCalPlan.join(ticked(c) - taking.cal), memory(c).copy(taking = null).text())
                    PhoneCal.sync(c)
                } else keep(null)
                Taken.AWAKE
            }
            res is Online.Refused && !res.passing -> Taken.REFUSED.also { keep(taking.copy(refused = true)) }
            else -> Taken.LATER
        }
    }

    /** After a round of the sync, before the ordinary sending (which would untick what was unlinked): what was left of taking a calendar over. Nothing at all when nobody is doing that. */
    suspend fun afterSync(context: Context, now: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        val memory = memory(app)
        if (memory.taking == null && memory.waiting == null) return
        if (!Features.on(app, Features.PHONECAL)) return
        try {
            val repo = LegacyTasks.of(app).repository()
            ours(app) { c ->
                val done = lock.withLock {
                    val m = memory(c)
                    val taking = m.taking?.takeIf { !it.refused && now - it.tried !in 0 until AGAIN_MS } ?: return@withLock false
                    Prefs.setPhoneCalsLinks(c, m.copy(taking = taking.copy(tried = now)).text())
                    finish(c, repo) in setOf(Taken.DONE, Taken.AWAKE, Taken.CALLED_OFF)
                }
                if (done) repo.calendars.refresh()
                if (memory(c).waiting?.let { now - it.asked !in 0 until AGAIN_MS } == true) {
                    askWaiting(c, repo, now)
                    check(c, repo, now)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Agenda overnemen", e)
        }
    }

    /** Somebody logged in here: what another app of this phone sent last before that is most likely of an app that is gone. */
    fun loggedIn(context: Context) = Prefs.setPhoneCalsLogin(context.applicationContext, System.currentTimeMillis())
}
