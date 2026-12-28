package nl.detussenpartij.tick.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.pickers.LocalPickerTexts
import nl.detussenpartij.tick.core.pickers.LocalRepeatTexts
import nl.detussenpartij.tick.core.pickers.RepeatPicker
import nl.detussenpartij.tick.core.pickers.RepeatPickerState
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.background.BackgroundFeature
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.logic.WeekStart
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.EditTexts
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * The menu of a held task over the list, in every look: made by holding a finger on the row, and with the windows over
 * the screen in the picture. Also the other two menus that look like it: a task in the calendar, and the unit of a
 * rhythm. Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; see ScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class RowMenuScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private val home = tasks(TaskView.OneList("Thuis"))

    @Before fun picture() {
        dir.mkdirs()
        BackgroundFeature.root(RuntimeEnvironment.getApplication().filesDir).deleteRecursively()
    }

    private fun shot(
        name: String, night: Boolean, screen: Screen, held: String, photo: Boolean = false, retro: Boolean = false,
        fontScale: Float = 1f, width: Int = 411, height: Int = 891, before: AppStage.() -> Unit = {},
    ) {
        val tick = if (photo) BackgroundSample.tick("nl").first else SampleTick("nl")
        if (retro) tick.look.change { it.copy(palette = "retro") }
        appStage(tick, "nl", night, fontScale, width, height = height, dialogs = true, content = {
            CompositionLocalProvider(LocalListActions provides tick.listActions) {
                Shell(tick.features, remember { BackStack(screen) }, remember { DrawerState(DrawerValue.Closed) })
            }
        }) {
            before()
            val at = spot((all().firstOrNull { held in it } ?: error("no $held: ${all()}")), last = true)
            tap(at.left + 30f, at.center.y, hold = true)
            val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            captureScreen(File(dir, "rowmenu-$name${if (photo) "-photo" else ""}${if (retro) "-retro" else ""}-${if (night) "dark" else "light"}$font.png"))
        }
    }

    @Test fun `in the middle of a list, light, dark, on a photo and in Retro`() {
        for (retro in listOf(false, true)) for (photo in listOf(false, true)) for (night in listOf(false, true)) shot("list", night, home, PLANTS, photo, retro)
    }

    @Test fun `the first and the last row, a task with subtasks and one of them`() {
        for (night in listOf(false, true)) {
            shot("first", night, tasks(), MEETING)
            shot("sub", night, tasks(), "Ruimte reserveren")
            shot("last", night, tasks(), "Verjaardag van Sam", height = 700) { scroll(3000f, MEETING); repeat(8) { settle() } }
            shot("today", night, today, PLANTS)
        }
    }

    @Test fun `with the largest text, on a narrow phone and on its side`() {
        for (night in listOf(false, true)) {
            shot("list", night, home, PLANTS, fontScale = 2f)
            shot("narrow", night, home, PLANTS, fontScale = 2f, width = 320, height = 640)
            shot("side", night, home, "Vitamines", width = 891, height = 411)
            shot("side", night, home, "Vitamines", width = 891, height = 411, fontScale = 2f)
            shot("side-low", night, home, "Vitamines", width = 740, height = 340)
        }
        shot("side", false, home, "Vitamines", photo = true, width = 891, height = 411)
    }

    @Test fun `on a tablet`() {
        for (night in listOf(false, true)) {
            shot("tablet", night, home, PLANTS, width = 800, height = 1280)
            shot("tablet-side", night, home, PLANTS, photo = true, width = 1280, height = 800)
        }
    }

    @Test fun `a task in the calendar`() {
        for (photo in listOf(false, true)) for (night in listOf(false, true)) shot("calendar", night, Screen.Destination(CalendarFeature.DEST), "Sanne bellen", photo) { click("Agenda") }
        shot("calendar", false, Screen.Destination(CalendarFeature.DEST), "Sanne bellen", fontScale = 2f) { click("Agenda") }
    }

    @Test fun `the unit of a rhythm`() {
        for (night in listOf(false, true)) for (font in listOf(1f, 2f)) {
            appStage(SampleTick("nl"), "nl", night, font, dialogs = true, content = {
                val now = Instant.parse("2030-01-09T09:15:00Z")
                val state = remember { RepeatPickerState("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE,FR", now, now, ZoneId.of("Europe/Amsterdam"), WeekStart.MON).apply { openCustom() } }
                CompositionLocalProvider(LocalPickerTexts provides EditTexts.pickers, LocalRepeatTexts provides EditTexts.repeat) {
                    Box(Modifier.fillMaxWidth().padding(16.dp)) { RepeatPicker(state, onPick = {}, onCancel = {}) }
                }
            }) {
                click("weken")
                captureScreen(File(dir, "rowmenu-unit-${if (night) "dark" else "light"}${if (font == 1f) "" else "-font200"}.png"))
            }
        }
    }

    private companion object {
        const val PLANTS = "Planten water geven"
        const val MEETING = "Teamoverleg voorbereiden"
    }
}
