package nl.detussenpartij.tick.feature

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.os.Looper
import android.view.View
import nl.detussenpartij.tick.InlineWorker
import nl.detussenpartij.tick.LegacyRig
import nl.detussenpartij.tick.LegacyTasks
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.QuickAddActivity
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.TaskWidgetProvider
import nl.detussenpartij.tick.WidgetDraw
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.feature.agendapick.AgendaPickFeature
import nl.detussenpartij.tick.feature.quickadd.QuickAddFeature
import nl.detussenpartij.tick.feature.widget.WidgetFeature
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/**
 * The three features of milestone 4A in the registry: `widget`, `quickadd` and `agendapick`. Which exist where, and
 * what the switch in Settings does to the widgets on the home screen, the app shortcuts and the share target.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class WidgetFeaturesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val calendars = ServerConfig(flags = mapOf("calendarFeeds" to true))

    private val drawThread = WidgetDraw.thread
    private val worker = LegacyWidget.worker
    private val application = LegacyWidget.application

    @Before fun setUp() {
        WidgetDraw.thread = InlineWorker
        LegacyTasks.override = LegacyRig().tasks
        LegacyWidget.worker = InlineWorker
        LegacyWidget.application = { app }
    }

    @After fun tearDown() {
        LegacyWidget.unwatch()
        LegacyWidget.worker = worker
        LegacyWidget.application = application
        LegacyTasks.override = null
        WidgetDraw.thread = drawThread
    }

    private fun registry(playStore: Boolean = false, off: Set<String> = emptySet(), server: ServerConfig = ServerConfig.NONE) =
        FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore), MemoryUserSwitches(off), server)

    @Test fun `the widget and Quick add are in every build, with a switch and a block in Settings`() {
        for (play in listOf(false, true)) {
            val r = registry(playStore = play)
            assertTrue(r.isEnabled(WidgetFeature.id) && r.isEnabled(QuickAddFeature.id))
            assertTrue(r.switchable().map { it.id }.containsAll(listOf("widget", "quickadd")))
        }
        assertEquals(listOf("widget.settings"), WidgetFeature.settings(calendars).map { it.id })
        assertEquals(listOf("quickadd"), QuickAddFeature.settings(calendars).map { it.id })
        val off = registry(off = setOf("widget", "quickadd"))
        assertFalse(off.isEnabled("widget") || off.isEnabled("quickadd"))
        assertTrue("switched off they can be switched on again", off.switchable().map { it.id }.containsAll(listOf("widget", "quickadd")))
    }

    @Test fun `the week grid is on every Tick, also without calendars, with a switch`() {
        for (server in listOf(ServerConfig.NONE, calendars)) for (play in listOf(false, true)) {
            val r = registry(playStore = play, server = server)
            assertTrue(r.isEnabled("agendapick"))
            assertTrue("agendapick" in r.switchable().map { it.id })
            assertFalse(registry(playStore = play, server = server, off = setOf("agendapick")).isEnabled("agendapick"))
        }
        assertTrue("the calendars are linked by others: nothing of its own in Settings", AgendaPickFeature.settings(calendars).isEmpty())
    }

    // ---------- the switches, as Settings → Features turns them ----------

    private fun place(id: Int = 7) {
        ReflectionHelpers.callInstanceMethod<Any>(
            AppWidgetManager.getInstance(app), "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, id), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
    }

    private fun alarms() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.size
    private fun buttons() = shadowOf(AppWidgetManager.getInstance(app)).getViewFor(7).findViewById<View>(R.id.btn_refresh).visibility
    private fun shortcuts() = app.getSystemService(ShortcutManager::class.java).dynamicShortcuts.map { it.id }.toSet()
    private fun shareTarget() = app.packageManager.getComponentEnabledSetting(ComponentName(app, QuickAddActivity::class.java))

    @Test fun `switching the widget off in Settings stops its alarm and blanks the widgets, and on brings them back`() {
        place()
        val user = PrefsUserSwitches(app)
        val r = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(false), user)
        r.load() // as the app does when it starts
        r.startBackground()
        assertEquals(1, alarms())
        assertEquals(View.VISIBLE, buttons())

        user.set("widget", false)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(r.isEnabled("widget"))
        assertEquals(0, alarms())
        assertEquals(View.GONE, buttons())

        user.set("widget", true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, alarms())
        assertEquals(View.VISIBLE, buttons())
    }

    @Test fun `switching Quick add off in Settings takes away its shortcut and the share target`() {
        val user = PrefsUserSwitches(app)
        val r = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(false), user)
        r.load() // as the app does when it starts
        r.startBackground()
        assertEquals(setOf("quick_add", "phone_settings"), shortcuts())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, shareTarget())

        user.set("quickadd", false)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf("phone_settings"), shortcuts())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, shareTarget())

        user.set("quickadd", true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf("quick_add", "phone_settings"), shortcuts())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, shareTarget())
    }
}
