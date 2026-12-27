package nl.detussenpartij.tick

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import org.xmlpull.v1.XmlPullParser

/**
 * What the widget and Quick add must keep exactly as the old app had it across the switch-over
 * ([LegacyInvariants]): the class names the launcher and the system remember, the numbers of their PendingIntents,
 * and the names under which the phone keeps each widget's settings. A test that fails here means an installed app
 * would lose its widgets, their settings or a pinned shortcut.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyWidgetInvariantsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(LegacyInvariants.PREFS, Context.MODE_PRIVATE)
    private val widget = 7
    private val drawThread = WidgetDraw.thread

    @Before fun setUp() {
        LegacyTasks.override = LegacyRig().tasks
        WidgetDraw.thread = InlineWorker
    }

    @After fun tearDown() {
        LegacyTasks.override = null
        WidgetDraw.thread = drawThread
    }

    @Test fun `the classes keep their names`() {
        assertEquals("nl.detussenpartij.tick.TaskWidgetProvider", TaskWidgetProvider::class.java.name)
        assertEquals("nl.detussenpartij.tick.TaskListService", TaskListService::class.java.name)
        assertEquals("nl.detussenpartij.tick.SettingsActivity", SettingsActivity::class.java.name)
        assertEquals("nl.detussenpartij.tick.WidgetClickActivity", WidgetClickActivity::class.java.name)
        assertEquals("nl.detussenpartij.tick.QuickAddActivity", QuickAddActivity::class.java.name)
    }

    @Test fun `the manifest offers them as the old app did`() {
        val pm = app.packageManager
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_RECEIVERS or PackageManager.GET_SERVICES
        val info = pm.getPackageInfo(app.packageName, flags)

        val provider = info.receivers!!.single { it.name == TaskWidgetProvider::class.java.name }
        // The updates come from the system, the buttons and the alarm from Tick itself: both reach a component that is
        // not exported. Exported, any app could ask for a refresh as often as it liked.
        assertFalse("only the system and Tick send it anything", provider.exported)
        val list = info.services!!.single { it.name == TaskListService::class.java.name }
        assertFalse(list.exported)
        assertEquals("android.permission.BIND_REMOTEVIEWS", list.permission)

        val activities = info.activities!!.associateBy { it.name }
        assertTrue("the launcher opens a widget's settings", activities.getValue(SettingsActivity::class.java.name).exported)
        assertFalse(activities.getValue(WidgetClickActivity::class.java.name).exported)
        assertTrue("other apps share to it", activities.getValue(QuickAddActivity::class.java.name).exported)

        fun handlers(intent: Intent) = pm.queryIntentActivities(intent.setPackage(app.packageName), 0).map { it.activityInfo.name }
        assertEquals(listOf(QuickAddActivity::class.java.name), handlers(Intent(Intent.ACTION_SEND).setType("text/plain")))
        assertEquals(listOf(SettingsActivity::class.java.name), handlers(Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)))
        assertEquals("images are not for Tick", emptyList<String>(), handlers(Intent(Intent.ACTION_SEND).setType("image/png")))
        // The tick:// addresses only keep PendingIntents apart; the old app owns the links until the switch-over.
        assertEquals(emptyList<String>(), handlers(Intent(Intent.ACTION_VIEW, Uri.parse("tick://taak/a"))))
        assertEquals(emptyList<String>(), handlers(Intent(Intent.ACTION_VIEW, Uri.parse("tick://lijst/Home"))))
    }

    @Test fun `the widget's description names its settings screen in full and its first layout`() {
        val xml = app.resources.getXml(R.xml.widget_info)
        while (xml.eventType != XmlPullParser.START_TAG) xml.next()
        val android = "http://schemas.android.com/apk/res/android"
        assertEquals("appwidget-provider", xml.name)
        assertEquals("nl.detussenpartij.tick.SettingsActivity", xml.getAttributeValue(android, "configure"))
        assertEquals(R.layout.widget_tasks, xml.getAttributeResourceValue(android, "initialLayout", 0))
        assertEquals("the launcher asks for a refresh never: the app does it itself", 0, xml.getAttributeIntValue(android, "updatePeriodMillis", -1))
    }

    private fun place() {
        ReflectionHelpers.callInstanceMethod<Any>(
            AppWidgetManager.getInstance(app), "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, widget), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
    }

    @Test fun `the PendingIntents keep their request codes and actions`() {
        assertEquals(listOf(3, 4, 1000, 2000), listOf(LegacyInvariants.WIDGET_REFRESH, LegacyInvariants.WIDGET_MANUAL, LegacyInvariants.WIDGET_ADD, LegacyInvariants.WIDGET_HEADER))
        assertEquals(BuildConfig.APPLICATION_ID + ".REFRESH", TaskWidgetProvider.ACTION_REFRESH)
        val refresh = Intent(app, TaskWidgetProvider::class.java).setAction(TaskWidgetProvider.ACTION_REFRESH)
        fun broadcast(code: Int) = PendingIntent.getBroadcast(app, code, refresh, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        fun activity(code: Int, intent: Intent, flags: Int = PendingIntent.FLAG_IMMUTABLE) = PendingIntent.getActivity(app, code, intent, PendingIntent.FLAG_NO_CREATE or flags)
        assertNull(broadcast(3))

        Prefs.setWidgetView(app, widget, "Home")
        place()
        TaskWidgetProvider.repair(app)
        assertNotNull("the alarm", broadcast(3))
        assertNotNull("the refresh button", broadcast(4))
        assertTrue("the button says it was a tap", shadowOf(broadcast(4)).savedIntent.getBooleanExtra("manual", false))
        assertNotNull("the plus of this widget", activity(1000 + widget, Intent(app, QuickAddActivity::class.java)))
        assertNotNull("the title of this widget", activity(2000 + widget, Launch.list(app, "Home")))
        assertNotNull("every tap in the list", activity(0, Intent(app, WidgetClickActivity::class.java), PendingIntent.FLAG_MUTABLE))
        assertNull("another widget has its own", activity(1000 + widget + 1, Intent(app, QuickAddActivity::class.java)))
    }

    @Test fun `a tap in the list carries the names the click screen and the receiver read`() {
        assertEquals(
            listOf("action", "open", "undo", "none", "retry", "pair", "add", "more"),
            listOf(
                WidgetClickActivity.EXTRA_ACTION, WidgetClickActivity.ACTION_OPEN, WidgetClickActivity.ACTION_UNDO, WidgetClickActivity.ACTION_NONE,
                WidgetClickActivity.ACTION_RETRY, WidgetClickActivity.ACTION_PAIR, WidgetClickActivity.ACTION_ADD, WidgetClickActivity.ACTION_MORE,
            ),
        )
        assertEquals("view", QuickAddActivity.EXTRA_VIEW)
        assertEquals("@today", WidgetFilter.TODAY)
        assertEquals("Inbox", WidgetFilter.INBOX)
    }

    @Test fun `the moment for Undo is six seconds, with ten more for a slow launcher`() {
        assertEquals(6_000L, UndoPlan.UNDO_WINDOW_MS)
        assertEquals(10_000L, UndoPlan.UNDO_GRACE_MS)
    }

    @Test fun `the phone keeps each widget's settings under the same names, and they outlive the account`() {
        Prefs.setWidgetView(app, widget, "Home")
        assertTrue(Prefs.followWidgetList(app, widget, "Home", "Home", "aaaaaaaaaaaa"))
        Prefs.setWidgetLook(app, widget, 17, 4, WidgetLook.ROOMY)
        Prefs.setQuickKeepOpen(app, true)
        assertTrue(Prefs.setVoiceKept(app, LegacyRig().sessions.current()!!, """{"file":"voice1.m4a","fallback":"Inbox"}"""))
        Prefs.setPending(app, JSONObject().put("a", 5L), "[]", 5L)
        Prefs.setQuickDraft(app, """{"title":"Buy bread"}""")
        // Of an older version, which kept the appointments here; the data layer has them now.
        prefs.edit().putString("agenda", """{"events":[]}""").commit()
        Prefs.setLastSync(app, 5)
        shadowOf(Looper.getMainLooper()).idle()

        val kept = LegacyInvariants.WIDGET_KEPT.map { it.format(widget) }.toSet()
        assertEquals(setOf("widget_7_view", "widget_7_list", "widget_7_font", "widget_7_spacing", "widget_7_mode", "quickKeepOpen"), kept)
        assertEquals(kept + LegacyInvariants.WIDGET_WIPED, prefs.all.keys)
        assertEquals("Home", prefs.getString("widget_7_view", null))
        assertEquals(listOf(17, 4, WidgetLook.ROOMY), listOf(prefs.getInt("widget_7_font", 0), prefs.getInt("widget_7_spacing", 0), prefs.getInt("widget_7_mode", 0)))
        assertEquals("""{"a":5}""", prefs.getString("pending", null))

        Prefs.wipeAccountData(app, false)
        assertEquals("what belongs to the phone stays", kept, prefs.all.keys)
        assertEquals("Home", Prefs.widgetView(app, widget))
        assertTrue(Prefs.quickKeepOpen(app))
        assertEquals(0, Prefs.pending(app).length())

        Prefs.forgetWidget(app, widget)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("a widget that is removed takes its settings along", setOf("quickKeepOpen"), prefs.all.keys)
    }

    @Test fun `the one text size of before version 1_15_9 goes to every widget, once`() {
        place()
        prefs.edit().putInt("fontSp", 19).putInt("spacingDp", 6).commit()
        assertEquals(19, Prefs.widgetFont(app, widget))
        assertEquals(6, Prefs.widgetSpacing(app, widget))
        assertEquals(setOf("widget_7_font", "widget_7_spacing"), prefs.all.keys)
    }

    @Test fun `the old note of what was just ticked is cleaned up, not written`() {
        prefs.edit().putString("pendingRemind", """{"a":"2026-11-12T08:00:00Z"}""").commit()
        Prefs.setPending(app, JSONObject().put("a", 5L), "[]", 5L)
        assertFalse(prefs.contains("pendingRemind"))
    }

    @Test fun `the features have the ids their switches are kept under`() {
        assertEquals(listOf("widget", "quickadd", "agendapick"), listOf(Features.WIDGET, Features.QUICKADD, Features.AGENDAPICK))
        assertEquals("calendarFeeds", Features.CALENDARS)
        assertTrue(Features.on(app, Features.WIDGET) && Features.on(app, Features.QUICKADD) && Features.on(app, Features.AGENDAPICK))
        assertEquals(listOf("quick_add", "phone_settings"), LegacyInvariants.SHORTCUTS.toList())
        assertEquals(listOf(LegacyWidget.SHORTCUT_ADD, LegacyWidget.SHORTCUT_SETTINGS), LegacyInvariants.SHORTCUTS.toList())
    }
}
