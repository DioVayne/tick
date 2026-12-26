package nl.detussenpartij.tick.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The first moments of a list, frame by frame, with everything that moves in the app moving: the bars (place alerts,
 * invitations) and the tasks come in one frame, and nothing slides until that was drawn. After it a row that is added or
 * goes away still moves the others.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirstListTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun AppStage.top(name: String): Float? = if (has(name)) place(name).top else null

    private fun first(screen: Screen.Destination, act: AppStage.(tops: List<Float?>, again: () -> List<Float?>) -> Unit) {
        val share = ShareTick("en")
        share.tick.places = LegacyLocation.PlacesState(notifications = true, channelBlocked = false, fine = false, background = false, systemLocation = true)
        val row = share.tick.task("call").title
        var on by mutableStateOf(false)
        val stack = BackStack(listOf(screen))
        appStage(share.tick, "en", content = { if (on) CompositionLocalProvider(LocalMotion provides true) { Shell(share.tick.features, stack) } }) {
            val look = { frames(40) { top(row) } }
            on = true
            val tops = look()
            assertTrue("the bar about places and the invitation: ${all()}", has(s(R.string.locbar_fix)) && has(s(R.string.share_accept)))
            act(tops, look)
        }
    }

    @Test fun `the bars and the tasks come in one frame, and nothing slides`() {
        for (screen in listOf(Screen.Destination(Dest.TASKS, TaskView.All.arg), Screen.Destination(Dest.TODAY), Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg))) {
            first(screen) { tops, _ ->
                val seen = tops.filterNotNull()
                assertTrue("the task came: $tops", seen.isNotEmpty())
                assertEquals("$screen, where it stood in each frame: $tops", setOf(seen.last()), seen.toSet())
                assertTrue("at once: $tops", tops.indexOfFirst { it != null } <= 4)
            }
        }
    }

    @Test fun `after that a row still slides`() = first(Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)) { tops, again ->
        click(s(R.string.locbar_hide), quiet = true)
        val after = again().filterNotNull()
        assertTrue("from ${tops.last()} by degrees: $after", after.toSet().size > 2 && after.last() < tops.last()!!)
    }

    @Test fun `what stands above the tasks stays there while the app changes around it`() = first(Screen.Destination(Dest.TASKS, TaskView.OneList("Home").arg)) { _, _ ->
        click(s(R.string.ui_new_task), quiet = true)
        val seen = frames(40) { has(s(R.string.locbar_fix)) && has(s(R.string.share_accept)) }
        assertEquals("the bars, frame by frame: $seen", setOf(true), seen.toSet())
        assertEquals("the card for a new task is open", "", text(s(R.string.ui_new_task)))
    }
}
