package nl.detussenpartij.tick.screenshots

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.aimanager.AiManagerFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.logic.AiSort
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
import java.io.File

/**
 * The AI features: how long tasks take in the list and in the panel, the steps of Split with AI, Tidy up with AI and
 * the page in Settings. Light and dark, in English and Dutch. The answers of the AI are made up ([AiServer]). Run with
 * `./gradlew :tick:testDebugUnitTest -Pscreenshots --tests '*AiScreenshotTest*'`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AiScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun looks(name: String, vararg over: Screen, setup: AiServer.() -> Unit = {}, act: AppStage.() -> Unit = {}) {
        dir.mkdirs()
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) {
            val ai = AiTick(lang, setup = setup)
            runBlocking { ai.tick.features.setServerConfig(ai.tick.repo.serverConfig.first()) }
            val stack = BackStack(listOf<Screen>(Screen.Destination(Dest.TASKS, TaskView.All.arg)) + over)
            appStage(ai.tick, lang, night = night, dialogs = true, content = { Shell(ai.tick.features, stack) }) {
                act()
                capture(File(dir, "ai-$name-$lang-${if (night) "dark" else "light"}.png"))
            }
        }
    }

    private val old: AiServer.() -> Unit = {
        lengths["birthday"] = 120 to "ai"
        lengths["shopping"] = 10 to "ai"
        unclear += "parcel"
    }
    private val tidy = Screen.Destination(ManagerFeature.DEST)
    private fun round(kind: AiSort.Kind) = Screen.Destination(AiManagerFeature.ROUND, kind.name)

    @Test fun `the list`() = looks("list")

    @Test fun `the panel of a task`() = looks("panel", Screen.Destination(Dest.TASK, "call"))

    @Test fun `the steps`() = looks("steps", Screen.Destination(Dest.TASK, "call"), setup = { used = 88_000 }) { click(s(R.string.smaller_button)) }

    @Test fun `tidy up - the question`() = looks("tidy-ask", tidy, setup = old)

    @Test fun `tidy up - still sorting`() = looks("tidy-sorting", tidy, setup = { lengths["shopping"] = 10 to "ai"; portions += mapOf("birthday" to 120); stuck = true })

    @Test fun `tidy up - a small job`() = looks("tidy-small", tidy, round(AiSort.Kind.SMALL), setup = old)

    @Test fun `tidy up - doing it now`() = looks("tidy-now", tidy, round(AiSort.Kind.SMALL), setup = old) { click(s(R.string.aim_now)) }

    @Test fun `tidy up - a big task`() = looks("tidy-big", tidy, round(AiSort.Kind.BIG), setup = old)

    @Test fun `tidy up - the steps of a big task`() = looks("tidy-steps", tidy, round(AiSort.Kind.BIG), setup = old) { click(s(R.string.aim_split)) }

    @Test fun `tidy up - an unclear task`() = looks("tidy-unclear", tidy, round(AiSort.Kind.UNCLEAR), setup = old)

    @Test fun `tidy up - the end of a kind`() = looks("tidy-end", tidy, round(AiSort.Kind.SMALL), setup = old) { click(s(R.string.mgr_keep)) }

    @Test fun `the page in Settings`() = looks("settings", Screen.Destination(Dest.SETTINGS, "ai"))
}
