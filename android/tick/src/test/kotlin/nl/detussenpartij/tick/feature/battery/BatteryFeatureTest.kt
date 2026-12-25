package nl.detussenpartij.tick.feature.battery

import android.app.Activity
import android.app.Application
import android.os.PowerManager
import android.provider.Settings
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.LegacyLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The battery help: what it knows about this phone, and what its button asks Android. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BatteryFeatureTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @Test fun `it shows whether Android holds Tick back, and the steps for this phone`() {
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.setIgnoringBatteryOptimizations(app.packageName, false)
        val limited = LegacyLocation.batteryState(app)
        assertFalse(limited.unrestricted)
        assertTrue(limited.brand.isNotBlank())
        for (lang in listOf("en", "nl")) {
            RuntimeEnvironment.setQualifiers("+$lang")
            assertTrue(app.getString(limited.steps).startsWith("1. "))
        }
        power.setIgnoringBatteryOptimizations(app.packageName, true)
        assertTrue(LegacyLocation.batteryState(app).unrestricted)
        // Only the Google Play build may not ask Android directly.
        assertEquals(!BuildConfig.PLAY_STORE, limited.canPrompt)
    }

    @Test fun `the button asks Android for the exemption, or opens the app's settings in the Google Play build`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, false)
        assertTrue(LegacyLocation.askBattery(activity))
        val started = shadowOf(activity).nextStartedActivity
        val expected = if (BuildConfig.PLAY_STORE) Settings.ACTION_APPLICATION_DETAILS_SETTINGS else Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
        assertEquals(expected, started.action)
        assertEquals("package:${app.packageName}", started.dataString)

        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        assertFalse("nothing to ask", LegacyLocation.askBattery(activity))
    }
}
