package nl.detussenpartij.tick

import android.app.Application
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Rect
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.ListView
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.util.concurrent.Executor

/**
 * The line on top of the widget ("2 changes waiting for connection") stands as wide as the tasks and apart from them.
 * On Android 12 a home screen puts a row straight in the list, which does not know the margins of the outermost view of
 * a row; a later Android puts a view of its own around each row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 36], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
class WidgetStatusRowTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val manager get() = AppWidgetManager.getInstance(app)
    private val thread = WidgetDraw.thread

    @Before fun setUp() {
        WidgetDraw.thread = Executor(Runnable::run)
        ReflectionHelpers.callInstanceMethod<Any>(
            manager, "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, 7), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
    }

    @After fun tearDown() {
        WidgetAfter.reset()
        LegacyTasks.override = null
        WidgetDraw.thread = thread
    }

    /** Where [id] stands in the list. */
    private fun ListView.place(row: Int, id: Int): Rect {
        val view: View = getChildAt(row).findViewById(id)
        return Rect(0, 0, view.width, view.height).also { offsetDescendantRectToMyCoords(view, it) }
    }

    @Test fun `the line on top is as wide as a task and stands apart from it`() {
        val rig = LegacyRig()
        rig.server.put(serverTask("a"), serverTask("b"))
        runBlocking { rig.repo.refresh() }
        LegacyTasks.override = rig.tasks
        rig.server.offline = true
        rig.tasks.refresh()
        TaskWidgetProvider.updateAll(app)
        val widget = shadowOf(manager).getViewFor(7)
        if (widget.parent == null) AppWidgetHostView(app).addView(widget)
        val (width, height) = 1000 to 1500
        (widget.parent as ViewGroup).run {
            measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            layout(0, 0, width, height)
        }
        val list: ListView = widget.findViewById(R.id.list)
        assertTrue("the line and the tasks: ${list.childCount}", list.childCount >= 3)
        val line = list.place(0, R.id.status_row)
        val task = list.place((1 until list.childCount).first { list.getChildAt(it).findViewById<View>(R.id.row) != null }, R.id.row)
        assertEquals("left", task.left, line.left)
        assertEquals("right", task.right, line.right)
        assertTrue("room around it: $line", line.left > 0)
        // A heading may stand between them; without one the gap is that of the line itself.
        val bottom = list.getChildAt(0).bottom - line.bottom
        assertEquals("the gap under it", Math.round(4 * app.resources.displayMetrics.density), bottom)
        assertTrue("easy to tap", line.height() >= 48 * app.resources.displayMetrics.density - 1)
    }
}
