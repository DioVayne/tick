package nl.detussenpartij.tick.ui

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.agenda.AgendaPicker
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.screenshots.PlanServer
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * "Remind me…" opens the week grid with the appointments of the linked calendars, at once and everywhere (the web app's
 * public/agendapick.js): what a tap in it does, what it says, and that it stays where it was. It is Wednesday 9 January
 * 2030, 11:15 in Amsterdam; the appointments are those of [PlanServer]. The sums behind it are in WeekGridTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgendaFlowTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    /** A Tick with linked calendars; [fetched]: the phone has the appointments already. */
    private fun tick(fetched: Boolean = true, setup: PlanServer.() -> Unit = {}): SampleTick =
        SampleTick("en", wrap = { PlanServer(it).apply(setup) }).also { if (fetched) runBlocking { it.repo.calendars.refresh() } }

    private val list = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val add = Screen.Destination(Dest.ADD, TaskView.All.arg)
    private fun task(id: String) = Screen.Destination(Dest.TASK, id)

    private fun app(tick: SampleTick, vararg over: Screen, width: Int = 411, fontScale: Float = 1f, features: FeatureRegistry = tick.features, height: Int = 891, act: AppStage.() -> Unit) {
        val stack = BackStack(listOf<Screen>(list) + over)
        appStage(tick, "en", width = width, fontScale = fontScale, features = features, height = height, content = { Shell(features, stack) }, act = act)
    }

    private fun SampleTick.stored(id: String): Task = runBlocking { repo.task(id) }!!

    /** The grid, by the button only it has. */
    private val AppStage.grid: Boolean get() = canClick(s(R.string.apick_other))

    // ---------- every place where a reminder is picked ----------

    @Test fun `a new task - the grid is there at once, and one tap picks and closes`() {
        app(tick(), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            assertTrue(all().toString(), grid)
            assertTrue(all().toString(), has("9 Jan – 11 Jan"))
            assertTrue("a half hour in an appointment says which: ${all()}", canClick("tomorrow 09:00, during Dentist (Family)"))
            assertFalse("over: ${all()}", canClick("today 11:00"))
            assertTrue(canClick("today 11:30"))
            click("tomorrow 12:00")
            assertFalse(grid)
            assertTrue(all().toString(), has("Remind me Thu, 10 Jan, 12:00"))
        }
    }

    @Test fun `an existing task - it opens at the reminder there is, and Clear takes it away`() {
        val tick = tick()
        app(tick, task("passport")) {
            click(all().first { it.startsWith("Remind me Tue, 15 Jan") })
            assertTrue(grid)
            assertTrue(all().toString(), has("Set for Tue, 15 Jan 10:00"))
            assertTrue("the day before it comes first: ${all()}", has("14 Jan – 16 Jan"))
            assertTrue(all().toString(), isSelected(all().first { it.startsWith("Tue, 15 Jan 10:00") }))
            click("Wed, 16 Jan 14:30")
            assertFalse(grid)
            assertEquals(Instant.parse("2030-01-16T13:30:00Z"), tick.stored("passport").remindAt)
            click(all().first { it.startsWith("Remind me Wed, 16 Jan") })
            click("Clear")
            assertFalse(grid)
            assertNull(tick.stored("passport").remindAt)
        }
    }

    @Test fun `a subtask that is opened has the same grid`() {
        val tick = tick()
        app(tick, task("room")) {
            click("Remind me…")
            click("tomorrow 16:00")
            assertEquals(Instant.parse("2030-01-10T15:00:00Z"), tick.stored("room").remindAt)
        }
    }

    @Test fun `Schedule in Tidy up - a tap goes on to the next card, Clear leaves the card`() {
        val tick = tick()
        app(tick, Screen.Destination(ManagerFeature.DEST), Screen.Destination(ManagerFeature.ROUND)) {
            click("Schedule")
            assertTrue(grid)
            assertEquals("Schedule", panes().last())
            click(s(R.string.apick_close))
            assertFalse(grid)
            assertTrue(has("1 of 3"))
            click("Schedule")
            click("tomorrow 12:00")
            assertTrue(has("2 of 3"))
            assertEquals(Instant.parse("2030-01-10T11:00:00Z"), tick.stored("birthday").remindAt)
        }
    }

    @Test fun `Another time on a notification opens the grid over its task`() {
        app(tick()) {
            OpenRequests.accept(Intent().putExtra(Notices.EXTRA_TASK, "passport").putExtra(Notices.EXTRA_WHEN, true))
            settle()
            assertTrue(all().toString(), grid)
            back()
            assertFalse(grid)
            assertEquals("Renew the passport", text("Title"))
        }
    }

    @Test fun `a repeating task says that only this time moves`() {
        app(tick(), task("plants")) {
            click(all().first { it.startsWith("Remind me today") || it.startsWith("Remind me Wed, 9 Jan") })
            assertTrue(all().toString(), all().any { it.startsWith("Set for today 18:00 · ") })
        }
    }

    // ---------- without calendars, without a connection, switched off ----------

    @Test fun `without a linked calendar, and on a Tick without calendars, the grid is there with the tasks alone`() {
        for (server in listOf<PlanServer.() -> Unit>({ linked = false }, { calendars = false })) {
            app(tick(fetched = false, setup = server), add) {
                type("New task", "Water the garden")
                click("Remind me…")
                assertTrue(all().toString(), grid)
                assertFalse("no colour of an appointment in the key", has("Appointment"))
                assertFalse(all().toString(), all().any { it.startsWith("No connection") })
                assertTrue("a task in the grid is said: ${all()}", canClick("today 14:00 · Prepare the team meeting"))
                click("tomorrow 09:00")
                assertTrue(has("Remind me Thu, 10 Jan, 09:00"))
            }
        }
    }

    @Test fun `without a connection what the phone has is shown, with a line that says so`() {
        val tick = tick()
        tick.server.offline = true
        runBlocking { tick.repo.calendars.refresh() }
        app(tick, add) {
            type("New task", "Water the garden")
            click("Remind me…")
            assertTrue(all().toString(), all().any { it.startsWith("No connection. These are the appointments of") })
            assertTrue(canClick("tomorrow 09:00, during Dentist (Family)"))
        }
    }

    @Test fun `appointments that were never fetched come in while the grid is open`() {
        app(tick(fetched = false), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            assertTrue(all().toString(), canClick("tomorrow 09:00, during Dentist (Family)"))
        }
    }

    @Test fun `switched off, a reminder opens the plain picker`() {
        val tick = tick()
        val off = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches(setOf("agendapick")))
        off.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
        app(tick, add, features = off) {
            type("New task", "Water the garden")
            click("Remind me…")
            assertFalse(grid)
            click("Tomorrow")
            click("Done")
            assertTrue(all().toString(), has("Remind me Thu, 10 Jan, 12:00"))
        }
        app(tick, Screen.Destination(ManagerFeature.DEST), Screen.Destination(ManagerFeature.ROUND), features = off) {
            click("Schedule")
            assertFalse(grid)
            assertTrue(canClick("Tomorrow"))
        }
    }

    // ---------- in the grid ----------

    @Test fun `a finger on an appointment shows its card and picks nothing, the button in it does`() {
        app(tick(), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            // The grid opens an hour before now: 09:00 tomorrow is a scroll away, so the review at 15:00 today it is.
            val at = place("today 15:00, during Project review (Work)")
            tap(at.center.x, at.center.y)
            assertTrue(all().toString(), grid)
            assertEquals("Project review", panes().last())
            assertTrue(all().toString(), has("15:00–16:00 · Work"))
            // Back closes the card first.
            back()
            assertTrue(grid)
            assertFalse(canClick("Pick 15:00"))
            tap(at.center.x, at.center.y)
            click("Pick 15:00")
            assertFalse(grid)
            assertTrue("the task says so: ${all()}", all().any { "15:00" in it && "during Project review" in it })
        }
    }

    @Test fun `a finger on a free half hour picks it, on one that is over nothing`() {
        app(tick(), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            val free = place("tomorrow 12:30")
            val today = place("today 11:30")
            tap(today.center.x, today.top - today.height / 2)
            assertTrue("11:00 is over", grid)
            tap(free.center.x, free.center.y)
            assertTrue(all().toString(), has("Remind me Thu, 10 Jan, 12:30"))
        }
    }

    @Test fun `a task that falls in an appointment says so, one that is late does not`() {
        val tick = tick()
        runBlocking { tick.repo.editTask("passport") { put("remind_at", JsonPrimitive("2030-01-10T08:15:00.000Z")) } }
        app(tick, task("passport")) { assertTrue(all().toString(), all().any { "during Dentist" in it }) }
        app(tick, task("bill")) { assertFalse(all().toString(), all().any { "during" in it }) }
    }

    @Test fun `Other date opens the plain picker, which does not lead back`() {
        app(tick(), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            click(s(R.string.apick_other))
            assertFalse(grid)
            click("Sunday 20 January 2030")
            click("Done")
            assertFalse(grid)
            assertTrue(all().toString(), all().any { it.startsWith("Remind me Sun, 20 Jan") })
        }
    }

    @Test fun `the arrows go a week on, and More days adds two weeks`() {
        app(tick(), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            click("Next week")
            assertTrue(all().toString(), has("16 Jan – 18 Jan"))
            assertTrue("the day has its head: ${all()}", inView("Wednesday 16 January 2030, All day: Conference"))
            click("Next week")
            assertTrue(all().toString(), canTap("More days"))
            click("More days")
            click("Next week")
            assertTrue(all().toString(), all().any { it.startsWith("Wed, 30 Jan") || it.startsWith("Tue, 29 Jan") })
            repeat(4) { click("Previous week") }
            assertTrue(all().toString(), has("9 Jan – 11 Jan"))
        }
    }

    // Q-66: after swiping, the Java grid drew only a piece, without the heads of the days.
    @Test fun `after swiping the heads of the days are still above their days`() {
        app(tick(), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            val before = spot("Wednesday 9 January 2030, All day: Working from home")
            drag(600f, 350f, 60f)
            rest(50)
            val day = Regex("""\w+day \d+ January 2030.*""")
            val heads = all().filter { day.matches(it) && inView(it) }.map(::spot)
            assertTrue(all().toString(), heads.size >= 3)
            for (h in heads) assertEquals("at the height it had", before.top, h.top, 0.5f)
            assertFalse("it did move", has("9 Jan – 11 Jan"))
            // The half hours of a day stand under its head.
            val first = heads.minBy { it.left }
            val slot = all().first { Regex("""\w+, \d+ Jan 12:00.*""").matches(it) && canTap(it) }
            assertTrue(heads.any { kotlin.math.abs(it.center.x - place(slot).center.x) < 3f } && first.left >= 40f)
        }
    }

    @Test fun `the grid stays where it was when the phone is turned`() {
        app(tick(), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            click("Next week")
            turn(891)
            assertTrue(all().toString(), grid)
            assertTrue("the same first day: ${all()}", all().any { it.startsWith("16 Jan – ") })
            turn(411)
            assertTrue(all().toString(), has("16 Jan – 18 Jan"))
            click(s(R.string.apick_other))
            turn(891)
            assertFalse("the plain picker stays too", grid)
            assertTrue(canClick("Done"))
            turn(411)
            back()
            assertEquals("Water the garden", text("New task"))
        }
    }

    @Test fun `with large text there are two days and every half hour can still be picked`() {
        app(tick(), add, fontScale = 2f) {
            type("New task", "Water the garden")
            click("Remind me…")
            assertTrue(all().toString(), has("9 Jan – 10 Jan"))
            assertTrue(touchSize("tomorrow 12:00") >= 48f)
            click("tomorrow 12:00")
            assertTrue(has("Remind me Thu, 10 Jan, 12:00"))
        }
    }

    @Test fun `a wide window has seven days in a dialog, a tap beside it closes`() {
        app(tick(), add, width = 1024, height = 768) {
            type("New task", "Water the garden")
            click("Remind me…")
            assertTrue(all().toString(), has("9 Jan – 15 Jan"))
            tap(4f, 400f)
            assertFalse(grid)
        }
    }

    // As the web app: everything under 1024 is the whole screen with three days.
    @Test fun `on a tablet that stands and a phone on its side it is the whole screen with three wide days, everywhere`() {
        for ((width, height) in listOf(800 to 1280, 891 to 411, 1023 to 700)) {
            val open: List<Pair<Array<Screen>, AppStage.() -> Unit>> = listOf(
                arrayOf<Screen>(add) to { type("New task", "Water the garden"); click("Remind me…") },
                arrayOf<Screen>(task("room")) to { click("Remind me…") },
                arrayOf<Screen>(Screen.Destination(ManagerFeature.DEST), Screen.Destination(ManagerFeature.ROUND)) to { click("Schedule") },
            )
            for ((over, act) in open) app(tick(), *over, width = width, height = height) {
                act()
                assertTrue("$width: ${all()}", has("9 Jan – 11 Jan"))
                val day = place("tomorrow 12:00")
                assertEquals("$width: a day is a third of the screen", (width - 44) / 3f, day.width, 2f)
                assertTrue("$width: the cross in the corner", place(s(R.string.apick_close)).right > width - 12)
                assertTrue("$width: the button over the whole width", place(s(R.string.apick_other)).width > width - 40)
            }
        }
    }

    @Test fun `in the wide window the buttons under the grid are small at the bottom right`() {
        app(tick(), task("passport"), width = 1280, height = 800) {
            click(all().first { it.startsWith("Remind me Tue, 15 Jan") })
            val other = place(s(R.string.apick_other))
            val clear = place("Clear")
            assertTrue("small: $other", other.width < 220f && other.height < 44f)
            assertTrue("in the corner of the dialog: $other", other.right in 1280 / 2f + 480 - 20..1280 / 2f + 480)
            assertTrue("Clear is left of it, on the same line: $clear", clear.right <= other.left && kotlin.math.abs(clear.center.y - other.center.y) < 1f)
            for (button in listOf(s(R.string.apick_other), "Clear")) assertTrue("room for a finger", fingerRoom(button) >= 47.9f)
        }
    }

    @Test fun `turning a tablet keeps the day, the hour and what was picked`() {
        app(tick(), task("passport"), width = 800, height = 1280) {
            click(all().first { it.startsWith("Remind me Tue, 15 Jan") })
            assertTrue(all().toString(), has("14 Jan – 16 Jan"))
            click("Next week")
            // The last days there are: seven next to each other can not start there.
            assertTrue(all().toString(), has("20 Jan – 22 Jan") || has("21 Jan – 22 Jan") || has("21 Jan – 23 Jan"))
            val days = all().first { Regex("2\\d Jan – 2\\d Jan").matches(it) }
            turn(1280, 800)
            assertTrue(all().toString(), grid && has("Set for Tue, 15 Jan 10:00"))
            assertTrue("seven days, with those: ${all()}", inView("Tuesday 22 January 2030"))
            turn(800, 1280)
            assertTrue("the same days as before: ${all()}", has(days))
            click("Previous week")
            val picked = all().filter { it.startsWith("Tue, 15 Jan") && it != "Tue, 15 Jan" }
            assertTrue("$picked", picked.any { it.startsWith("Tue, 15 Jan 10:00") && isSelected(it) })
        }
    }

    @Test fun `an appointment that goes on past midnight is called by its start and its end`() {
        app(tick(), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            repeat(2) { click("Next week") }
            // From Tuesday 14:00 to Thursday 11:00.
            val at = place("Tue, 22 Jan 15:00, during Workshop week (Work)")
            tap(at.center.x, at.center.y)
            assertTrue(all().toString(), has("14:00–11:00 · Work"))
        }
    }

    @Test fun `from the panel of a task in a wide window the seven days are that same dialog in the middle of the window`() {
        for ((width, height) in listOf(1280 to 800, 1024 to 768)) {
            app(tick(), task("room"), width = width, height = height) {
                click("Remind me…")
                assertTrue(all().toString(), has("9 Jan – 15 Jan"))
                val day = spot("tomorrow 12:00")
                assertTrue("$width: a day is ${day.width} wide", day.width >= 95f)
                val dialog = minOf(960, width - 32)
                val close = spot(s(R.string.apick_close))
                assertTrue("$width: Close at $close", close.right in width / 2f + dialog / 2f - 24..width / 2f + dialog / 2f)
                // A tap beside it closes the grid, not the task under it.
                tap(4f, height / 2f)
                assertFalse(grid)
                assertTrue("the task is still open: ${all()}", canClick("Remind me…"))
                click("Remind me…")
                click("tomorrow 12:00")
                assertFalse(grid)
            }
        }
    }

    @Test fun `a screen reader hears the days as headings and what is picked as a button`() {
        app(tick(), add) {
            type("New task", "Water the garden")
            click("Remind me…")
            assertEquals("Remind me", panes().last())
            assertTrue(isHeading("Wednesday 9 January 2030, All day: Working from home"))
            assertTrue(isButton("tomorrow 12:00"))
        }
    }

    @Test fun `in a narrow part of a wide window there are three days, not seven that nobody can tap`() {
        val tick = tick()
        appStage(tick, "en", width = 1280, height = 800, content = { Box(Modifier.width(440.dp)) { AgendaPicker("Remind me", null, {}, {}) } }) {
            settle()
            val day = place("tomorrow 12:00")
            assertTrue("a day is ${day.width} wide", day.width >= 95f)
        }
    }
}
