package nl.detussenpartij.tick

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncRound
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** A widget on one list stays on that list when it gets another name, on this phone or on another device. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WidgetListFollowTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)
    private val draw = LegacyWidget.redraw
    private lateinit var rig: LegacyRig

    @Before fun setUp() {
        rig = LegacyRig()
        LegacyTasks.override = rig.tasks
        LegacyWidget.redraw = {}
        ReflectionHelpers.callInstanceMethod<Any>(
            AppWidgetManager.getInstance(app), "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, 7), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
        // As the current app leaves it: a widget knows the name of its list and nothing else.
        prefs.edit().putString("widget_7_view", "Work").commit()
        server("Work" to "aaaaaaaaaaaa", "Home" to "bbbbbbbbbbbb", tasksIn = "Work")
        rows()
    }

    @After fun tearDown() {
        LegacyTasks.override = null
        LegacyWidget.redraw = draw
    }

    /** The server has these lists (name to id) and one task, in [tasksIn]; the phone fetches them. */
    private fun server(vararg lists: Pair<String, String>, tasksIn: String) {
        rig.server.put(serverTask("t1", more = arrayOf("list" to JsonPrimitive(tasksIn))))
        rig.server.answers["GET /api/lists"] = HttpResponse(200, lists.joinToString(",", "[", "]") { (name, id) -> """{"name":"$name","id":"$id","open":0}""" })
        runBlocking { rig.repo.refresh() }
    }

    /** The widget is drawn; its rows: one with the task, or the line "empty". */
    private fun rows(): List<Long> = TaskListService.Factory(app, 7).run {
        LegacyWidget.follow(app)
        onDataSetChanged()
        (0 until count).map { getItemId(it) }
    }

    private val withTask = listOf("t1".hashCode().toLong())

    @Test fun `a list renamed on this phone stays in the widget, also without a connection`() {
        rig.server.offline = true
        runBlocking { rig.repo.renameList("Work", "Office") }
        assertEquals("the task, not the line that the list is empty", withTask, rows().filter { it != Long.MIN_VALUE })
        assertEquals("the title and the plus have the new name", "Office", Prefs.widgetView(app, 7))
    }

    @Test fun `a list renamed on another device stays in the widget`() {
        server("Office" to "aaaaaaaaaaaa", "Home" to "bbbbbbbbbbbb", tasksIn = "Office")
        assertEquals(withTask, rows())
        assertEquals("Office", Prefs.widgetView(app, 7))
    }

    @Test fun `another list that takes the old name does not take the widget`() {
        server("Office" to "aaaaaaaaaaaa", "Work" to "cccccccccccc", tasksIn = "Office")
        rows()
        assertEquals("Office", Prefs.widgetView(app, 7))
    }

    @Test fun `a list that was removed and made again under its name is the widget's list again`() {
        server("Home" to "bbbbbbbbbbbb", tasksIn = "Home")
        rows()
        assertEquals("Work", Prefs.widgetView(app, 7))
        server("Work" to "cccccccccccc", tasksIn = "Work")
        rows()
        server("Office" to "cccccccccccc", tasksIn = "Office")
        assertEquals(withTask, rows())
        assertEquals("Office", Prefs.widgetView(app, 7))
    }

    @Test fun `a list that goes up in another one takes the widget along`() {
        rig.server.offline = true
        runBlocking { rig.repo.renameList("Work", "Home") }
        val worker = LegacyWidget.worker
        LegacyWidget.worker = InlineWorker
        try {
            LegacyWidget.listRenamed(app, "Work", "Home")
        } finally {
            LegacyWidget.worker = worker
        }
        assertEquals("Home", Prefs.widgetView(app, 7))
        assertEquals("bbbbbbbbbbbb", Prefs.widgetList(app, 7))
    }

    @Test fun `another choice in the settings of the widget is not undone by the list it had`() {
        Prefs.setWidgetView(app, 7, "Home")
        rows()
        assertEquals("Home", Prefs.widgetView(app, 7))
        assertEquals("bbbbbbbbbbbb", Prefs.widgetList(app, 7))
        assertEquals("chosen while it was being looked up", false, Prefs.followWidgetList(app, 7, "Work", "Office", "aaaaaaaaaaaa"))
        assertEquals("Home", Prefs.widgetView(app, 7))
    }

    @Test fun `the round of the 15-minute job, which brings only tasks, fetches the lists when a task is in an unknown one`() {
        LegacyWidget.install()
        rig.server.put(serverTask("t1", more = arrayOf("list" to JsonPrimitive("Office"))))
        rig.server.answers["GET /api/lists"] = HttpResponse(200, """[{"name":"Office","id":"aaaaaaaaaaaa","open":0},{"name":"Home","id":"bbbbbbbbbbbb","open":0}]""")
        rig.server.requests.clear()
        runBlocking {
            rig.engine.sync(Parts.TASKS)
            SyncHooks.runAfterSync(app, SyncRound(SyncResult.Ok, Parts.TASKS, 0))
        }
        val until = System.currentTimeMillis() + 2_000
        while (!rig.server.lines().contains("GET /api/lists") && System.currentTimeMillis() < until) Thread.sleep(10)
        Thread.sleep(100)
        assertEquals(withTask, rows())
        assertEquals("Office", Prefs.widgetView(app, 7))
        rig.server.requests.clear()
        runBlocking { SyncHooks.runAfterSync(app, SyncRound(SyncResult.Ok, Parts.TASKS, 0)) }
        Thread.sleep(100)
        assertEquals("known now: not asked again", emptyList<String>(), rig.server.lines())
    }

    @Test fun `a widget on everything, Today or Inbox stays what it is`() {
        for (view in listOf("", WidgetFilter.TODAY, WidgetFilter.INBOX)) {
            Prefs.setWidgetView(app, 7, view)
            rows()
            assertEquals(view, Prefs.widgetView(app, 7))
        }
    }
}
