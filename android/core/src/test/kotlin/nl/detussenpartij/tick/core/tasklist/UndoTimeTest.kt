package nl.detussenpartij.tick.core.tasklist

import android.content.Context
import android.view.accessibility.AccessibilityManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Undo stays as long as the phone's "Time to take action" asks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UndoTimeTest {
    @Test fun `five seconds, or what the phone asks, two minutes at most`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val time = undoTime(context)
        assertEquals(Ticks.UNDO_MS, time())
        fun asks(ms: Int) = ReflectionHelpers.setField(context.getSystemService(AccessibilityManager::class.java), "mInteractiveUiTimeout", ms)
        asks(30_000)
        assertEquals("the setting counts at once", 30_000L, time())
        asks(1_000)
        assertEquals(Ticks.UNDO_MS, time())
        asks(600_000)
        assertEquals(Ticks.UNDO_MOST_MS, time())
    }
}
