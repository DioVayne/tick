package nl.detussenpartij.tick.screenshots

import androidx.compose.runtime.Composable
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.TimelineRow
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The composer (a new task) and the detail panel (a task that is open) in the app, in their states: light and dark,
 * English and Dutch, one of each with large text, and the panel in a wide window. Each picture is made by tapping the
 * app as a person would. Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; see ScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class TaskEditScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    /** A text of the app in the language of the screen. */
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)

    /**
     * A picture of the app with [screens] open, after [act].
     *
     * @param tick the Tick the app shows; [prepare] can change it before the app starts.
     */
    private fun shot(
        name: String,
        lang: String,
        night: Boolean,
        vararg screens: Screen,
        fontScale: Float = 1f,
        width: Int = 411,
        features: (SampleTick) -> FeatureRegistry = { it.features },
        prepare: (SampleTick) -> Unit = {},
        act: AppStage.() -> Unit = {},
    ) {
        dir.mkdirs()
        val tick = SampleTick(lang).also(prepare)
        val stack = BackStack(screens.toList())
        val registry = features(tick)
        appStage(tick, lang, night, fontScale, width, registry, content = { Shell(registry, stack) }) {
            act()
            val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            val wide = if (width >= 600) "-wide" else ""
            capture(File(dir, "$name-$lang-${if (night) "dark" else "light"}$font$wide.png"))
        }
    }

    private fun composer(name: String, lang: String, night: Boolean, view: TaskView = TaskView.All, fontScale: Float = 1f, act: AppStage.() -> Unit = {}) =
        shot(name, lang, night, if (view == TaskView.Today) Screen.Destination(Dest.TODAY) else tasks(view), Screen.Destination(Dest.ADD, view.arg), fontScale = fontScale, act = act)

    private fun detail(name: String, lang: String, night: Boolean, id: String, fontScale: Float = 1f, width: Int = 411, prepare: (SampleTick) -> Unit = {}, act: AppStage.() -> Unit = {}) =
        shot(name, lang, night, tasks(), Screen.Destination(Dest.TASK, id), fontScale = fontScale, width = width, prepare = prepare, act = act)

    // ---------- the composer ----------

    @Test fun `the composer, nothing typed yet`() {
        composer("composer-empty", "nl", night = false)
        composer("composer-empty", "en", night = true)
    }

    @Test fun `the composer with a time found in the title`() {
        composer("composer-quickdate", "en", night = false) { type(s(R.string.ui_new_task), "Call the dentist tomorrow 15:00") }
        composer("composer-quickdate", "nl", night = true) { type(s(R.string.ui_new_task), "Tandarts bellen morgen 15:00") }
        composer("composer-today", "nl", night = false, view = TaskView.Today) { type(s(R.string.ui_new_task), "Sanne terugbellen") }
    }

    /** A task with a time, a rhythm and another list than the one on the screen. */
    private fun AppStage.fill(title: String, list: String) {
        type(s(R.string.ui_new_task), title)
        click(s(R.string.add_when))
        click(all().first { it == "tomorrow 12:00" || it == "morgen 12:00" })
        click(s(R.string.add_repeat))
        click(s(R.string.rep_daily_one))
        click(s(R.string.add_in) + " Inbox")
        click(list)
    }

    @Test fun `the composer with a time, a rhythm and a list`() {
        composer("composer-filled", "en", night = false) { fill("Water the garden", "Home") }
        composer("composer-filled", "nl", night = true) { fill("Tuin sproeien", "Thuis") }
        composer("composer-filled", "nl", night = false, fontScale = 1.5f) { fill("Tuin sproeien", "Thuis") }
    }

    @Test fun `the composer with notes and subtasks`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            composer("composer-more", lang, night) {
                type(s(R.string.ui_new_task), if (lang == "nl") "Koffer pakken" else "Pack for the trip")
                click(s(R.string.nat_add_more))
                click(s(R.string.add_description))
                type(s(R.string.add_description), if (lang == "nl") "Paspoort en kaartjes liggen in de la" else "Passport and tickets are in the drawer")
                click(s(R.string.add_subtasks))
                for (sub in if (lang == "nl") listOf("Oplader", "Trui") else listOf("Charger", "Jumper")) {
                    type(s(R.string.add_subtasks), sub)
                    enter(s(R.string.add_subtasks))
                }
            }
        }
    }

    @Test fun `the composer stays after Enter, for the next task`() {
        composer("composer-keep-open", "en", night = false) {
            type(s(R.string.ui_new_task), "Water the garden")
            enter(s(R.string.ui_new_task))
        }
        composer("composer-keep-open", "nl", night = true) {
            type(s(R.string.ui_new_task), "Tuin sproeien")
            enter(s(R.string.ui_new_task))
        }
    }

    @Test fun `the pickers of the composer, the reminder and the list`() {
        composer("composer-pick-when", "en", night = false) {
            type(s(R.string.ui_new_task), "Water the garden")
            click(s(R.string.add_when))
        }
        composer("composer-pick-list", "nl", night = false) {
            type(s(R.string.ui_new_task), "Tuin sproeien")
            click(s(R.string.add_in) + " Inbox")
        }
    }

    // ---------- the detail panel ----------

    @Test fun `a plain task`() {
        detail("detail-plain", "nl", night = false, id = "passport")
        detail("detail-plain", "en", night = true, id = "passport")
        detail("detail-plain", "en", night = false, id = "passport", width = 900)
    }

    /** The weekly task with notes and subtasks, one of them ticked a moment ago. */
    private fun withNotesAndSubtasks(lang: String): (SampleTick) -> Unit = { tick ->
        val nl = lang == "nl"
        runBlocking {
            tick.repo.editTask(
                "plants",
                buildJsonObject {
                    put(
                        "description",
                        if (nl) "De **varen** staat droog.\n\n- [x] Gieter vullen\n- [ ] Plantenvoeding erbij\n\nZie [de lijst](https://example.com/planten)."
                        else "The **fern** is dry.\n\n- [x] Fill the watering can\n- [ ] Add plant food\n\nSee [the list](https://example.com/plants).",
                    )
                },
            )
            for (sub in if (nl) listOf("Woonkamer", "Balkon", "Keuken") else listOf("Living room", "Balcony", "Kitchen")) tick.repo.addTask(sub, parentId = "plants")
        }
    }

    @Test fun `a repeating task with subtasks and notes`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) {
            detail("detail-repeat", lang, night, id = "plants", prepare = withNotesAndSubtasks(lang)) {
                click(s(R.string.render_check_named, if (lang == "nl") "Woonkamer" else "Living room"))
            }
        }
        detail("detail-repeat", "en", night = false, id = "plants", fontScale = 1.5f, prepare = withNotesAndSubtasks("en"))
    }

    /** A feature that adds a line, as sharing will: "Together with Sanne" in a card of its own. */
    private object Together : Feature {
        override val id = "together"
        override val userSwitchable = false

        override fun timelineLines() = listOf(TimelineLine("share", TimelineOrder.SHARE, icon = EditIcons.Users, ownCard = true) { TogetherLine() })

        @Composable private fun TogetherLine() = TimelineRow(icon = EditIcons.Users, tint = StepColors.share, lead = "Together with", value = "Sanne", onClick = {})
    }

    @Test fun `an overdue task that is shared, with the line of a feature`() {
        val withTogether: (SampleTick) -> FeatureRegistry = { FeatureRegistry(FeatureList.all + Together, FeatureList.buildFlags(playStore = false), MemoryUserSwitches()) }
        for (night in listOf(false, true)) shot("detail-overdue-shared", "en", night, tasks(), Screen.Destination(Dest.TASK, "bill"), features = withTogether)
        detail("detail-overdue", "nl", night = false, id = "bill")
    }

    @Test fun `a completed task, and one with its subtasks`() {
        detail("detail-done", "en", night = false, id = "dentist")
        detail("detail-done", "nl", night = true, id = "holiday")
    }

    @Test fun `a subtask, and the question before deleting`() {
        detail("detail-subtask", "en", night = false, id = "bread")
        detail("detail-delete", "nl", night = false, id = "call") { click(s(R.string.detail_delete)) }
        detail("detail-pick-when", "en", night = true, id = "plants") { click(s(R.string.add_when_set) + " " + "Wed, 9 Jan, 18:00") }
    }
}
