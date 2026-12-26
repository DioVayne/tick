package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.settings.AccountPrefs
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.tasks.Composer
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsActions
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsContent
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsPart
import nl.detussenpartij.tick.feature.timeprefs.TimePrefsView
import nl.detussenpartij.tick.logic.WeekStart
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalTime

/** The app does something else than was asked: then the screen says so. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SaidOnScreenTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    @Test fun `a time zone this phone does not know - the setting says whose time counts`() {
        for ((zone, known) in listOf("Mars/Olympus" to false, "Europe/Amsterdam" to true, "PST" to true)) {
            val prefs = AccountPrefs(zone, LocalTime.of(9, 0), LocalTime.of(4, 0), WeekStart.MON, LocalTime.of(9, 0))
            appStage(SampleTick("en"), content = { TimePrefsContent(TimePrefsPart.TIME, TimePrefsView(prefs, SettingsGate.OPEN, phoneZone = "Asia/Tokyo"), TimePrefsActions()) }) {
                assertEquals("$zone: ${all()}", !known, all().any { s(R.string.nat_timezone_unknown, "Asia/Tokyo") in it })
            }
        }
    }

    @Test fun `notes that are too long are cut, and the composer says so until they fit`() {
        appStage(SampleTick("en"), content = { Composer(TaskView.All) }) {
            fun said() = all().any { s(R.string.nat_text_cut, "10000") in it }
            click(s(R.string.nat_add_more))
            click(s(R.string.add_description))
            type(s(R.string.add_description), "x".repeat(10_000))
            assertEquals(false, said())
            type(s(R.string.add_description), "x".repeat(300_000))
            assertEquals(all().map { it.take(80) }.toString(), true, said())
            type(s(R.string.add_description), "short")
            assertEquals(false, said())
        }
    }
}
