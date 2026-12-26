package nl.detussenpartij.tick.core.settings

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.account.SessionValue
import nl.detussenpartij.tick.core.account.SessionLock
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.WebConfig
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.logic.DefaultTime
import nl.detussenpartij.tick.logic.Lapse
import nl.detussenpartij.tick.logic.WeekStart
import java.time.LocalTime

/** May the app change the settings of the account, on this Tick and with this login? */
enum class SettingsAccess {
    /** Yes. */
    OK,

    /**
     * Not with this login: it was made before the app got a key of its own kind, or with a pasted key. Logging in
     * again gives a key that may (the "log in again" of `core/web`).
     */
    NEEDS_LOGIN,

    /** This Tick does not take settings from the app (an older server): they are changed in the browser. */
    WEB_ONLY,
}

/** Can a row of an account setting be changed right now, and if not, what the screen says about it. */
enum class SettingsGate {
    /** Yes. */
    OPEN,

    /** The server could not be asked: the rows show what the phone has, with "can only be changed while online". */
    OFFLINE,

    /** See [SettingsAccess.NEEDS_LOGIN]: read-only, with "log in again to change this" and its button. */
    NEEDS_LOGIN,

    /** See [SettingsAccess.WEB_ONLY]: read-only, with "only in your browser". */
    WEB_ONLY;

    companion object {
        fun of(access: SettingsAccess, reachable: Boolean): SettingsGate = when (access) {
            SettingsAccess.NEEDS_LOGIN -> NEEDS_LOGIN
            SettingsAccess.WEB_ONLY -> WEB_ONLY
            SettingsAccess.OK -> if (reachable) OPEN else OFFLINE
        }
    }
}

/**
 * The settings of the account the app has rows of its own for: the block "Time" of the web app's Settings
 * (`paintLangTime` in public/settingsview.js), the daily reminder of overdue tasks (`overdueRow`), and the ones that
 * belong to a feature: the party of a tick, driving mode and Tidy up (`celebrationRow`, `driveRow`, `managerRow`).
 *
 * @property timeZone the time zone as the server has it (`Europe/Amsterdam`); null until the server said.
 * @property reminderTime the time a date without a time gets.
 * @property dayReset when a repeating task that still waits lapses.
 * @property overdueTime when the daily reminder of overdue tasks comes; null: it is off.
 * @property celebration the small party of a tick (`celebrationRow`): confetti, critters, the pixel party or nothing.
 * @property driveMode driving mode is on for the account (`driveRow`).
 * @property tickmanager Tidy up is on for the account (`managerRow`).
 * @property overdueKnown the server said how [overdueTime] is; until then it is only the default. (`/config.js`, which
 *   comes with every sync, does not have it.)
 */
data class AccountPrefs(
    val timeZone: String? = null,
    val reminderTime: LocalTime = DefaultTime.FALLBACK,
    val dayReset: LocalTime = Lapse.DEFAULT_RESET,
    val weekStart: WeekStart = WeekStart.MON,
    val overdueTime: LocalTime? = AccountSettings.OVERDUE_DEFAULT,
    val celebration: Celebration = Celebration.CONFETTI,
    val driveMode: Boolean = true,
    val tickmanager: Boolean = true,
    val overdueKnown: Boolean = false,
)

/** What a tick is celebrated with (`celebration` in `/config.js` and `GET /api/settings`; `SETS` in public/celebrate.js). */
enum class Celebration(val key: String) {
    CONFETTI("confetti"),

    /** One of 150 little critters on a coin. */
    ANIMALS("animals"),

    /** One of 150 pixel animations. */
    PIXEL("pixel"),
    OFF("off"),
    ;

    companion object {
        /** The choice the server names; one it does not know (or none) is the confetti, as in the web app. */
        fun of(key: String?): Celebration = entries.firstOrNull { it.key == key } ?: CONFETTI
    }
}

/**
 * The settings that live on the account, read and changed from the app (`GET` and `PATCH /api/settings`, which the
 * server opens for the app's own key). Get it with `TickRepository.settings`.
 *
 * What the rest of the app reads stays the one copy it always read: the stored `/config.js` (`Meta.WEB_CONFIG`) and
 * the time zone (`Meta.ZONE`). An answer of the server is written into those at once, so the pickers, the Calendar,
 * Tidy up and the time zone of a change follow without waiting for the next sync. What `/config.js` does not have
 * (the overdue reminder) is read from the server's last answer, kept on the phone under [KEY] next to whose account
 * it is.
 *
 * Changing needs a connection, as in the web app: nothing is queued. A change that did not happen leaves everything
 * as it was, and the screen says why.
 */
class AccountSettings internal constructor(
    private val store: LocalStore,
    io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val online: OnlineCall,
    /** Is the login the key of the app itself (`Account.opensWebPages`)? */
    appLogin: Flow<Boolean>,
    /** What the phone keeps of the server's settings was changed here: who holds a copy in memory reads it again. */
    private val adopted: suspend () -> Unit,
    /** Fetches the settings again after a change, and with `tasks` the tasks too (another time zone moved them). */
    private val renew: suspend (tasks: Boolean) -> Unit,
    sessions: Sessions,
) {
    /** The settings as the phone has them; the defaults until the server said. */
    val prefs: Flow<AccountPrefs> =
        combine(store.meta(Meta.WEB_CONFIG), store.meta(KEY), store.meta(Meta.OWNER)) { web, kept, owner -> read(web, kept, owner) }.distinctUntilChanged().flowOn(io)

    /** May they be changed from the app? */
    val access: Flow<SettingsAccess> = combine(appLogin, store.meta(Meta.CONFIG)) { app, config -> access(app, config) }.distinctUntilChanged()

    /**
     * The day (`YYYY-MM-DD`) the account has seen "What's new" up to (`newsSeen` in `/config.js`; for an account that
     * never opened it, the day it was made), or null while the phone has no `/config.js` yet.
     */
    val newsSeen: Flow<String?> = store.meta(Meta.WEB_CONFIG).map { web -> day(parse(web)?.text("newsSeen")) }.distinctUntilChanged().flowOn(io)

    /**
     * The version of the photo behind the lists (`background` in the settings), or null: no photo, or the server was
     * never asked. `/config.js` does not have it. Only a version the web app would take (`applyBackground` in theme.js).
     */
    val background: Flow<String?> = combine(store.meta(KEY), store.meta(Meta.OWNER)) { kept, owner -> backgroundOf(kept, owner) }.distinctUntilChanged().flowOn(io)

    private val reached = SessionValue(sessions, true)

    /**
     * False after the server could not be asked for the settings (no connection, or it failed), as `S.online` in
     * settingsview.js: the rows then show what the phone has and cannot be changed. True again when [load] works.
     */
    val reachable: StateFlow<Boolean> = reached.flow

    /** [access] and [reachable] together: what a row needs to know. */
    val gate: Flow<SettingsGate> = combine(access, reached.flow) { access, reachable -> SettingsGate.of(access, reachable) }.distinctUntilChanged()

    private val loading = SessionLock()
    private val loadedAt = SessionValue<Long?>(sessions, null)

    /**
     * Fetches the settings (`GET /api/settings`); every block that shows them calls this when it appears. Two blocks
     * that ask in the same moment cost one request. Any failure leaves what the phone had.
     *
     * @param changed they were just changed somewhere else (on a page of the Tick): an answer of a moment ago does not do.
     */
    suspend fun load(changed: Boolean = false): Online = online.work { mark -> loading.withLock(mark) { fetch(mark, changed) } }

    private suspend fun fetch(mark: SessionMark, changed: Boolean): Online {
        val last = loadedAt.value
        if (!changed && reached.value && last != null && clock() - last in 0 until FRESH_MS) return Online.Ok()
        val res = online("GET", "/api/settings", null) { answer -> if (answer.obj?.let { adopt(this, it) } == true) 1 else 0 }
        reached.set(mark, res is Online.Ok)
        if (res is Online.Ok) loadedAt.set(mark, clock())
        return res
    }

    /** Another time zone; the server moves the open tasks along so they keep their time on the clock. */
    suspend fun setTimeZone(zone: String): Online = save(tasks = true) { put("timeZone", zone) }

    /** The time a date without a time gets. */
    suspend fun setReminderTime(time: LocalTime): Online = save { put("reminderTime", hhmm(time)) }

    /** When a repeating task that still waits lapses. */
    suspend fun setDayReset(time: LocalTime): Online = save { put("dayReset", hhmm(time)) }

    suspend fun setWeekStart(start: WeekStart): Online = save { put("weekStart", start.key) }

    /** The daily reminder of overdue tasks: at [time], or off with null. */
    suspend fun setOverdueTime(time: LocalTime?): Online = save { if (time == null) put("overdueTime", JsonNull) else put("overdueTime", hhmm(time)) }

    /** What a tick is celebrated with, on every device of the account. */
    suspend fun setCelebration(kind: Celebration): Online = save { put("celebration", kind.key) }

    /** Driving mode on or off for the account: the web app and every phone follow. */
    suspend fun setDriveMode(on: Boolean): Online = save { put("driveMode", on) }

    /** Tidy up (the Tickmanager) on or off for the account. */
    suspend fun setTickmanager(on: Boolean): Online = save { put("tickmanager", on) }

    /**
     * "What's new" was read up to [day] (`markNewsSeen` in public/whatsnew.js): tells the account, so the dot is gone
     * on every device. Never an older day than the account has, and then without asking the server. Nothing else is
     * fetched again: only the day itself is taken over.
     */
    suspend fun setNewsSeen(day: String): Online {
        val wanted = day(day) ?: return Online.Refused(null, null)
        val has = newsSeen.first()
        if (has != null && has >= wanted) return Online.Ok(0)
        return online("PATCH", "/api/settings", buildJsonObject { put("newsSeen", wanted) }) { answer ->
            answer.obj?.let { adopt(this, it) }
            1
        }
    }

    private suspend fun save(tasks: Boolean = false, body: JsonObjectBuilder.() -> Unit): Online = online.work { mark ->
        val res = online("PATCH", "/api/settings", buildJsonObject(body)) { answer ->
            // First what the phone shows, at once; then the server's own copy again, and what it moved.
            answer.obj?.let { adopt(this, it) }
            renew(tasks)
            1
        }
        if (res == Online.Offline) reached.set(mark, false)
        res
    }

    /** Takes over the server's answer; false when it is of an account that is not logged in here any more. */
    private suspend fun adopt(mark: SessionMark, answer: JsonObject): Boolean {
        val took = store.write(mark) { tx ->
            val owner = tx.meta(Meta.OWNER) ?: return@write false
            // Only on top of a `/config.js` the phone has: the sync brings the rest of it (who is logged in, what is on).
            val web = parse(tx.meta(Meta.WEB_CONFIG))
            if (web != null) {
                // The day the news was seen: only a real day, and never back in time (`/config.js` gives the day the
                // account was made where the settings themselves have none).
                val seen = day((answer["newsSeen"] as? JsonPrimitive)?.takeIf { it.isString }?.content)?.takeIf { it > day(web.text("newsSeen")).orEmpty() }
                val merged = JsonObject(web + SHARED.mapNotNull { name -> answer[name]?.let { name to it } } + listOfNotNull(seen?.let { "newsSeen" to JsonPrimitive(it) }))
                if (merged != web) tx.setMeta(Meta.WEB_CONFIG, merged.toString())
                // As the sync does it: with a zone this phone does not know, its own is used and not an earlier one.
                val zone = WebConfig.zone(merged)?.id
                if (tx.meta(Meta.ZONE) != zone) tx.setMeta(Meta.ZONE, zone)
            }
            val kept = buildJsonObject {
                put("owner", owner)
                put("answer", answer)
            }.toString()
            if (tx.meta(KEY) != kept) tx.setMeta(KEY, kept)
            true
        } == true
        if (took) adopted()
        return took
    }

    companion object {
        /** The named value of the store the server's last answer is kept under. */
        const val KEY = "settings"

        /** The server's yes in `GET /api/config`: this Tick lets the app's own key change the account's settings. */
        const val SERVER_FLAG = "appSettings"

        /** The overdue reminder of an account that never set it: on, at nine (`src/prefs.ts`). */
        val OVERDUE_DEFAULT: LocalTime = LocalTime.of(9, 0)

        // Two blocks of one screen ask at the same moment: the second gets the first one's answer.
        private const val FRESH_MS = 5_000L

        /** The names `GET /api/settings` and `/config.js` have in common: an answer is written into the stored config. */
        internal val SHARED = listOf("timeZone", "reminderTime", "dayReset", "weekStart", "driveMode", "tickmanager", "reviewNewDays", "reviewSeenDays", "celebration")

        /**
         * [app]: the login is the app's own key; [config] the stored answer to `GET /api/config`. Until the server
         * answered nothing is held against it.
         */
        fun access(app: Boolean, config: String?): SettingsAccess {
            val known = parse(config)
            return when {
                known != null && known.flag(SERVER_FLAG) != true -> SettingsAccess.WEB_ONLY
                !app -> SettingsAccess.NEEDS_LOGIN
                else -> SettingsAccess.OK
            }
        }

        /**
         * The settings from the stored `/config.js` ([web]) and, for what that does not have, from the kept answer of
         * the server ([kept]), which only counts when it is of the account [owner].
         */
        fun read(web: String?, kept: String?, owner: String?): AccountPrefs {
            val config = parse(web)
            val answer = parse(kept)?.takeIf { owner != null && it.text("owner") == owner }?.child("answer")
            return AccountPrefs(
                timeZone = (config?.text("timeZone") ?: answer?.text("timeZone"))?.takeIf { it.isNotBlank() },
                reminderTime = DefaultTime.parse(config?.text("reminderTime") ?: answer?.text("reminderTime")),
                dayReset = Lapse.resetTime(config?.text("dayReset") ?: answer?.text("dayReset")),
                weekStart = WeekStart.of(config?.text("weekStart") ?: answer?.text("weekStart")),
                overdueTime = when {
                    answer == null || "overdueTime" !in answer -> OVERDUE_DEFAULT
                    answer["overdueTime"] is JsonNull -> null
                    else -> answer.text("overdueTime")?.takeIf(Lapse::validReset)?.let(LocalTime::parse) ?: OVERDUE_DEFAULT
                },
                celebration = Celebration.of(config?.text("celebration") ?: answer?.text("celebration")),
                // On unless the account switched it off, as the server's own default (src/prefs.ts).
                driveMode = (config?.flag("driveMode") ?: answer?.flag("driveMode")) != false,
                tickmanager = (config?.flag("tickmanager") ?: answer?.flag("tickmanager")) != false,
                overdueKnown = answer != null && "overdueTime" in answer,
            )
        }

        /** What a version of the background photo looks like: digits, as in `applyBackground` of public/theme.js. */
        internal val BACKGROUND = Regex("""\d{1,16}""")

        /** The version of the photo in the kept answer of the server, which only counts when it is of the account [owner]. */
        internal fun backgroundOf(kept: String?, owner: String?): String? =
            parse(kept)?.takeIf { owner != null && it.text("owner") == owner }?.child("answer")?.text("background")?.takeIf(BACKGROUND::matches)

        private val DAY = Regex("""\d{4}-\d{2}-\d{2}""")

        /** [text] when it is a day as the server writes it (`YYYY-MM-DD`), else null. */
        internal fun day(text: String?): String? = text?.takeIf { DAY.matches(it) }

        /** A time as the server takes it: "07:05". */
        fun hhmm(time: LocalTime): String = time.hour.toString().padStart(2, '0') + ":" + time.minute.toString().padStart(2, '0')

        private fun parse(json: String?): JsonObject? = try {
            json?.let { TickJson.parseToJsonElement(it) as? JsonObject }
        } catch (_: Exception) {
            null
        }
    }
}
