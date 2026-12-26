package nl.detussenpartij.tick.ui

import android.Manifest
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.Reporting
import nl.detussenpartij.tick.core.drive.DriveFix
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.sharing.ReportTarget
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.drive.DriveState
import nl.detussenpartij.tick.screenshots.LinesTick
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * A screen that closes itself later than the tap that asked for it (the server answered, the drive ended) closes
 * itself and no other: not what was opened over it, and not the screen under it when it is gone already.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LateCloseTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private val driving = Screen.Destination(DriveFeature.DEST)
    private fun task(id: String) = Screen.Destination(Dest.TASK, id)

    private fun app(tick: SampleTick, vararg over: Screen, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(listOf<Screen>(tasks) + over)
        appStage(tick, "en", content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private var sink: ((DriveFix) -> Unit)? = null
    private val locations = DriveState.locations

    @Before fun fresh() {
        ShadowToast.reset()
        DriveState.reset()
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("tick-drive", 0).edit().clear().commit()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        DriveState.locations = { _, onFix -> sink = onFix; AutoCloseable { } }
        DriveState.clock = { NOW + 31_000 }
    }

    @After fun tidy() {
        DriveState.reset()
        DriveState.locations = locations
        DriveState.clock = System::currentTimeMillis
    }

    private fun AppStage.drive() {
        sink!!(DriveFix(52.0907, 5.1214, 12.0, 14.0, NOW))
        sink!!(DriveFix(52.0947, 5.1214, 12.0, 14.0, NOW + 31_000))
        settle()
        assertTrue("driving: ${all()}", has(s(R.string.drive_detected)))
    }

    private fun AppStage.arrive() {
        DriveState.reset()
        settle()
    }

    @Test fun `the drive ends while a task or the composer is open over the driving screen`() {
        for (over in listOf(task("passport"), Screen.Destination(Dest.ADD, TaskView.All.arg))) {
            fresh()
            app(LinesTick("en").tick) { stack ->
                drive()
                stack.push(over)
                settle()
                assertEquals(listOf<Screen>(tasks, driving, over), stack.screens)
                arrive()
                assertEquals("only the driving screen closes", listOf<Screen>(tasks, over), stack.screens)
                back()
                assertEquals(listOf<Screen>(tasks), stack.screens)
                assertFalse(has(s(R.string.drive_detected)))
            }
        }
    }

    @Test fun `the driving screen opens once for a drive, also when the phone is turned`() {
        app(LinesTick("en").tick) { stack ->
            drive()
            turn(891)
            assertTrue("it is still there: ${all()}", has(s(R.string.drive_detected)))
            back()
            assertEquals(listOf<Screen>(tasks), stack.screens)
            turn(411)
            assertEquals("left with Back, it stays away", listOf<Screen>(tasks), stack.screens)
            // The next drive opens it again.
            arrive()
            DriveState.clock = { NOW + 31_000 }
            drive()
            assertEquals(listOf<Screen>(tasks, driving), stack.screens)
        }
    }

    @Test fun `a report whose sheet was closed while it was on its way closes nothing more`() {
        val share = ShareTick("en") { public = true }
        app(share.tick, task("passport")) { stack ->
            // From an invitation or the menu of a list the report is a screen of its own.
            stack.push(Screen.Destination(Dest.REPORT, Reporting.arg(ReportTarget.task("parcel"), "Parcel", "Alex")))
            settle()
            val gate = share.tick.slow { it.method == "POST" && "/api/reports" in it.url }
            click(s(R.string.report_send), last = true)
            gate.arrived()
            back()
            assertEquals("the sheet is closed", listOf<Screen>(tasks, task("passport")), stack.screens)
            gate.release()
            until("the message") { ShadowToast.getTextOfLatestToast() != null }
            assertEquals("the task under it stays", listOf<Screen>(tasks, task("passport")), stack.screens)
        }
    }

    @Test fun `a list menu that was closed while it cleared what is done closes nothing more`() {
        val tick = SampleTick("en")
        app(tick, Screen.Destination(Dest.TRASH), Screen.Destination(Dest.LIST_MENU, "Home")) { stack ->
            val gate = tick.slow { it.method != "GET" }
            click(s(R.string.nat_clear_done))
            click(s(R.string.slist_clear))
            gate.arrived()
            back()
            assertEquals(listOf<Screen>(tasks, Screen.Destination(Dest.TRASH)), stack.screens)
            gate.release()
            repeat(5) { settle() }
            rest(200)
            assertEquals(listOf<Screen>(tasks, Screen.Destination(Dest.TRASH)), stack.screens)
        }
    }
}
