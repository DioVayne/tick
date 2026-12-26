package nl.detussenpartij.tick.ui

import android.Manifest
import android.content.Context
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.attachments.AttachWork
import nl.detussenpartij.tick.feature.attachments.photoName
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.places.PlaceHere
import nl.detussenpartij.tick.screenshots.AttachServer
import nl.detussenpartij.tick.screenshots.FakePickers
import nl.detussenpartij.tick.screenshots.LinesTick
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.PlanServer
import nl.detussenpartij.tick.screenshots.SamplePictures
import nl.detussenpartij.tick.screenshots.SampleServer
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.ShareTick
import nl.detussenpartij.tick.screenshots.withSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Turning the phone loses nothing. Most phones are wider than 600 dp on their side, so the frame of a picker and of
 * the composer goes from a sheet to a dialog then: what is inside has to survive that change too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TurnTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg args: Any): String = context.getString(id, *args)
    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val add = Screen.Destination(Dest.ADD, TaskView.All.arg)
    private fun task(id: String) = Screen.Destination(Dest.TASK, id)

    private fun app(tick: SampleTick, vararg over: Screen, pickers: FakePickers? = null, dialogs: Boolean = false, act: AppStage.() -> Unit) {
        val stack = BackStack(listOf<Screen>(tasks) + over)
        appStage(tick, "en", dialogs = dialogs, content = {
            if (pickers == null) Shell(tick.features, stack) else CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) { Shell(tick.features, stack) }
        }, act = act)
    }

    /** On its side and back again; [check] looks both times. */
    private fun AppStage.turned(check: (String) -> Unit) {
        turn(LYING)
        check("on its side")
        turn(STANDING)
        check("upright again")
    }

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
    }

    @After fun tearDown() {
        AttachWork.io = Dispatchers.IO
    }

    @Test fun `a new task keeps its half-typed subtask`() {
        app(SampleTick("en"), add) {
            type(s(R.string.ui_new_task), "Pack for the trip")
            click(s(R.string.nat_add_more).takeIf(::has) ?: s(R.string.add_more))
            click(s(R.string.add_subtasks))
            type(s(R.string.add_subtasks), "Charg")
            turned { how ->
                assertEquals(how, "Pack for the trip", text(s(R.string.ui_new_task)))
                assertEquals(how, "Charg", text(s(R.string.add_subtasks)))
            }
        }
    }

    @Test fun `a chooser over a new task stays open, with what was typed in it`() {
        app(LinesTick("en").tick, add) {
            type(s(R.string.ui_new_task), "Hang out the washing")
            click(s(R.string.hatrigger_add))
            click("Washing machine done")
            turned { how -> assertTrue("$how: ${all()}", has(s(R.string.hatrigger_menu_hint))) }
            click(s(R.string.hatrigger_done))
            assertTrue(all().toString(), has(s(R.string.hatrigger_lead) + " Washing machine done"))

            click(s(R.string.add_place))
            click("Home")
            click(s(R.string.map_on_leave))
            type(s(R.string.map_search_label), "Mi")
            turned { how ->
                assertEquals("$how: ${all()}", "Mi", text(s(R.string.map_search_label)))
                assertEquals("$how: leaving", true, isSelected(s(R.string.map_on_leave)))
            }
            click(s(R.string.map_use_place))
            assertTrue(all().toString(), all().any { "Home" in it })
        }
    }

    @Test fun `who a new task will be shared with stays open, and so do the ways to add a file`() {
        app(ShareTick("en").tick, add) {
            type(s(R.string.ui_new_task), "Hang out the washing")
            click(s(R.string.add_share))
            click(s(R.string.share_mode_copy))
            turned { how -> assertTrue("$how: ${all()}", isSelected(s(R.string.share_mode_copy))) }
        }
        app(keepsFiles(), add) {
            type(s(R.string.ui_new_task), "Hang out the washing")
            click(s(R.string.add_more))
            click(s(R.string.add_attach))
            turned { how -> assertTrue("$how: ${all()}", has(s(R.string.nat_att_camera))) }
        }
    }

    private fun keepsFiles(): SampleTick = SampleTick("en", wrap = { inner -> AttachServer(inner).also { it.put("parcel", "note.pdf", "application/pdf", ByteArray(300)) } }).also { tick ->
        runBlocking { tick.features.setServerConfig(tick.repo.serverConfig.first()) }
    }

    @Test fun `a photo that is taken with the phone on its side is attached`() {
        for (screen in listOf(add, task("passport"))) {
            val pickers = FakePickers(context).apply {
                photo = SamplePictures.jpeg(640, 480)
                waits = true
            }
            app(keepsFiles(), screen, pickers = pickers) {
                if (screen == add) {
                    type(s(R.string.ui_new_task), "Hang out the washing")
                    click(s(R.string.add_more))
                    click(s(R.string.add_attach))
                } else {
                    click(s(R.string.att_add))
                }
                click(s(R.string.nat_att_camera))
                assertEquals(listOf("TakePicture"), pickers.launched)
                turn(LYING)
                pickers.answer()
                settle()
                assertTrue("over $screen: ${all()}", all().any { photoName(NOW) in it })
            }
        }
    }

    @Test fun `My location goes on when the phone was turned under the question for permission`() {
        val pickers = FakePickers(context).apply { waits = true }
        app(LinesTick("en").tick, add, pickers = pickers, dialogs = true) {
            type(s(R.string.ui_new_task), "Hang out the washing")
            click(s(R.string.add_place))
            click(s(R.string.map_my_location))
            click(s(R.string.nat_pair_loc_ok))
            assertEquals(listOf("RequestMultiplePermissions"), pickers.launched)
            turn(LYING)
            shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            // There is no location in this test, and that is what the app says: it looked.
            val real = PlaceHere.locate
            PlaceHere.locate = { null }
            try {
                pickers.answer()
                settle()
                assertTrue(all().toString(), has(s(R.string.nat_quick_place_no_location)))
            } finally {
                PlaceHere.locate = real
            }
        }
    }

    @Test fun `the month of the end date stays where it was`() {
        app(SampleTick("en"), task("plants")) {
            click(all().first { "Every week" in it })
            click(s(R.string.dp_title))
            click(s(R.string.dp_next))
            click(s(R.string.dp_next))
            assertTrue(all().toString(), has("March 2030"))
            turned { how -> assertTrue("$how: ${all()}", has("March 2030")) }
        }
    }

    /** Tick starts its week on Sunday and counts in another zone than the phone: known a moment after the screen is there. */
    private fun faraway(wrap: (SampleServer) -> HttpTransport = { it }) =
        SampleTick("en", wrap = { withSettings(wrap(it), """"timeZone":"America/New_York","weekStart":"sun","reminderTime":"08:00"""") })

    /** The day in the picker that is the 15th of January, as it is said. */
    private fun AppStage.fifteenth() = all().first { "15" in it && "Jan" in it }

    @Test fun `a picked day and a rhythm in the making stay, also with other settings than the phone's`() {
        app(faraway(), add) {
            type(s(R.string.ui_new_task), "Water the garden")
            click("Remind me…")
            click(s(R.string.apick_other))
            click(fifteenth())
            turned { how -> assertTrue("$how: ${all()}", isSelected(fifteenth())) }
            click(s(R.string.dp_done))
            assertTrue(all().toString(), all().any { it.startsWith("Remind me Tue, 15 Jan") })
            click("Repeat")
            click(s(R.string.rep_custom))
            type(s(R.string.rep_count), "3")
            turned { how -> assertEquals("$how: ${all()}", "3", text(s(R.string.rep_count))) }
        }
    }

    @Test fun `a day picked in a round of Tidy up stays`() {
        app(faraway({ PlanServer(it) }), Screen.Destination(ManagerFeature.DEST), Screen.Destination(ManagerFeature.ROUND)) {
            click("Schedule")
            click(s(R.string.apick_other))
            click(fifteenth())
            turned { how -> assertTrue("$how: ${all()}", isSelected(fifteenth())) }
        }
    }

    private companion object {
        const val LYING = 891
        const val STANDING = 411
    }
}
