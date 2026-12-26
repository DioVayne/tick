package nl.detussenpartij.tick.screenshots

import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.design.RowDensity
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.RowPeek
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.ui.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The task row with everything it can show ([RowServer]), in every place it stands and every look it has: to lay next
 * to the web app, which gets the same tasks from the `rows-<language>.json` written here.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class RowScreenshotTest {
    private val shots = ScreenshotTest()

    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)
    private val today = Screen.Destination(Dest.TODAY)

    private fun sample(lang: String): SampleTick = SampleTick(lang, wrap = { RowServer(it, lang) }).also { tick ->
        // Who else has an account: only then is there sharing.
        runBlocking { tick.repo.sharing.refresh() }
        tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
    }

    @Test fun `all tasks`() {
        val dir = File(checkNotNull(System.getProperty("tick.screenshots.dir"))).apply { mkdirs() }
        for (lang in listOf("nl", "en")) {
            File(dir, "rows-$lang.json").writeText(buildJsonObject { put("tasks", JsonArray(RowServer.tasks(lang))); put("lists", RowServer.lists(lang)) }.toString())
            File(dir, "household-$lang.json").writeText(buildJsonObject { put("tasks", JsonArray(SampleData.tasks(lang))); put("lists", JsonArray(emptyList())) }.toString())
        }
        for ((lang, night) in listOf("nl" to false, "nl" to true, "en" to false)) shots.shell("row-all", lang, night, tasks(), height = TALL, sample = ::sample)
    }

    @Test fun `one list, Today, Completed and a search`() {
        shots.shell("row-list", "nl", false, tasks(TaskView.OneList("Thuis")), sample = ::sample)
        shots.shell("row-shared-list", "nl", false, tasks(TaskView.OneList("Boodschappen")), sample = ::sample)
        for (night in listOf(false, true)) shots.shell("row-today", "nl", night, today, sample = ::sample)
        shots.shell("row-completed", "nl", false, tasks(TaskView.Done), sample = ::sample)
        shots.shell("row-search", "nl", false, tasks(), Screen.Destination(Dest.SEARCH, TaskView.All.arg + "\nov"), sample = ::sample)
    }

    @Test fun `Retro, the text sizes and the room between tasks`() {
        for (night in listOf(false, true)) shots.shell("row-retro", "nl", night, tasks(), height = TALL, sample = { l -> sample(l).also { t -> t.look.change { it.copy(palette = "retro") } } })
        shots.shell("row-compact-s", "nl", false, tasks(), height = TALL, sample = { l -> sample(l).also { t -> t.look.change { it.copy(density = RowDensity.Compact, textSize = TextSize.S) } } })
        shots.shell("row-roomy-xl", "nl", false, tasks(), height = TALL + 400, sample = { l -> sample(l).also { t -> t.look.change { it.copy(density = RowDensity.Roomy, textSize = TextSize.XL) } } })
    }

    @Test fun `a tablet`() {
        shots.shell("row-tablet", "nl", false, tasks(), width = 800, height = 1280, sample = ::sample)
        shots.shell("row-tablet-wide", "nl", true, tasks(), width = 1280, height = 800, sample = ::sample)
    }

    @Test fun `just ticked, and a row that is dragged`() {
        val ticked: (SampleTick) -> Unit = { tick -> listOf("parcel", "shopping", "room", "plants").forEach { tick.tick(it) } }
        for (night in listOf(false, true)) shots.shell("row-undo", "nl", night, tasks(), then = ticked)
        shots.shell("row-held", "nl", false, tasks(), sample = ::sample, peek = RowPeek(lifted = "call", liftedBy = 14.dp))
    }

    @Test fun `a new account, its first task and an emptied list`() {
        val add: (SampleTick) -> Unit = { runBlocking { it.repo.addTask("Melk kopen") } }
        for (night in listOf(false, true)) {
            shots.shell("row-first", "nl", night, tasks(), sample = { SampleTick(it, empty = true) })
            shots.shell("row-first-tip", "nl", night, tasks(), sample = { SampleTick(it, empty = true) }, then = add)
        }
        shots.shell("row-emptied", "nl", false, tasks(), sample = { SampleTick(it, empty = true).also { t -> add(t); runBlocking { t.repo.taskOpened(); t.repo.deleteTask(t.repo.openTasks.first().first().id) } } })
    }

    private companion object {
        /** High enough for every task of the sample. */
        const val TALL = 1500
    }
}
