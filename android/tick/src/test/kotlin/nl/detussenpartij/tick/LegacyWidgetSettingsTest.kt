package nl.detussenpartij.tick

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The settings of one widget (the screen of the old app) with the lists of the data layer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyWidgetSettingsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val draw = LegacyWidget.redraw
    private lateinit var rig: LegacyRig

    @Before fun setUp() {
        rig = LegacyRig()
        LegacyTasks.override = rig.tasks
        LegacyWidget.redraw = {}
        rig.server.put(serverTask("a", more = arrayOf("list" to JsonPrimitive("Home"))), serverTask("b"))
        rig.server.lists = listOf("Home", "Work")
        runBlocking { rig.repo.refresh() }
    }

    @After fun tearDown() {
        LegacyTasks.override = null
        LegacyWidget.redraw = draw
    }

    private fun <T : View> View.all(type: Class<T>): List<T> =
        (if (type.isInstance(this)) listOf(type.cast(this)!!) else emptyList()) + ((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all(type) } } ?: emptyList())

    private fun open(intent: Intent): SettingsActivity {
        val screen = Robolectric.buildActivity(SettingsActivity::class.java, intent).setup().get()
        // The lists come from the data layer on a background thread.
        val until = System.currentTimeMillis() + 3_000
        do {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
        } while (choices(screen).size in 1..3 && System.currentTimeMillis() < until)
        return screen
    }

    private fun root(screen: SettingsActivity): View = screen.findViewById(android.R.id.content)
    private fun choices(screen: SettingsActivity): List<RadioButton> = root(screen).all(RadioGroup::class.java).firstOrNull()?.all(RadioButton::class.java).orEmpty()

    @Test fun `the widget can show everything, Today, Inbox or any list the data layer knows, also an empty one`() {
        val screen = open(Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 7))
        val shown = choices(screen)
        assertEquals(listOf(app.getString(R.string.nat_widget_view_all), app.getString(R.string.nat_widget_view_today_long), "Inbox", "Home", "Work"), shown.map { it.text.toString() })
        assertTrue("everything is the choice of a new widget", shown.first().isChecked)

        shown.single { it.text.toString() == "Work" }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Work", Prefs.widgetView(app, 7))
        shown[1].performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(WidgetFilter.TODAY, Prefs.widgetView(app, 7))
    }

    @Test fun `a list that is chosen but no longer exists stays in the choices`() {
        Prefs.setWidgetView(app, 7, "Old list")
        val screen = open(Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 7))
        assertEquals("Old list", choices(screen).single { it.isChecked }.text.toString())
    }

    @Test fun `opened from the app without a widget on the home screen it says how to add one`() {
        val screen = open(Intent())
        assertTrue(root(screen).all(TextView::class.java).any { it.text.toString() == app.getString(R.string.nat_settings_no_widgets) })
        assertEquals(0, choices(screen).size)
    }

    @Test fun `opened from the app with one widget it shows that widget's settings`() {
        ReflectionHelpers.callInstanceMethod<Any>(
            AppWidgetManager.getInstance(app), "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, 7), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
        Prefs.setWidgetView(app, 7, "Home")
        val screen = open(Intent())
        assertEquals("Home", choices(screen).single { it.isChecked }.text.toString())
    }
}
