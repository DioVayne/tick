package nl.detussenpartij.tick.ui

import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Back with the drawer pulled open over something: the drawer closes, and what lies under it is still there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DrawerBackTest {
    @Test fun `back closes the drawer before the sheet or the screen under it`() {
        for (under in listOf(Dest.ADD, Dest.NEW_LIST, Dest.SETTINGS)) {
            val tick = SampleTick("en")
            val drawer = DrawerState(DrawerValue.Closed)
            val stack = BackStack(Screen.Destination(Dest.TODAY))
            appStage(tick, content = { Shell(tick.features, stack, remember { drawer }) }) {
                stack.push(Screen.Destination(under))
                settle()
                // An empty card folds up when the cursor leaves it.
                if (under == Dest.ADD) type(RuntimeEnvironment.getApplication().getString(R.string.ui_new_task), "Half a thought")
                // Pulled open over it, as a swipe does: after the sheet was there.
                runBlocking { drawer.snapTo(DrawerValue.Open) }
                settle()
                assertTrue(drawer.isOpen)
                back()
                rest(1000)
                assertFalse("$under: the drawer closed", drawer.isOpen)
                assertEquals("$under is still open", under, (stack.screens.last() as Screen.Destination).id)
            }
        }
    }
}
