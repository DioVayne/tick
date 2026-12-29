package nl.detussenpartij.tick.ui

import androidx.compose.runtime.CompositionLocalProvider
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.drive.DriveFix
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.drive.DriveState
import nl.detussenpartij.tick.feature.settings.OwnSettings
import nl.detussenpartij.tick.screenshots.LinesTick
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * What stands around a screen, as in the web app: the field of the search in the place of the title with the bars as they
 * were, driving mode without the bottom bar, and the number at Today that can be switched off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SearchAndDriveTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val drive = Screen.Destination(DriveFeature.DEST)

    private fun app(lang: String, vararg screens: Screen, tick: SampleTick = SampleTick(lang), width: Int = 411, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, width = width, content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, stack) } }) { act(stack) }
    }

    @After fun forgetDrive() {
        DriveState.reset()
        RuntimeEnvironment.getApplication().getSharedPreferences("tick-drive", 0).edit().clear().commit()
    }

    /** Fast for over half a minute: a drive. */
    private fun driving() {
        val app = RuntimeEnvironment.getApplication()
        DriveState.clock = { NOW }
        DriveState.fix(app, DriveFix(52.0907, 5.1214, 12.0, 14.0, NOW - 31_000))
        DriveState.fix(app, DriveFix(52.0931, 5.1214, 12.0, 14.0, NOW))
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    @Test fun `the search is a field in the top bar, in the place of the title, and the bars stay`() = both { lang ->
        app(lang, today, tasks) { stack ->
            assertTrue(isHeading(s(R.string.ui_all)))
            click(s(R.string.ui_search))
            assertEquals(Dest.SEARCH, (stack.current as Screen.Destination).id)
            assertFalse("the title gave its place: ${all()}", isHeading(s(R.string.ui_all)))
            val field = place(s(R.string.ui_search))
            assertTrue("in the bar at the top: $field", field.top < 60f)
            assertFalse("no arrow back: the search is closed, not left", has(s(R.string.nat_back)))
            for (button in listOf(R.string.set_title, R.string.ui_theme_dark)) assertTrue("${s(button)}: ${all()}", place(s(button)).top < 60f)
            assertEquals("\"More\" is not where you are", false, selected(s(R.string.bb_more)))

            // Words stay over a turn of the phone; the cross takes them away and is gone then; the magnifier closes the search.
            type(s(R.string.ui_search), "parcel")
            turn(891)
            assertEquals("parcel", text(s(R.string.ui_search)))
            turn(411)
            assertTrue(touchSize(s(R.string.nat_search_clear)) >= 47.9f)
            click(s(R.string.nat_search_clear))
            assertEquals("", text(s(R.string.ui_search)))
            assertFalse("no cross in an empty field: ${all()}", has(s(R.string.nat_search_clear)))
            assertEquals("only the magnifier", 1, tappable(s(R.string.nat_search_close)))
            click(s(R.string.nat_search_close))
            assertEquals(tasks, stack.current)
            assertTrue("the title is back", isHeading(s(R.string.ui_all)))
        }
    }

    @Test fun `until something is typed the list under the search can be sorted by its dots, and its invitations stay`() = both { lang ->
        val share = ShareTick(lang)
        val list = Screen.Destination(Dest.TASKS, TaskView.OneList(if (lang == "nl") "Thuis" else "Home").arg)
        app(lang, today, list, tick = share.tick) { stack ->
            val accept = s(R.string.share_accept)
            assertTrue("an invitation: ${all()}", canTap(accept))
            val title = share.tick.task("call").title
            val at = spot(title).left
            click(s(R.string.ui_search))
            assertEquals(Dest.SEARCH, (stack.current as Screen.Destination).id)
            assertTrue("it is still there: ${all()}", canTap(accept))
            assertEquals("the dots stand before the row still", at, spot(title).left, 0.6f)
            type(s(R.string.ui_search), "a")
            assertTrue("also while you type, as in the web app: ${all()}", canTap(accept))
            assertTrue("but no dots: a filtered list shows a part", spot(title).left < at - 10f)
        }
    }

    @Test fun `the search is empty when it is opened again`() = app("en", today, tasks) {
        click(s(R.string.ui_search))
        type(s(R.string.ui_search), "parcel")
        back()
        click(s(R.string.ui_search))
        assertEquals("", text(s(R.string.ui_search)))
    }

    @Test fun `the trash has a magnifier that looks in the titles of the trash`() = both { lang ->
        val tick = SampleTick(lang)
        val trash = Screen.Destination(Dest.TRASH)
        val bike = if (lang == "nl") "Fiets naar de fietsenmaker brengen" else "Take the bike to the repair shop"
        val gift = if (lang == "nl") "Cadeau kopen voor Alex" else "Buy a present for Alex"
        app(lang, today, trash, tick = tick) { stack ->
            assertTrue(has(bike) && has(gift))
            click(s(R.string.ui_search))
            assertTrue("a field in the bar at the top", place(s(R.string.ui_search)).top < 60f)
            assertFalse(isHeading(s(R.string.ui_trash)))
            assertTrue("everything until something is typed: ${all()}", has(bike) && has(gift))
            type(s(R.string.ui_search), if (lang == "nl") "  FIETS " else "  BIKE ")
            assertTrue("${all()}", has(bike))
            assertFalse(has(gift))
            assertTrue("emptying is for the whole trash still", canTap(s(R.string.trash_empty)))
            turn(891)
            assertFalse("the words stay over a turn", has(gift))
            turn(411)
            type(s(R.string.ui_search), "zzz")
            assertTrue("${all()}", has(s(R.string.render_nothing_found)))
            assertTrue(canTap(s(R.string.trash_empty)))
            back()
            assertEquals("the trash is where you were", trash, stack.current)
            assertTrue(has(bike) && has(gift) && isHeading(s(R.string.ui_trash)))
            click(s(R.string.ui_search))
            assertEquals("a new search starts empty", "", text(s(R.string.ui_search)))
            click(s(R.string.nat_search_close))
            assertEquals(trash, stack.current)
        }
    }

    @Test fun `driving mode has no bottom bar, keeps its own bar, and a new task starts at the top`() = both { lang ->
        forgetDrive()
        // A Tick that has driving mode.
        app(lang, tasks, tick = LinesTick(lang).tick) { stack ->
            driving()
            settle()
            assertEquals(drive, stack.current)
            assertFalse("no bottom bar: ${all()}", has(s(R.string.bb_nav)) || canTap(s(R.string.bb_more)))
            assertTrue("the bar of the list under it: ${all()}", isHeading(s(R.string.ui_all)) && canTap(s(R.string.ui_menu)) && canTap(s(R.string.ui_search)))
            assertFalse(has(s(R.string.nat_back)))
            val at = place(s(R.string.drive_detected), heading = true)
            val add = s(R.string.ui_new_task) + "\u2026"
            assertTrue("a new task directly under the bar", place(add).top > at.bottom && place(add).top < 300f)
            for (button in listOf(add, s(R.string.drive_not_now), s(R.string.drive_never))) assertTrue("$button: ${touchSize(button)} dp", touchSize(button) >= 52f)
            scroll(600f)
            assertEquals("the bar stays while the tasks scroll", at, place(s(R.string.drive_detected), heading = true))
            click(s(R.string.drive_add), last = true)
            assertEquals(Dest.ADD, (stack.current as Screen.Destination).id)
        }
    }

    @Test fun `the counter that is switched off takes the number at Today away`() = both { lang ->
        val tick = SampleTick(lang)
        app(lang, tasks, tick = tick) { stack ->
            assertTrue("a number: ${all()}", inView("5"))
            stack.push(Screen.Destination(Dest.SETTINGS, OwnSettings.COUNTER))
            settle()
            assertEquals(true, switchedOn(s(R.string.nat_counter)))
            click(s(R.string.nat_counter))
            assertFalse(tick.look.look.value.counter)
            back()
            assertTrue("only its name: ${all()}", canTap(s(R.string.bb_today)) && !inView("5"))
        }
    }
}
