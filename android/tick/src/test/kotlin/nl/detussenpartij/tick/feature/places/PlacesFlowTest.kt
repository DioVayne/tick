package nl.detussenpartij.tick.feature.places

import android.app.Application
import nl.detussenpartij.tick.LegacyLocation.Arrivals
import nl.detussenpartij.tick.LegacyLocation.PlacesState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The order in which the app asks what place alerts need, and the lines the Settings block shows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PlacesFlowTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val all = PlacesState(notifications = true, channelBlocked = false, fine = true, background = true, systemLocation = true)
    private val none = PlacesState(notifications = false, channelBlocked = false, fine = false, background = false, systemLocation = true)

    @Test fun `the button asks one thing at a time, explanation first`() {
        assertEquals("nothing yet: explain, then location and notifications in one question", PlacesStep.EXPLAIN_LOCATION, PlacesFlow.next(none))
        assertEquals(PlacesStep.EXPLAIN_LOCATION, PlacesFlow.next(none.copy(notifications = true)))
        assertEquals("only notifications are missing: no explanation about location", PlacesStep.ASK_FOREGROUND, PlacesFlow.next(none.copy(fine = true)))
        assertEquals("then, apart, all the time", PlacesStep.EXPLAIN_BACKGROUND, PlacesFlow.next(all.copy(background = false)))
        assertEquals(PlacesStep.CHANNEL_SETTINGS, PlacesFlow.next(all.copy(channelBlocked = true)))
        assertEquals(PlacesStep.LOCATION_SETTINGS, PlacesFlow.next(all.copy(systemLocation = false)))
        assertEquals(PlacesStep.REGISTER, PlacesFlow.next(all))
        // The background question never comes before location itself.
        assertEquals(PlacesStep.EXPLAIN_LOCATION, PlacesFlow.next(all.copy(fine = false, background = false)))
    }

    @Test fun `after the phone's question the flow goes on, stops, or points to the settings`() {
        val given = all.copy(background = false)
        assertEquals(PlacesStep.EXPLAIN_BACKGROUND, PlacesFlow.afterForeground(given, canAskAgain = true))
        assertEquals("refused, the phone will ask again", PlacesStep.NOTHING, PlacesFlow.afterForeground(none, canAskAgain = true))
        assertEquals("refused for good", PlacesStep.APP_SETTINGS, PlacesFlow.afterForeground(none, canAskAgain = false))

        assertEquals(PlacesStep.REGISTER, PlacesFlow.afterBackground(all, wouldExplain = false))
        assertEquals(PlacesStep.CHANNEL_SETTINGS, PlacesFlow.afterBackground(all.copy(channelBlocked = true), wouldExplain = false))
        assertEquals(PlacesStep.NOTHING, PlacesFlow.afterBackground(given, wouldExplain = true))
        assertEquals(PlacesStep.APP_SETTINGS_BACKGROUND, PlacesFlow.afterBackground(given, wouldExplain = false))
    }

    @Test fun `whether Android would still ask`() {
        fun ask(post: Boolean = false, enabled: Boolean = true, fine: Boolean = false, fineWhy: Boolean = true, postWhy: Boolean = true) =
            PlacesFlow.canAskAgain(post, enabled, fine, fineWhy, postWhy)
        assertTrue(ask())
        assertFalse("notifications switched off in the app's settings only come back there", ask(post = true, enabled = false))
        assertFalse("location refused for good", ask(fineWhy = false))
        assertFalse("notifications refused for good", ask(fine = true, postWhy = false))
        assertTrue("location is there, notifications can still be asked", ask(fine = true))
        assertTrue(ask(post = true, fine = false))
    }

    @Test fun `the status line says on, or what is still needed`() {
        RuntimeEnvironment.setQualifiers("+en")
        assertEquals("Location notifications: on", PlacesFlow.status(context, all))
        assertEquals(
            "Location notifications: still needed: notifications, location, allow location all the time",
            PlacesFlow.status(context, none),
        )
        assertEquals(
            "Location notifications: still needed: notification category Location notifications on, location turned on on the phone",
            PlacesFlow.status(context, all.copy(channelBlocked = true, systemLocation = false)),
        )
        val one = PlacesFlow.status(context, all.copy(skipped = 1)).lines()
        assertEquals("Location notifications: on", one[0])
        assertTrue(one[1], one[1].startsWith("1 task with a place is not being watched: a phone watches at most 100 places"))
        assertTrue(PlacesFlow.status(context, all.copy(skipped = 3)).lines()[1].startsWith("3 tasks with a place are not being watched"))

        RuntimeEnvironment.setQualifiers("+nl")
        assertEquals("Locatiemeldingen: aan", PlacesFlow.status(context, all))
        assertTrue(PlacesFlow.status(context, none).startsWith("Locatiemeldingen: nog nodig: meldingen, locatie, "))
    }

    @Test fun `how late notifications came, in metres and with how many it was measured`() {
        RuntimeEnvironment.setQualifiers("+en")
        assertNull("nothing measured yet", PlacesFlow.stats(context, all))
        assertEquals(
            "Arrival notifications came 120 m inside the circle on average (last 8).",
            PlacesFlow.stats(context, all.copy(arrivals = Arrivals(8, 120.4))),
        )
        assertEquals(
            listOf(
                "Arrival notifications came 35 m before the circle on average (last 12).",
                "In the car: 80 m before the circle on average.",
                "On the bike: 10 m inside the circle on average.",
            ),
            PlacesFlow.stats(context, all.copy(arrivals = Arrivals(12, -34.6), car = Arrivals(4, -80.0), bike = Arrivals(3, 9.6)))!!.lines(),
        )
        RuntimeEnvironment.setQualifiers("+nl")
        assertEquals(
            "Aankomstmeldingen kwamen gemiddeld 120 m binnen de cirkel (laatste 8).",
            PlacesFlow.stats(context, all.copy(arrivals = Arrivals(8, 120.4))),
        )
    }
}
