package nl.detussenpartij.tick

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncRound
import nl.detussenpartij.tick.core.sync.SyncState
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * When the widgets are drawn again ([LegacyWidget]): after a change of the data on the phone (a moment later, once),
 * after a round of the sync, after a restart, and what the switches of the features `widget` and `quickadd` do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyWidgetTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val draw = LegacyWidget.redraw
    private val source = LegacyWidget.source
    private val worker = LegacyWidget.worker
    private val application = LegacyWidget.application
    private val drawThread = WidgetDraw.thread
    private val draws = AtomicInteger()

    private val tasks = MutableStateFlow<List<Task>>(emptyList())
    private val state = MutableStateFlow(SyncState())
    private val account = MutableStateFlow<AccountState>(AccountState.LoggedIn("https://tick.test", "u1"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var asked = 0

    @Before fun setUp() {
        LegacyWidget.redraw = { draws.incrementAndGet() }
        LegacyWidget.source = {
            asked++
            LegacyWidget.Source(tasks, state, account, scope)
        }
        LegacyWidget.debounceMs = 60
        LegacyWidget.worker = InlineWorker
        WidgetDraw.thread = InlineWorker
        LegacyWidget.application = { app }
    }

    @After fun tearDown() {
        LegacyWidget.unwatch()
        scope.cancel()
        LegacyWidget.redraw = draw
        LegacyWidget.source = source
        LegacyWidget.worker = worker
        WidgetDraw.thread = drawThread
        LegacyWidget.debounceMs = LegacyWidget.DEBOUNCE_MS
        LegacyWidget.application = application
        LegacyTasks.override = null
    }

    private fun place(id: Int = 7) {
        ReflectionHelpers.callInstanceMethod<Any>(
            AppWidgetManager.getInstance(app), "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, id), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
    }

    private fun switch(feature: String, on: Boolean) {
        app.getSharedPreferences("tick_features_user", Context.MODE_PRIVATE).edit().apply { if (on) remove(feature) else putBoolean(feature, false) }.commit()
    }

    private fun task(id: String, title: String = "Task $id"): Task =
        Task.fromJson(serverTask(id, more = arrayOf("title" to kotlinx.serialization.json.JsonPrimitive(title))))!!

    /** Waits until [draws] is [n] (at most two seconds), then a moment longer to see that no more come. */
    private fun assertDraws(n: Int, why: String = "") {
        val until = System.currentTimeMillis() + 2_000
        while (draws.get() < n && System.currentTimeMillis() < until) Thread.sleep(10)
        Thread.sleep(200)
        assertEquals(why, n, draws.get())
    }

    // ---------- the data on the phone changed ----------

    @Test fun `a change of the tasks draws the widgets again, a moment later`() {
        place()
        LegacyWidget.watch(app)
        assertDraws(1, "once when the watching begins, with what the phone has then")
        tasks.value = listOf(task("a"))
        assertDraws(2)
        tasks.value = listOf(task("a", "Buy bread"))
        assertDraws(3, "a changed title")
        tasks.value = listOf(task("a", "Buy bread"))
        assertDraws(3, "the same list again is no change")
    }

    @Test fun `changes that follow each other quickly are one drawing`() {
        place()
        LegacyWidget.watch(app)
        assertDraws(1)
        LegacyWidget.debounceMs = 500 // well over what the pauses below take on a busy machine
        tasks.value = listOf(task("a"))
        Thread.sleep(15)
        tasks.value = listOf(task("a"), task("b"))
        Thread.sleep(15)
        state.value = SyncState(offline = true)
        assertDraws(2)
    }

    @Test fun `what the status line shows draws again, a running round and its time do not`() {
        place()
        LegacyWidget.watch(app)
        assertDraws(1)
        state.value = SyncState(syncing = true)
        state.value = SyncState(lastSync = 5)
        assertDraws(1, "the round's own hook draws when it ends")
        state.value = SyncState(lastSync = 5, offline = true)
        assertDraws(2, "no connection")
        state.value = SyncState(lastSync = 5, waiting = 2, waitingSince = 3)
        assertDraws(3, "changes that wait")
        state.value = SyncState(lastSync = 5, errorKey = "err.busy")
        assertDraws(4, "the server failed")
        account.value = AccountState.LoggedOut("https://tick.test")
        assertDraws(5, "logged out")
    }

    @Test fun `watching twice is watching once, and it stops when asked`() {
        place()
        LegacyWidget.watch(app)
        LegacyWidget.watch(app)
        assertEquals(1, asked)
        assertDraws(1, "one follower, so one drawing")
        tasks.value = listOf(task("a"))
        assertDraws(2)
        LegacyWidget.unwatch()
        tasks.value = emptyList()
        assertDraws(2)
    }

    @Test fun `a change that falls just as the watching begins is not missed`() {
        place()
        val drawnWith = java.util.concurrent.CopyOnWriteArrayList<List<String>>()
        LegacyWidget.redraw = { drawnWith += tasks.value.map { it.id } }
        LegacyWidget.watch(app)
        // No waiting in between: the following has not started yet, or it just has. Either way the task is drawn.
        tasks.value = listOf(task("a"))
        val until = System.currentTimeMillis() + 2_000
        while (drawnWith.isEmpty() && System.currentTimeMillis() < until) Thread.sleep(10)
        Thread.sleep(200)
        assertEquals("drawn with the task that was just added", listOf("a"), drawnWith.lastOrNull())
    }

    @Test fun `without a widget on the home screen nothing is watched`() {
        LegacyWidget.watch(app)
        assertEquals("the data layer is not even asked", 0, asked)
        tasks.value = listOf(task("a"))
        assertDraws(0)
    }

    @Test fun `switched off nothing is watched, and a widget that was watching draws no more`() {
        place()
        switch(Features.WIDGET, false)
        LegacyWidget.watch(app)
        assertEquals(0, asked)

        switch(Features.WIDGET, true)
        LegacyWidget.watch(app)
        switch(Features.WIDGET, false)
        tasks.value = listOf(task("a"))
        assertDraws(0)
    }

    // ---------- a round of the sync ended ----------

    private fun hooked(): LegacyRig = LegacyRig().also { rig ->
        LegacyTasks.override = rig.tasks
        LegacyWidget.install()
        rig.engine.onRound = { round -> SyncHooks.runAfterSync(app, round) }
    }

    @Test fun `after a round of the sync the widgets are drawn, whatever its outcome`() {
        val rig = hooked()
        rig.server.put(serverTask("a"))
        val before = System.currentTimeMillis()
        runBlocking { rig.repo.refresh() }
        assertEquals(1, draws.get())
        assertTrue("for the refresh button: when", Prefs.lastSync(app) >= before)

        Prefs.setLastSync(app, 5)
        rig.server.offline = true
        runBlocking { rig.repo.refresh() }
        assertEquals("a failed round changes the line on top", 2, draws.get())
        assertEquals("but not when the list was last fetched", 5L, Prefs.lastSync(app))
    }

    @Test fun `the hooks are added once, and switched off they draw nothing`() {
        val before = SyncHooks.afterSync.size to SyncHooks.accountWiped.size
        LegacyWidget.install()
        val once = SyncHooks.afterSync.size to SyncHooks.accountWiped.size
        LegacyWidget.install()
        assertEquals(once, SyncHooks.afterSync.size to SyncHooks.accountWiped.size)
        assertTrue(once.first >= before.first)

        switch(Features.WIDGET, false)
        runBlocking { SyncHooks.runAfterSync(app, SyncRound(SyncResult.Ok, Parts.TASKS, 0)) }
        assertEquals(0, draws.get())
        assertEquals(0L, Prefs.lastSync(app))
    }

    @Test fun `when the account is forgotten the widgets are drawn (they ask to log in)`() {
        LegacyWidget.install()
        SyncHooks.runAccountWiped(app)
        assertEquals(1, draws.get())
    }

    // ---------- the feature widget: on, off, after a restart ----------

    private fun alarms() = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms

    private fun frame(id: Int = 7): View = shadowOf(AppWidgetManager.getInstance(app)).getViewFor(id)

    @Test fun `switched on, a widget gets its alarm and is drawn`() {
        LegacyTasks.override = LegacyRig().tasks
        LegacyWidget.redraw = draw
        place()
        LegacyWidget.start()
        val alarm = alarms().single()
        assertEquals(5 * 60_000L, alarm.getIntervalMs())
        assertEquals(AlarmManager.ELAPSED_REALTIME, alarm.getType())
        @Suppress("DEPRECATION") // the shadow has no other way to its PendingIntent
        val operation = shadowOf(alarm.operation)
        assertEquals(TaskWidgetProvider.ACTION_REFRESH, operation.savedIntent.action)
        assertEquals(TaskWidgetProvider::class.java.name, operation.savedIntent.component!!.className)
        assertEquals(LegacyInvariants.WIDGET_REFRESH, operation.requestCode)
        assertEquals(View.VISIBLE, frame().findViewById<View>(R.id.btn_refresh).visibility)
        assertEquals("and it follows the data layer from now on", 1, asked)
    }

    @Test fun `without a widget on the home screen there is no alarm`() {
        LegacyWidget.start()
        assertEquals(0, alarms().size)
    }

    @Test fun `switched off, the alarm goes and the widget says so`() {
        LegacyTasks.override = LegacyRig().tasks
        LegacyWidget.redraw = draw
        place()
        LegacyWidget.start()
        assertEquals(1, alarms().size)

        switch(Features.WIDGET, false) // what the switch in Settings does, before the feature is stopped
        LegacyWidget.stop()
        assertEquals(0, alarms().size)
        assertEquals(View.GONE, frame().findViewById<View>(R.id.btn_refresh).visibility)
        assertEquals(View.GONE, frame().findViewById<View>(R.id.btn_add).visibility)
    }

    @Test fun `after a restart of the phone the widgets are built again and their alarm is back`() {
        LegacyTasks.override = LegacyRig().tasks
        LegacyWidget.redraw = draw
        place()
        assertEquals(0, alarms().size)
        BootReceiver.restart(app, false)
        assertEquals(1, alarms().size)
        assertEquals(View.VISIBLE, frame().findViewById<View>(R.id.btn_add).visibility)

        switch(Features.WIDGET, false)
        BootReceiver.restart(app, false)
        assertEquals("switched off: no alarm", 0, alarms().size)
    }

    // ---------- the feature quickadd: shortcuts and the share target ----------

    private fun shortcuts() = app.getSystemService(ShortcutManager::class.java).dynamicShortcuts

    private fun quickAddState() = app.packageManager.getComponentEnabledSetting(ComponentName(app, QuickAddActivity::class.java))

    @Test fun `Quick add on gives the app icon its two shortcuts, with the ids the old app used`() {
        LegacyWidget.startQuickAdd()
        val made = shortcuts().associateBy { it.id }
        assertEquals(LegacyInvariants.SHORTCUTS.toSet(), made.keys)
        val add = made.getValue("quick_add")
        assertEquals(app.getString(R.string.ui_new_task), add.shortLabel.toString())
        assertEquals(QuickAddActivity::class.java.name, add.intent!!.component!!.className)
        assertEquals(Intent.ACTION_VIEW, add.intent!!.action)
        val settings = made.getValue("phone_settings")
        assertEquals(app.getString(R.string.nat_phone_perms_title), settings.shortLabel.toString())
        assertEquals("the app itself, by name", app.packageName, settings.intent!!.component?.packageName ?: settings.intent!!.`package`)
        assertEquals("\"Tick on this phone\" (feature/phone)", "phone", settings.intent!!.getStringExtra(Notices.EXTRA_SCREEN))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, quickAddState())
    }

    @Test fun `Quick add off takes its shortcut away and Tick out of the share sheet, and on brings both back`() {
        LegacyWidget.startQuickAdd()
        LegacyWidget.stopQuickAdd()
        assertEquals(listOf("phone_settings"), shortcuts().map { it.id })
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, quickAddState())
        assertEquals("the plus of a widget now opens the app: its tap target is set when it is drawn", 2, draws.get())

        LegacyWidget.startQuickAdd()
        assertEquals(LegacyInvariants.SHORTCUTS.toSet(), shortcuts().map { it.id }.toSet())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, quickAddState())
    }

    @Test fun `the plus of a widget opens Quick add, or the app on that list when Quick add is off`() {
        LegacyTasks.override = LegacyRig().tasks
        LegacyWidget.redraw = draw
        Prefs.setWidgetView(app, 7, "Home")
        place()
        TaskWidgetProvider.updateAll(app)
        fun plus(): Intent {
            frame().findViewById<View>(R.id.btn_add).performClick()
            return shadowOf(app).nextStartedActivity
        }
        val popup = plus()
        assertEquals(QuickAddActivity::class.java.name, popup.component!!.className)
        assertEquals("Home", popup.getStringExtra(QuickAddActivity.EXTRA_VIEW))

        switch(Features.QUICKADD, false)
        TaskWidgetProvider.updateAll(app)
        val opened = plus()
        assertFalse(opened.component?.className == QuickAddActivity::class.java.name)
        assertEquals("Home", opened.getStringExtra(Notices.EXTRA_LIST))
    }

    @Test fun `the title of a widget opens the app on what the widget shows`() {
        LegacyTasks.override = LegacyRig().tasks
        LegacyWidget.redraw = draw
        fun title(view: String): Intent {
            Prefs.setWidgetView(app, 7, view)
            TaskWidgetProvider.updateAll(app)
            frame().findViewById<View>(R.id.header_title).performClick()
            return shadowOf(app).nextStartedActivity
        }
        place()
        assertEquals("Home", title("Home").getStringExtra(Notices.EXTRA_LIST))
        assertEquals("@today", title(WidgetFilter.TODAY).getStringExtra(Notices.EXTRA_LIST))
        val all = title("")
        assertFalse("the widget with everything opens the app where it was", all.hasExtra(Notices.EXTRA_LIST))
        assertEquals(app.packageName, all.component?.packageName ?: all.`package`)
    }
}
