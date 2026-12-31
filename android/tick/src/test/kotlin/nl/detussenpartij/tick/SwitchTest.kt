package nl.detussenpartij.tick

import android.app.ActivityManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import android.util.Base64
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.notify.Ringing
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.ui.LinkActivity
import nl.detussenpartij.tick.ui.NextActivity
import nl.detussenpartij.tick.ui.OpenRequests
import nl.detussenpartij.tick.ui.TickLinks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAppTask
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/**
 * The switch of the switch-over (docs/switch-over.md): off by default, and only on when somebody says so on the command
 * line. Run it with `-PtickSwitch=on` too: that build is the one that comes in the place of the current app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SwitchTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val build = File("build.gradle").readText()
    private val current = File("../app/build.gradle").readText()

    private fun code(text: String) = Regex("""(?m)^\s*versionCode (\d+)""").findAll(text).map { it.groupValues[1].toInt() }.toList()

    @Test fun `what is built is what was asked, and nothing asked is Tick Next`() {
        val asked = System.getProperty("tick.switch")
        assertNotNull("the build says what was asked", asked)
        assertEquals(asked == "on", BuildConfig.SWITCHED)
        assertEquals("its own app, next to the current one", !BuildConfig.SWITCHED, BuildConfig.APPLICATION_ID.endsWith(".next"))
        assertEquals(if (BuildConfig.SWITCHED) "tick" else "tick-next", BuildConfig.LINK_SCHEME)
        assertEquals(if (BuildConfig.SWITCHED) "Tick" else "Tick Next", app.getString(R.string.app_name))
    }

    @Test fun `the switch is read from the command line only, and off without it`() {
        val reads = build.lines().filter { "'tickSwitch'" in it }
        assertEquals("one place reads it, and no properties file can turn it on", listOf("def tickSwitch = (gradle.startParameter.projectProperties['tickSwitch'] ?: 'off').toString().trim()"), reads.map { it.trim() })
        assertFalse("not in a file that every build reads", "tickSwitch" in File("../gradle.properties").readText())
    }

    @Test fun `Android sees an update - the number is higher than that of the current app`() {
        val mine = code(build).single()
        assertTrue("$mine", mine > code(current).single())
        assertEquals(mine, BuildConfig.VERSION_CODE)
        if (BuildConfig.SWITCHED) assertTrue(BuildConfig.VERSION_NAME, Regex("""\d+(\.\d+)+(-.*)?""").matches(BuildConfig.VERSION_NAME) && "-m" !in BuildConfig.VERSION_NAME)
    }

    // ---------- the window the current app left open ----------

    private fun window(base: ComponentName, top: ComponentName = base): ActivityManager.AppTask {
        val info = ActivityManager.RecentTaskInfo().apply {
            baseActivity = base
            topActivity = top
        }
        return ShadowAppTask.newInstance().also { shadowOf(it).setTaskInfo(info) }
    }

    @Test fun `the browser's window of the current app closes when nobody looks at it, and only that one`() {
        val browser = ComponentName("com.android.chrome", "org.chromium.CustomTab")
        val ours = ComponentName(app, NextActivity::class.java)
        val old = window(browser)
        val mine = window(ours)
        val picking = window(ours, top = ComponentName("com.android.gallery", "Picker"))
        shadowOf(app.getSystemService(ActivityManager::class.java)).setAppTasks(listOf(old, mine, picking))
        fun closed() = listOf(old, mine, picking).map { shadowOf(it).isFinishedAndRemoved }

        OldWindow.close(app) { true }
        assertEquals("somebody may be typing in it", listOf(false, false, false), closed())
        OldWindow.close(app) { false }
        assertEquals("not this app's own windows, also not while something is picked for it", listOf(true, false, false), closed())
    }

    // ---------- the names the phone knows ----------

    private fun opens(intent: Intent) = app.packageManager.resolveActivity(intent.setPackage(app.packageName), 0)?.activityInfo

    @Test fun `the icon, pinned shortcuts and links of the current app lead to this one`() {
        assumeTrue(BuildConfig.SWITCHED)
        val launcher = app.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName), 0)
        assertEquals("one icon, by the name the home screen knows", listOf("nl.detussenpartij.tick.TickLauncherActivity"), launcher.map { it.activityInfo.name })
        assertEquals(NextActivity::class.java.name, launcher.single().activityInfo.targetActivity)
        assertEquals(LinkActivity::class.java.name, app.packageManager.getActivityInfo(ComponentName(app, "nl.detussenpartij.tick.MainActivity"), 0).targetActivity)
        fun view(uri: String) = opens(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addCategory(Intent.CATEGORY_BROWSABLE))?.name
        assertEquals(PairActivity::class.java.name, view("tick://pair?code=abc"))
        assertEquals(LinkActivity::class.java.name, view("tick://settings"))
        // How a browser looks for the app that shows the notifications of a web app (`TrustedWebActivityServiceConnectionPool`
        // of androidx.browser): first who can open its address, then the service in that app. Without the first one the
        // browser shows them itself, next to the reminders of this app.
        val site = if (BuildConfig.ANY_HOST) "https://tick.example.com" else BuildConfig.TICK_BASE
        val open = app.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse(site)).setPackage(app.packageName), PackageManager.MATCH_DEFAULT_ONLY)
        assertEquals(listOf("nl.detussenpartij.tick.TickLauncherActivity"), open.map { it.activityInfo.name })
        val service = app.packageManager.queryIntentServices(Intent("android.support.customtabs.trusted.TRUSTED_WEB_ACTIVITY_SERVICE").addCategory(Intent.CATEGORY_DEFAULT).setPackage(app.packageName), 0)
        assertEquals(listOf(TickDelegationService::class.java.name), service.map { it.serviceInfo.name })
    }

    @Test fun `the pinned shortcut to the phone settings opens them`() {
        assumeTrue(BuildConfig.SWITCHED)
        val intent = Intent().setClassName(app, "nl.detussenpartij.tick.MainActivity")
        Robolectric.buildActivity(LinkActivity::class.java, intent).create()
        assertEquals(TickLinks.PHONE, shadowOf(app).nextStartedActivity?.getStringExtra(Notices.EXTRA_SCREEN))
    }

    @Test fun `a widget or notification of the current app opens its task or list`() {
        fun read(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url)).also(OpenRequests::fromOldApp)
        val task = read("https://tick.example.com/?app=android&task=a%2Fb&pair=1")
        assertEquals("a/b", task.getStringExtra(Notices.EXTRA_TASK))
        assertNull(task.data)
        assertEquals("Groceries & more", read("https://tick.example.com/?app=android&list=Groceries+%26+more").getStringExtra(Notices.EXTRA_LIST))
        assertNull(read("https://tick.example.com/?app=android").extras?.keySet()?.firstOrNull())
        assertNull("a broken code", read("https://tick.example.com/?app=android&task=%zz").getStringExtra(Notices.EXTRA_TASK))
        assertNull("not such an address", read("https://tick.example.com/?task=a").getStringExtra(Notices.EXTRA_TASK))
        assertNull(read("tick://settings?app=android&task=a").getStringExtra(Notices.EXTRA_TASK))
    }

    @Test fun `forgetting the account takes what the current app kept of it too, but not a farewell`() {
        val prefs = app.getSharedPreferences(LegacyInvariants.PREFS, Context.MODE_PRIVATE)
        val e = prefs.edit()
        for (key in LegacyInvariants.OLD_WIPED) e.putString(key, "x")
        e.putString("farewell", "[]").putLong("nextSince", 5).commit()
        Prefs.wipeAccountData(app, true)
        assertEquals(setOf("farewell", "nextSince"), prefs.all.keys)
    }

    // ---------- the browser ----------

    private val nm get() = app.getSystemService(NotificationManager::class.java)

    private fun token(name: String, vararg prints: ByteArray): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeUTF(name)
            writeInt(prints.size)
            prints.forEach { writeInt(it.size); write(it) }
        }
        return Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun store(token: String) = app.getSharedPreferences(BrowserToken.FILE, Context.MODE_PRIVATE).edit().putString(BrowserToken.KEY, token).commit()

    /** The browser is this test itself: the calls come from its own uid. Its signature is said here, as Robolectric has none. */
    private val print = byteArrayOf(1, 2, 3)

    private fun call(code: Int, args: Bundle? = null, read: (Parcel) -> Any?): Any? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        data.writeInterfaceToken(TickDelegationService.DESCRIPTOR)
        data.writeTypedObject(args, 0)
        data.setDataPosition(0)
        assertTrue(TickDelegationService.Door(app) { name, p -> name == app.packageName && p.contentEquals(print) }.transact(code, data, reply, 0))
        reply.setDataPosition(0)
        reply.readException()
        return read(reply)
    }

    private val bundle: (Parcel) -> Any? = { it.readTypedObject(Bundle.CREATOR) }

    @Test fun `only the browser the current app used is answered`() {
        assertThrows(SecurityException::class.java) { call(TickDelegationService.SMALL_ICON_ID) { it.readInt() } }
        for (wrong in listOf("", "%%%", "AAAA", token(app.packageName), token("com.other", print), token(app.packageName, byteArrayOf(9)))) {
            store(wrong)
            assertThrows(wrong, SecurityException::class.java) { call(TickDelegationService.SMALL_ICON_ID) { it.readInt() } }
        }
        store(token(app.packageName, print))
        assertEquals(R.drawable.ic_notify, call(TickDelegationService.SMALL_ICON_ID) { it.readInt() })
    }

    @Test fun `the browser gets the icon as a picture too - without that answer it stops altogether`() {
        store(token(app.packageName, print))
        val picture = call(TickDelegationService.SMALL_ICON) { it.readTypedObject(Bundle.CREATOR)?.getParcelable("android.support.customtabs.trusted.SMALL_ICON_BITMAP", Bitmap::class.java) } as Bitmap?
        assertNotNull(picture)
        assertTrue("${picture?.width}", picture!!.width in 24..192 && picture.width == picture.height)
    }

    @Test fun `the browser hears whether notifications are allowed, or it would end its subscription`() {
        store(token(app.packageName, print))
        fun enabled() = (call(TickDelegationService.ENABLED, Bundle().apply { putString(TickDelegationService.CHANNEL_NAME, "General") }, bundle) as Bundle).getBoolean(TickDelegationService.SUCCESS)
        assertTrue(enabled())
        shadowOf(nm).setNotificationsEnabled(false)
        assertFalse(enabled())
        assertEquals("general_updates_channel_id", TickDelegationService.channelId("General Updates"))
    }

    private val before = TickCore.setup

    /** What place alerts do in the app when an account leaves the phone (`LegacyLocation`). */
    private val wipe: SyncHooks.Wiped.(Context) -> Unit = { Prefs.wipeAccountData(it, mayReturn) }

    init {
        SyncHooks.accountWiped += wipe
    }

    @After fun over() {
        SyncHooks.accountWiped -= wipe
        newProcess()
    }

    private fun newProcess() {
        TickCore.peek()?.scope?.cancel()
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
        TickCore.setup = before
    }

    private fun prefs() = app.getSharedPreferences(LegacyInvariants.PREFS, Context.MODE_PRIVATE)

    /** The app before this one had [user] of a Tick that cannot be reached, and this one starts for the first time. */
    private fun taken(user: String? = "u1"): TickCore {
        newProcess()
        TickCore.setup = TickCore.Setup(takesOver = true)
        app.deleteDatabase("tick.db")
        val e = prefs().edit().clear()
        if (user != null) e.putString("base", TICK).putString("token", "tick_test").putString("userId", user).putString("cache", "[]")
        e.commit()
        Ringing.cancelAll(app) // it remembers what a test before this one did
        store(token(app.packageName, print))
        return TickCore.get(app)
    }

    private fun handed(tag: String?) = Bundle().apply {
        putString(TickDelegationService.TAG, tag)
        putInt(TickDelegationService.ID, -1)
        putParcelable(TickDelegationService.NOTE, Notification.Builder(app, "x").setSmallIcon(R.drawable.ic_notify).setContentTitle("Alex shared Holiday").build())
        putString(TickDelegationService.CHANNEL_NAME, "General")
    }

    private fun handOver(tag: String?) =
        assertTrue("the browser hears that it went well", (call(TickDelegationService.NOTIFY, handed(tag), bundle) as Bundle).getBoolean(TickDelegationService.SUCCESS))

    private fun until(what: () -> Boolean): Boolean {
        val until = System.nanoTime() + 10_000_000_000
        while (!what() && System.nanoTime() < until) Thread.sleep(20)
        return what()
    }

    /** Everything that was handed over is decided about: the work of the core is done. */
    private fun decided(core: TickCore) = assertTrue(until { core.scope.coroutineContext.job.children.none { it.isActive } })

    @Test fun `nobody logged in - the browser's notifications are not shown`() {
        val core = taken(user = null)
        handOver("p#$TICK/#1share-5")
        decided(core)
        assertEquals(0, nm.activeNotifications.size)
    }

    @Test fun `logging out takes the browser's notifications away, and the next ones are not shown, also for who logs in then`() {
        val core = taken()
        handOver("p#$TICK/#1share-5")
        assertTrue(until { nm.shown().isNotEmpty() })
        decided(core)
        runBlocking { assertTrue(core.repository.logout(agreed = 0)) }
        assertEquals("what stood there is gone", 0, nm.activeNotifications.size)
        handOver("p#$TICK/#1share-6")
        decided(core)
        assertEquals(0, nm.activeNotifications.size)
        newProcess()
        TickCore.setup = TickCore.Setup(takesOver = true)
        prefs().edit().putString("token", "tick_alex").putString("userId", "u2").commit()
        handOver("p#$TICK/#1share-7")
        decided(TickCore.get(app))
        assertEquals("Alex does not see what is Sam's", 0, nm.activeNotifications.size)
    }

    @Test fun `one of another site, and one without a name, is not shown`() {
        val core = taken()
        for (tag in listOf("p#https://tick.example.com/#1share-5", null, "share-5")) handOver(tag)
        decided(core)
        assertEquals(0, nm.activeNotifications.size)
    }

    @Test fun `a notification of the browser that the app does not say itself is shown as it was`() {
        taken()
        val args = handed("p#$TICK/#1slist-5")
        assertTrue((call(TickDelegationService.NOTIFY, args, bundle) as Bundle).getBoolean(TickDelegationService.SUCCESS))
        val until = System.nanoTime() + 10_000_000_000
        while (nm.shown().isEmpty() && System.nanoTime() < until) Thread.sleep(20)
        assertEquals("general_channel_id", nm.shown().single().notification.channelId)
        assertEquals("rings with others standing, also on Android 16", nm.summary()!!.notification.group, nm.shown().single().notification.group)
        val there = call(TickDelegationService.ACTIVE, null, bundle) as Bundle
        @Suppress("DEPRECATION")
        assertEquals(1, there.getParcelableArray(TickDelegationService.ACTIVE_ONES)!!.size)
        call(TickDelegationService.CANCEL, args) { null }
        assertEquals(0, nm.activeNotifications.size)

        // One of a task takes the place of the app's own, and rings also on top of the browser's one before it.
        val id = "0a000000-0000-4000-8000-000000000001"
        assertTrue(Notify.location(app, id, "52.0|4.9|200.0|enter", null, "Water the plants", "Arrived at Home"))
        args.putString(TickDelegationService.TAG, "p#$TICK/#1hatrigger-$id")
        args.putParcelable(TickDelegationService.NOTE, Notification.Builder(app, "x").setSmallIcon(R.drawable.ic_notify).setContentTitle("Water the plants").setOnlyAlertOnce(true).setGroup("the browser's").build())
        call(TickDelegationService.NOTIFY, args, bundle)
        fun tags() = nm.shown().map { it.tag }
        val then = System.nanoTime() + 10_000_000_000
        while (tags() != listOf("p#$TICK/#1hatrigger-$id") && System.nanoTime() < then) Thread.sleep(20)
        assertEquals(listOf("p#$TICK/#1hatrigger-$id"), tags())
        assertEquals(0, nm.shown().single().notification.flags and Notification.FLAG_ONLY_ALERT_ONCE)
        assertEquals("a group without a summary is not safe on Android 16", nm.summary()!!.notification.group, nm.shown().single().notification.group)
        Ringing.cancelAll(app)
        assertEquals("a call without anything in it", false, (call(TickDelegationService.NOTIFY, null, bundle) as Bundle).getBoolean(TickDelegationService.SUCCESS))
    }

    private companion object {
        /** Nothing listens there: every request ends at once. */
        const val TICK = "http://localhost:9"
    }
}
