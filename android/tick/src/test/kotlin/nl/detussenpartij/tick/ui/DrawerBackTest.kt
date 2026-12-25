package nl.detussenpartij.tick.ui

import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.remember
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Back with the drawer pulled open over something: the drawer closes, and what lies under it is still there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DrawerBackTest {
    @Test fun `back closes the drawer before the sheet or the screen under it`() {
        for (under in listOf(Dest.NEW_LIST, Dest.SETTINGS)) {
            val tick = SampleTick("en")
            val drawer = DrawerState(DrawerValue.Open)
            val stack = BackStack(Screen.Destination(Dest.TODAY)).also { it.push(Screen.Destination(under)) }
            appStage(tick, content = { Shell(tick.features, stack, remember { drawer }) }) {
                back()
                rest(1000)
                assertFalse("$under: the drawer closed", drawer.isOpen)
                assertEquals("$under is still open", under, (stack.screens.last() as Screen.Destination).id)
            }
        }
    }
}
