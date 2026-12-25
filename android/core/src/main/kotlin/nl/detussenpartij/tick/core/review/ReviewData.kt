package nl.detussenpartij.tick.core.review

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.number
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.logic.DefaultTime
import nl.detussenpartij.tick.logic.Review
import nl.detussenpartij.tick.logic.ReviewPrefs
import nl.detussenpartij.tick.logic.ReviewTask
import nl.detussenpartij.tick.logic.WeekStart
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalTime

/**
 * A task as the rule for old tasks sees it ([Review]). When it was made and when it was last looked at are not fields
 * of [Task]: they are read from its JSON here, once, when the rule asks for them.
 *
 * @param fallback what counts as "made" for a task without `created_at` (one made on this phone a moment ago): now,
 *   so it is never old.
 */
class TaskInReview(val task: Task, fallback: Instant) : ReviewTask {
    override val id: String get() = task.id
    override val list: String get() = task.list
    override val isSubtask: Boolean get() = task.parentId != null
    override val done: Boolean get() = task.done
    override val pinned: Boolean get() = task.pinned
    override val repeats: Boolean get() = task.repeat != null
    override val remindAt: Instant? get() = task.remindAt
    // Read on first use: the rule looks at the cheap fields first, so most tasks never have their JSON read for this.
    override val createdAt: Instant by lazy(LazyThreadSafetyMode.PUBLICATION) { IsoTime.parse(task.json.text("created_at")) ?: fallback }
    override val reviewedAt: Instant? by lazy(LazyThreadSafetyMode.PUBLICATION) { IsoTime.parse(task.json.text("reviewed_at")) }
    override val position: Double get() = task.position
}

/** What the person set for the app as a whole, as far as the Calendar and Tidy up use it (from `/config.js`). */
data class PlanSettings(
    val review: ReviewPrefs = ReviewPrefs(),
    val weekStart: WeekStart = WeekStart.MON,
    /** The time a reminder gets when only a day is picked (`reminderTime`). */
    val reminderTime: LocalTime = DefaultTime.FALLBACK,
) {
    companion object {
        /** Read from the stored `/config.js`; what an older server does not say gets the default. */
        fun of(web: String?): PlanSettings {
            val o = try {
                web?.let { TickJson.parseToJsonElement(it) as? JsonObject }
            } catch (_: Exception) {
                null
            } ?: return PlanSettings()
            return PlanSettings(
                review = ReviewPrefs.of(o.flag("tickmanager"), o.number("reviewNewDays")?.toInt(), o.number("reviewSeenDays")?.toInt()),
                weekStart = WeekStart.of(o.text("weekStart")),
                reminderTime = DefaultTime.parse(o.text("reminderTime")),
            )
        }
    }
}

/** A change to a task that is applied on the phone and queued; see `TickRepository.change`. */
internal typealias QueueChange = suspend (build: (StoreTx) -> OutboxOp?) -> OutboxOp?

/**
 * What Tidy up (the feature `manager`, the Tickmanager of the web app) needs besides the tasks: its settings, the
 * lists it leaves alone, and its own changes. Deciding what is old is done on the phone ([Review]), so the number and
 * the round work without a connection. Get it with `TickRepository.review`.
 */
class ReviewData internal constructor(
    store: LocalStore,
    private val clock: () -> Long,
    private val change: QueueChange,
    private val online: OnlineCall,
    /** Fetches the lists and the settings again, after the server changed one of them. */
    private val renew: suspend () -> Unit,
) {
    /** The settings; the defaults until the server said. */
    val settings: Flow<PlanSettings> = store.meta(Meta.WEB_CONFIG).map { PlanSettings.of(it) }.distinctUntilChanged()

    /**
     * "Looked at" in a round (`markReviewed` in store.js): the task is not old again for a while. Queued like any
     * change, so it also works without a connection.
     */
    suspend fun markReviewed(id: String) {
        change { tx ->
            val t = tx.task(id)?.takeIf { !it.deleted } ?: return@change null
            OutboxOp(type = OpType.REVIEWED, taskId = id, at = clock(), title = t.title)
        }
    }

    /**
     * Lets Tidy up look at the list with this id, or leave it alone (`PUT /api/review/lists/:id`). Only with a
     * connection, as in the web app.
     */
    suspend fun setListIncluded(listId: String, include: Boolean): Online =
        online("PUT", "/api/review/lists/" + URLEncoder.encode(listId, "UTF-8").replace("+", "%20"), buildJsonObject { put("include", include) }) {
            renew()
            1
        }

    /**
     * Saves after how many days a task is old: [newDays] for one that was never looked at, [seenDays] for one that
     * was (`PATCH /api/settings`); null leaves that one as it is. Only with a connection.
     */
    suspend fun saveDays(newDays: Int? = null, seenDays: Int? = null): Online {
        if (newDays == null && seenDays == null) return Online.Ok()
        return online("PATCH", "/api/settings", buildJsonObject {
            if (newDays != null) put("reviewNewDays", newDays)
            if (seenDays != null) put("reviewSeenDays", seenDays)
        }) {
            renew()
            1
        }
    }

    companion object {
        /** The names of the lists Tidy up leaves alone: the server marks them `review: false` in `GET /api/lists`. */
        fun skipped(lists: List<TaskList>): Set<String> = lists.filterTo(ArrayList()) { !included(it) }.mapTo(HashSet()) { it.name }

        /** Does Tidy up look at this list? Yes, unless the server says it is left alone. */
        fun included(list: TaskList): Boolean = list.raw.isEmpty() || !list.raw.contains("\"review\"") || json(list)?.flag("review") != false

        private fun json(list: TaskList): JsonObject? = try {
            TickJson.parseToJsonElement(list.raw) as? JsonObject
        } catch (_: Exception) {
            null
        }
    }
}
