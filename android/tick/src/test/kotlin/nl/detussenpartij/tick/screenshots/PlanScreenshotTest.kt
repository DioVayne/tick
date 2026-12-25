package nl.detussenpartij.tick.screenshots

import android.content.Context
import androidx.compose.material3.DrawerValue
import kotlinx.coroutines.runBlocking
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

    @Test fun `the Calendar - the month with tasks and appointments, and a busy day under it`() = shots.everyLook { lang, night ->
        shots.shell("calendar", lang, night, today, calendar(), sample = plan())
    }

    @Test fun `the Calendar - another day, with a coming time of a repeating task and an appointment`() {
        for ((lang, night) in looks) shots.shell("calendar-day", lang, night, today, calendar("2030-01-10"), sample = plan())
        // A whole-day appointment of several days, and a day in another month.
        shots.shell("calendar-conference", "en", false, today, calendar("2030-01-16"), sample = plan())
        shots.shell("calendar-next-month", "nl", false, today, calendar("2030-02-04"), sample = plan())
    }

    /** From two in the afternoon on the 22nd until eleven on the 24th: what is true on each day. */
    @Test fun `the Calendar - an appointment of several days, on its first, a middle and its last day`() {
        for (day in 22..24) {
            shots.everyLook { lang, night -> shots.shell("calendar-days-$day", lang, night, today, calendar("2030-01-$day"), sample = plan()) }
            shots.shell("calendar-days-$day", "nl", false, today, calendar("2030-01-$day"), fontScale = 1.5f, sample = plan())
        }
    }

    @Test fun `the Calendar - a day with nothing on it`() {
        shots.shell("calendar-empty-day", "en", false, today, calendar("2030-01-03"), sample = plan())
        shots.shell("calendar-empty-day", "nl", true, today, calendar("2030-01-03"), sample = plan())
    }

    @Test fun `the Calendar - a Tick without linked calendars shows the tasks alone`() {
        for ((lang, night) in looks) shots.shell("calendar-no-calendars", lang, night, today, calendar(), sample = plan(setup = { calendars = false }))
    }

    @Test fun `the Calendar - nobody linked a calendar yet - the tip`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) shots.shell("calendar-link-tip", lang, night, today, calendar("2030-01-03"), sample = plan(setup = { linked = false }))
    }

    @Test fun `the Calendar - without a connection the appointments of last time, and a line that says so`() {
        val offline = plan { p ->
            p.tick.server.offline = true
            runBlocking {
                p.tick.repo.refresh()
                p.tick.repo.calendars.refresh()
            }
        }
        shots.shell("calendar-offline", "en", false, today, calendar(), sample = offline)
        shots.shell("calendar-offline", "nl", true, today, calendar("2030-01-10"), sample = offline)
    }

    @Test fun `the Calendar - just ticked, with Undo`() {
        // A plain task goes to the tray; a repeating task stays on its day as ticked.
        shots.shell("calendar-undo", "en", false, today, calendar(), sample = plan()) { tick -> listOf("meeting", "vitamins").forEach { tick.tick(it) } }
        shots.shell("calendar-undo", "nl", true, today, calendar(), sample = plan()) { tick -> listOf("call", "plants").forEach { tick.tick(it) } }
    }

    @Test fun `the Calendar - large text`() {
        shots.shell("calendar", "en", false, today, calendar(), fontScale = 1.5f, sample = plan())
        shots.shell("calendar-day", "nl", true, today, calendar("2030-01-10"), fontScale = 1.5f, sample = plan())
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

    @Test fun `Tidy up - Schedule opens the picker for a day and a time`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) shots.shell("manager-plan", lang, night, tasks, manager, sample = plan(), over = { RoundScreen(RoundPreview(planning = true)) })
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
