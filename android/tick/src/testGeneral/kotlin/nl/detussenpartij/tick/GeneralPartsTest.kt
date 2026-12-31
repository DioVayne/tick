package nl.detussenpartij.tick

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.sync.SyncHooks
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Callable
import java.util.concurrent.atomic.AtomicInteger

/**
 * What only the general app has (`src/general/java`): voice add in Quick add and the update check. These tests are
 * not compiled for the Google Play build, which does not have the classes (see PlayPartsTest in `src/testPlay`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class GeneralPartsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var rig: LegacyRig
    private val prefs get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)
    private val asked = AtomicInteger()
    private val release = "nl.detussenpartij.tick"
    private val notices get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before fun setUp() {
        rig = LegacyRig()
        LegacyFakes.install(app, rig, FakeGeofences(), FakeActivities())
        LegacyFakes.installPhone(app, rig)
        prefs.edit().putString("token", "tick_test").commit()
        github("android-v99.0.0")
    }

    @After fun tearDown() {
        LegacyFakes.reset()
    }

    /** GitHub says the newest release has this tag. */
    private fun github(tag: String) {
        Updates.fetcher = Callable {
            asked.incrementAndGet()
            """{"tag_name":"$tag"}"""
        }
    }

    /** This Tick can turn speech into tasks, and its owner turned the test feature on. */
    private fun voiceOn(on: Boolean = true) {
        rig.server.answers["GET /api/config"] = HttpResponse(200, """{"testFeatures":["voicetasks"],"voiceTasks":$on}""")
        runBlocking { rig.repo.refresh() }
    }

    // ---------- the build ----------

    @Test fun `the general build has the parts and asks for the microphone, but never to install anything`() {
        assertTrue(GeneralParts.PRESENT)
        assertFalse(BuildConfig.PLAY_STORE)
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!.toList()
        assertTrue(Manifest.permission.RECORD_AUDIO in asked)
        assertTrue(Manifest.permission.READ_CALENDAR in asked)
        assertFalse("the app never installs: Android asks when the downloaded file is opened", Manifest.permission.REQUEST_INSTALL_PACKAGES in asked)
        assertFalse("Tick only reads the calendar", Manifest.permission.WRITE_CALENDAR in asked)
    }

    // ---------- voice add ----------

    @Test fun `the hook for the microphone button is put in place with the app's list of features`() {
        assertTrue(QuickAddActivity.voice is VoiceAdd.Hook)
        assertEquals(2, VoiceAdd.REQ_MIC)
        assertEquals(LegacyInvariants.REQ_MIC, VoiceAdd.REQ_MIC)
    }

    @Test fun `the microphone button is there only when the server can do it and the user left it on`() {
        assertFalse("the server has not said so", VoiceAdd.available(app))
        voiceOn()
        assertTrue(VoiceAdd.available(app))

        PrefsUserSwitches(app).set("voice", false)
        assertFalse("switched off in Settings", VoiceAdd.available(app))
        PrefsUserSwitches(app).set("voice", true)
        assertTrue(VoiceAdd.available(app))

        voiceOn(false)
        assertFalse("the owner turned the test feature off again", VoiceAdd.available(app))
    }

    @Test fun `the spoken tasks go into the data layer, each subtask under the task it belongs to`() {
        fun create(id: String, title: String, vararg more: Pair<String, Any>) =
            VoicePlan.Create(id, JSONObject().put("id", id).put("title", title).also { o -> more.forEach { o.put(it.first, it.second) } }, title)
        val creates = listOf(
            create("t1", "Groceries", "list" to "Home", "remind_at" to "2030-01-08T08:00:00.000Z"),
            create("s1", "Milk", "parent_id" to "t1"),
            create("s2", "Bread", "parent_id" to "t1"),
            create("t2", "Call Sam"),
            create("s3", "Lost", "parent_id" to "nobody"),
        )

        assertEquals("the number of tasks, subtasks not counted", 2, VoiceAdd.store(rig.tasks, creates))

        val posted = rig.server.writes().filter { it.startsWith("POST /api/tasks ") }.map { JSONObject(it.substringAfter("/api/tasks ")) }
        assertEquals(listOf("Groceries", "Milk", "Bread", "Call Sam"), posted.map { it.getString("title") })
        val groceries = posted[0]
        assertEquals("Home", groceries.getString("list"))
        assertEquals("2030-01-08T08:00:00.000Z", groceries.getString("remind_at"))
        assertEquals("under the id the data layer gave its task", groceries.getString("id"), posted[1].getString("parent_id"))
        assertEquals(groceries.getString("id"), posted[2].getString("parent_id"))
        assertTrue("no list said: the Inbox", posted[3].optString("list", "Inbox") == "Inbox")
        assertTrue(posted[3].isNull("parent_id") || !posted[3].has("parent_id"))
    }

    @Test fun `without a connection the spoken tasks are kept and wait, as a typed task does`() {
        rig.server.offline = true
        val one = listOf(VoicePlan.Create("t1", JSONObject().put("title", "Water the plants"), "Water the plants"))
        assertEquals(1, VoiceAdd.store(rig.tasks, one))
        assertTrue(rig.tasks.cache().contains("Water the plants"))
    }

    // ---------- the update check ----------

    @Test fun `Tick Next never looks on GitHub and never tells about an update`() {
        assumeFalse("about Tick Next, not the build of the switch-over (SwitchTest)", BuildConfig.SWITCHED)
        assertFalse("this app is not the one the release files are built for", Updates.available(app))
        Updates.checkIfDue(app)
        runBlocking { SyncHooks.runAfterPeriodic(app) }
        assertNull(Updates.checkNow(app))
        assertNull(GeneralParts.updateCheckNow(app))
        assertNull("no download to open", GeneralParts.updateDownload(app))
        assertFalse(LegacyPhone.openUpdateDownload(app))
        assertEquals(LegacyPhone.UpdateAnswer.Latest, runBlocking { LegacyPhone.checkForUpdate(app) })

        assertEquals("GitHub was not asked once", 0, asked.get())
        assertEquals(0, notices.allNotifications.size)
        assertEquals(0L, Prefs.updateCheckedAt(app))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun `the app the release files are built for is told once about a newer version, and only a tap opens the download`() {
        Updates.checkIfDue(app, release)

        assertEquals(1, asked.get())
        val notice = notices.getNotification(Updates.NOTIFICATION_ID)
        assertNotNull(notice)
        assertEquals(LegacyInvariants.UPDATE_NOTIFICATION, Updates.NOTIFICATION_ID)
        assertEquals(LegacyInvariants.UPDATE_CHANNEL, Updates.CHANNEL)
        assertEquals("updates", notice.channelId)
        assertNotNull("rings with others standing, also on Android 16", notice.group)
        assertEquals(app.getString(R.string.nat_update_title, "99.0.0"), shadowOf(notice).contentTitle.toString())
        assertNull("nothing was opened or downloaded by the check itself", shadowOf(app).nextStartedActivity)
        val tap = shadowOf(notice.contentIntent).savedIntent
        assertEquals(Intent.ACTION_VIEW, tap.action)
        assertEquals("the fixed file of the newest release", "https://github.com/DioVayne/tick/releases/latest/download/Tick.apk", tap.dataString)
        assertEquals("99.0.0", Prefs.updateNotified(app))

        // The same day: not asked again. A day later, the same version: asked, not told again.
        app.getSystemService(NotificationManager::class.java).cancelAll()
        Updates.checkIfDue(app, release)
        assertEquals(1, asked.get())
        prefs.edit().putLong("updateCheckedAt", System.currentTimeMillis() - UpdateCheck.INTERVAL_MS).commit()
        Updates.checkIfDue(app, release)
        assertEquals(2, asked.get())
        assertEquals(0, notices.allNotifications.size)
    }

    @Test fun `with notifications off a newer version counts as not told, and comes once they are on again`() {
        fun nextDay() {
            prefs.edit().putLong("updateCheckedAt", System.currentTimeMillis() - UpdateCheck.INTERVAL_MS).commit()
            Updates.checkIfDue(app, release)
        }
        notices.setNotificationsEnabled(false)
        Updates.checkIfDue(app, release)
        assertEquals("not told", "", Prefs.updateNotified(app))

        // On again for the app, but this channel is off.
        notices.setNotificationsEnabled(true)
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(Updates.CHANNEL, "Updates", NotificationManager.IMPORTANCE_DEFAULT))
        manager.getNotificationChannel(Updates.CHANNEL).importance = NotificationManager.IMPORTANCE_NONE
        nextDay()
        assertEquals("the channel is off", "", Prefs.updateNotified(app))

        manager.getNotificationChannel(Updates.CHANNEL).importance = NotificationManager.IMPORTANCE_DEFAULT
        manager.cancelAll()
        nextDay()
        assertNotNull(notices.getNotification(Updates.NOTIFICATION_ID))
        assertEquals("99.0.0", Prefs.updateNotified(app))
        manager.cancelAll()
        nextDay()
        assertEquals("told once", 0, notices.allNotifications.size)
    }

    @Test fun `no newer version, a tag that is not an app release, or GitHub out of reach tell nothing`() {
        for (tag in listOf("android-v0.0.1", "v99.0.0", "android-v99.0.0-beta", "")) {
            prefs.edit().remove("updateCheckedAt").commit()
            github(tag)
            Updates.checkIfDue(app, release)
            assertNull("$tag is nothing to offer", Updates.checkNow(app, release))
        }
        prefs.edit().remove("updateCheckedAt").commit()
        Updates.fetcher = Callable { throw java.io.IOException("no network") }
        Updates.checkIfDue(app, release)
        assertEquals(0, notices.allNotifications.size)
        assertTrue("a failed look counts as looked, so the app does not ask again every quarter of an hour", Prefs.updateCheckedAt(app) > 0)
    }

    @Test fun `switched off the app does not look`() {
        PrefsUserSwitches(app).set("updates", false)
        Updates.checkIfDue(app, release)
        assertEquals(0, asked.get())
        assertEquals(0, notices.allNotifications.size)
    }

    @Test fun `the button asks now and remembers what it showed`() {
        assertEquals("99.0.0", Updates.checkNow(app, release))
        assertEquals("seen through the button: no notification for this version any more", "99.0.0", Prefs.updateNotified(app))
        prefs.edit().putLong("updateCheckedAt", 0).commit()
        Updates.checkIfDue(app, release)
        assertEquals(0, notices.allNotifications.size)
    }
}
