package nl.detussenpartij.tick.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.compositionContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.LegacyWidget
import nl.detussenpartij.tick.QuickAddActivity
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.notify.PrefsReminderLedger
import nl.detussenpartij.tick.core.notify.Reminders
import nl.detussenpartij.tick.core.perf.StartTimer
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.feature.celebrate.Party
import nl.detussenpartij.tick.feature.reminders.RemindersFeature
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Duration

/**
 * The real activity with the real [TickApp] when Android brings the app back: the process is new, and the screen that
 * was open is open again. Whatever screen that is, the background work of the features starts, and what the user
 * switched off is stopped.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TickApp::class)
class NextActivityTest {
    private val app: TickApp get() = RuntimeEnvironment.getApplication() as TickApp

    // Tests of the phone's parts leave these empty; here they ask the app, as on a phone.
    private val applications = Triple(LegacyWidget.application, LegacyLocation.application, LegacyPhone.application)

    @Before fun setUp() {
        LegacyWidget.application = { TickCore.peek()?.context }
        LegacyLocation.application = { TickCore.peek()?.context }
        LegacyPhone.application = { TickCore.peek()?.context }
        // Somebody is logged in, on an address where nothing answers.
        app.getSharedPreferences(PrefsAccountStore.FILE, Context.MODE_PRIVATE).edit()
            .putString(PrefsAccountStore.BASE, "http://127.0.0.1:9").putString(PrefsAccountStore.TOKEN, "tick_test").putString(PrefsAccountStore.USER_ID, "sam").commit()
        newProcess()
    }

    private var frames: BroadcastFrameClock? = null
    private val scopes = ArrayList<CoroutineScope>()
    private val open = ArrayList<ActivityController<NextActivity>>()
    private val listeners = Party.tries.subscriptionCount.value

    @After fun tearDown() {
        // What the screens listen to lives on in the process: a listener that is left behind and never reads again
        // would hold up the next test.
        open.forEach { it.pause().stop().destroy() }
        shadowOf(Looper.getMainLooper()).idle()
        scopes.forEach { it.cancel() }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("no screen listens any more", listeners, Party.tries.subscriptionCount.value)
        LegacyWidget.application = applications.first
        LegacyLocation.application = applications.second
        LegacyPhone.application = applications.third
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
        OpenRequests.request.value?.let { OpenRequests.done(it) }
    }

    /** What the app keeps in memory is gone; what it stored is not. */
    private fun newProcess() {
        BigState.forget()
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
        for (mark in listOf("processStart", "firstFrame", "fullyDrawn")) ReflectionHelpers.setStaticField(StartTimer::class.java, mark, 0L)
        app.getSystemService(ShortcutManager::class.java).removeAllDynamicShortcuts()
        app.onCreate()
        until("logged in") { app.data.repository.account.value is AccountState.LoggedIn }
    }

    /**
     * A window that draws with a recomposer of this test: the one Compose makes itself holds on to the frames of the
     * first test in a run, and after that no screen of its own is ever drawn again (see [appStage]).
     */
    private fun activity(intent: Intent? = null, state: Bundle? = null): ActivityController<NextActivity> {
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Handler(Looper.getMainLooper()).asCoroutineDispatcher() + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        frames = clock
        scopes += scope
        val controller = Robolectric.buildActivity(NextActivity::class.java, intent)
        controller.get().window.decorView.compositionContext = recomposer
        return if (state == null) controller.setup() else controller.setup(state)
    }

    private fun until(what: String, done: () -> Boolean) {
        for (i in 1..400) {
            if (done()) return
            Thread.sleep(25)
            Snapshot.sendApplyNotifications()
            frames?.sendFrame(i * 16_000_000L)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
        }
        throw AssertionError("not in time: $what")
    }

    private fun shortcuts() = app.getSystemService(ShortcutManager::class.java).dynamicShortcuts.map { it.id }.toSet()

    /** The app was open on [screen] when Android stopped it. */
    private fun leftOn(screen: String): Bundle {
        val state = Bundle()
        val controller = activity(Intent().putExtra(Notices.EXTRA_SCREEN, screen))
        until("$screen is asked for") { OpenRequests.request.value == null }
        controller.saveInstanceState(state).pause().stop().destroy()
        return state
    }

    private fun comeBackOn(screen: String, whileAway: () -> Unit = {}) {
        val state = leftOn(screen)
        newProcess()
        whileAway()
        assertEquals("nothing ran yet", emptySet<String>(), shortcuts())
        open += activity(state = state)
        until("the work of the features started on $screen") { shortcuts().isNotEmpty() }
        assertNull("$screen does not say it is drawn; the time in About stays that of a task list", StartTimer.toFullyDrawnMs)
    }

    @Test fun `back on Settings the background work starts`() {
        comeBackOn(Dest.SETTINGS)
        assertEquals(setOf("quick_add", "phone_settings"), shortcuts())
    }

    @Test fun `back on the Calendar the background work starts`() = comeBackOn("calendar")

    // ---------- what the screens leave behind ----------

    private fun size(state: Bundle): Int = Parcel.obtain().run {
        try {
            writeBundle(state)
            dataSize()
        } finally {
            recycle()
        }
    }

    /** The app is stopped with [chars] characters of something on its screens; what Android is given to keep. */
    private fun leaveWith(chars: Int): Bundle {
        val state = Bundle()
        val controller = activity()
        val text = "x".repeat(chars)
        controller.get().savedStateRegistry.registerSavedStateProvider("test") { Bundle().apply { putString("text", text) } }
        controller.saveInstanceState(state).pause().stop().destroy()
        return state
    }

    /** What a screen of the app that comes back with [state] finds again. */
    private fun found(state: Bundle): String? {
        val controller = activity(state = state)
        open += controller
        return controller.get().savedStateRegistry.consumeRestoredStateForKey("test")?.getString("text")
    }

    @Test fun `however much the screens keep, Android is handed little, and it all comes back`() {
        val state = leaveWith(2_000_000)
        assertTrue("Android stops an app that hands it too much: ${size(state)} bytes", size(state) < 300_000)
        assertEquals("the screen was turned", 2_000_000, found(state)?.length)
        val again = leaveWith(2_000_000)
        newProcess()
        assertEquals("Android stopped the app meanwhile", 2_000_000, found(again)?.length)
    }

    @Test fun `what the screens keep goes with the account, and stays when the same person may log in again`() {
        val state = leaveWith(1_000_000)
        SyncHooks.runAccountWiped(app, mayReturn = true)
        assertEquals("the server ended the login", 1_000_000, found(state)?.length)
        val again = leaveWith(1_000_000)
        SyncHooks.runAccountWiped(app)
        assertNull("logged out, or somebody else logged in", found(again))
    }

    @Test fun `what was switched off before the work started is stopped, and a phone where that went wrong is repaired`() {
        assertEquals(Reminders.FEATURE, RemindersFeature.id)
        val ledger = app.getSharedPreferences("tick_reminders", Context.MODE_PRIVATE)
        comeBackOn(Dest.SETTINGS) {
            // As such a phone was left: the switches say off, the reminders and the share target still on.
            ledger.edit().putBoolean("enabled", true).commit()
            val user = PrefsUserSwitches(app)
            user.set(Reminders.FEATURE, false)
            user.set("quickadd", false)
        }
        assertEquals(setOf("phone_settings"), shortcuts())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, app.packageManager.getComponentEnabledSetting(ComponentName(app, QuickAddActivity::class.java)))
        assertTrue("no reminder comes any more", !PrefsReminderLedger(app).enabled)
    }
}
