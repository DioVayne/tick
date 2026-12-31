package nl.detussenpartij.tick.core.notify

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.takeover.BrowserNotes
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import nl.detussenpartij.tick.logic.ReminderPlan
import nl.detussenpartij.tick.logic.ReminderTask
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

/**
 * Reminders on the phone itself, on the real data layer (a [Rig] with its small server) with a notification shade,
 * an alarm and a list of shown reminders in memory.
 */
class RemindersTest {
    private val minute = 60_000L

    /** [before]: the app starts anew on the same phone: its data, its notifications and its list of shown reminders are still there. */
    private class Bench(account: Account? = Rig.ACCOUNT, before: Bench? = null) {
        val rig: Rig = before?.rig ?: Rig(account)
        val board: FakeBoard = before?.board ?: FakeBoard()
        val ledger: MemoryLedger = before?.ledger ?: MemoryLedger()

        /** Holds up the sync a push starts. */
        var slow: CompletableDeferred<Unit>? = null
        /** Since when this app reminds in the place of the one before it. */
        var updated = 0L
        val alarm = FakeAlarm()
        val reminders = Reminders(
            openTasks = rig.repo.openTasks,
            lastSync = rig.store.meta(Meta.LAST_SYNC).map { it?.toLongOrNull() },
            session = {
                rig.repo.load()
                rig.sessions.mark()
            },
            lookup = rig.repo::task,
            sync = {
                slow?.await()
                rig.engine.sync(Parts.TASKS) is SyncResult.Ok
            },
            firstSync = { rig.store.read { it.meta(Meta.FIRST_SYNC) }?.toLongOrNull() },
            board = board,
            ledger = ledger,
            alarm = alarm,
            backend = object : NoticeBackend {
                override suspend fun task(taskId: String): ReminderTask? = rig.repo.task(taskId)?.asReminderTask()
                override suspend fun refresh() = rig.engine.sync(Parts.TASKS) is SyncResult.Ok
                override suspend fun done(taskId: String, occurrence: String?) {
                    rig.repo.setDone(taskId, occurrence)
                }
                override suspend fun snooze(taskId: String, minutes: Int, occurrence: String?) = rig.repo.snooze(taskId, minutes, occurrence)
                override suspend fun post(path: String): ApiResult = rig.repo.post(path)
            },
            strings = { id, arg -> "text$id" + arg.orEmpty() },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            clock = { rig.now },
            debounceMs = 0,
            before = { updated },
        )

        fun at(minutes: Long): String = IsoTime.format(rig.now + minutes * 60_000L)

        /** Puts tasks on the server and fetches them. */
        suspend fun given(vararg tasks: kotlinx.serialization.json.JsonObject) {
            rig.server.put(*tasks)
            rig.repo.refresh()
            board.now = rig.now
        }

        fun reminder(id: String, minutes: Long, vararg more: Pair<String, JsonElement>) = task(id, "remind_at" to str(at(minutes)), *more)
    }

    @Before fun texts() {
        Notices.texts = NoticeTexts(channelName = 1, channelDescription = 2, done = 3, snooze = 4, failedOffline = 6, failedAuth = 7, failedServer = 8)
    }

    @After fun noTexts() {
        Notices.texts = null
    }

    @Test fun `a reminder whose time has come is shown once, like the server's push`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", -1, "title" to str("Call Sam"), "description" to str("About the trip")))
        b.reminders.replan()
        val note = b.board.shown.single()
        assertEquals("a", note.tag)
        assertEquals("Call Sam", note.title)
        assertEquals("About the trip", note.body)
        assertEquals(listOf(NoticeAction(Notice.DONE, "text3"), NoticeAction(Notice.SNOOZE, "text4")), note.actions)
        assertTrue(note.isTimeReminder)
        assertEquals(b.at(-1), note.remindAt)

        // Planning again shows nothing new, also not after the notification was swiped away.
        b.reminders.replan()
        b.board.swipe("a")
        b.reminders.replan()
        assertEquals(1, b.board.shown.size)
        assertEquals(setOf(ReminderPlan.key("a", Instant.ofEpochMilli(b.rig.now - minute))), b.ledger.entries.keys)
    }

    @Test fun `after the update from the app before this one, what the server had sent by then does not ring again`() = runBlocking {
        val b = Bench()
        b.updated = b.rig.now
        // Made after the last refresh of that app, so the takeover did not know them.
        val sent = "notified" to kotlinx.serialization.json.JsonPrimitive(true)
        b.given(b.reminder("told", -10, "title" to str("Told"), sent), b.reminder("not", -10, "title" to str("Not sent yet")))
        b.reminders.replan()
        assertEquals(listOf("Not sent yet"), b.board.shown.map { it.title })
        // What comes due from here on is this app's.
        b.rig.now += 30 * minute
        b.given(b.reminder("after", -1, "title" to str("After"), sent))
        b.reminders.replan()
        assertEquals(listOf("Not sent yet", "After"), b.board.shown.map { it.title })
    }

    @Test fun `somebody else logs in between working a reminder out and showing it - nothing shows, no alarm, nothing remembered`() = runBlocking {
        val b = Bench()
        b.rig.server.put(b.reminder("a", -1, "title" to str("Call Sam")), b.reminder("b", 30))
        val mark = b.rig.sessions.current()!!
        b.rig.store.write { tx -> b.rig.server.tasks.values.forEach { tx.putTask(it.asTask()) }; tx.setMeta(Meta.LAST_SYNC, b.rig.now.toString()) }
        b.alarm.set(12345)
        b.board.show(Notice(tag = "of-alex", title = "Of Alex"))
        val alarms = b.alarm.asked.size
        // The work goes on for the login it began for, and that one is over by now.
        b.rig.sessions.end(mayReturn = false)
        b.rig.sessions.begin(Account("https://tick.test", "tick_alex", "u2"))
        withContext(mark) { b.reminders.replan() }
        assertEquals("nothing came, and what is there stays", listOf("of-alex"), b.board.on.keys.toList())
        assertEquals("the alarm of the new login stays", alarms, b.alarm.asked.size)
        assertEquals(emptySet<String>(), b.ledger.entries.keys)
    }

    @Test fun `one alarm, for the earliest reminder still to come, and none when nothing is planned`() = runBlocking {
        val b = Bench()
        b.given(task("plain"))
        b.reminders.replan()
        assertNull("nothing planned: nothing wakes the phone", b.alarm.at)

        b.given(b.reminder("later", 90), b.reminder("soon", 20), b.reminder("past", -5))
        b.reminders.replan()
        assertEquals(b.rig.now + 20 * minute, b.alarm.at)
        assertEquals(listOf("past"), b.board.shown.map { it.tag })

        // The alarm goes off: that one shows, the alarm moves to the next.
        b.rig.now += 20 * minute
        b.reminders.replan()
        assertEquals(listOf("past", "soon"), b.board.shown.map { it.tag })
        assertEquals(b.rig.now + 70 * minute, b.alarm.at)

        b.rig.now += 70 * minute
        b.reminders.replan()
        assertEquals(listOf("past", "soon", "later"), b.board.shown.map { it.tag })
        assertNull(b.alarm.at)
    }

    @Test fun `after the alarm went off or the phone restarted the alarm is set anew`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("soon", 20))
        b.reminders.replan()
        assertEquals(0, b.alarm.forgotten)
        // What the receiver does (alarm, restart, changed clock): the system may have lost the alarm.
        b.reminders.replan(fresh = true)
        assertEquals(1, b.alarm.forgotten)
        assertEquals(b.rig.now + 20 * minute, b.alarm.at)
    }

    @Test fun `In 1 hour is a new reminder an hour later`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", 0))
        b.reminders.replan()
        b.reminders.buttons.press(b.board.shown.single(), Notice.SNOOZE)
        assertTrue(b.board.on.isEmpty())
        b.reminders.replan()
        assertEquals(b.rig.now + 60 * minute, b.alarm.at)
        assertEquals(b.at(60), b.rig.server.tasks.getValue("a")["remind_at"]?.let { (it as kotlinx.serialization.json.JsonPrimitive).content })

        b.rig.now += 60 * minute
        b.reminders.replan()
        assertEquals(2, b.board.shown.size)
    }

    @Test fun `Done ticks the task and it never rings again`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", 0))
        b.reminders.replan()
        b.reminders.buttons.press(b.board.shown.single(), Notice.DONE)
        assertEquals(true, b.rig.server.tasks.getValue("a")["done"]?.let { (it as kotlinx.serialization.json.JsonPrimitive).content.toBoolean() })
        b.reminders.replan()
        assertTrue(b.board.on.isEmpty())
        assertNull(b.alarm.at)
    }

    @Test fun `the buttons work without a connection and are sent later`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", 0))
        b.reminders.replan()
        b.rig.server.offline = true
        b.reminders.buttons.press(b.board.shown.single(), Notice.DONE)
        assertTrue(b.board.on.isEmpty())
        assertTrue(b.rig.open().none { it.id == "a" })
        b.rig.server.offline = false
        b.rig.repo.refresh()
        assertEquals("true", (b.rig.server.tasks.getValue("a")["done"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test fun `while notifications are not allowed nothing counts as shown`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", -1))
        b.board.allow = false
        b.reminders.replan()
        assertTrue(b.ledger.entries.isEmpty())
        b.board.allow = true
        b.reminders.replan()
        assertEquals(listOf("a"), b.board.shown.map { it.tag })
    }

    @Test fun `a task that waits for more than its time does not ring on its time`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("gate", -1, "conditions" to str("all")), b.reminder("waiting", -1, "cond_wait" to bool(true)), b.reminder("ha", -1, "ha_wait" to bool(true)))
        b.reminders.replan()
        // ha_wait alone is a task that also has a trigger: its time still reminds.
        assertEquals(listOf("ha"), b.board.shown.map { it.tag })
        assertNull(b.alarm.at)
    }

    @Test fun `a reminder the server already sent still shows within the hour, not after`() = runBlocking {
        val b = Bench()
        b.given(
            b.reminder("fresh", -30, "notified" to bool(true)),
            b.reminder("old", -90, "notified" to bool(true)),
            b.reminder("unsent", -600),
        )
        b.reminders.replan()
        assertEquals(listOf("unsent", "fresh"), b.board.shown.map { it.tag })
    }

    @Test fun `a reminder this phone hears about hours late still rings, once`() = runBlocking {
        val b = Bench()
        b.given(task("other"))
        b.reminders.replan()

        // The phone is out of reach for two and a half hours. Meanwhile a reminder is set on a laptop, its time comes,
        // and after a quarter of an hour the server counts it as done although nothing arrived here.
        b.rig.now += 150 * minute
        b.given(b.reminder("late", -120, "notified" to bool(true)))
        b.reminders.replan()
        assertEquals(listOf("late"), b.board.shown.map { it.tag })

        // Once: not again after a swipe, nor after another sync.
        b.board.swipe("late")
        b.rig.now += 15 * minute
        b.rig.repo.refresh()
        b.reminders.replan()
        assertEquals(1, b.board.shown.size)
    }

    @Test fun `later than a day is too late`() = runBlocking {
        val b = Bench()
        b.given(task("other"))
        b.rig.now += 3 * 24 * 60 * minute
        b.given(b.reminder("dayAgo", -24 * 60, "notified" to bool(true)), b.reminder("tooOld", -24 * 60 - 1, "notified" to bool(true)))
        b.reminders.replan()
        assertEquals(listOf("dayAgo"), b.board.shown.map { it.tag })
    }

    @Test fun `a new login does not ring for what passed before it, not at the next sync either`() = runBlocking {
        val b = Bench(account = null)
        b.rig.server.put(b.reminder("before", -180, "notified" to bool(true)), b.reminder("justBefore", -30, "notified" to bool(true)))
        assertTrue(b.rig.repo.loginWithKey("https://tick.test", "tick_test") is nl.detussenpartij.tick.core.account.LoginResult.Ok)
        assertEquals(2, b.rig.open().size)
        b.reminders.replan()
        assertEquals(listOf("justBefore"), b.board.shown.map { it.tag })
        b.rig.now += 15 * minute
        b.rig.repo.refresh()
        b.reminders.replan()
        assertEquals(1, b.board.shown.size)

        // What comes after the first sync does ring late.
        b.rig.now += 180 * minute
        b.given(b.reminder("after", -100, "notified" to bool(true)))
        b.reminders.replan()
        assertEquals(listOf("justBefore", "after"), b.board.shown.map { it.tag })
    }

    @Test fun `the same person back after a key the server ended does not hear the past day all at once`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("shown", 0))
        b.reminders.replan()
        assertEquals(1, b.board.shown.size)

        // The server ends the key while a change waits; hours later the same person logs in again.
        b.rig.server.intercept = { refusal(401, "err.unauthorized") }
        b.rig.repo.addTask("Waits")
        b.rig.repo.refresh()
        assertNull(b.rig.accounts.load())
        b.reminders.wiped(mayReturn = true)
        b.rig.server.intercept = { null }
        b.rig.now += 300 * minute
        b.rig.server.put(b.reminder("missed", -200, "notified" to bool(true)), b.reminder("missedToo", -90, "notified" to bool(true)))
        assertTrue(b.rig.repo.loginWithKey("https://tick.test", "tick_test") is nl.detussenpartij.tick.core.account.LoginResult.Ok)
        b.rig.repo.refresh()
        assertTrue("the tasks are there again", "missed" in b.rig.open().map { it.id })
        b.reminders.replan()
        assertEquals("nothing of before this login rings", listOf("shown"), b.board.shown.map { it.tag })

        // From here on this phone reminds again: what it hears late does ring.
        b.rig.now += 180 * minute
        b.given(b.reminder("after", -100, "notified" to bool(true)))
        b.reminders.replan()
        assertEquals(listOf("shown", "after"), b.board.shown.map { it.tag })
    }

    @Test fun `late reminders and ticks, edits and repeats`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("ticked", 60), b.reminder("moved", 60), b.reminder("weekly", 60))
        b.reminders.replan()
        b.rig.now += 300 * minute
        val rhythm = kotlinx.serialization.json.buildJsonObject {
            put("rule", str("FREQ=DAILY"))
            put("start", str(b.at(-1500)))
            put("at", str(b.at(-120)))
        }
        // Ticked elsewhere; moved elsewhere to a time that also passed; a repeating task at its next time, passed too.
        b.given(
            b.reminder("ticked", -240, "notified" to bool(true), "done" to bool(true), "done_at" to str(b.at(-200))),
            b.reminder("moved", -90, "notified" to bool(true)),
            b.reminder("weekly", -120, "notified" to bool(true), "repeat" to rhythm),
        )
        b.reminders.replan()
        assertEquals(listOf("weekly", "moved"), b.board.shown.map { it.tag })
        assertEquals(b.at(-90), b.board.shown.last().remindAt)

        // An edit on this phone to a time that passed hours ago: one reminder for the new time, as before.
        b.rig.repo.editTask("moved") { put("remind_at", str(b.at(-200))) }
        b.reminders.replan()
        b.reminders.replan()
        assertEquals(3, b.board.shown.size)
    }

    @Test fun `switched on again, or notifications allowed again, does not ring for the hours before`() = runBlocking {
        val b = Bench()
        b.given(task("other"))
        b.ledger.enabled = false
        b.rig.now += 300 * minute
        b.given(b.reminder("whileOff", -120, "notified" to bool(true)))
        b.reminders.replan()
        b.reminders.setEnabled(true)
        assertTrue(b.board.shown.isEmpty())

        b.board.allow = false
        b.rig.now += 300 * minute
        b.given(b.reminder("whileBlocked", -120, "notified" to bool(true)))
        b.reminders.replan()
        b.board.allow = true
        b.rig.now += minute
        b.reminders.replan()
        assertTrue(b.board.shown.isEmpty())
    }

    @Test fun `subtasks and repeating tasks remind like any other`() = runBlocking {
        val b = Bench()
        val repeat = kotlinx.serialization.json.buildJsonObject {
            put("rule", str("FREQ=WEEKLY"))
            put("start", str(b.at(0)))
            put("at", str(b.at(0)))
        }
        b.given(task("parent"), b.reminder("child", 0, "parent_id" to str("parent")), b.reminder("weekly", 0, "repeat" to repeat))
        b.reminders.replan()
        assertEquals(setOf("child", "weekly"), b.board.shown.map { it.tag }.toSet())
        assertEquals(b.at(0), b.board.shown.single { it.tag == "weekly" }.occurrence)
        assertNull(b.board.shown.single { it.tag == "child" }.occurrence)
    }

    @Test fun `a task ticked or moved elsewhere loses its notification after the sync`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("ticked", -1), b.reminder("moved", -1), b.reminder("binned", -1), b.reminder("stays", -1))
        b.reminders.replan()
        assertEquals(4, b.board.on.size)

        b.rig.now += minute
        b.rig.server.put(
            b.rig.server.tasks.getValue("ticked").let { kotlinx.serialization.json.JsonObject(it + ("done" to bool(true)) + ("done_at" to str(b.at(0)))) },
            b.rig.server.tasks.getValue("moved").let { kotlinx.serialization.json.JsonObject(it + ("remind_at" to str(b.at(600)))) },
            b.rig.server.tasks.getValue("binned").let { kotlinx.serialization.json.JsonObject(it + ("deleted_at" to str(b.at(0)))) },
            // The server marking it as sent is no reason to take it away.
            b.rig.server.tasks.getValue("stays").let { kotlinx.serialization.json.JsonObject(it + ("notified" to bool(true))) },
        )
        b.rig.repo.refresh()
        b.reminders.replan()
        assertEquals(setOf("stays"), b.board.on.keys)
        assertEquals("the moved one rings at its new time", b.rig.now + 600 * minute, b.alarm.at)
    }

    @Test fun `logged out nothing rings and the notifications go`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", -1), b.reminder("b", 30))
        b.reminders.replan()
        assertEquals(1, b.board.on.size)
        b.rig.repo.logout(agreed = 99)
        b.reminders.replan()
        assertTrue(b.board.on.isEmpty())
        assertNull(b.alarm.at)

        val nobody = Bench(account = null)
        nobody.reminders.replan()
        assertNull(nobody.alarm.at)
        assertTrue(nobody.board.shown.isEmpty())
    }

    @Test fun `when the account goes every notification goes, also with the reminders switched off`() = runBlocking {
        for (mayReturn in listOf(false, true)) {
            val b = Bench()
            b.given(b.reminder("a", -1), b.reminder("b", 30))
            b.reminders.replan()
            b.ledger.enabled = false
            assertEquals(1, b.board.on.size)
            b.reminders.wiped(mayReturn)
            assertTrue(b.board.on.isEmpty())
            assertNull(b.alarm.at)
            assertEquals("the same person does not see it twice", mayReturn, b.ledger.all().isNotEmpty())
        }
    }

    @Test fun `switched off there is no alarm and nothing shows`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", -1), b.reminder("b", 30))
        b.ledger.enabled = false
        b.reminders.replan()
        assertTrue(b.board.shown.isEmpty())
        assertEquals(listOf<Long?>(null), b.alarm.asked)
        assertNull(b.reminders.onPush("""{"title":"x","taskId":"a","to":"u1"}"""))

        b.reminders.setEnabled(true)
        assertEquals(listOf("a"), b.board.shown.map { it.tag })
        assertEquals(b.rig.now + 30 * minute, b.alarm.at)
    }

    @Test fun `without the app's texts there are no notifications at all`() = runBlocking {
        Notices.texts = null
        val b = Bench()
        b.given(b.reminder("a", -1))
        b.reminders.replan()
        assertTrue(b.board.shown.isEmpty())
        assertNull(b.alarm.at)
    }

    @Test fun `a change of the tasks plans anew by itself`() = runBlocking {
        val b = Bench()
        b.reminders.start()
        b.reminders.start() // twice does no harm
        b.rig.repo.load()
        b.rig.repo.addTask("Call Sam", remindAt = Instant.ofEpochMilli(b.rig.now + 45 * minute))
        eventually { b.alarm.at == b.rig.now + 45 * minute }
        val id = b.rig.open().single().id
        b.rig.repo.setDone(id)
        eventually { b.alarm.at == null }
    }

    @Test fun `the list of shown reminders stays small`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", -1))
        // Shown long ago, for tasks that no longer have that time.
        for (i in 1..30) b.ledger.entries[ReminderPlan.key("gone$i", Instant.ofEpochMilli(b.rig.now - 30L * 24 * 60 * minute))] = b.rig.now - 30L * 24 * 60 * minute
        b.reminders.replan()
        assertEquals(1, b.ledger.entries.size)
        val writes = b.ledger.writes
        b.reminders.replan()
        assertEquals("nothing changed: nothing written", writes, b.ledger.writes)
    }

    // ---------- a push of the server ----------

    private fun Bench.push(id: String, minutes: Long, to: String? = "u1") =
        """{"title":"$id","body":"","taskId":"$id","url":"/","actions":[{"action":"done","title":"Done"},{"action":"snooze","title":"In 1 hour"}],"check":true,"remindAt":"${at(minutes)}"${to?.let { ""","to":"$it"""" }.orEmpty()}}"""

    @Test fun `the alarm and the push of one reminder show one notification, whichever is first`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", 0), b.reminder("b", 0))
        // The alarm first.
        b.reminders.replan()
        assertEquals(2, b.board.shown.size)
        b.board.swipe("a")
        assertNull(b.reminders.onPush(b.push("a", 0)))
        assertEquals(2, b.board.shown.size)

        // The push first.
        val c = Bench()
        c.given(c.reminder("a", 0))
        assertNotNull(c.reminders.onPush(c.push("a", 0)))
        c.board.swipe("a")
        c.reminders.replan()
        assertNull(c.reminders.onPush(c.push("a", 0)))
        assertEquals(1, c.board.shown.size)
    }

    @Test fun `a late push and the same push twice are silent, also after a swipe or a tick`() = runBlocking {
        // The server pushes up to 4 minutes late, and in rare cases twice; the phone rang on time by itself.
        for (after in listOf("nothing", "swipe", "tick", "tick offline")) for (daily in listOf(false, true)) {
            val b = Bench()
            val repeat = if (daily) arrayOf("repeat" to buildJsonObject {
                put("rule", "FREQ=DAILY")
                put("start", b.at(0))
                put("at", b.at(0))
            }) else emptyArray<Pair<String, JsonElement>>()
            b.given(b.reminder("a", 0, *repeat))
            b.reminders.replan()
            assertEquals(1, b.board.shown.size)
            val push = b.push("a", 0)
            b.rig.now += minute
            if (after == "tick offline") b.rig.server.offline = true
            if (after == "swipe") b.board.swipe("a")
            if (after.startsWith("tick")) b.rig.repo.setDone("a")
            b.rig.now += 3 * minute
            val case = "$after, daily: $daily"
            assertNull(case, b.reminders.onPush(push))
            assertNull(case, b.reminders.onPush(push))
            // What the push woke the app for: the sync it starts plans anew. And an app that was closed meanwhile.
            b.reminders.replan()
            val fresh = Bench(before = b)
            assertNull(case, fresh.reminders.onPush(push))
            fresh.reminders.replan(fresh = true)
            assertEquals(case, 1, b.board.shown.size)
        }
    }

    @Test fun `the same push twice at the same moment shows once`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", 0))
        val gate = CompletableDeferred<Unit>()
        b.slow = gate
        val both = List(2) { async(Dispatchers.Unconfined) { b.reminders.onPush(b.push("a", 0)) } }
        assertTrue("both wait for fresh tasks", b.board.shown.isEmpty())
        gate.complete(Unit)
        assertEquals(1, both.awaitAll().count { it != null })
        b.reminders.replan()
        assertEquals(1, b.board.shown.size)
    }

    @Test fun `a snoozed or changed time is a new reminder, by push and by the phone itself`() = runBlocking {
        for (pushFirst in listOf(false, true)) {
            val b = Bench()
            b.given(b.reminder("snoozed", 0), b.reminder("moved", 0))
            b.reminders.replan()
            val late = listOf(b.push("snoozed", 0), b.push("moved", 0))
            b.rig.repo.snooze("snoozed", 60)
            b.rig.repo.editTask("moved") { put("remind_at", b.at(60)) }
            assertEquals("the late push of the old time stays silent", listOf(null, null), late.map { b.reminders.onPush(it) })
            b.reminders.replan()
            assertEquals(2, b.board.shown.size)

            b.rig.now += 60 * minute
            if (pushFirst) for (id in listOf("snoozed", "moved")) assertNotNull(id, b.reminders.onPush(b.push(id, 0)))
            b.reminders.replan()
            assertEquals("push first: $pushFirst", listOf("moved", "moved", "snoozed", "snoozed"), b.board.shown.map { it.tag }.sorted())
            for (id in listOf("snoozed", "moved")) assertNull(id, b.reminders.onPush(b.push(id, 0)))
            assertEquals(4, b.board.shown.size)
        }
    }

    @Test fun `a push for another account is not shown`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", 0))
        assertNull(b.reminders.onPush(b.push("a", 0, to = "u2")))
        assertTrue(b.board.shown.isEmpty())
        assertNull("it does not say who it is for", b.reminders.onPush(b.push("a", 0, to = null)))
        assertNull(b.reminders.onPush(b.push("a", 0, to = "")))
        assertTrue(b.board.shown.isEmpty())
        assertNotNull(b.reminders.onPush(b.push("a", 0)))
    }

    @Test fun `a push is not shown while the phone does not know who is logged in`() = runBlocking {
        val b = Bench(Rig.ACCOUNT.copy(userId = ""))
        assertNull(b.reminders.onPush("""{"title":"Tick","to":"u1"}"""))
        assertNull(b.reminders.onPush("""{"title":"Tick","to":""}"""))
        assertTrue(b.board.shown.isEmpty())
    }

    @Test fun `a push of a task that was ticked or moved on this phone meanwhile is not shown`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("ticked", 0), b.reminder("moved", 0))
        b.rig.server.offline = true
        b.rig.repo.setDone("ticked")
        b.rig.repo.snooze("moved")
        assertNull(b.reminders.onPush(b.push("ticked", 0)))
        assertNull(b.reminders.onPush(b.push("moved", 0)))
        assertTrue(b.board.shown.isEmpty())
    }

    @Test fun `a push about a task made elsewhere a moment ago fetches it first`() = runBlocking {
        val b = Bench()
        b.given(task("other"))
        b.rig.server.put(b.reminder("new", 0))
        assertNotNull(b.reminders.onPush(b.push("new", 0)))
        assertNotNull("the task is on the phone now: the buttons work", b.rig.repo.task("new"))
        // Fetched and still unknown: the task is gone, so nothing to remind of.
        assertNull(b.reminders.onPush(b.push("ghost", 0)))
        // No connection: the server checked a moment ago, show it.
        b.rig.server.offline = true
        assertNotNull(b.reminders.onPush(b.push("unseen", 0)))
    }

    /** The push of a trigger: no time in it (`src/hatrigger.ts`). */
    private fun trigger(id: String, occurrence: String? = null) =
        """{"title":"$id","body":"The washing machine is ready","taskId":"$id","check":true,"to":"u1","tag":"hatrigger-$id"${occurrence?.let { ",\"occurrence\":\"$it\"" }.orEmpty()}}"""

    /** "Only when everything is true", a time and a trigger: waiting, and after the server told of the trigger. */
    private fun Bench.waits(id: String, minutes: Long) = reminder(id, minutes, "cond_wait" to bool(true), "ha_wait" to bool(true), "notified" to bool(minutes <= 0))
    private fun Bench.told(id: String, minutes: Long, vararg more: Pair<String, JsonElement>) = reminder(id, minutes, "notified" to bool(true), *more)

    @Test fun `a trigger after the time rings once - the time was only a gate`() = runBlocking {
        for (offline in listOf(false, true)) {
            val b = Bench()
            b.given(b.waits("a", -40))
            b.reminders.replan()
            assertTrue(b.board.shown.isEmpty())
            b.rig.server.put(b.told("a", -40))
            b.rig.server.offline = offline
            assertNotNull(b.reminders.onPush(trigger("a")))
            b.rig.server.offline = false
            b.rig.repo.refresh()
            b.reminders.replan()
            Bench(before = b).reminders.replan(fresh = true)
            assertEquals("offline: $offline", listOf("The washing machine is ready"), b.board.shown.map { it.body })
        }
    }

    @Test fun `a trigger before the time is told on the time, once, also with a phone that is a little behind`() = runBlocking {
        for (ahead in listOf(0L, 1L)) {
            val b = Bench()
            b.given(b.waits("a", 30))
            b.reminders.replan()
            b.rig.now += (30 - ahead) * minute
            b.rig.server.put(b.told("a", ahead))
            assertNotNull(b.reminders.onPush(trigger("a")))
            b.reminders.replan()
            b.rig.now += 5 * minute
            b.reminders.replan()
            assertEquals("ahead: $ahead", 1, b.board.shown.size)
        }
    }

    @Test fun `planning while the push of a trigger waits for fresh tasks does not ring for the time`() = runBlocking {
        val b = Bench()
        b.given(b.waits("a", -40))
        val gate = CompletableDeferred<Unit>()
        b.slow = gate
        val push = async(Dispatchers.Unconfined) { b.reminders.onPush(trigger("a")) }
        // Another round of the sync was first.
        b.given(b.told("a", -40))
        b.reminders.replan()
        assertTrue(b.board.shown.isEmpty())
        gate.complete(Unit)
        assertNotNull(push.await())
        b.reminders.replan()
        assertEquals(1, b.board.shown.size)
    }

    @Test fun `without the push of the trigger the late reminder is the only one, and it comes`() = runBlocking {
        val b = Bench()
        b.given(b.waits("a", -40), b.waits("b", -40))
        b.reminders.replan()
        b.rig.server.put(b.told("a", -40), b.told("b", -40))
        // The push of the one comes while nothing may be shown, that of the other never.
        b.board.allow = false
        assertNull(b.reminders.onPush(trigger("a")))
        b.board.allow = true
        b.rig.repo.refresh()
        b.reminders.replan()
        assertEquals(listOf("a", "b"), b.board.shown.map { it.tag }.sorted())
    }

    @Test fun `after a trigger a later time of the same task rings as always`() = runBlocking {
        // Snoozed.
        val b = Bench()
        b.given(b.waits("a", -40))
        b.rig.server.put(b.told("a", -40))
        assertNotNull(b.reminders.onPush(trigger("a")))
        b.rig.repo.snooze("a", 60)
        b.rig.now += 60 * minute
        b.reminders.replan()
        assertEquals(listOf("hatrigger-a", "a"), b.board.shown.map { it.tag })

        // The next turn of a repeating task.
        val c = Bench()
        fun turn(minutes: Long) = "repeat" to buildJsonObject {
            put("rule", "FREQ=DAILY")
            put("start", c.at(-40))
            put("at", c.at(minutes))
        }
        c.given(c.reminder("a", -40, "cond_wait" to bool(true), "notified" to bool(true), turn(-40)))
        val now = c.at(-40)
        c.rig.server.put(c.told("a", -40, turn(-40)))
        assertNotNull(c.reminders.onPush(trigger("a", now)))
        c.given(c.reminder("a", 60, turn(60)))
        c.rig.now += 60 * minute
        c.reminders.replan()
        assertEquals(listOf("hatrigger-a", "a"), c.board.shown.map { it.tag })

        // Not "everything": the trigger came first, and the time a minute later is a reminder of its own.
        val d = Bench()
        d.given(d.reminder("a", 1, "ha_wait" to bool(true)))
        assertNotNull(d.reminders.onPush(trigger("a")))
        d.rig.now += minute
        d.reminders.replan()
        assertEquals(listOf("hatrigger-a", "a"), d.board.shown.map { it.tag })
    }

    @Test fun `another push about a task leaves its reminder alone`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", 0))
        assertNotNull(b.reminders.onPush("""{"title":"Clash","taskId":"a","check":true,"to":"u1","tag":"clash-a"}"""))
        b.reminders.replan()
        assertEquals(listOf("clash-a", "a"), b.board.shown.map { it.tag })
        assertNull(Reminders.triggerTask("hatrigger-share-u1"))
        assertNull(Reminders.triggerTask("a"))
    }

    @Test fun `other kinds of push show as they come and replace by their tag`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", -600, "notified" to bool(true)))
        val overdue = """{"title":"Overdue: a","body":"","taskId":"a","tag":"overdue-a","check":true,"remindAt":"${b.at(-600)}","to":"u1","actions":[{"action":"done","title":"Done"},{"action":"tomorrow","title":"Tomorrow"}]}"""
        assertNotNull(b.reminders.onPush(overdue))
        assertNotNull("tomorrow's round shows again: not a reminder with a key", b.reminders.onPush(overdue))
        assertEquals(setOf("a"), b.board.on.keys)
        assertTrue(b.ledger.entries.isEmpty())

        assertNotNull(b.reminders.onPush("""{"title":"Sam shares a task with you","body":"Paint the fence","shareId":"s1","to":"u1","actions":[{"action":"accept","title":"Accept"},{"action":"decline","title":"Decline"}]}"""))
        assertNotNull(b.reminders.onPush("""{"title":"Tick","body":"Test notification: push works.","to":"u1"}"""))
        assertEquals(setOf("a", "share-s1", "tick"), b.board.on.keys)
        assertNull(b.reminders.onPush("not a push of Tick"))
    }

    @Test fun `the test notification from Settings`() = runBlocking {
        val b = Bench()
        assertTrue(b.reminders.showTest("Tick", "Test notification: push works."))
        assertEquals("tick", b.board.shown.single().tag)
        b.board.allow = false
        assertEquals(false, b.reminders.showTest("Tick", "x"))
    }

    // ---------- the same trigger, by the browser (core/takeover/BrowserNotes) ----------

    /** What the browser hands over about the trigger of [id]; [shows]: may it be shown. Says whether it was. */
    private suspend fun Bench.browser(id: String, pushes: Boolean = false, shows: Boolean = true, owner: String = "u1", underWay: suspend () -> Unit = {}): Boolean {
        var shown = false
        BrowserNotes(
            ledger, { rig.repo.task(it)?.asReminderTask() }, { rig.engine.sync(Parts.TASKS) is SyncResult.Ok }, { reminders.replan() }, { pushes }, { 0 },
            { rig.sessions.current() }, { "https://tick.test|$owner" }, { task, show -> reminders.byTrigger(task, show) }, underWay, { rig.now },
        ).handOver("p#https://tick.test/#1hatrigger-$id") { shows.also { shown = it } }
        return shown
    }

    @Test fun `a trigger the browser shows is one with the time of the task, after the time and before it`() = runBlocking {
        for (minutes in listOf(-40L, 0L, 1L, 30L)) {
            val b = Bench()
            b.given(b.waits("a", minutes))
            b.reminders.replan()
            // Before the time the server tells it on the time itself.
            if (minutes > 1) b.rig.now += minutes * minute
            b.rig.server.tasks["a"] = b.told("a", if (minutes > 1) 0 else minutes)
            assertTrue(b.browser("a"))
            b.rig.now += 2 * minute
            b.rig.repo.refresh()
            b.reminders.replan()
            Bench(before = b).reminders.replan(fresh = true)
            assertEquals("$minutes", emptyList<String>(), b.board.shown.map { it.tag })
        }
    }

    @Test fun `a trigger the browser could not show leaves the late reminder, which then comes at once`() = runBlocking {
        val b = Bench()
        b.given(b.waits("a", -40))
        b.rig.server.put(b.told("a", -40))
        assertFalse(b.browser("a", shows = false))
        eventually { b.board.shown.map { it.tag } == listOf("a") }
        // Of somebody else: nothing of it is remembered, and who is logged in is reminded as always.
        val c = Bench()
        c.given(c.waits("a", -40))
        c.rig.server.put(c.told("a", -40))
        assertFalse(c.browser("a", owner = "u2"))
        c.rig.repo.refresh()
        c.reminders.replan()
        assertEquals(listOf("a"), c.board.shown.map { it.tag })
        // Nobody logged in.
        val d = Bench()
        d.given(d.waits("a", -40))
        d.rig.sessions.end(mayReturn = false)
        assertFalse(d.browser("a"))
        assertTrue(d.ledger.entries.isEmpty())
    }

    @Test fun `a trigger the push says too is told by the push only, whichever comes first`() = runBlocking {
        for (first in listOf("browser", "push")) {
            val b = Bench()
            b.given(b.waits("a", -40))
            b.rig.server.put(b.told("a", -40))
            if (first == "push") assertNotNull(b.reminders.onPush(trigger("a")))
            assertFalse(b.browser("a", pushes = true, underWay = {
                // The tasks are fresh, the push is not there yet.
                b.reminders.replan()
                if (first == "browser") {
                    assertTrue(b.board.shown.isEmpty())
                    assertNotNull(b.reminders.onPush(trigger("a")))
                }
            }))
            delay(50)
            b.reminders.replan()
            assertEquals(first, listOf("hatrigger-a"), b.board.shown.map { it.tag })
        }
        // It never comes: the late reminder is not lost.
        val c = Bench()
        c.given(c.waits("a", -40))
        c.rig.server.put(c.told("a", -40))
        assertFalse(c.browser("a", pushes = true))
        eventually { c.board.shown.map { it.tag } == listOf("a") }
    }

    @Test fun `after a trigger by the browser the next turn of a repeating task rings as always`() = runBlocking {
        val b = Bench()
        b.given(b.waits("a", -40))
        b.rig.server.put(b.told("a", -40))
        assertTrue(b.browser("a"))
        b.rig.server.put(b.reminder("a", 60))
        b.rig.repo.refresh()
        b.reminders.replan()
        b.rig.now += 60 * minute
        b.reminders.replan()
        assertEquals(listOf("a"), b.board.shown.map { it.tag })
    }

    private suspend fun eventually(what: () -> Boolean) {
        repeat(200) {
            if (what()) return
            delay(10)
        }
        assertTrue("did not happen within two seconds", what())
    }
}
