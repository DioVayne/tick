package nl.detussenpartij.tick.feature.placecheck

import android.app.Application
import nl.detussenpartij.tick.LegacyLocation.PlaceCheckResult
import nl.detussenpartij.tick.LegacyLocation.PlaceCheckState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** How the last test notification went, in words. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PlaceCheckSettingsTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test fun `every outcome has its own line`() {
        RuntimeEnvironment.setQualifiers("+en")
        assertEquals("No test yet.", placeCheckStatus(context, PlaceCheckState(PlaceCheckResult.NONE)))
        assertEquals("Waiting for the test notification…", placeCheckStatus(context, PlaceCheckState(PlaceCheckResult.WAITING)))
        assertEquals(
            "Last test: arrived on time, with the screen locked. Place notifications can get through.",
            placeCheckStatus(context, PlaceCheckState(PlaceCheckResult.ARRIVED, lateSeconds = 5, locked = true)),
        )
        assertEquals(
            "Last test: arrived 42 seconds late, but the screen was not locked. Test again with the screen locked.",
            placeCheckStatus(context, PlaceCheckState(PlaceCheckResult.ARRIVED, lateSeconds = 42, locked = false)),
        )
        for (result in listOf(PlaceCheckResult.BLOCKED, PlaceCheckResult.MISSING)) {
            val text = placeCheckStatus(context, PlaceCheckState(result))
            assertEquals(text, true, text.startsWith("Last test: "))
        }
        RuntimeEnvironment.setQualifiers("+nl")
        assertEquals("Nog geen proef gedaan.", placeCheckStatus(context, PlaceCheckState(PlaceCheckResult.NONE)))
    }
}
