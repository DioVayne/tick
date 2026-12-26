package nl.detussenpartij.tick.screenshots

import android.content.Context
import androidx.compose.material3.DrawerValue
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.manager.RoundPreview
import nl.detussenpartij.tick.feature.manager.RoundScreen
import nl.detussenpartij.tick.logic.ReviewTally
import nl.detussenpartij.tick.ui.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Calendar (feature `calendar`) and Tidy up (feature `manager`), drawn as [ScreenshotTest] draws the other
 * screens, on a sample Tick with linked calendars and a few tasks that were not looked at for a long time
 * ([PlanTick]). Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class PlanScreenshotTest {
    private val shots = ScreenshotTest()

    private val today = Screen.Destination(Dest.TODAY)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private fun calendar(day: String? = null) = Screen.Destination(CalendarFeature.DEST, day)
    private val manager = Screen.Destination(ManagerFeature.DEST)
    private val looks = listOf("nl" to false, "en" to true)

    /**
     * The sample Tick of these screens. What the two features keep on the phone itself is set first, so every
     * picture starts the same: the first-time sentence of Tidy up was seen ([intro] shows it), the calendar tip is not hidden.
     */
    private fun plan(intro: Boolean = false, fetch: Boolean = true, setup: PlanServer.() -> Unit = {}, then: (PlanTick) -> Unit = {}): (String) -> SampleTick = { lang ->
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("tick.manager", Context.MODE_PRIVATE).edit().putBoolean("introSeen", !intro).commit()
        app.getSharedPreferences("tick.calendar", Context.MODE_PRIVATE).edit().clear().commit()
        PlanTick(lang, fetch = fetch, setup = setup).also(then).tick
    }

    // ---------- the Calendar ----------

    // The same tasks, appointments and sizes as the web app's own page was held next to.

    private fun month(name: String, lang: String, night: Boolean, fontScale: Float = 1f, width: Int = 411, height: Int = 891, sample: (String) -> SampleTick = plan(setup = { busy = true }), then: (SampleTick) -> Unit = {}) =
        shots.shell(name, lang, night, today, calendar(), fontScale = fontScale, width = width, height = height, sample = sample, then = then)

    /** The Calendar on the agenda, as somebody left it. */
    private fun agenda(name: String, lang: String, night: Boolean, fontScale: Float = 1f, width: Int = 411, height: Int = 891, sample: (String) -> SampleTick = plan(setup = { busy = true }), then: (SampleTick) -> Unit = {}) =
        month(name, lang, night, fontScale, width, height, { l ->
            sample(l).also { RuntimeEnvironment.getApplication().getSharedPreferences("tick.calendar", Context.MODE_PRIVATE).edit().putString("mode", "agenda").commit() }
        }, then)

    private val retro: (SampleTick) -> Unit = { it.look.change { look -> look.copy(palette = TickPalettes.Retro.id) } }

    @Test fun `the Calendar - the month with its bars and the legend`() = shots.everyLook { lang, night -> month("calendar-month", lang, night) }

    @Test fun `the Calendar - the agenda`() = shots.everyLook { lang, night -> agenda("calendar-agenda", lang, night) }

    @Test fun `the Calendar - in Retro`() {
        for (night in listOf(false, true)) {
            month("calendar-month-retro", "nl", night, then = retro)
            agenda("calendar-agenda-retro", "nl", night, then = retro)
        }
    }

    @Test fun `the Calendar - on a tablet and with the phone on its side`() {
        for (night in listOf(false, true)) {
            month("calendar-month-tablet", "nl", night, width = 800, height = 1280)
            agenda("calendar-agenda-tablet", "nl", night, width = 800, height = 1280)
        }
        month("calendar-month-land", "nl", false, width = 891, height = 411)
        agenda("calendar-agenda-land", "nl", false, width = 891, height = 411)
        month("calendar-month-narrow", "nl", false, width = 320, height = 640)
        agenda("calendar-agenda-narrow", "nl", false, width = 320, height = 640)
    }

    @Test fun `the Calendar - an appointment of several days, on its first, a middle and its last day`() {
        shots.everyLook { lang, night -> shots.shell("calendar-days", lang, night, today, calendar("2030-01-22"), sample = plan()) }
        shots.shell("calendar-days", "nl", false, today, calendar("2030-01-22"), fontScale = 1.5f, sample = plan())
    }

    @Test fun `the Calendar - a Tick without linked calendars shows the tasks alone`() {
        for ((lang, night) in looks) {
            month("calendar-month-none", lang, night, sample = plan(setup = { calendars = false }))
            agenda("calendar-agenda-none", lang, night, sample = plan(setup = { calendars = false }))
        }
    }

    @Test fun `the Calendar - nobody linked a calendar yet - the tip`() {
        for ((lang, night) in listOf("en" to false, "nl" to true, "nl" to false)) month("calendar-tip", lang, night, sample = plan(setup = { linked = false }))
        month("calendar-tip", "nl", false, fontScale = 1.5f, sample = plan(setup = { linked = false }))
    }

    @Test fun `the Calendar - without a connection the appointments of last time, and a line that says so`() {
        val offline = plan { p ->
            p.tick.server.offline = true
            runBlocking {
                p.tick.repo.refresh()
                p.tick.repo.calendars.refresh()
            }
        }
        month("calendar-month-offline", "nl", false, sample = offline)
        agenda("calendar-agenda-offline", "en", true, sample = offline)
    }

    @Test fun `the Calendar - nothing planned, and a week from Sunday`() {
        val app = { RuntimeEnvironment.getApplication().getSharedPreferences("tick.calendar", Context.MODE_PRIVATE).edit() }
        shots.shell("calendar-empty", "nl", false, today, calendar(), sample = { lang ->
            app().clear().putString("mode", "agenda").commit()
            PlanTick(lang, empty = true, setup = { calendars = false }).tick
        })
        month("calendar-sunday", "en", false, sample = plan(setup = { weekStart = "sun" }))
    }

    @Test fun `the Calendar - just ticked, with Undo`() {
        agenda("calendar-undo", "en", false, sample = plan()) { tick -> listOf("meeting", "vitamins").forEach { tick.tick(it) } }
    }

    @Test fun `the Calendar - large text`() {
        for (scale in listOf(1.5f, 2f)) {
            month("calendar-month", "nl", false, fontScale = scale)
            agenda("calendar-agenda", "nl", false, fontScale = scale)
        }
        agenda("calendar-agenda", "en", true, fontScale = 1.5f)
    }

    // ---------- the bar and the drawer ----------

    @Test fun `the bar with the Calendar and Tidy up and its number, and the drawer`() {
        for ((lang, night) in looks) shots.shell("plan-bar", lang, night, tasks, sample = plan())
        shots.shell("plan-drawer", "en", false, today, drawer = DrawerValue.Open, sample = plan())
        shots.shell("plan-drawer", "nl", true, today, calendar(), drawer = DrawerValue.Open, sample = plan())
        shots.shell("plan-bar", "nl", false, today, fontScale = 1.5f, sample = plan())
    }

    // ---------- Tidy up ----------

    @Test fun `Tidy up - the start page`() = shots.everyLook { lang, night -> shots.shell("manager", lang, night, tasks, manager, sample = plan()) }

    @Test fun `Tidy up - the first time, nothing old, and a list that is left alone`() {
        shots.shell("manager-first", "en", false, tasks, manager, sample = plan(intro = true, setup = { skipped += "Groceries" }))
        shots.shell("manager-first", "nl", true, tasks, manager, sample = plan(intro = true, setup = { skipped += "Boodschappen" }))
        shots.shell("manager-clear", "en", true, tasks, manager, sample = plan(setup = { created.clear() }))
        shots.shell("manager-clear", "nl", false, tasks, manager, sample = plan(setup = { created.clear() }))
    }

    @Test fun `Tidy up - a card of the round`() = shots.everyLook { lang, night ->
        shots.shell("manager-card", lang, night, tasks, manager, sample = plan(), over = { RoundScreen(RoundPreview()) })
    }

    @Test fun `Tidy up - a card with notes, and the last card`() {
        for ((lang, night) in looks) shots.shell("manager-card-notes", lang, night, tasks, manager, sample = plan(), over = { RoundScreen(RoundPreview(passed = 1, tally = ReviewTally(kept = 1))) })
        shots.shell("manager-card-last", "en", false, tasks, manager, sample = plan(), over = { RoundScreen(RoundPreview(passed = 2, tally = ReviewTally(planned = 1, kept = 1))) })
    }

    @Test fun `Tidy up - Schedule opens the week grid`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) shots.shell("manager-plan", lang, night, tasks, manager, sample = plan(), over = { RoundScreen(RoundPreview(planning = true)) })
    }

    @Test fun `Tidy up - the question before a shared task goes lies over the bars`() {
        for ((lang, night) in looks) shots.shell("manager-delete-shared", lang, night, tasks, manager, sample = plan(), over = { RoundScreen(RoundPreview(deleting = true)) })
    }

    @Test fun `Tidy up - deleted in the round, with Undo`() {
        shots.shell("manager-deleted", "en", false, tasks, manager, sample = plan(), over = { RoundScreen(RoundPreview(passed = 1, tally = ReviewTally(deleted = 1))) }) { tick ->
            tick.listActions.delete(tick.task("birthday"))
        }
    }

    @Test fun `Tidy up - the summary`() = shots.everyLook { lang, night ->
        shots.shell("manager-summary", lang, night, tasks, manager, sample = plan(), over = { RoundScreen(RoundPreview(finished = true, tally = ReviewTally(planned = 1, top = 0, deleted = 1, kept = 1))) })
    }

    @Test fun `Tidy up - large text`() {
        shots.shell("manager", "nl", false, tasks, manager, fontScale = 1.5f, sample = plan())
        shots.shell("manager-card", "en", false, tasks, manager, fontScale = 1.5f, sample = plan(), over = { RoundScreen(RoundPreview()) })
        shots.shell("manager-card-notes", "nl", true, tasks, manager, fontScale = 1.5f, sample = plan(), over = { RoundScreen(RoundPreview(passed = 1)) })
        shots.shell("manager-summary", "en", false, tasks, manager, fontScale = 1.5f, sample = plan(), over = { RoundScreen(RoundPreview(finished = true, tally = ReviewTally(1, 1, 0, 1))) })
    }
}
