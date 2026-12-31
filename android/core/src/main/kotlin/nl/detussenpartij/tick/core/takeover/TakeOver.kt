package nl.detussenpartij.tick.core.takeover

import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.Owner
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.data.FirstUse
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.notify.PrefsReminderLedger
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.store.OutboxOp
import nl.detussenpartij.tick.core.store.StoreTx
import nl.detussenpartij.tick.core.store.room.RoomStore
import nl.detussenpartij.tick.core.sync.LocalRules
import nl.detussenpartij.tick.core.sync.LogicRepeatEngine
import nl.detussenpartij.tick.core.sync.Me
import nl.detussenpartij.tick.core.sync.Steps
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.logic.ReminderPlan
import java.time.Instant

/**
 * The switch-over on the phone: this app was installed as an update of the one before it, and takes the open tasks and
 * the waiting changes that one kept ([OldApp]) into its own database. docs/switch-over.md says what else there is and
 * why most of it needs nothing.
 *
 * [into] runs while the database is opened for the first time in a process, on the background thread that asked for it.
 * So whatever starts the app first (a screen, the widget, a job, an alarm, a place, a button of a notification, the
 * update itself) waits for it, and nothing is read, sent or drawn before the takeover is done.
 *
 * Once, and an app that is ended half-way does it again without anything twice: tasks, changes and the mark that says
 * they were taken over ([Meta.TAKEN]) go into the database in one step. The old data stays as it is until then, and is
 * only read. What comes after that step ([rest]) may be done twice.
 */
internal class TakeOver(
    context: Context,
    private val account: () -> Account?,
    /**
     * What is kept of an account outside the database goes, as at every other end of a login ([SyncHooks.accountWiped]).
     * Runs on the thread that is opening the database: nothing in it may wait for a task.
     */
    private val clean: (SyncHooks.Wiped) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val app = context.applicationContext
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences(OldApp.FILE, Context.MODE_PRIVATE) }

    /** Did [into] get to its end in this process? Until then nobody writes over the old data ([WayBack]). */
    @Volatile var settled = false
        private set

    /** How long the takeover took (ms), when there was one in this process: for the trials. */
    @Volatile var tookMs: Long? = null
        private set

    /** Since when this app does the reminders, in place of the server and the browser (ms); 0: not known. Reads the disk. */
    fun since(): Long = prefs.all[OldApp.SINCE] as? Long ?: 0

    /** Never throws: when it cannot be done now the app starts all the same, and the next start tries again. */
    fun into(store: RoomStore) {
        val began = System.nanoTime()
        try {
            if (take(store)) {
                tookMs = (System.nanoTime() - began) / 1_000_000
                Log.i(TAG, "taken over in $tookMs ms")
            }
            settled = true
        } catch (e: Exception) {
            // Without what was in the data: only what kind of trouble.
            Log.w(TAG, "taking over did not work, next start again: ${e.javaClass.simpleName}")
        }
    }

    private fun take(store: RoomStore): Boolean {
        val outbox = OldApp.text(prefs, OldApp.OUTBOX)
        val cache = OldApp.text(prefs, OldApp.CACHE)
        val who = account()
        if (who == null) leftBehind(store)
        if (who == null || (outbox == null && cache == null)) {
            // Logged out in the old app, or it never fetched anything, or this app is the first one on this phone: at
            // most its jobs and its channel are left (and a goodbye, see Farewells).
            if (!prefs.contains(OldApp.SINCE)) {
                if (who != null) LoginOnce.taken(prefs, who)
                rest(null, who)
            }
            return false
        }
        val mark = OldApp.mark(who, outbox)
        // Also the one from before the first sync said whose this login is: a login of the old app may have no user id.
        val marks = setOf(mark, OldApp.mark(who.copy(userId = ""), outbox))
        val left = OldApp.Left.of(OldApp.text(prefs, OldApp.LEFT))
        if (left?.mark in marks) {
            // The old app ran again, fetched, and left the queue as it was: nothing to take, but the browser is theirs again.
            // By the time of the list: this app never leaves a newer one there than it has itself.
            val ours = store.now { tx -> tx.meta(Meta.LAST_SYNC)?.toLongOrNull() }
            val ranAgain = ours != null && (prefs.all[OldApp.LAST_SYNC] as? Long ?: 0) > ours
            if (ranAgain) prefs.edit().putString(PrefsAccountStore.BROWSER, Owner.of(who)).commit()
            // Also when a version of this app took it over that did not write down whose key it was: the login still goes on then.
            if (ranAgain || (!prefs.contains(LoginOnce.KEY) && Owner.whose(prefs.all[PrefsAccountStore.BROWSER] as? String, who) == Owner.Whose.SAME)) LoginOnce.taken(prefs, who)
            return false
        }
        val now = clock()
        val tasks = OldApp.tasks(cache)
        // This app was here before, with somebody else. Before the database: that says whose it is, so an app that is ended
        // in between does it again. And before anything of the new person is written down.
        val other = Owner.whose(store.now { tx -> tx.meta(Meta.OWNER) }, who) == Owner.Whose.OTHER
        if (other) {
            clean(SyncHooks.Wiped(mayReturn = false, taken = true))
            // Of the key of the person before; the app before this one does not know it.
            prefs.edit().remove(PrefsAccountStore.KEY_KIND).remove(PrefsAccountStore.KIND_OF).commit()
        }
        // Before the step that says it is done, or an app that is ended in between never asks.
        LoginOnce.taken(prefs, who)
        seen(tasks, now)
        val taken = store.now { tx ->
            // Ended after this step the last time: only the rest is to be done.
            OldApp.Left.of(tx.meta(Meta.TAKEN))?.takeIf { it.mark in marks } ?: run {
                if (other) store.clear()
                fill(tx, who, tasks, outbox, left, mark, now)
            }
        }
        rest(taken, who)
        return true
    }

    /**
     * This app was here before, and in the old one that person logged out, or the server ended the login there. That app
     * leaves an empty key (`Prefs.setToken`), this one leaves none. What this app has goes as after a login the server
     * ended: nothing is shown or kept but the changes that were not sent (a return does not send all of them, and nobody
     * was asked about them). The same person finds those again; anybody else is asked first.
     */
    private fun leftBehind(store: RoomStore) {
        if ((prefs.all[PrefsAccountStore.TOKEN] as? String)?.isBlank() != true) return
        if (store.now { tx -> tx.meta(Meta.LAST_SYNC) == null && tx.allTasks().isEmpty() }) return
        clean(SyncHooks.Wiped(mayReturn = true))
        prefs.edit().remove(PrefsAccountStore.BROWSER).commit()
        store.now { store.clearButUnsent() }
    }

    /**
     * Whatever was due before this moment was the task of the old app: the server sent it and the browser showed it.
     * It does not ring once more. Before the database is filled: this app never sees a due reminder without its mark.
     */
    private fun seen(tasks: List<Task>, now: Long) = PrefsReminderLedger(app).seen(
        tasks.mapNotNull { t -> t.remindAt?.takeIf { it.toEpochMilli() <= now }?.let { ReminderPlan.key(t.id, it) to it.toEpochMilli() } }.toMap(),
    )

    private fun fill(tx: StoreTx, who: Account, tasks: List<Task>, outbox: String?, left: OldApp.Left?, mark: String, now: Long): OldApp.Left {
        val items = OldApp.items(outbox, now)
        // This app was here before: a change it left in the old queue and that is no longer there was sent (or dropped)
        // by the old app. The others keep their place, so a change to a new task still goes after the task itself.
        val here = tx.ops().associateBy { it.seq }
        val still = items.mapNotNull { item -> left?.ops?.get(item.key)?.takeIf { it in here }?.let { item.key to it } }.toMap()
        left?.ops?.values?.filter { it in here && it !in still.values }?.forEach(tx::removeOp)

        // Which list is the newest: the old app's, except when a takeover that failed before let this app fetch one.
        val oldSync = prefs.all[OldApp.LAST_SYNC] as? Long ?: 0
        val rules = LocalRules(repeat = { LogicRepeatEngine }, me = { Me(who.userId.ifEmpty { null }) }, clock = { now })
        val ours = tx.meta(Meta.LAST_SYNC)?.toLongOrNull() ?: 0
        val fresh = oldSync >= ours
        if (fresh) {
            val ids = tasks.mapTo(HashSet()) { it.id }
            tx.allTasks().filter { !it.done && !it.deleted && it.id !in ids }.forEach { tx.removeTask(it.id) }
            tasks.forEach(tx::putTask)
            if (oldSync > 0) tx.setMeta(Meta.LAST_SYNC, oldSync.toString())
        }
        fun apply(op: OutboxOp) = try {
            Steps.with(tx, now) { rules.apply(tx, op, it) }
        } catch (_: RuntimeException) {
            // The change itself is what counts: it is sent, and the next refresh shows what became of it.
        }
        // Ticked in the widget and sent, but the list is from before that.
        val waiting = items.mapTo(HashSet()) { it.op.taskId }
        if (fresh) for ((id, at) in OldApp.ticks(OldApp.text(prefs, OldApp.PENDING))) if (id !in waiting) {
            val body = mapOf("done" to JsonPrimitive(true), "at" to JsonPrimitive(IsoTime.format(at)), "action" to JsonPrimitive("android-$at"))
            apply(OutboxOp(type = OpType.UPDATE, taskId = id, at = at, body = JsonObject(body).toString()))
        }
        if (fresh) tx.ops().filter { it.waiting }.forEach(::apply)
        val taken = LinkedHashMap(still)
        for (item in items) if (item.key !in still) {
            apply(item.op)
            taken[item.key] = tx.addOp(item.op).seq
        }

        tx.setMeta(Meta.OWNER, Owner.of(who))
        // From here on this app reminds.
        if (tx.meta(Meta.FIRST_SYNC) == null) tx.setMeta(Meta.FIRST_SYNC, now.toString())
        if (tasks.isNotEmpty()) FirstUse.known(tx)
        return OldApp.Left(mark, taken).also { tx.setMeta(Meta.TAKEN, it.text()) }
    }

    /** What the old app registered with Android and this one does not use, and what features do when a login came along ([who]). */
    private fun rest(taken: OldApp.Left?, who: Account?) {
        try {
            app.getSystemService(JobScheduler::class.java)?.let { jobs -> OldApp.JOBS.forEach(jobs::cancel) }
            app.getSystemService(NotificationManager::class.java)?.deleteNotificationChannel(OldApp.CHANNEL_LOST)
        } catch (_: RuntimeException) {
            // an old job finds nothing to start, and a channel is only a name in the phone's settings
        }
        if (who != null) SyncHooks.runTakenOver(app)
        val edit = prefs.edit().putLong(OldApp.SINCE, clock())
        if (taken != null) edit.putString(OldApp.LEFT, taken.text())
        // The subscription the browser has is the one of the web app in the old app: of who was logged in there.
        if (who != null) edit.putString(PrefsAccountStore.BROWSER, Owner.of(who))
        edit.commit()
    }

    private companion object {
        const val TAG = "TickTakeOver"
    }
}
