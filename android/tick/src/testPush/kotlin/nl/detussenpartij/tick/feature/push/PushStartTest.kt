package nl.detussenpartij.tick.feature.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import com.google.firebase.messaging.RemoteMessage
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.account.PrefsAccountStore
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.notify.PrefsPushKeyStore
import nl.detussenpartij.tick.core.notify.PushCrypto
import nl.detussenpartij.tick.core.notify.PushKeys
import nl.detussenpartij.tick.ui.TickApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

/**
 * Android starts the app for a push alone: the real app and the real service, with what an earlier run left on the
 * phone and no screen at all. The message is the one the server and the app both test with.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = TickApp::class)
class PushStartTest {
    private val app: TickApp get() = RuntimeEnvironment.getApplication() as TickApp
    private val sample = (TickJson.parseToJsonElement(File("../core/src/test/resources/push-contract/fcm-sealed.json").readText()) as JsonObject).child("tick")!!
    private val base = "http://127.0.0.1:9" // where nothing answers
    private val store get() = PrefsPushKeyStore(app)

    private fun key(name: String) = PushCrypto.decode(sample.text(name)!!)!!

    private fun start(userId: String) {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.getSharedPreferences(PrefsAccountStore.FILE, Context.MODE_PRIVATE).edit()
            .putString(PrefsAccountStore.BASE, base).putString(PrefsAccountStore.TOKEN, "tick_test").putString(PrefsAccountStore.USER_ID, userId).commit()
        store.save("$base|$userId", PushKeys(key("uaPriv"), key("p256dh"), key("auth")))
        // The process is new: what was in memory is gone, what was stored is not.
        TickCore.peek()?.scope?.let { old -> ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null); old.coroutineContext[kotlinx.coroutines.Job]?.cancel() }
        app.onCreate()
    }

    private fun push(sealed: String) {
        val service = Robolectric.buildService(TickPushService::class.java).create().get()
        // As Firebase does: on a thread of its own, which waits for the work.
        val thread = Thread { service.onMessageReceived(RemoteMessage.Builder("tick").addData("enc", sealed).build()) }.apply { start() }
        for (i in 1..600) {
            if (!thread.isAlive) return
            Thread.sleep(25)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
        }
        throw AssertionError("the service does not end")
    }

    private fun shown(): List<Notification> = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.filter { it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }

    @Before fun noFirebase() = FirebasePush.reset()

    @Test fun `a push that starts the app opens and shows, without a screen`() {
        start("u1")
        push(sample.child("data")!!.text("enc")!!)
        val note = shown().single()
        assertEquals("Planten water geven 🌱", note.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Sanne: \"vóór 18:00\"", note.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertNull("no screen was opened", shadowOf(app).nextStartedActivity)
    }

    @Test fun `one for another person shows nothing, also when it opens`() {
        start("u2")
        push(sample.child("data")!!.text("enc")!!)
        assertEquals(0, shown().size)
    }

    @Test fun `one that does not open shows nothing and stops nothing`() {
        start("u1")
        val sealed = sample.child("data")!!.text("enc")!!
        push(sealed.dropLast(4) + "AAAA")
        assertEquals(0, shown().size)
        assertNotNull(store.renewedAt)
        // This server never offered push here, so no keys are kept for it.
        assertNull(store.load("$base|u1"))
        push(sealed)
        assertEquals(0, shown().size)
    }

    @Test fun `the keys stand in a file of their own, not with the login`() {
        start("u1")
        val dir = File(app.applicationInfo.dataDir, "shared_prefs")
        assertEquals("tick_push_keys", PrefsPushKeyStore.FILE)
        val secret = sample.text("uaPriv")!!
        for (file in dir.listFiles().orEmpty().filter { it.name != "${PrefsPushKeyStore.FILE}.xml" }) assertFalse(file.name, secret in file.readText())
    }
}
