package nl.detussenpartij.tick.ui

import android.app.Application
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.PlanTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The bar as it is drawn, with every part of the app switched on or off: the rule itself is tested in [BottomBarTest]. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], application = Application::class)
class BottomBarShellTest {
    private class Cell(val name: String, val left: Float, val right: Float, val height: Float)

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + ((view as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { roots(g.getChildAt(it)) } } ?: emptyList())

    /** What can be tapped at the bottom of the screen, from left to right, in dp. */
    private fun AppStage.cells(): List<Cell> {
        val d = activity.resources.displayMetrics.density
        return roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
            .filter { it.config.getOrNull(SemanticsActions.OnClick) != null && it.boundsInWindow.width > 0 && it.boundsInWindow.bottom / d > 891 - 40 && it.boundsInWindow.top / d > 891 - 130 }
            .map { n ->
                val says = n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                Cell(says.joinToString(" "), n.boundsInWindow.left / d, n.boundsInWindow.right / d, n.size.height / d)
            }.sortedBy { it.left }
    }

    @Test fun `the plus stands in the middle with as many buttons on both sides, and nothing moves between the screens`() {
        val plus = RuntimeEnvironment.getApplication().getString(R.string.ui_new_task)
        for ((width, font) in listOf(360 to 1.5f, 411 to 1f)) for (bits in 0..7) {
            val off = listOf(Dest.TODAY, "calendar", "manager").filterIndexed { i, _ -> bits and (1 shl i) != 0 }
            val tick = PlanTick("en").tick
            off.forEach { tick.features.context.user.set(it, false) }
            var places: List<Float>? = null
            for (screen in listOf(null, Dest.TODAY, "calendar", "manager")) {
                if (screen in off) continue
                val home = Screen.Destination(Dest.TASKS, TaskView.All.arg)
                val stack = BackStack(listOfNotNull(home, screen?.let { Screen.Destination(it) }))
                appStage(tick, "en", fontScale = font, width = width, content = { Shell(tick.features, stack) }) {
                    val cells = cells()
                    val what = "$width dp, without $off, on ${screen ?: "the tasks"}: ${cells.map { it.name }}"
                    val at = cells.indexOfFirst { plus in it.name }
                    assertTrue(what, at >= 0)
                    assertEquals(what, cells.size, at * 2 + 1)
                    assertTrue("$what in the middle", abs((cells[at].left + cells[at].right) / 2 - width / 2f) <= 1)
                    assertTrue("$what wide enough for a finger", cells.all { it.right - it.left >= 47.5f && it.height >= 47.5f })
                    val now = cells.map { it.left }
                    assertEquals(what, places ?: now, now)
                    places = now
                }
            }
        }
    }
}
