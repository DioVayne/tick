package nl.detussenpartij.tick.feature.push

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The build with push, without a real Firebase: what the app does before the server offers push (nothing), how
 * Firebase is started from the server's config, and what the service does with a message.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirebasePushTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val options = FirebasePush.Options("tick-test-project", "1234567890", "test-api-key", "1:1234567890:android:abcdef0123456789")

    @Before fun fresh() {
        FirebasePush.reset()
    }

    @After fun stopFirebase() {
        FirebaseApp.getApps(context).forEach { it.delete() }
        FirebasePush.reset()
    }

    @Test fun `the feature is in this build and has no switch of its own`() {
        val registry = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = true), MemoryUserSwitches())
        assertTrue(PushBackend.IN_BUILD)
        assertTrue(registry.isEnabled(PushFeature.id))
        assertFalse(PushFeature.userSwitchable)
    }

    @Test fun `nothing of Firebase runs until the server says which project`() = runBlocking {
        // The app has started (Robolectric made the Application): no FirebaseApp, no start-up provider did it either.
        assertEquals(emptyList<FirebaseApp>(), FirebaseApp.getApps(context))
        assertFalse(FirebasePush.startFromCache(context))
        // Giving up an address that never was does not wake Firebase.
        FirebasePush(context).forget()
        assertEquals(emptyList<FirebaseApp>(), FirebaseApp.getApps(context))
        assertNull(FirebasePush.load(context))
    }

    @Test fun `Firebase starts with the server's options, and another server replaces them`() {
        val app = FirebasePush.start(context, options)
        assertEquals(FirebaseApp.DEFAULT_APP_NAME, app.name)
        assertEquals("tick-test-project", app.options.projectId)
        assertEquals("1234567890", app.options.gcmSenderId)
        assertEquals("test-api-key", app.options.apiKey)
        assertEquals("1:1234567890:android:abcdef0123456789", app.options.applicationId)
        assertSame("the same options again: the same app", app, FirebasePush.start(context, options))

        val other = FirebasePush.start(context, options.copy(projectId = "another-tick", appId = "1:999:android:0123"))
        assertNotSame(app, other)
        assertEquals("another-tick", FirebaseApp.getInstance().options.projectId)
        assertEquals(1, FirebaseApp.getApps(context).size)
    }

    @Test fun `the options are kept for a start without the server`() {
        FirebasePush.save(context, options)
        assertEquals(options, FirebasePush.load(context))
        assertTrue(FirebasePush.startFromCache(context))
        assertEquals("tick-test-project", FirebaseApp.getInstance().options.projectId)
        FirebasePush.save(context, null)
        assertNull(FirebasePush.load(context))
    }

    @Test fun `an installation ID nobody asked for is news, the same one again is not`() {
        FirebasePush.save(context, options)
        assertTrue("the first one in this run", FirebasePush.registered(context, "fid-1"))
        assertFalse(FirebasePush.registered(context, "fid-1"))
        assertTrue("it changed: the server must hear", FirebasePush.registered(context, "fid-2"))
    }

    @Test fun `the service hands a push and a new address on`() {
        val pushes = ArrayList<String>()
        var addresses = 0
        val onSealed = TickPushService.onSealed
        val onAddress = TickPushService.onAddress
        TickPushService.onSealed = { _, sealed -> pushes += sealed }
        TickPushService.onAddress = { addresses++ }
        try {
            val service = Robolectric.buildService(TickPushService::class.java).create().get()
            service.onMessageReceived(RemoteMessage.Builder("tick").addData("enc", "c2VhbGVk").build())
            assertEquals(listOf("c2VhbGVk"), pushes)
            // What an older server sends, readable for Firebase, is left alone; so is a message with nothing for Tick.
            service.onMessageReceived(RemoteMessage.Builder("tick").addData("payload", """{"title":"Call Sam","to":"u1"}""").build())
            service.onMessageReceived(RemoteMessage.Builder("tick").addData("payload", """{"title":"Call Sam","to":"u1"}""").addData("enc", "c2VhbGVk").build())
            service.onMessageReceived(RemoteMessage.Builder("tick").addData("other", "x").build())
            assertEquals(1, pushes.size)

            FirebasePush.save(context, options)
            service.onRegistered("fid-1")
            service.onRegistered("fid-1")
            assertEquals(1, addresses)
        } finally {
            TickPushService.onSealed = onSealed
            TickPushService.onAddress = onAddress
        }
    }

    @Test fun `the manifest has the service, keeps Firebase from starting by itself and measures nothing`() {
        val pm = context.packageManager
        val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS)
        val service = info.services!!.single { it.name == TickPushService::class.java.name }
        assertFalse(service.exported)
        val handlers = pm.queryIntentServices(Intent("com.google.firebase.MESSAGING_EVENT").setPackage(context.packageName), 0)
        assertEquals("ours comes before the library's own", TickPushService::class.java.name, handlers.first().serviceInfo.name)
        assertEquals(emptyList<String>(), info.providers.orEmpty().map { it.name }.filter { "firebase" in it.lowercase() })

        val meta = pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData
        assertEquals(false, meta.getBoolean("firebase_messaging_auto_init_enabled", true))
        assertEquals(false, meta.getBoolean("firebase_analytics_collection_enabled", true))
        assertEquals(false, meta.getBoolean("delivery_metrics_exported_to_big_query_enabled", true))
        assertEquals(true, meta.getBoolean("firebase_messaging_installation_id_enabled", false))
        assertTrue(pm.getServiceInfo(ComponentName(context, TickPushService::class.java), 0).enabled)
    }
}
