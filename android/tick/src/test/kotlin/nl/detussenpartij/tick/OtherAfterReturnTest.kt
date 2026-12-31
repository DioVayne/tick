package nl.detussenpartij.tick

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import android.webkit.CookieManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.background.BackgroundPhoto
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.notify.Notice
import nl.detussenpartij.tick.core.notify.PrefsReminderLedger
import nl.detussenpartij.tick.core.notify.TaskNotes
import nl.detussenpartij.tick.core.web.WebHost
import nl.detussenpartij.tick.feature.attachments.AttachPaths
import nl.detussenpartij.tick.feature.attachments.KeptPhotos
import nl.detussenpartij.tick.ui.TickApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import nl.detussenpartij.tick.core.takeover.LoginOnce
import java.io.File

/**
 * The switch-over, a return to the old app, somebody else who logs in there, and the switch-over again
 * (docs/switch-over.md): with the hooks of the real app, everything of the person before is gone and everything of the
 * new person is there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TickApp::class)
class OtherAfterReturnTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val before = TickCore.setup
    private val water = "0a000000-0000-4000-8000-000000000001"
    private val paint = "0a000000-0000-4000-8000-000000000002"

    /** The app starts in a new process: the hooks of all features are there ([TickApp]), the core is made anew. */
    private fun start(): TickCore {
        TickCore.peek()?.scope?.cancel()
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
        TickCore.setup = TickCore.Setup(takesOver = true, keeps = before.keeps, afterCreates = before.afterCreates)
        return TickCore.get(app)
    }

    @After fun over() {
        TickCore.peek()?.scope?.cancel()
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
        TickCore.setup = before
    }

    /** Opens the database, off the main thread; null when it hangs. */
    private fun TickCore.titles(): List<String>? = runBlocking {
        withTimeoutOrNull(20_000) {
            var found: List<String>? = null
            val job = CoroutineScope(Dispatchers.IO).launch {
                found = listOfNotNull(repository.task(water), repository.task(paint)).filter { !it.done }.map { it.title }
            }
            while (job.isActive) kotlinx.coroutines.delay(10)
            found
        }
    }

    private fun json(id: String, title: String) = """{"id":"$id","title":"$title","list":"Inbox","done":false,"remind_at":"${IsoTime.format(System.currentTimeMillis() - 60_000)}"}"""

    /** What the old app keeps of [user], as it writes it. */
    private fun oldApp(user: String, token: String, task: String) = prefs.edit().putString("base", TICK).putString("token", token).putString("userId", user)
        .putString("cache", "[$task]").putString("outbox", "[]").putLong("lastSync", System.currentTimeMillis()).commit()

    private fun file(dir: File, name: String) = File(dir, name).also { it.parentFile!!.mkdirs(); it.writeText("Sam's") }

    private val spoken get() = file(Prefs.voiceDir(app), "voice1.m4a")

    @Test fun `somebody else after a return finds nothing of the person before, and everything of their own`() {
        app.deleteDatabase("tick.db")
        oldApp("u1", "tick_sam", json(water, "Water Sam's plants"))
        assertEquals(listOf("Water Sam's plants"), start().titles())

        // Sam uses this app: everything it keeps of an account, at the same time.
        val sam = start()
        sam.titles()
        PrefsAccountStore(app).save(Account(TICK, "tick_sam", "u1", Account.KIND_APP))
        val e = prefs.edit()
        for (key in LegacyInvariants.OWN_WIPED) e.putString(key, "Sam's")
        e.commit()
        val push = app.getSharedPreferences("tick_push_keys", Context.MODE_PRIVATE)
        push.edit().putString("owner", "$TICK|u1").putString("private", "Sam's").commit()
        val files = listOf(
            spoken, file(File(app.filesDir, KeptPhotos.FOLDER), "u1/photo.jpg"), file(AttachPaths.root(app.cacheDir), "u1/a/letter.pdf"),
            file(File(app.filesDir, BackgroundPhoto.FOLDER), "u1/photo"),
        )
        WebHost.opened(app)
        WebHost.closed()
        CookieManager.getInstance().setCookie(TICK, "tick_session=sam")
        assertTrue(TaskNotes.show(app, Notice(tag = water, title = "Water Sam's plants", taskId = water)) { Notification.Builder(app, "x").setSmallIcon(R.drawable.ic_notify).setContentTitle(it.title) })
        PrefsReminderLedger(app).add("$water|5", 5)
        shadowOf(Looper.getMainLooper()).idle()

        // Back in the old app Sam logs out (it takes away what it knows of) and Alex logs in, with a widget and a calendar.
        for (key in LegacyInvariants.WIPED + LegacyInvariants.WIDGET_WIPED + LegacyInvariants.PHONE_WIPED) if (key !in LegacyInvariants.OWN_WIPED) prefs.edit().remove(key).commit()
        oldApp("u2", "tick_alex", json(paint, "Paint the fence"))
        val alexs = mapOf(
            "outbox" to """[{"k":"1","op":"done","id":"$paint","body":"{\"at\":\"2030-01-01T00:00:00Z\",\"action\":\"android-5\"}","at":5,"q":5,"title":"","tries":0,"next":0}]""",
            "widget_7_view" to "Garden", "phoneCals" to "3,7", "quickDraft" to """{"title":"Buy paint"}""", "locFired" to """{"$paint":"k"}""", "geoSig" to "sig", "deviceStatus" to "{}",
        )
        prefs.edit().apply { for ((k, v) in alexs) putString(k, v) }.commit()
        nm.notify("p#$TICK/#1share-5", -1, Notification.Builder(app, "x").setSmallIcon(R.drawable.ic_notify).setContentTitle("For Alex").build())

        val alex = start()
        assertNotNull("it does not wait for itself", alex.titles())
        shadowOf(Looper.getMainLooper()).idle()
        assertNull("no task of Sam", runBlocking { alex.repository.task(water) })
        for (f in files) assertFalse("${f.parentFile!!.name}/${f.name}", f.exists())
        assertEquals(emptyMap<String, Any>(), push.all)
        assertFalse(CookieManager.getInstance().hasCookies())
        assertEquals("nothing of Sam on the screen, what the browser showed Alex stays", listOf("For Alex"), nm.shown().map { it.notification.extras.getString(Notification.EXTRA_TITLE) })
        assertFalse("$water|5" in PrefsReminderLedger(app).all())
        assertEquals("only the question to log in once more, for Alex's key", "nextLogin", prefs.all.keys.intersect(LegacyInvariants.OWN_WIPED.toSet() + "keyKind").joinToString())
        assertTrue(LoginOnce.due(app, Account(TICK, "tick_alex", "u2")))

        assertEquals("Alex's login", Account(TICK, "tick_alex", "u2"), PrefsAccountStore(app).load())
        assertEquals("$TICK|u2", PrefsAccountStore(app).browserOwner())
        for ((k, v) in alexs) assertEquals(k, v, prefs.getString(k, null))
        assertEquals("Alex's tick waits", true, runBlocking { alex.repository.task(paint) }!!.done)
    }

    @Test fun `the same person after a return keeps what this app kept`() {
        app.deleteDatabase("tick.db")
        oldApp("u1", "tick_sam", json(water, "Water the plants"))
        start().titles()
        prefs.edit().putString("voiceKept", "{}").putString("phoneCalsOwn", "9").commit()
        val files = listOf(spoken, file(File(app.filesDir, KeptPhotos.FOLDER), "u1/photo.jpg"))
        for (user in listOf("u1", "")) {
            oldApp(user, "tick_again$user", json(water, "Water the plants"))
            assertEquals(listOf("Water the plants"), start().titles())
            for (f in files) assertTrue(f.exists())
            assertEquals("{}", prefs.getString("voiceKept", null))
            assertEquals("9", prefs.getString("phoneCalsOwn", null))
        }
    }

    private companion object {
        const val TICK = "http://localhost:9"
    }
}
