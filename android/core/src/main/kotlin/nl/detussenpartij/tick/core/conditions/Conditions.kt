package nl.detussenpartij.tick.core.conditions

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.data.KeptAnswer
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.logic.Lapse
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalTime

/**
 * A trigger the server remembers for a task in "all at once": it went off (or is true now) and waits for the time
 * or for the phone to be at the place.
 *
 * @property rep the occurrence of a repeating task it counts for.
 * @property now a "while it is so" trigger that is on right now.
 */
data class Held(val name: String, val at: Instant?, val rep: String?, val now: Boolean)

/**
 * What the phone knows of "combining conditions" (`data` in public/condall.js).
 *
 * @property all the ids of the tasks set to "all at once".
 * @property app one of the person's phones has an app that knows time + place; [appBoth] also place + trigger.
 */
data class CondState(
    val loaded: Boolean = false,
    val all: Set<String> = emptySet(),
    val held: Map<String, Held> = emptyMap(),
    val app: Boolean = false,
    val appBoth: Boolean = false,
) {
    companion object {
        val NONE = CondState()
    }
}

/** Which kinds of conditions a task combines (`comboOf`): time + place, time + trigger, or place + trigger (± time). */
enum class Combo { PLACE, HA, BOTH }

/**
 * What the detail panel needs to draw the choice between "each separately" and "all at once" for one task
 * (`condState` in condall.js, without the words).
 *
 * @property all the task is set to "all at once".
 * @property blocked with a place the phone decides: without an app that knows it "all at once" cannot be chosen
 *   (it can be set back).
 * @property held a trigger that already counts and waits for the rest.
 */
data class CondView(val kind: Combo, val all: Boolean, val blocked: Boolean, val held: Held?)

/** Where the lines of a timeline stand once the conditions are tied together (`chain` in condall.js). */
data class Chained(val order: List<String>, val linked: Set<String>)

/** The rules of public/condall.js that need no screen. */
object CondRules {
    /** The ids the rules know the lines by: the built-in ones by their kind, the lines of features by their id. */
    const val WHEN = "when"
    const val CALENDAR = "addcal"
    const val REPEAT = "repeat"
    const val PLACE = "place"
    const val TRIGGER = "hatrigger"

    /** Stands in [Chained.order] where the sentence that says what will happen is drawn. */
    const val SUMMARY = "condall-sum"

    /** Which combination (`comboOf`); null with one kind of condition only. Same rule as `combo` in src/condall.ts. */
    fun combo(place: Boolean, time: Boolean, trigger: Boolean): Combo? = when {
        place && trigger -> Combo.BOTH
        !time || place == trigger -> null
        place -> Combo.PLACE
        else -> Combo.HA
    }

    /** The remembered trigger of this occurrence of the task (`heldFor`): one of an earlier round does not count. */
    fun heldFor(state: CondState, task: Task): Held? = state.held[task.id]?.takeIf { it.rep == task.repeat?.at }

    /**
     * `condState`: null when there is nothing to choose (a subtask, not your own task, completed, or one kind of
     * condition only).
     *
     * @param owner the task is yours.
     * @param trigger the task has a Home Assistant trigger that exists.
     */
    fun view(state: CondState, task: Task, owner: Boolean, done: Boolean, trigger: Boolean): CondView? {
        if (task.parentId != null || !owner || done) return null
        val kind = combo(task.location != null, task.remindAt != null, trigger) ?: return null
        val all = task.id in state.all
        return CondView(
            kind = kind,
            all = all,
            blocked = when (kind) {
                Combo.PLACE -> !state.app
                Combo.BOTH -> !state.appBoth
                Combo.HA -> false
            },
            held = if (all && kind != Combo.PLACE) heldFor(state, task) else null,
        )
    }

    /**
     * The i18n key (without `condall.`) of the sentence that says what Tick will do (`summary`).
     *
     * @param exit the place notifies on leaving.
     * @param time the task has a reminder; only place + trigger can be without.
     */
    fun summaryKey(kind: Combo, all: Boolean, exit: Boolean, time: Boolean): String {
        val mode = if (all) "all" else "each"
        val move = if (exit) "leave" else "arrive"
        return when (kind) {
            Combo.HA -> "sum_${mode}_ha"
            Combo.PLACE -> "sum_${mode}_$move"
            Combo.BOTH -> "sum_${mode}_both_$move" + if (time) "" else "_any"
        }
    }

    /** The i18n key (without `condall.`) of what is said about a trigger that already counts. */
    fun heldKey(view: CondView): String? =
        if (view.held == null) null else "held" + (if (view.held.now) "_now" else "") + (if (view.kind == Combo.BOTH) "_place" else "")

    /**
     * `chain`: the lines of the detail panel with the conditions tied together. The connecting word ("or" / "and")
     * stands above every condition that follows another one ([Chained.linked]): time → place, time → trigger, and
     * with all three time → place → trigger. The sentence ([SUMMARY]) comes right under the conditions, and what is
     * not a condition (Repeat, Add to calendar, an empty line of a condition) moves below it, so the chain is not
     * broken. Null: leave the timeline as it is.
     *
     * @param ids the lines in the order of the panel.
     * @param on the lines that have something chosen.
     */
    fun chain(ids: List<String>, on: Set<String>, kind: Combo): Chained? {
        val time = WHEN in on
        if (!time && kind != Combo.BOTH) return null
        val conds = when (kind) {
            Combo.PLACE -> ids.filter { it == PLACE }
            Combo.HA -> ids.filter { it == TRIGGER }
            Combo.BOTH -> ids.filter { (it == PLACE || it == TRIGGER) && it in on }
        }
        if ((time && WHEN !in ids) || conds.isEmpty()) return null
        // Without a time (place + trigger) nothing stands above the first condition: no word there.
        val linked = if (time) conds else conds.drop(1)
        if (linked.isEmpty()) return null
        val moved = ids.filter { it == CALENDAR || it == REPEAT || (it !in on && (it == PLACE || it == TRIGGER || it == WHEN)) }
        val rest = ids.filter { it !in moved }
        val last = rest.indexOf(conds.last())
        return Chained(rest.subList(0, last + 1) + SUMMARY + moved + rest.subList(last + 1, rest.size), linked.toSet())
    }
}

/**
 * "Combining conditions" for the feature `condall`: the calls of public/condall.js. The server's last answer is kept
 * on the phone. The choice needs the server right now (not through the outbox), as in the web app.
 * Get it with `TickRepository.conditions`.
 *
 * @param renew fetches the tasks again: after a choice the task's `conditions` and `cond_wait` change on the server,
 *   and the phone's place alerts follow the fetched tasks.
 */
class Conditions internal constructor(store: LocalStore, private val online: OnlineCall, private val renew: suspend () -> Unit) {
    private val kept = KeptAnswer(store, KEY)

    val state: Flow<CondState> = kept.flow.map(::parse).distinctUntilChanged()

    /**
     * The person's "day reset" (`dayReset` in `/config.js`, 04:00 unless set): when a repeating task that still
     * waits lapses for this time (public/lapse.js).
     */
    val dayReset: Flow<LocalTime> = store.meta(Meta.WEB_CONFIG).map { web ->
        val config = try {
            web?.let { TickJson.parseToJsonElement(it) as? JsonObject }
        } catch (_: Exception) {
            null
        }
        Lapse.resetTime(config?.text("dayReset"))
    }.distinctUntilChanged()

    /** Fetches the choices again (`refreshCond`: `GET /api/condall`). Any failure leaves what the phone had. */
    suspend fun refresh(): Online = online("GET", "/api/condall", null) { res ->
        res.obj?.let { kept.keep(this, it) }
        1
    }

    /**
     * Sets a task to "all at once" ([all]) or back to "each separately" (`setAll`:
     * `PUT /api/condall/tasks/<id>` with `{ all }`).
     */
    suspend fun setAll(taskId: String, all: Boolean): Online = online.work {
        val res = online("PUT", "/api/condall/tasks/" + URLEncoder.encode(taskId, "UTF-8").replace("+", "%20"), buildJsonObject { put("all", all) }) {
            kept.change(this) { before ->
                val o = before as? JsonObject ?: JsonObject(emptyMap())
                val ids = (o["tasks"] as? JsonArray).orEmpty().filter { (it as? JsonPrimitive)?.content != taskId }
                val held = (o["held"] as? JsonObject).orEmpty() - taskId
                JsonObject(o + ("tasks" to JsonArray(if (all) ids + JsonPrimitive(taskId) else ids)) + ("held" to JsonObject(held)))
            }
            1
        }
        // The phone must know at once: watch the place only after the time (and the trigger), or at once again.
        if (res is Online.Ok) renew()
        res
    }

    companion object {
        /** The named value of the store the answer is kept under. */
        const val KEY = "condall"

        internal fun parse(answer: JsonElement?): CondState {
            val o = answer as? JsonObject ?: return CondState.NONE
            val held = (o["held"] as? JsonObject).orEmpty().mapNotNull { (id, el) ->
                val h = el as? JsonObject ?: return@mapNotNull null
                id to Held(h.text("name").orEmpty(), IsoTime.parse(h.text("at")), h.text("rep"), h.flag("now") == true)
            }.toMap()
            return CondState(
                loaded = true,
                all = (o["tasks"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.toSet(),
                held = held,
                app = o.flag("app") == true,
                appBoth = o.flag("appBoth") == true,
            )
        }
    }
}
