package nl.detussenpartij.tick.core.sync

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.store.TaskTable
import nl.detussenpartij.tick.logic.DefaultTime
import nl.detussenpartij.tick.logic.WallClock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * The repeat rules of `public/repeat.js`, as far as a local change needs them. The app's one is [LogicRepeatEngine]
 * (the port in `:logic`). Without one, a repeating task that is ticked shows as done on the phone until the server's
 * answer puts it on its next time (the change that is sent is right either way).
 */
fun interface RepeatEngine {
    /**
     * The first time of the rhythm [rule] (counted from [start], ISO) that is later than [afterMs], written as the
     * server writes it (ISO, UTC, milliseconds), or null when the rhythm has ended. As `nextOccurrence` in repeat.js.
     */
    fun next(rule: String, start: String, afterMs: Long, zone: ZoneId): String?
}

/** Who is logged in: for the marks a local change leaves on a task (`claimed_by`, `done_by`). */
data class Me(val id: String?, val name: String? = null)

/**
 * What a change does to the tasks on the phone, before the server has it: a port of `applyLocal` in `public/store.js`,
 * rule for rule. The same function shows a change at once and puts the waiting changes back on top of a fresh list
 * from the server.
 *
 * Where it differs from store.js:
 * - a deleted task stays on the phone with `deleted_at` set (store.js drops it), so restoring it works at once;
 * - `restore` is a change of its own (the PWA restores online only);
 * - a list removed with its tasks leaves them on the phone with `deleted_at` set, like any deleted task;
 * - a new rhythm (`repeat` as text in a change) is only worked out here when a [RepeatEngine] is present.
 */
class LocalRules(
    private val repeat: () -> RepeatEngine? = { null },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val defaultTime: () -> LocalTime = { DefaultTime.FALLBACK },
    private val me: () -> Me = { Me(null) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * Applies [op] to [table]. [steps] is the last step of every repeating task ([Steps]): a tick adds one, an undo or a
     * new time takes it away.
     *
     * A change that waits is applied again on every list the server gives, so applying it must not lean on anything
     * that was used up the first time. An undo therefore brings the step it turns back itself (see [stepBack]).
     */
    fun apply(table: TaskTable, op: OutboxOp, steps: MutableMap<String, RepeatStep>) {
        when (op.type) {
            OpType.CREATE -> {
                val t = op.task?.let(Task::fromRaw) ?: return
                if (table.task(t.id) != null) return
                table.putTask(newRhythm(t, op.bodyJson["repeat"], t.json["remind_at"]))
            }
            OpType.DELETE -> {
                val t = table.task(op.taskId) ?: return
                val stamp = JsonPrimitive(IsoTime.format(op.at))
                // As the server: the task and its subtasks get the same moment, so restoring brings them back together.
                for (x in listOf(t) + table.kids(t.id)) if (!x.deleted) table.change(x) { put("deleted_at", stamp) }
            }
            OpType.RESTORE -> {
                val t = table.task(op.taskId) ?: return
                if (!t.deleted) return
                val stamp = t.json["deleted_at"]
                val parent = t.parentId?.let(table::task)?.takeIf { it.deleted }
                for (x in listOfNotNull(parent, t) + table.kids(t.id).filter { it.json["deleted_at"] == stamp }) {
                    table.change(x) { put("deleted_at", JsonNull) }
                }
            }
            OpType.UPDATE -> update(table, op, steps)
            // Looked at in a round of Tidy up (`reviewed` in store.js): the task counts as seen from that moment.
            OpType.REVIEWED -> {
                val t = table.task(op.taskId) ?: return
                table.change(t) { put("reviewed_at", JsonPrimitive(IsoTime.format(op.at))) }
            }
            // The lists themselves are ListRules' work; here what a list change does to the tasks (`applyListOp` in lists.js).
            OpType.LIST_CREATE -> Unit
            OpType.LIST_RENAME -> {
                val from = op.bodyJson.text("from") ?: return
                val to = JsonPrimitive(op.bodyJson.text("to") ?: return)
                for (t in table.allTasks()) if (t.list == from) table.change(t) { put("list", to) }
            }
            OpType.LIST_DELETE -> {
                val name = op.bodyJson.text("name") ?: return
                val all = table.allTasks()
                if (op.bodyJson.text("tasks") == ListRules.TO_INBOX) {
                    for (t in all) if (t.list == name) table.change(t) { put("list", JsonPrimitive(Task.INBOX)) }
                    return
                }
                // With its tasks: they go to the trash, and so do the subtasks of a task that goes.
                val gone = all.filter { it.list == name }.mapTo(HashSet()) { it.id }
                val stamp = JsonPrimitive(IsoTime.format(op.at))
                for (t in all) if ((t.id in gone || t.parentId in gone) && !t.deleted) table.change(t) { put("deleted_at", stamp) }
            }
        }
    }

    /**
     * The step the undo [op] of the task [t] turns back, or null: [op] is no undo of a step, or that step is not known.
     * Only the step of that tick (`undo`), or without it the one of the current time: an old undo does not turn back a
     * newer step. For the change itself, before it is stored: from then on it brings the step along (`OutboxOp.task`).
     */
    fun stepBack(t: Task, op: OutboxOp, steps: Map<String, RepeatStep>): RepeatStep? {
        val rep = t.repeat
        if (op.type != OpType.UPDATE || rep == null || t.done || op.bodyJson.flag("done") != false) return null
        return steps[t.id]?.takeIf { matches(it, op.bodyJson, rep.at) }
    }

    private fun matches(step: RepeatStep, body: JsonObject, at: String): Boolean =
        if ("undo" in body) step.action == body.text("undo") else "occurrence" !in body || body.text("occurrence") == at

    private fun update(table: TaskTable, op: OutboxOp, steps: MutableMap<String, RepeatStep>) {
        val before = table.task(op.taskId) ?: return
        val body = op.bodyJson
        // `at` (the moment of the tick) is for the server only; here op.at counts.
        val done = body.flag("done")
        val hasOccurrence = "occurrence" in body
        val occurrence = body.text("occurrence")
        val claimed = body["claimed"]
        val action = body.text("action")
        val fields = body.filterKeys { it !in NOT_FIELDS }
        val rhythm = fields["repeat"]

        val changed = table.change(before) {
            for ((k, v) in fields) if (k != "repeat") put(k, v)
            if (claimed != null) put("claimed_by", if ((claimed as? JsonPrimitive)?.content == "true") meJson() else JsonNull)
            if ("remind_at" in fields) put("notified", FALSE)
            if ("parent_id" in fields && fields["parent_id"] !is JsonNull) put("repeat", JsonNull)
            // Without a reminder there is no rhythm (also not when a rule comes along).
            if (rhythm is JsonNull || fields["remind_at"] is JsonNull) put("repeat", JsonNull)
            if ("location" in fields) put("location_notified", FALSE)
        }
        // A new time or rhythm: nothing left to turn back.
        if ("remind_at" in fields || "repeat" in fields) steps.remove(changed.id)
        val t = if (rhythm is JsonNull || fields["remind_at"] is JsonNull) changed
        else newRhythm(changed, rhythm, fields["remind_at"] ?: changed.json["remind_at"]).also { if (it != changed) table.putTask(it) }
        fields["list"]?.let { list -> for (x in table.kids(t.id)) if (!x.done && !x.deleted) table.change(x) { put("list", list) } }

        // A subtask sent with the occurrence of its repeating parent (as the server does): when the tick belongs to
        // another occurrence (the parent was ticked elsewhere meanwhile), nothing happens.
        val parentRepeat = t.parentId?.let(table::task)?.repeat
        if (done != null && hasOccurrence && parentRepeat != null && IsoTime.ms(parentRepeat.at) != IsoTime.ms(occurrence)) return
        // A repeating task moves on to its next time and stays open (only when this is the expected occurrence). After
        // the end date there is no next time and ticking simply finishes the task.
        val rep = t.repeat
        val rolling = if (done == true && !t.done && t.parentId == null) rep else null
        if (rolling != null && hasOccurrence && occurrence != rolling.at) return
        val now = op.at
        val next = rolling?.let { r -> repeat()?.next(r.rule, r.start, maxOf(now, IsoTime.ms(r.at) ?: now), zoneOf(t)) }
        if (rolling != null && next != null) {
            val kids = table.kids(t.id).filter { it.done && !it.deleted }
            // Every step overwrites the state: undo turns back the last step (as on the server).
            steps[t.id] = RepeatStep(
                next = next, at = rolling.at, remindAt = t.json["remind_at"] ?: JsonNull, notified = t.json["notified"] ?: FALSE,
                locationNotified = t.json["location_notified"] ?: FALSE,
                kids = kids.map { RepeatStep.Kid(it.id, it.json["done_at"] ?: JsonNull, it.json["done_by"]) }, ms = now, action = action,
            )
            table.change(t) {
                put("remind_at", JsonPrimitive(next))
                put("repeat", occurrenceAt(t, next))
                put("notified", FALSE)
                if (t.json["location"] is JsonObject) put("location_notified", FALSE)
            }
            for (x in kids) table.change(x) { reopen() }
        } else if (done == false && !t.done && rep != null) {
            // What the undo brought along counts also when newer steps were made since, or when none is known any more.
            val known = stepBack(t, op, steps)
            if (known != null) steps.remove(t.id)
            val prev = known ?: RepeatStep.of(op.task)
            if (prev != null && prev.next == rep.at && op.at - prev.ms < REPEAT_UNDO_MS) {
                table.change(t) {
                    put("remind_at", prev.remindAt)
                    put("repeat", occurrenceAt(t, prev.at))
                    put("notified", prev.notified)
                    put("location_notified", prev.locationNotified)
                }
                for (k in prev.kids) table.task(k.id)?.let { x ->
                    table.change(x) {
                        put("done", TRUE)
                        put("done_at", k.doneAt)
                        if (k.doneBy != null) put("done_by", k.doneBy)
                    }
                }
            }
        } else if (done == true && !t.done) {
            // Like the server: open subtasks go along, with the same done_at; in a shared list it says who ticked.
            val by = if (inSharedList(table, t)) meJson() else null
            val at = JsonPrimitive(IsoTime.format(op.at))
            for (x in listOf(t) + table.kids(t.id).filter { !it.done && !it.deleted }) {
                table.change(x) {
                    put("done", TRUE)
                    put("done_at", at)
                    if (by != null) put("done_by", by)
                }
            }
        } else if (done == false && t.done) {
            // Reopening brings back exactly those subtasks, and a reopened subtask also opens its parent.
            val kids = table.kids(t.id).filter { it.done && !it.deleted && it.json["done_at"] == t.json["done_at"] }
            val parent = t.parentId?.let(table::task)?.takeIf { it.done }
            for (x in listOf(t) + kids + listOfNotNull(parent)) table.change(x) { reopen() }
        }
    }

    /** [t] with the rhythm [rule] started (as `applyRepeat` in store.js), or [t] itself when that cannot be worked out here. */
    private fun newRhythm(t: Task, rule: JsonElement?, remindAt: JsonElement?): Task {
        val text = (rule as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return t
        if (text.isBlank() || t.parentId != null) return t
        val zone = zoneOf(t)
        val start = (remindAt as? JsonPrimitive)?.takeIf { it.isString }?.content ?: defaultStart(zone)
        val engine = repeat() ?: return t
        val at = try {
            engine.next(text, start, clock() - 1, zone)
        } catch (_: Exception) {
            null // a rule the engine does not know: the server refuses it or sets it right
        } ?: return t
        return t.edit {
            put("repeat", buildJsonObject { put("rule", text); put("start", start); put("at", at); t.repeat?.zone?.let { put("zone", it) } })
            put("remind_at", JsonPrimitive(at))
            put("notified", FALSE)
        }
    }

    /** Where a rhythm without a reminder starts: today at the default time (`defaultStart` in store.js), in [zone]. */
    fun defaultStart(zone: ZoneId = zone()): String =
        IsoTime.format(WallClock.toInstant(WallClock.parts(Instant.ofEpochMilli(clock()), zone).toLocalDate().atTime(defaultTime()), zone).toEpochMilli())

    // The zone the rhythm of [t] is counted in: its owner's for somebody else's task (UTC when this phone does not know
    // it, as `withZone` in repeat.js), otherwise yours.
    private fun zoneOf(t: Task): ZoneId = t.repeat?.ownersZone ?: zone()

    private fun occurrenceAt(t: Task, at: String): JsonElement =
        JsonObject(t.json.child("repeat").orEmpty() + ("at" to JsonPrimitive(at)))

    private fun MutableMap<String, JsonElement>.reopen() {
        put("done", FALSE)
        put("done_at", JsonNull)
        if ("done_by" in this) put("done_by", JsonNull)
    }

    // In a shared list: shared_list is on the top-level task, a subtask belongs to that of its parent.
    private fun inSharedList(table: TaskTable, t: Task): Boolean {
        val own = t.json["shared_list"]
        val mark = if (own != null && own !is JsonNull) own else t.parentId?.let(table::task)?.json?.get("shared_list")
        return mark != null && mark !is JsonNull
    }

    private fun meJson(): JsonElement = me().let { m ->
        buildJsonObject {
            put("id", m.id)
            put("name", m.name)
        }
    }

    private fun TaskTable.change(task: Task, edit: MutableMap<String, JsonElement>.() -> Unit): Task {
        val next = task.edit(edit)
        if (next != task) putTask(next)
        return next
    }

    companion object {
        /** So long a repeating task that moved on can still go back (as on the server). */
        const val REPEAT_UNDO_MS = 15 * 60_000L

        /** Parts of a change that say what to do, not what a field becomes. */
        private val NOT_FIELDS = setOf("done", "occurrence", "claimed", "action", "undo", "at", ServerPoints.LIST_ID)
        private val TRUE = JsonPrimitive(true)
        private val FALSE = JsonPrimitive(false)
    }
}
