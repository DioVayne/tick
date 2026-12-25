package nl.detussenpartij.tick.feature.push

import android.content.Context
import android.content.Intent
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The build without push (`-PtickPush=off`): the feature is off for good and nothing of Firebase is in the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NoPushTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun `the feature is not in this build`() {
        assertFalse(PushBackend.IN_BUILD)
        assertNull(PushBackend.source(context))
        assertFalse(FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches()).isEnabled(PushFeature.id))
    }

    @Test fun `there is no Firebase in the app`() {
        assertThrows(ClassNotFoundException::class.java) { Class.forName("com.google.firebase.FirebaseApp") }
        assertThrows(ClassNotFoundException::class.java) { Class.forName("com.google.firebase.messaging.FirebaseMessaging") }
        assertEquals(0, context.packageManager.queryIntentServices(Intent("com.google.firebase.MESSAGING_EVENT").setPackage(context.packageName), 0).size)
    }
}
