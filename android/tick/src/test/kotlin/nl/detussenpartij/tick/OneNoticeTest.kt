package nl.detussenpartij.tick

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.notify.AndroidNoticeBoard
import nl.detussenpartij.tick.core.notify.Notice
import nl.detussenpartij.tick.core.notify.NoticeBackend
import nl.detussenpartij.tick.core.notify.NoticeTexts
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.notify.PrefsReminderLedger
import nl.detussenpartij.tick.core.notify.ReminderAlarm
import nl.detussenpartij.tick.core.notify.Reminders
import nl.detussenpartij.tick.core.notify.Ringing
import nl.detussenpartij.tick.core.notify.TaskNotes
import nl.detussenpartij.tick.core.notify.asReminderTask
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.LogicRepeatEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * One task has at most one notification of the app, whatever it is about: a newer one takes the place of the older
 * one, rings, and is the one the buttons are for. On the phone's own notification shade, with the real reminders.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class OneNoticeTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val id = "0a000000-0000-4000-8000-000000000001"
    private val minute = 60_000L

    private val texts = Notices.texts
    private lateinit var rig: LegacyRig
    private lateinit var reminders: Reminders

    /** The first time of the task (ms). */
    private var first = 0L

    @Before fun setUp() {
        val any = android.R.string.ok
        Notices.texts = NoticeTexts(any, any, any, any, any, any, any)
    }

    @After fun tearDown() {
        LegacyFakes.reset()
        Notices.texts = texts
    }

    private fun at(ms: Long) = IsoTime.format(ms)

    /** A phone with one task, that repeats every day and is due in ten minutes. */
    private fun phone() {
        LegacyFakes.reset()
        Ringing.cancelAll(app)
        for (file in listOf("tick", "tick_reminders")) app.getSharedPreferences(file, Context.MODE_PRIVATE).edit().clear().commit()
        rig = LegacyRig()
        rig.now = System.currentTimeMillis()
        rig.engine.repeatEngine = LogicRepeatEngine
        LegacyFakes.install(app, rig, FakeGeofences(), FakeActivities())
        reminders = Reminders(
            openTasks = rig.repo.openTasks,
            lastSync = rig.store.meta(Meta.LAST_SYNC).map { it?.toLongOrNull() },
            session = { rig.repo.load(); rig.sessions.mark() },
            lookup = rig.repo::task,
            sync = { rig.repo.refresh(); true },
            firstSync = { rig.store.read { it.meta(Meta.FIRST_SYNC) }?.toLongOrNull() },
            board = AndroidNoticeBoard(app),
            ledger = PrefsReminderLedger(app),
            alarm = object : ReminderAlarm {
                override fun set(atMs: Long?) = Unit
                override fun exact() = true
            },
            backend = object : NoticeBackend {
                override suspend fun task(taskId: String) = rig.repo.task(taskId)?.asReminderTask()
                override suspend fun refresh() = true.also { rig.repo.refresh() }
                override suspend fun done(taskId: String, occurrence: String?) { rig.repo.setDone(taskId, occurrence) }
                override suspend fun snooze(taskId: String, minutes: Int, occurrence: String?) = rig.repo.snooze(taskId, minutes, occurrence)
                override suspend fun post(path: String): ApiResult = rig.repo.post(path)
            },
            strings = { _, arg -> "text" + arg.orEmpty() },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            clock = { rig.now },
        )
        first = rig.now / minute * minute + 10 * minute // a rhythm is in whole minutes
        put("title" to JsonPrimitive("Water the plants"), "description" to JsonPrimitive("time"), "remind_at" to JsonPrimitive(at(first)), "repeat" to daily(at(first)))
    }

    private fun daily(at: String) = buildJsonObject {
        put("rule", "FREQ=DAILY")
        put("start", at)
        put("at", at)
    }

    /** The task on the server, with [more], and fetched. */
    private fun put(vararg more: Pair<String, kotlinx.serialization.json.JsonElement>) = runBlocking {
        rig.server.put(JsonObject((rig.server.task(id) ?: serverTask(id, lat = 52.0)) + more))
        rig.repo.refresh()
    }

    private val task get() = runBlocking { rig.repo.task(id)!! }

    /** The reminder comes due; when it was before, the task gets a new time first. */
    private fun due() {
        if (task.remindAt!!.toEpochMilli() <= rig.now) put("remind_at" to JsonPrimitive(at(rig.now + 10 * minute)))
        rig.now = task.remindAt!!.toEpochMilli()
    }

    private fun push(body: String, tag: String? = null, remindAt: String? = null, buttons: List<String> = listOf("done", "snooze"), occurrence: String = task.repeat!!.at) = runBlocking {
        val payload = buildJsonObject {
            put("title", "Water the plants")
            put("body", body)
            put("taskId", id)
            put("to", "u1")
            put("check", true)
            tag?.let { put("tag", "$it-$id") }
            remindAt?.let { put("remindAt", it) }
            put("occurrence", occurrence)
            put("actions", kotlinx.serialization.json.JsonArray(buttons.map { b -> buildJsonObject { put("action", b); put("title", b) } }))
        }
        reminders.onPush(payload.toString())
    }

    /** Every kind of notification a task can have, by the text it shows. */
    private val kinds: Map<String, () -> Unit> = linkedMapOf(
        "time" to { due(); runBlocking { reminders.replan() } },
        "time by push" to { due(); push("time by push", remindAt = at(rig.now)) },
        "after In 1 hour" to {
            runBlocking {
                rig.repo.editTask(id) { put("description", "after In 1 hour") }
                rig.repo.snooze(id, 60)
                rig.now += 60 * minute
                reminders.replan()
            }
        },
        "trigger" to { push("trigger", tag = "hatrigger") },
        "overdue" to {
            rig.now = maxOf(rig.now, task.remindAt!!.toEpochMilli())
            push("overdue", tag = "overdue", remindAt = at(task.remindAt!!.toEpochMilli()), buttons = listOf("done", "tomorrow"))
        },
        "clash" to {
            if (task.remindAt!!.toEpochMilli() <= rig.now) put("remind_at" to JsonPrimitive(at(rig.now + 10 * minute)))
            push("clash", tag = "clash", remindAt = at(task.remindAt!!.toEpochMilli()), buttons = listOf("reschedule", "free"))
        },
        "place" to { assertTrue(Notify.location(app, id, "52.0|4.9|200.0|enter", task.repeat!!.at, "Water the plants", "place")) },
    )

    private fun text(n: StatusBarNotification) = n.notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private fun texts() = nm.shown().map(::text)

    /** Rings when it is put there: on top of another one too, with others standing (on Android 16 only in a group with a quiet summary), and in a channel with sound. */
    private fun rings(n: Notification): Boolean = n.flags and Notification.FLAG_ONLY_ALERT_ONCE == 0 && n.groupAlertBehavior == Notification.GROUP_ALERT_ALL &&
        n.group != null && nm.summary()?.notification?.let { it.group == n.group && it.groupAlertBehavior == Notification.GROUP_ALERT_CHILDREN } == true &&
        nm.getNotificationChannel(n.channelId).importance == NotificationManager.IMPORTANCE_HIGH

    @Test fun `two notifications of one task, of whatever kinds and in whatever order - the newest stands there alone, and rings`() {
        val wrong = ArrayList<String>()
        for ((first, one) in kinds) for ((second, two) in kinds) {
            phone()
            one()
            assertEquals("only $first", 1, texts().size)
            two()
            val case = "$first, then $second"
            // The task itself says "time"; what was typed for the snooze stays its text.
            val expected = if (second == "time" && first == "after In 1 hour") first else second
            if (texts() != listOf(expected)) wrong += "$case: ${texts()}" else if (!rings(nm.shown().single().notification)) wrong += "$case: silent"
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test fun `one reminder by the alarm and by push rings once, whichever is first`() = runBlocking {
        for (pushFirst in listOf(true, false)) {
            phone()
            due()
            val moment = at(rig.now)
            if (pushFirst) push("push", remindAt = moment)
            reminders.replan()
            val before = nm.shown().single()
            if (!pushFirst) push("push", remindAt = moment)
            reminders.replan()
            assertEquals("push first: $pushFirst", listOf(if (pushFirst) "push" else "time"), texts())
            assertTrue("nothing was put there again", before.notification === nm.shown().single().notification)
        }
    }

    @Test fun `a message about sharing stands beside the reminder of the task`() = runBlocking {
        phone()
        kinds.getValue("time")()
        for ((tag, body) in listOf("share-$id" to "Alex ticked it", "share-loc-$id" to "Alex gave it a place", "slist-5" to "Sanne shares a list")) {
            reminders.onPush("""{"title":"Tick","body":"$body","tag":"$tag","url":"/?task=$id","to":"u1","actions":[]}""")
        }
        assertEquals(setOf("time", "Alex ticked it", "Alex gave it a place", "Sanne shares a list"), texts().toSet())
        kinds.getValue("trigger")()
        assertEquals(setOf("trigger", "Alex ticked it", "Alex gave it a place", "Sanne shares a list"), texts().toSet())
        // Every one of them rings with the others standing, a place alert of another task too.
        assertTrue(Notify.location(app, "0a000000-0000-4000-8000-000000000002", place, null, "Buy stamps", "At the shop"))
        assertEquals(5, nm.shown().size)
        assertEquals(emptyList<String>(), nm.shown().filterNot { rings(it.notification) }.map(::text))
        AndroidNoticeBoard(app).cancelAll()
        assertEquals("logged out: nothing left behind", 0, nm.activeNotifications.size)
    }

    @Test fun `every notification of the app comes and goes through Ringing`() {
        val sources = listOf("../core/src", "src").flatMap { File(it).listFiles().orEmpty().toList() }.filterNot { it.name.startsWith("test") }
        assertTrue("run from android/tick", sources.size > 5)
        val direct = Regex("""\.(notify|notifyAsUser)\(|(nm|manager)\??\.cancel""")
        val found = sources.flatMap { it.walkTopDown().filter { f -> f.extension == "kt" || f.extension == "java" } }
            .filter { f -> f.readText().let { "NotificationManager" in it && direct.containsMatchIn(it) } }.map { it.name }
        assertEquals(listOf("Ringing.kt"), found)
    }

    // ---------- what an older version left ----------

    private val place = "52.0|4.9|200.0|enter"

    private fun note(text: String, channel: String = Notices.CHANNEL) = Notification.Builder(app, channel).setSmallIcon(R.drawable.ic_notify).setContentTitle("Water the plants").setContentText(text)

    /** As 2.0.0-m6k put them there: under the server's tag, and nothing says when it rang. */
    private fun m6k(kind: String?, remindAt: String? = null) {
        val tag = listOfNotNull(kind, id).joinToString("-")
        val json = buildJsonObject {
            put("tag", tag)
            put("title", "Water the plants")
            put("body", "m6k $kind")
            put("taskId", id)
            put("check", true)
            remindAt?.let { put("remindAt", it) }
            put("occurrence", task.repeat!!.at)
        }
        nm.notify(tag, 1, note("m6k $kind").addExtras(Bundle().apply { putString(Notices.EXTRA_NOTICE, json.toString()) }).build())
    }

    /** A place alert of m6k and of the app before this one: without a name, the number is the hash of the task's id. */
    private fun oldPlace() = nm.notify(id.hashCode(), note("old place", Notify.CHANNEL).addExtras(Bundle().apply {
        putString("tick_key", place)
        putString("tick_occurrence", task.repeat!!.at)
    }).build())

    /** What the browser handed to the app before this one. */
    private fun browser(kind: String?) = nm.notify("p#https://tick.example.com/#1" + listOfNotNull(kind, id).joinToString("-"), -1, note("browser $kind").build())

    private fun leftovers() {
        Notify.ensureChannel(app)
        AndroidNoticeBoard(app).ensureChannel()
        m6k(null, remindAt = at(task.remindAt!!.toEpochMilli()))
        m6k("hatrigger")
        oldPlace()
        browser(null)
        browser("hatrigger")
        browser("overdue")
        nm.notify("p#https://tick.example.com/#1share-$id", -1, note("Alex ticked it").build())
        assertEquals(7, texts().size)
    }

    @Test fun `what older versions left of a task goes when a new one comes, whatever kind it is`() {
        for ((kind, ring) in kinds) {
            phone()
            leftovers()
            ring()
            assertEquals(setOf(kind, "Alex ticked it"), texts().toSet())
        }
    }

    @Test fun `right after the update one of them is left, and none when the task is ticked or deleted elsewhere`() = runBlocking {
        for (gone in listOf("done" to JsonPrimitive(true), "deleted_at" to JsonPrimitive("2030-01-01T00:00:00.000Z"))) {
            phone()
            rig.now = task.remindAt!!.toEpochMilli()
            PrefsReminderLedger(app).add("$id|${rig.now}", rig.now)
            leftovers()
            reminders.replan()
            assertEquals(2, texts().size)
            assertTrue("Alex ticked it" in texts())
            put(gone)
            reminders.replan()
            Notify.sweep(app) // after every round of the sync (LocationSync): a place alert without the id of its task
            assertEquals(listOf("Alex ticked it"), texts())
        }
    }

    @Test fun `Done on one of m6k takes the others along`() = runBlocking {
        phone()
        AndroidNoticeBoard(app).ensureChannel()
        m6k(null, remindAt = at(task.remindAt!!.toEpochMilli()))
        m6k("hatrigger")
        val old = Notice.fromJson(nm.shown().first { it.tag == id }.notification.extras.getString(Notices.EXTRA_NOTICE))!!
        rig.server.offline = true // the small server of the tests knows no repeating tasks
        reminders.buttons.press(old, Notice.DONE)
        assertEquals(emptyList<String>(), texts())
        assertEquals("and the task moved on", first + 24 * 60 * minute, task.remindAt!!.toEpochMilli())
    }

    // ---------- the task is done ----------

    @Test fun `ticked anywhere, or deleted, every kind goes - also when the task repeats and only moves on`() {
        val ways: Map<String, () -> Unit> = linkedMapOf(
            "in the app" to { runBlocking { rig.repo.setDone(id); reminders.replan() } },
            "on the computer" to {
                val next = at(first + 24 * 60 * minute)
                put("remind_at" to JsonPrimitive(next), "repeat" to daily(next))
                runBlocking { reminders.replan() }
            },
            "in the widget or on a place alert" to { Notify.cancel(app, id, task.repeat!!.at) },
            "with its own button" to {
                val shown = nm.shown().single().notification.extras.getString(Notices.EXTRA_NOTICE)
                runBlocking { reminders.buttons.press(Notice.fromJson(shown)!!, Notice.DONE) }
            },
            "deleted" to { runBlocking { rig.repo.deleteTask(id); reminders.replan() } },
        )
        for ((kind, ring) in kinds) for ((way, end) in ways) {
            phone()
            ring()
            assertEquals(1, texts().size)
            // The small server of the tests knows no repeating tasks and no trash: what the phone does by itself is enough.
            rig.server.offline = way != "on the computer"
            end()
            assertEquals("$kind, $way", emptyList<String>(), texts())
        }
    }

    @Test fun `what rang for the next time stays when the time before it is ticked late`() = runBlocking {
        phone()
        val before = task.repeat!!.at
        val next = at(first + 24 * 60 * minute)
        put("remind_at" to JsonPrimitive(next), "repeat" to daily(next))
        for (kind in listOf("trigger", "place")) {
            kinds.getValue(kind)()
            Notify.cancel(app, id, before) // a tap on what the widget still showed
            reminders.replan()
            assertEquals(listOf(kind), texts())
        }
        // The phone hears of the new time after the notification of it: its older copy takes nothing away.
        put("remind_at" to JsonPrimitive(before), "repeat" to daily(before))
        reminders.replan()
        assertEquals(listOf("place"), texts())
    }

    @Test fun `a trigger of a time that was ticked on this phone meanwhile does not come any more`() {
        phone()
        val before = task.repeat!!.at
        runBlocking { rig.repo.setDone(id) }
        push("trigger", tag = "hatrigger", occurrence = before)
        assertEquals(emptyList<String>(), texts())
    }

    @Test fun `swiping away what came in the place of a place alert still sets the place again`() {
        phone()
        kinds.getValue("place")()
        val swiped = nm.shown().single().notification.deleteIntent
        for (kind in listOf("trigger", "time")) {
            kinds.getValue(kind)()
            assertEquals(swiped, nm.shown().single().notification.deleteIntent)
        }
    }

    // ---------- the browser, after the switch-over ----------

    @Test fun `what the browser still hands over takes the place of the app's own, and goes with the task`() = runBlocking {
        phone()
        kinds.getValue("time")()
        val tag = "p#https://tick.example.com/#1hatrigger-$id"
        nm.notify(tag, -1, note("browser").build())
        TaskNotes.handedOver(app, tag, -1)
        assertEquals("under the name the browser looks for", listOf(tag), nm.shown().map { it.tag })
        kinds.getValue("time")()
        assertEquals(listOf("time"), texts())

        // It does not say which time it is about; the task waiting for its trigger again does.
        Ringing.cancelAll(app)
        browser("hatrigger")
        reminders.replan()
        assertEquals(1, texts().size)
        rig.now = System.currentTimeMillis() + minute
        put("ha_wait" to JsonPrimitive(true))
        reminders.replan()
        assertEquals(emptyList<String>(), texts())
    }

    @Test fun `only the tags about the task itself are its notification`() {
        for (kind in listOf("", "overdue-", "hatrigger-", "clash-")) assertEquals(kind, id, TaskNotes.browserTask("p#https://tick.example.com/#1$kind$id"))
        for (other in listOf("p#https://tick.example.com/#1share-$id", "p#https://tick.example.com/#1hatrigger-share-$id", "p#https://tick.example.com/#1copy-$id", "p#https://tick.example.com/#1tick", id, null)) {
            assertNull(other, TaskNotes.browserTask(other))
        }
    }
}
