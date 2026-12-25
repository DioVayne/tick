package nl.detussenpartij.tick.feature.road

import android.app.Application
import nl.detussenpartij.tick.LegacyLocation.RoadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The line under the switch of "On time on the road". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class RoadSettingsTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    @Test fun `nothing while it is off, what is missing, or on with the margins Tick uses now`() {
        RuntimeEnvironment.setQualifiers("+en")
        assertNull("the switch says that", roadStatus(context, RoadState(on = false, places = true, activity = true)))
        assertEquals("Only works when location notifications are on.", roadStatus(context, RoadState(on = true, places = false, activity = true)))
        assertEquals("On, but permission for “Physical activity” is missing.", roadStatus(context, RoadState(on = true, places = true, activity = false)))
        assertEquals(
            "On. In the car circles grow by 1000 m, on the bike by 300 m.",
            roadStatus(context, RoadState(on = true, places = true, activity = true, carMargin = 1000, bikeMargin = 300)),
        )
        RuntimeEnvironment.setQualifiers("+nl")
        assertEquals(
            "Aan. In de auto worden cirkels 750 m groter, op de fiets 150 m.",
            roadStatus(context, RoadState(on = true, places = true, activity = true, carMargin = 750, bikeMargin = 150)),
        )
    }
}
