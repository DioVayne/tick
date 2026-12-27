package nl.detussenpartij.tick

import android.app.Application
import android.app.LocaleManager
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.os.LocaleList
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ListView
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.core.design.AppLocale
import nl.detussenpartij.tick.ui.TickApp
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
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.Executor

/**
 * The phone in English, the app in Dutch, on Android 13 and later. Android gives the process of an app the language of
 * the app through its open screen; once the last screen is closed, a process that lives on is given the phone's
 * language back, while the choice for the app still stands. What the app shows from then on (the widget after a tick,
 * a notification, a toast) must stay in the language of the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class, qualifiers = "en-rUS")
class WidgetLanguageTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val manager get() = AppWidgetManager.getInstance(app)
    private val thread = WidgetDraw.thread
    private val locales = LocaleList.getDefault()

    @Before fun setUp() {
        WidgetDraw.thread = Executor(Runnable::run)
        ReflectionHelpers.callInstanceMethod<Any>(
            manager, "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, 7), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
        choose("nl-NL")
        assertEquals("the process has the language of the phone", "Undo", app.getString(R.string.render_undo))
    }

    @After fun tearDown() {
        choose("")
        AppLocale.applyToApp(app)
        LocaleList.setDefault(locales)
        LegacyTasks.override = null
        WidgetDraw.thread = thread
    }

    /** The language of the app as the phone keeps it; empty: that of the phone. */
    private fun choose(tag: String) {
        app.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
    }

    private fun texts(v: View): List<String> = when {
        v.visibility != View.VISIBLE -> emptyList()
        v is TextView -> listOf(v.text.toString()).filter { it.isNotEmpty() }
        v is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun rows(): List<List<String>> {
        val widget = shadowOf(manager).getViewFor(7)
        if (widget.parent == null) AppWidgetHostView(app).addView(widget)
        val adapter = widget.findViewById<ListView>(R.id.list).adapter
        return (0 until adapter.count).map { texts(adapter.getView(it, null, FrameLayout(app))) }
    }

    @Test fun `a tick on the widget while the app is closed leaves the widget in the language of the app`() {
        val rig = LegacyRig()
        val tomorrow = Instant.now().plus(1, ChronoUnit.DAYS).toString()
        rig.server.put(serverTask("a", more = arrayOf("title" to JsonPrimitive("Sam bellen"), "position" to JsonPrimitive(0), "remind_at" to JsonPrimitive(tomorrow))))
        rig.server.put(serverTask("b", more = arrayOf("title" to JsonPrimitive("Brood"), "position" to JsonPrimitive(1), "remind_at" to JsonPrimitive(tomorrow))))
        runBlocking { rig.repo.refresh() }
        LegacyTasks.override = rig.tasks
        ActionReceiver.tick(app, "a", System.currentTimeMillis(), null)
        TaskWidgetProvider.updateAll(app)
        val shown = rows()
        assertTrue("$shown", "Ongedaan maken" in shown[0])
        assertTrue("$shown", shown[1].any { it.startsWith("morgen") })
        assertEquals("dates too", "nl", Locale.getDefault().language)
    }

    /** As Android tells it: the resources of the process have changed, and then the application hears of it. */
    @Test fun `when Android takes the language of the app away with its last screen, toasts and notifications keep it`() {
        val tick = TickApp()
        ReflectionHelpers.callInstanceMethod<Any>(ContextWrapper::class.java, tick, "attachBaseContext", ClassParameter.from(Context::class.java, app))
        tick.onConfigurationChanged(app.resources.configuration)
        assertEquals("Ongedaan maken", app.getString(R.string.render_undo))
        assertEquals("nl", Locale.getDefault().language)
    }

    @Test fun `back to the language of the phone, also when Android had nothing to change for it`() {
        AppLocale.applyToApp(app)
        assertEquals("Ongedaan maken", app.getString(R.string.render_undo))
        choose("")
        AppLocale.applyToApp(app)
        assertEquals("Undo", app.getString(R.string.render_undo))
        assertEquals("en", Locale.getDefault().language)
    }
}
