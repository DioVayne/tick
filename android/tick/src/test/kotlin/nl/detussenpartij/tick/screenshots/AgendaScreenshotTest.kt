package nl.detussenpartij.tick.screenshots

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The week grid of "Remind me…" in every place that opens it, with the made-up tasks and appointments. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AgendaScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun shot(name: String, lang: String, night: Boolean, vararg over: Screen, width: Int = 411, fontScale: Float = 1f, prepare: SampleTick.() -> Unit = {}, setup: PlanServer.() -> Unit = {}, act: AppStage.() -> Unit) {
        dir.mkdirs()
        val tick = SampleTick(lang, wrap = { PlanServer(it, lang).apply(setup) }).also { runBlocking { it.repo.calendars.refresh() } }
        tick.prepare()
        val stack = BackStack(listOf<Screen>(Screen.Destination(Dest.TASKS, TaskView.All.arg)) + over)
        appStage(tick, lang, night, fontScale, width, content = { Shell(tick.features, stack) }) {
            act()
            val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            capture(File(dir, "agenda-$name-$lang-${if (night) "dark" else "light"}$font${if (width >= 600) "-wide" else ""}.png"))
        }
    }

    private val add = Screen.Destination(Dest.ADD, TaskView.All.arg)
    private fun task(id: String) = Screen.Destination(Dest.TASK, id)

    private fun AppStage.open(nl: Boolean) {
        type(s(R.string.ui_new_task), if (nl) "Tuin sproeien" else "Water the garden")
        click(s(R.string.add_when))
    }

    @Test fun `from a new task`() {
        shot("new", "en", false, add) { open(false) }
        shot("new", "nl", true, add) { open(true) }
        shot("new", "nl", false, add, width = 1024) { open(true) }
        shot("new", "nl", false, add, fontScale = 1.5f) { open(true) }
        shot("new", "nl", false, add, fontScale = 2f) { open(true) }
    }

    @Test fun `the card of an appointment`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) shot("card", lang, night, add) {
            open(lang == "nl")
            val at = place(all().first { "15:00" in it && ("Project review" in it || "Projectoverleg" in it) })
            tap(at.center.x, at.center.y)
        }
    }

    @Test fun `from an existing task, at its reminder`() {
        shot("edit", "nl", false, task("passport")) { click(all().first { it.startsWith(s(R.string.add_when_set)) }) }
        shot("edit", "en", true, task("passport")) { click(all().first { it.startsWith(s(R.string.add_when_set)) }) }
    }

    @Test fun `from Tidy up`() {
        shot("tidy", "nl", false, Screen.Destination(ManagerFeature.DEST), Screen.Destination(ManagerFeature.ROUND)) { click(s(R.string.mgr_plan)) }
    }

    @Test fun `an appointment for information, and a task that falls in one`() {
        for ((lang, night) in listOf("nl" to false, "en" to true)) shot("info", lang, night, add, setup = { market = true }) { open(lang == "nl") }
        val moved: SampleTick.() -> Unit = { runBlocking { repo.editTask("passport") { put("remind_at", JsonPrimitive("2030-01-10T08:15:00.000Z")) } } }
        shot("during", "nl", false, task("passport"), prepare = moved) { }
    }

    @Test fun `without calendars, without a connection, and further on`() {
        shot("none", "nl", false, add, setup = { linked = false }) { open(true) }
        shot("offline", "nl", false, add, prepare = { server.offline = true; runBlocking { repo.calendars.refresh() } }) { open(true) }
        shot("later", "en", false, add) {
            open(false)
            click(s(R.string.apick_next))
            click(s(R.string.apick_next))
        }
    }
}
