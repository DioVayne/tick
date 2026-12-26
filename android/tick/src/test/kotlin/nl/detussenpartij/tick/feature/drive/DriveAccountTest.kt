package nl.detussenpartij.tick.feature.drive

import android.Manifest
import android.app.Application
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.drive.DriveFix
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.SettingsTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
 * Driving mode and the account (Q-95, milestone 6D), in the whole app on a Tick that takes settings from the app:
 * "Never" switches it off for every device (`never` in public/driveview.js), an account that has it off is not
 * watched (`startWatch`), and a phone that gives no location is told what to look at (`checkNoFix`, `drive.no_fix`).
 * TaskLinesTest holds the drive itself and "Never" on an older Tick.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DriveAccountTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun s(id: Int, vararg args: Any): String = app.getString(id, *args)

    private val before = DriveState.locations
    private var sink: ((DriveFix) -> Unit)? = null
    private var listening = 0

    @Before fun clean() {
        DriveState.reset()
        app.getSharedPreferences("tick-drive", 0).edit().clear().commit()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        sink = null
        listening = 0
        DriveState.locations = { _, onFix ->
            sink = onFix
            listening++
            AutoCloseable { }
        }
        DriveState.clock = { NOW }
    }

    @After fun tidy() {
        DriveState.reset()
        DriveState.locations = before
        DriveState.clock = System::currentTimeMillis
    }

    private fun shell(sample: SettingsTick, lang: String, dialogs: Boolean = false, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(Screen.Destination(Dest.TODAY))
        appStage(sample.tick, lang, dialogs = dialogs, content = { Shell(sample.tick.features, stack) }) {
            settle()
            act(stack)
        }
    }

    /** The locations of a drive: fast for over half a minute. */
    private fun drive() {
        DriveState.clock = { NOW + 31_000 }
        sink!!(DriveFix(52.0907, 5.1214, 12.0, 14.0, NOW))
        sink!!(DriveFix(52.0947, 5.1214, 12.0, 14.0, NOW + 31_000))
    }

    private val off = """PATCH /api/settings {"driveMode":false}"""

    @Test fun `Never switches driving mode off on the account, for every device, and says so`() {
        for (lang in listOf("en", "nl")) {
            clean()
            val sample = SettingsTick(lang)
            shell(sample, lang) { stack ->
                assertNotNull("the app listens while it is shown", sink)
                drive()
                settle()
                assertTrue(all().toString(), has(s(R.string.drive_detected)))
                click(s(R.string.drive_never))
                assertFalse("put away at once: ${all()}", has(s(R.string.drive_detected)))
                assertEquals(Screen.Destination(Dest.TODAY), stack.current)
                assertTrue(sample.server.asked.toString(), off in sample.server.asked)
                assertEquals(s(R.string.drive_off_done), ShadowToast.getTextOfLatestToast())
                assertFalse("the account has it off", runBlocking { sample.tick.repo.serverConfig.first() }.flag("driveMode"))
                // The feature stays on this phone: its switch in Settings → Display brings driving mode back.
                assertTrue(sample.tick.features.isEnabled(DriveFeature.id))
                // Still driving: nothing comes up any more.
                sink!!(DriveFix(52.0987, 5.1214, 12.0, 14.0, NOW + 60_000))
                settle()
                assertFalse(has(s(R.string.drive_detected)))
            }
        }
    }

    @Test fun `Never without a connection puts it away for this drive and says it could not be switched off`() {
        val sample = SettingsTick("en")
        shell(sample, "en") {
            drive()
            settle()
            sample.tick.server.offline = true
            click(s(R.string.drive_never))
            assertFalse(has(s(R.string.drive_detected)))
            assertEquals(s(R.string.drive_off_failed, s(R.string.set_online_only)), ShadowToast.getTextOfLatestToast())
            assertTrue("still on for the account", runBlocking { sample.tick.repo.serverConfig.first() }.flag("driveMode"))
        }
    }

    @Test fun `an account that has driving mode off is not watched - the phone does not look where it is`() {
        val sample = SettingsTick("en") { driveMode = false }
        assertTrue("there for its switch", sample.tick.features.isEnabled(DriveFeature.id))
        shell(sample, "en") {
            assertEquals("nothing listens", 0, listening)
            assertFalse(has(s(R.string.drive_detected)))
        }
        val on = SettingsTick("en")
        shell(on, "en") { assertEquals(1, listening) }
    }

    @Test fun `a minute of watching without one location says what to look at - once, and again only after it worked`() {
        for (lang in listOf("en", "nl")) {
            clean()
            val sample = SettingsTick(lang)
            shell(sample, lang, dialogs = true) {
                assertFalse(has(s(R.string.nat_drive_no_fix)))
                // Not yet a minute.
                DriveState.clock = { NOW + DriveState.NO_FIX_MS - 1 }
                DriveState.tick(app)
                settle()
                assertFalse(has(s(R.string.nat_drive_no_fix)))
                DriveState.clock = { NOW + DriveState.NO_FIX_MS }
                DriveState.tick(app)
                settle()
                assertTrue("it says so: ${all()}", has(s(R.string.nat_drive_no_fix)) && has(s(R.string.set_drive)))
                val ok = s(R.string.drive_no_fix_ok)
                assertTrue("$ok is ${fingerRoom(ok)} dp", fingerRoom(ok) >= 48f)
                click(ok)
                assertFalse(has(s(R.string.nat_drive_no_fix)))
                // Told once: the next quarter of a minute says nothing.
                DriveState.clock = { NOW + DriveState.NO_FIX_MS + DriveState.TICK_MS }
                DriveState.tick(app)
                settle()
                assertFalse(has(s(R.string.nat_drive_no_fix)))
            }
            // The app opened again later, still without locations: not told again.
            DriveState.reset()
            DriveState.clock = { NOW }
            shell(sample, lang, dialogs = true) {
                DriveState.clock = { NOW + DriveState.NO_FIX_MS }
                DriveState.tick(app)
                settle()
                assertFalse("told before: ${all()}", has(s(R.string.nat_drive_no_fix)))
                // Now a location comes: it works again.
                sink!!(DriveFix(52.0907, 5.1214, 0.0, 14.0, NOW + DriveState.NO_FIX_MS))
                DriveState.tick(app)
                settle()
                assertFalse(has(s(R.string.nat_drive_no_fix)))
            }
            // And a next time without locations is told anew.
            DriveState.reset()
            DriveState.clock = { NOW }
            shell(sample, lang, dialogs = true) {
                DriveState.clock = { NOW + DriveState.NO_FIX_MS }
                DriveState.tick(app)
                settle()
                assertTrue(all().toString(), has(s(R.string.nat_drive_no_fix)))
            }
        }
    }

    @Test fun `a phone that gives locations is never told, and neither is one where Tick may not use the location`() {
        val sample = SettingsTick("en")
        shell(sample, "en", dialogs = true) {
            sink!!(DriveFix(52.0907, 5.1214, 0.0, 14.0, NOW))
            DriveState.clock = { NOW + 10 * DriveState.NO_FIX_MS }
            DriveState.tick(app)
            settle()
            assertFalse(has(s(R.string.nat_drive_no_fix)))
        }
        clean()
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        shell(sample, "en", dialogs = true) {
            assertEquals("never asks, never listens", 0, listening)
            DriveState.clock = { NOW + 10 * DriveState.NO_FIX_MS }
            DriveState.tick(app)
            settle()
            assertFalse(has(s(R.string.nat_drive_no_fix)))
        }
    }
}
