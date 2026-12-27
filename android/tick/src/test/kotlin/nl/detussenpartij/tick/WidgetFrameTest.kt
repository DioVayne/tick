package nl.detussenpartij.tick

import android.app.Application
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

/**
 * What the home screen gets when a widget is drawn: the whole widget, rows and all. The rows once came over a
 * connection of their own (a RemoteViewsService); when that broke, the home screen kept showing the rows it had, also
 * after logging out and to whoever logged in next.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WidgetFrameTest {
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

    private fun with(vararg titles: String): LegacyRig = LegacyRig().also { rig ->
        titles.forEachIndexed { i, title -> rig.server.put(serverTask("t$i", more = arrayOf("title" to JsonPrimitive(title), "position" to JsonPrimitive(i)))) }
        runBlocking { rig.repo.refresh() }
        LegacyTasks.override = rig.tasks
    }

    /** Draws the widgets. As on a home screen the widget then stands in its host: only there are the rows of a next drawing taken in. */
    private fun draw() {
        TaskWidgetProvider.updateAll(app)
        val widget = shadowOf(manager).getViewFor(7)
        if (widget.parent == null) AppWidgetHostView(app).addView(widget)
    }

    private val list: ListView get() = shadowOf(manager).getViewFor(7).findViewById(R.id.list)

    /** The rows the home screen has in its hands, without asking the app for anything. */
    private fun shown(): List<String> {
        val adapter = list.adapter ?: return listOf("(no rows came along)")
        return (0 until adapter.count).map { i -> texts(adapter.getView(i, null, FrameLayout(app))).firstOrNull().orEmpty() }
    }

    private fun texts(v: View): List<String> = when {
        v.visibility != View.VISIBLE -> emptyList()
        v is TextView -> listOf(v.text.toString()).filter { it.isNotEmpty() }
        v is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun `the rows come along with the widget`() {
        with("Water the plants", "Call Alex")
        draw()
        assertEquals(listOf("Water the plants", "Call Alex"), shown())
    }

    @Test fun `after logging out only the line to log in is left, also in the title`() {
        with("Water the plants")
        Prefs.setWidgetView(app, 7, "Groceries")
        draw()
        LegacyTasks.override = LegacyRig(account = null).tasks
        draw()
        assertEquals(listOf(app.getString(R.string.nat_status_pair)), shown())
        val title = shadowOf(manager).getViewFor(7).findViewById<TextView>(R.id.header_title)
        assertEquals("not the name of a list of who was here", app.getString(R.string.app_name), title.text.toString())
    }

    @Test fun `the next person sees their own tasks`() {
        with("Water the plants")
        draw()
        with("Book the train")
        draw()
        assertEquals(listOf("Book the train"), shown())
    }

    @Test fun `the place in the list stays when a row changes`() {
        with("Water the plants", "Call Alex")
        draw()
        val before = list.adapter
        ActionReceiver.tick(app, "t0", System.currentTimeMillis(), null)
        draw()
        assertTrue("the same list, with other rows", before === list.adapter)
        assertEquals(listOf("Water the plants", "Call Alex"), shown())
    }

    @Test fun `a great many tasks with long titles are cut to what a home screen takes, and it says how many more there are`() {
        val many = 400
        with(*Array(many) { "$it " + "very long title ".repeat(30) })
        draw()
        val rows = shown()
        assertTrue("${rows.size} rows", rows.size in 30..200)
        assertEquals(app.getString(R.string.nat_widget_more, many - (rows.size - 1)), rows.last())
    }

    /** What a home screen that holds back what comes in the second after a tap on a widget has by then: Android's own does. */
    private fun heldAfter(work: () -> Unit): List<Long> {
        val start = System.nanoTime()
        val drawn = CopyOnWriteArrayList<Long>()
        WidgetDraw.thread = Executor { it.run(); drawn += (System.nanoTime() - start) / 1_000_000 }
        val receiver = Thread(work).apply { start() }
        Thread.sleep(2_500)
        receiver.interrupt() // not the whole time in which Undo stands there
        receiver.join(5_000)
        return drawn.filter { it in 1_050L..2_500L }
    }

    @Test fun `a home screen that holds back a drawing right after the tap still shows the tick and the undo`() {
        with("Water the plants", "Call Alex")
        assertTrue("the tick", heldAfter { ActionReceiver.done(app, "t0", null) }.isNotEmpty())
        ActionReceiver.tick(app, "t1", System.currentTimeMillis(), null)
        assertTrue("the undo", heldAfter { ActionReceiver.undo(app, "t1", 0) }.isNotEmpty())
    }
}
