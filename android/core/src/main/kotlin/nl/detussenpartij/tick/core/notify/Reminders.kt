package nl.detussenpartij.tick.core.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sync.Aftermath
import nl.detussenpartij.tick.logic.ReminderPlan
import nl.detussenpartij.tick.logic.ReminderTask
import nl.detussenpartij.tick.logic.TextCut
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** [Task] as the planner sees it. A task that waits for more conditions has no reminder of its own (`src/condall.ts`). */
fun Task.asReminderTask(): ReminderTask =
    ReminderTask(id, remindAt, done = done, deleted = deleted, notified = notified, gated = condWait || json.text("conditions") == "all", turn = if (parentId == null) IsoTime.parse(repeat?.at) else null)

/** The reminders that were shown ([ReminderPlan.key] → the time of that reminder in ms), kept over restarts. */
interface ReminderLedger {
    fun all(): Map<String, Long>
    fun add(key: String, at: Long)
    fun replace(entries: Map<String, Long>)

    /** Reminders are on: the feature is enabled. Kept, because an alarm starts the app without its screens. */
    var enabled: Boolean

    /** The last moment (ms) on which reminders were off or notifications were not allowed; 0: never. */
    var quietAt: Long
}

/** [ReminderLedger] in the SharedPreferences file `tick_reminders`: a few hundred short entries at most. */
class PrefsReminderLedger(context: Context) : ReminderLedger {
    private val prefs: SharedPreferences by lazy { context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override fun all(): Map<String, Long> = prefs.all.mapNotNull { (k, v) -> if (k.startsWith(SHOWN) && v is Long) k.removePrefix(SHOWN) to v else null }.toMap()

    override fun add(key: String, at: Long) {
        prefs.edit().putLong(SHOWN + key, at).apply()
    }

    override fun replace(entries: Map<String, Long>) {
        val old = all()
        if (old == entries) return
        val edit = prefs.edit()
        for (k in old.keys - entries.keys) edit.remove(SHOWN + k)
        for ((k, at) in entries) if (old[k] != at) edit.putLong(SHOWN + k, at)
        edit.apply()
    }

    /** As [add], for all of [entries] at once, and on the disk when this returns (the takeover from the app before this one). */
    internal fun seen(entries: Map<String, Long>) {
        if (entries.isEmpty()) return
        val edit = prefs.edit()
        for ((k, at) in entries) edit.putLong(SHOWN + k, at)
        edit.commit()
    }

    private val switches: SharedPreferences by lazy { context.applicationContext.getSharedPreferences(PrefsUserSwitches.FILE, Context.MODE_PRIVATE) }

    /**
     * The user's own switch counts too, and not only what the feature last said: the feature once did not hear that it was
     * switched off when Android had brought the app back on Settings, and then this file said "on" for good. So such a
     * phone is quiet again from the first start after the update, also a start without a screen.
     */
    override var enabled: Boolean
        get() = prefs.getBoolean(ENABLED, true) && switches.getBoolean(Reminders.FEATURE, true)
        set(value) {
            prefs.edit().putBoolean(ENABLED, value).apply()
        }

    override var quietAt: Long
        get() = prefs.getLong(QUIET_AT, 0)
        set(value) {
            prefs.edit().putLong(QUIET_AT, value).apply()
        }

    private companion object {
        const val FILE = "tick_reminders"
        const val SHOWN = "shown:"
        const val ENABLED = "enabled"
        const val QUIET_AT = "quietAt"
    }
}

/** The alarm that wakes the app for the next reminder. */
interface ReminderAlarm {
    /** Wake up at [atMs], replacing the alarm that was set; null: no alarm at all. */
    fun set(atMs: Long?)

    /** The phone lets Tick ring at the exact minute ("Alarms & reminders"). */
    fun exact(): Boolean

    /** The alarm went off or may be gone (a restart, a changed clock): the next [set] sets it anew, also for the same time. */
    fun forget() {}
}

/**
 * [ReminderAlarm] with the platform's `AlarmManager`. Exact when the user allows exact alarms (the default on most
 * phones, a switch under "Alarms & reminders"), otherwise an alarm Android may deliver a few minutes late, also while
 * the phone sleeps. Never throws: a phone that refuses an alarm still shows the reminder at the next sync or start.
 *
 * When the user withdraws the permission, Android stops the app and drops its exact alarms without telling it. So
 * behind an exact alarm stands an inexact one, [BACKUP_MS] later. Normally it never rings: the exact one plans anew.
 */
class AndroidReminderAlarm(context: Context) : ReminderAlarm {
    private val app = context.applicationContext
    private val manager: AlarmManager? get() = app.getSystemService(AlarmManager::class.java)

    @Volatile private var current: Pair<Long?, Boolean>? = null

    private fun intent(request: Int, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(app, request, Intent(ReminderReceiver.ACTION_ALARM, null, app, ReminderReceiver::class.java), flags or PendingIntent.FLAG_IMMUTABLE)

    override fun exact(): Boolean = try {
        manager?.canScheduleExactAlarms() == true
    } catch (_: RuntimeException) {
        false
    }

    override fun forget() {
        current = null
    }

    override fun set(atMs: Long?) {
        val am = manager ?: return
        val exact = exact()
        // The same alarm again (every change of a task plans anew): nothing to tell the system.
        if (current == atMs to exact) return
        try {
            if (atMs == null) {
                drop(am, REQUEST)
                drop(am, BACKUP)
            } else {
                val pending = intent(REQUEST, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
                if (exact) {
                    try {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending)
                    } catch (_: SecurityException) {
                        // The permission went away between asking and setting.
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending)
                    }
                    intent(BACKUP, PendingIntent.FLAG_UPDATE_CURRENT)?.let { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs + BACKUP_MS, it) }
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending)
                    drop(am, BACKUP)
                }
            }
            current = atMs to exact
        } catch (_: RuntimeException) {
            current = null
        }
    }

    private fun drop(am: AlarmManager, request: Int) {
        intent(request, PendingIntent.FLAG_NO_CREATE)?.let { am.cancel(it); it.cancel() }
    }

    private companion object {
        const val REQUEST = 0
        const val BACKUP = 1
        const val BACKUP_MS = 5 * 60_000L
    }
}

/**
 * Reminders on the phone itself: shows a notification when a task's reminder time comes, also without a connection
 * and without the server, and keeps exactly one alarm for the next one. The rules are [ReminderPlan] (`:logic`).
 *
 * [replan] is the whole job: read the open tasks, show what is due and was not shown before, take away notifications
 * whose task was ticked, deleted or moved, and set the alarm for the earliest reminder still to come (or none). It
 * runs after every change of the open tasks (a change on the phone, a sync), shortly after the change so a burst of
 * changes plans once; when the alarm goes off; after a restart of the phone, an update of the app and a change of
 * the clock or the time zone ([ReminderReceiver]); and when the feature is switched on or off.
 *
 * A push of the server ([onPush]) shows through the same board and the same list of shown reminders, so a reminder
 * that comes both ways shows once.
 *
 * @param session reads the login when needed and gives who is logged in, or null. All work here is pinned to that
 *   login: what was worked out for somebody who has gone meanwhile is not shown, kept or set as an alarm.
 * @param lookup the task with this id as the phone has it, also when it is done or in the trash.
 * @param sync fetches the tasks from the server; false when that did not work.
 * @param firstSync when the first sync of this login finished (ms), or null: what passed before it does not ring late.
 * @param before since when this app reminds in the place of the one before it (ms), or 0: what the server had sent by
 *   then was shown by that app, and does not ring once more (docs/switch-over.md).
 * @param strings a text of the app by its resource id, with the value of its one variable when it has one.
 */
class Reminders(
    private val openTasks: Flow<List<Task>>,
    private val lastSync: Flow<Long?>,
    private val session: suspend () -> SessionMark?,
    private val lookup: suspend (String) -> Task?,
    private val sync: suspend () -> Boolean,
    private val firstSync: suspend () -> Long?,
    board: NoticeBoard,
    private val ledger: ReminderLedger,
    private val alarm: ReminderAlarm,
    backend: NoticeBackend,
    private val strings: (id: Int, arg: String?) -> String,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val debounceMs: Long = DEBOUNCE_MS,
    private val before: () -> Long = { 0 },
) {
    val board: NoticeBoard = SessionBoard(board)

    private val mutex = Mutex()
    private val started = AtomicBoolean()

    /** What the buttons of a notification do. */
    val buttons = NoticeButtons(backend, this.board) { kind, status ->
        val texts = Notices.texts
        when (kind) {
            "offline" -> texts?.failedOffline?.let { strings(it, null) }
            "auth" -> texts?.failedAuth?.let { strings(it, null) }
            "server" -> texts?.failedServer?.let { strings(it, status.toString()) }
            else -> null
        }
    }

    /** The phone rings at the exact minute; when false Android may be a few minutes late. */
    val exact: Boolean get() = alarm.exact()

    /** Starts watching the tasks. Called once when the process starts (`TickCore.start`); returns at once. */
    @OptIn(FlowPreview::class)
    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            // The tasks changed, or a sync finished (a task this phone did not know may now be known to be gone).
            combine(openTasks, lastSync) { tasks, synced -> tasks to synced }.debounce(debounceMs).collect { replan() }
        }
    }

    /** The reminders feature was switched on or off. Off: no alarm, and reminders that are due are not shown. */
    fun setEnabled(on: Boolean) {
        scope.launch {
            if (ledger.enabled != on) {
                ledger.enabled = on
                ledger.quietAt = clock()
            }
            replan()
        }
    }

    /**
     * The data of an account went from the phone: every notification of the app goes, whatever the switch of the
     * reminders says, and nothing rings any more. What was shown is forgotten too, unless the same person may come
     * back ([mayReturn]): then a reminder that was shown does not come again.
     *
     * [taken] (`SyncHooks.Wiped`): somebody else is there already. Only what this app showed goes; the others are of the
     * app before this one and of the browser.
     */
    fun wiped(mayReturn: Boolean, taken: Boolean = false) {
        if (taken) board.active().filterNot { it.browser }.forEach(board::remove) else board.cancelAll()
        alarm.set(null)
        if (!mayReturn) ledger.replace(emptyMap())
    }

    /**
     * Plans anew; see the class. Safe to call from anywhere, any number of times. [fresh]: the alarm that was set went
     * off or may be gone, so it is set again whatever the app remembers.
     */
    suspend fun replan(fresh: Boolean = false) = mutex.withLock {
        if (fresh) alarm.forget()
        if (!ledger.enabled || Notices.texts == null) {
            alarm.set(null)
            return@withLock
        }
        val mark = session()
        if (mark == null) {
            // Late work of a login that is over: the alarm and the notifications are somebody else's by now.
            if (SessionMark.pinned() != null) return@withLock
            // Nobody is logged in: nothing may ring, and what is on the screen belongs to an account that is gone.
            alarm.set(null)
            board.cancelAll()
            return@withLock
        }
        withContext(mark) { plan(mark) }
    }

    private suspend fun plan(mark: SessionMark) {
        val open = openTasks.first()
        val now = Instant.ofEpochMilli(clock())
        val items = open.map { it.asReminderTask() }
        val from = before()
        val told = items.mapNotNull { t -> t.remindAt?.takeIf { t.notified && it.toEpochMilli() < from }?.let { ReminderPlan.key(t.id, it) to it.toEpochMilli() } }
        val shown = ledger.all() + told
        if (!board.allowed()) ledger.quietAt = clock()
        val since = firstSync()?.let { Instant.ofEpochMilli(maxOf(it, ledger.quietAt)) }
        val plan = ReminderPlan.plan(items, now, shown.keys, since)
        val byId = open.associateBy { it.id }
        val added = HashMap<String, Long>()
        for (due in plan.due) {
            if (triggered.containsKey(due.id)) continue // its trigger is being told right now
            val task = byId[due.id] ?: continue
            val at = due.remindAt ?: continue
            // Not allowed to notify: not marked as shown, so it shows when notifications are turned on (within the hour).
            if (board.show(reminder(task))) added[ReminderPlan.key(due.id, at)] = at.toEpochMilli()
        }
        val here = mark.ifLive {
            ledger.replace(ReminderPlan.prune(shown + added, items, now))
            alarm.set(plan.next?.toEpochMilli())
        }
        if (here) sweep(byId)
    }

    /**
     * Takes away notifications of tasks that were ticked, deleted or moved (here or elsewhere): `closeStaleNotes` of the
     * web app. And of a task with more than one, which only an older version leaves behind, all but the newest.
     */
    private suspend fun sweep(open: Map<String, Task>) {
        board.tidy()
        val active = board.active(open.keys).filter { it.notice.check && it.notice.taskId != null }
        if (active.isEmpty()) return
        val synced = lastSync.first()
        val (old, good) = active.partition { a ->
            val id = a.notice.taskId!!
            outdated(a, open[id] ?: lookup(id), synced != null && synced > a.postedAt)
        }
        old.forEach(board::remove)
        for (same in good.groupBy { it.notice.taskId }.values) same.sortedByDescending { it.postedAt }.drop(1).forEach(board::remove)
    }

    private fun outdated(a: ActiveNotice, task: Task?, synced: Boolean): Boolean {
        if (ReminderPlan.stale(a.notice.remindInstant, task?.asReminderTask(), synced, a.notice.occurrenceInstant)) return true
        if (!a.browser || task == null) return false
        // One of the browser does not say its time or its turn, only what kind it is (the tags of src/).
        return when {
            // The task waits for its trigger again: a repeating task that moved on.
            a.notice.tag.startsWith("hatrigger-") -> synced && task.json.flag("ha_wait") == true
            // About a time that is still to come, which may be any.
            a.notice.tag.startsWith("clash-") -> false
            // It came at its time, so a time after that is another one.
            else -> task.remindAt?.let { it.toEpochMilli() > a.postedAt + CLOCK_OFF_MS } != false
        }
    }

    /** The notification of a time reminder: what the server's `reminderPayload` gives a browser. */
    fun reminder(task: Task): Notice {
        val texts = Notices.texts
        return Notice(
            tag = task.id,
            title = task.title,
            body = TextCut.to(task.description, BODY_MAX),
            taskId = task.id,
            remindAt = task.json.text("remind_at"),
            occurrence = if (task.parentId == null) task.repeat?.at else null,
            check = true,
            url = "/",
            actions = texts?.let { listOf(NoticeAction(Notice.DONE, strings(it.done, null)), NoticeAction(Notice.SNOOZE, strings(it.snooze, null))) }.orEmpty(),
        )
    }

    /**
     * A push of the server arrived and was opened ([PushInbox]): [payload] is the JSON a browser gets as web push.
     * Shows it, unless it does not say who it is for, is for another account, was shown before, or is a reminder of a
     * task that has meanwhile been ticked, deleted or moved. Starts a sync either way: a push means something
     * changed. Returns the notice when it was shown.
     */
    suspend fun onPush(payload: String?): Notice? {
        val notice = Notice.fromPayload(payload) ?: return null
        if (!ledger.enabled) return null
        val mark = session() ?: return null
        if (notice.to.isNullOrEmpty() || notice.to != mark.userId) return null
        return withContext(mark) {
            var shown: Notice? = null
            byTrigger(triggerTask(notice.tag)) {
                shown = arrived(mark, notice)
                shown != null
            }
            shown
        }
    }

    /** The tasks of which a trigger is being told right now ([byTrigger]), and by how many at once: a push and the browser. */
    private val triggered = ConcurrentHashMap<String, Int>()

    /**
     * [show] tells that a trigger of the task [taskId] went off, and says whether that was shown. For a task that only
     * reminds "when everything is true" its time was a gate until then; after the trigger the server gives it as an
     * ordinary task whose time has passed (`waitingOf` in src/condall.ts), and the phone would ring once more for that.
     * So the time that has passed counts as shown. Only that one: a later time (snoozed, the next turn of a repeating
     * task) rings as always. And when nothing was shown, the late reminder is the only one there is, and it comes.
     *
     * With null [taskId] it is about something else, and only [show] is done.
     */
    suspend fun byTrigger(taskId: String?, show: suspend () -> Boolean): Boolean {
        val mark = session()
        if (taskId == null || mark == null) return show()
        val before = lookup(taskId)?.asReminderTask()
        triggered.merge(taskId, 1, Int::plus)
        var shown = false
        try {
            shown = show()
            if (shown) mutex.withLock {
                val now = clock()
                // The server says it on the time itself, and its clock may be a little ahead of the phone's. Only for a
                // time that was a gate: any other time still to come is a reminder of its own.
                val gate = before?.takeIf { it.gated }?.remindAt?.takeIf { it.toEpochMilli() <= now + CLOCK_OFF_MS }
                val times = listOfNotNull(gate, before?.remindAt?.takeIf { it.toEpochMilli() <= now }, lookup(taskId)?.remindAt?.takeIf { it.toEpochMilli() <= now })
                mark.ifLive { times.distinct().forEach { ledger.add(ReminderPlan.key(taskId, it), it.toEpochMilli()) } }
            }
        } finally {
            triggered.computeIfPresent(taskId) { _, n -> (n - 1).takeIf { it > 0 } }
            if (!shown) scope.launch { replan() }
        }
        return shown
    }

    private suspend fun arrived(mark: SessionMark, notice: Notice): Notice? {
        val at = notice.remindInstant
        val key = if (notice.isTimeReminder && at != null) ReminderPlan.key(notice.taskId!!, at) else null
        if (key != null && key in ledger.all()) {
            scope.launch { sync() }
            return null
        }
        if (notice.check && notice.taskId != null) {
            // The server checked just before sending; the phone's copy may be older or newer than that. Fetch first
            // (a moment), then believe the phone: it also knows what was ticked here and not sent yet.
            val synced = withTimeoutOrNull(PUSH_SYNC_MS) { sync() } == true
            if (ReminderPlan.stale(at, lookup(notice.taskId)?.asReminderTask(), synced, notice.occurrenceInstant)) return null
        } else scope.launch { sync() }
        return mutex.withLock {
            if (key != null && key in ledger.all()) return@withLock null // the alarm showed it while we fetched
            if (!board.show(notice)) return@withLock null
            if (key != null && at != null) mark.ifLive { ledger.add(key, at.toEpochMilli()) }
            notice
        }
    }

    /** A test notification made on the phone itself (Settings); false when notifications are not allowed. */
    fun showTest(title: String, body: String): Boolean = board.show(Notice(tag = Notice.GENERAL, title = title, body = body, url = "/"))

    companion object {
        /** The id of the feature that shows reminders: the name of the user's switch. */
        const val FEATURE = "reminders"

        /** A burst of changes (a sync replaces many tasks) plans once. */
        const val DEBOUNCE_MS = 400L

        /** As the server cuts the notes in a push. */
        const val BODY_MAX = 140

        /** How far the clocks of the phone and the server may be apart. */
        const val CLOCK_OFF_MS = 2 * 60_000L

        /** How long a push waits for fresh tasks before it shows on what the phone has. */
        const val PUSH_SYNC_MS = 8_000L

        private const val TRIGGER = "hatrigger-"

        /** The task of which [tag] says that its trigger went off (`src/hatrigger.ts`); null: it is about something else, such as `hatrigger-share-…`. */
        fun triggerTask(tag: String): String? = tag.removePrefix(TRIGGER).takeIf { tag.startsWith(TRIGGER) && !it.startsWith("share-") }
    }
}

/**
 * Wakes [Reminders] when the phone has something to say about time: the alarm of the next reminder, a restart (alarms
 * do not survive one), an update of the app, a change of the clock or the time zone, and the user allowing exact
 * alarms. Each just plans anew, so an intent from anywhere else can do no harm.
 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val core = TickCore.get(context)
        val pending = goAsync()
        val work = core.scope.launch { core.reminders.replan(fresh = true) }
        // A tap on a notification meanwhile does not wait for this (Aftermath).
        Aftermath.receive(core.context, { pending?.finish() }) { runBlocking { work.join() } }
    }

    companion object {
        const val ACTION_ALARM = "nl.detussenpartij.tick.core.REMINDER_ALARM"
    }
}
