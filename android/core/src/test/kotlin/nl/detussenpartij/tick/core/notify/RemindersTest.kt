package nl.detussenpartij.tick.core.notify

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.asTask
import nl.detussenpartij.tick.core.testing.bool
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import nl.detussenpartij.tick.core.testing.write
import nl.detussenpartij.tick.logic.ReminderPlan
import nl.detussenpartij.tick.logic.ReminderTask
import org.junit.After
import org.junit.Assert.assertEquals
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

    private class Bench(account: Account? = Rig.ACCOUNT) {
        val rig = Rig(account)
        val board = FakeBoard()
        val ledger = MemoryLedger()
        val alarm = FakeAlarm()
        val reminders = Reminders(
            openTasks = rig.repo.openTasks,
            lastSync = rig.store.meta(Meta.LAST_SYNC).map { it?.toLongOrNull() },
            session = {
                rig.repo.load()
                rig.sessions.mark()
            },
            lookup = rig.repo::task,
            sync = { rig.engine.sync(Parts.TASKS) is SyncResult.Ok },
            board = board,
            ledger = ledger,
            alarm = alarm,
            backend = object : NoticeBackend {
                override suspend fun task(taskId: String): ReminderTask? = rig.repo.task(taskId)?.asReminderTask()
                override suspend fun refresh() = rig.engine.sync(Parts.TASKS) is SyncResult.Ok
                override suspend fun done(taskId: String, occurrence: String?) = rig.repo.setDone(taskId)
                override suspend fun snooze(taskId: String, minutes: Int) = rig.repo.snooze(taskId, minutes)
                override suspend fun post(path: String): ApiResult = rig.repo.post(path)
            },
            strings = { id, arg -> "text$id" + arg.orEmpty() },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            clock = { rig.now },
            debounceMs = 0,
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
        assertNull(b.reminders.onPush("""{"title":"x","taskId":"a"}"""))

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

    @Test fun `a push for another account is not shown`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", 0))
        assertNull(b.reminders.onPush(b.push("a", 0, to = "u2")))
        assertTrue(b.board.shown.isEmpty())
        // An older server does not say who it is for.
        assertNotNull(b.reminders.onPush(b.push("a", 0, to = null)))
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

    @Test fun `other kinds of push show as they come and replace by their tag`() = runBlocking {
        val b = Bench()
        b.given(b.reminder("a", -600, "notified" to bool(true)))
        val overdue = """{"title":"Overdue: a","body":"","taskId":"a","tag":"overdue-a","check":true,"remindAt":"${b.at(-600)}","actions":[{"action":"done","title":"Done"},{"action":"tomorrow","title":"Tomorrow"}]}"""
        assertNotNull(b.reminders.onPush(overdue))
        assertNotNull("tomorrow's round shows again: not a reminder with a key", b.reminders.onPush(overdue))
        assertEquals(setOf("overdue-a"), b.board.on.keys)
        assertTrue(b.ledger.entries.isEmpty())

        assertNotNull(b.reminders.onPush("""{"title":"Sam shares a task with you","body":"Paint the fence","shareId":"s1","actions":[{"action":"accept","title":"Accept"},{"action":"decline","title":"Decline"}]}"""))
        assertNotNull(b.reminders.onPush("""{"title":"Tick","body":"Test notification: push works."}"""))
        assertEquals(setOf("overdue-a", "share-s1", "tick"), b.board.on.keys)
        assertNull(b.reminders.onPush("not a push of Tick"))
    }

    @Test fun `the test notification from Settings`() = runBlocking {
        val b = Bench()
        assertTrue(b.reminders.showTest("Tick", "Test notification: push works."))
        assertEquals("tick", b.board.shown.single().tag)
        b.board.allow = false
        assertEquals(false, b.reminders.showTest("Tick", "x"))
    }

    private suspend fun eventually(what: () -> Boolean) {
        repeat(200) {
            if (what()) return
            delay(10)
        }
        assertTrue("did not happen within two seconds", what())
    }
}
