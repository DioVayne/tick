package nl.detussenpartij.tick

import android.app.Application
import android.content.Context
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A place that is set on this phone (the composer, the detail panel) goes to the copied geofence code at once, from
 * what the phone has: `LegacyLocation.startPlaces` follows the open tasks. The web app relies on the next sync of
 * the phone for this (the old app's `afterSync`); here the place was chosen on the phone itself, perhaps without a
 * connection, and must notify all the same. What `Geo.applyFromCache` then registers is LegacyLocationTest's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyPlaceWatchTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var rig: LegacyRig
    private var applied = 0
    private val applyBefore = LegacyLocation.applyPlaces
    private val delayBefore = LegacyLocation.watchDelayMs

    @Before fun setUp() {
        rig = LegacyRig()
        LegacyFakes.install(app, rig, FakeGeofences(), FakeActivities())
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("token", "tick_test").commit()
        LegacyLocation.applyPlaces = { applied++ }
        LegacyLocation.watchDelayMs = 0
    }

    @After fun tearDown() {
        LegacyLocation.stopPlaces(app)
        LegacyLocation.applyPlaces = applyBefore
        LegacyLocation.watchDelayMs = delayBefore
        LegacyFakes.reset()
    }

    private fun edit(id: String, fields: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = runBlocking { rig.repo.editTask(id, fields) }

    private fun place(radius: Int) = buildJsonObject {
        put("name", "Station"); put("lat", 52.1); put("lng", 5.1); put("radius", radius); put("trigger", "exit")
    }

    @Test fun `a place set, changed or cleared on this phone is registered at once, also without a connection`() {
        rig.server.put(serverTask("a"), serverTask("b", lat = 52.0))
        runBlocking { rig.repo.refresh() }
        LegacyLocation.startPlaces(app)
        // What the phone had when the watching began is startPlaces' own work.
        assertEquals(0, applied)

        rig.server.offline = true
        edit("a") { put("location", place(200)) }
        assertEquals(1, applied)
        // Nothing about a place: nothing to register.
        edit("a") { put("title", "Another title") }
        edit("b") { put("description", "A note") }
        assertEquals(1, applied)
        // Another radius, "Notify again", and the place taken away.
        edit("a") { put("location", place(350)) }
        assertEquals(2, applied)
        edit("b") { put("location_notified", true) }
        assertEquals(3, applied)
        edit("b") { put("location_notified", false) }
        assertEquals(4, applied)
        edit("a") { put("location", JsonNull) }
        assertEquals(5, applied)
    }

    @Test fun `with place alerts switched off nothing is followed`() {
        rig.server.put(serverTask("a"))
        runBlocking { rig.repo.refresh() }
        LegacyLocation.startPlaces(app)
        LegacyLocation.stopPlaces(app)
        edit("a") { put("location", place(200)) }
        assertEquals(0, applied)
        // Switched on again: followed again, once.
        LegacyLocation.startPlaces(app)
        LegacyLocation.startPlaces(app)
        edit("a") { put("location", place(500)) }
        assertEquals(1, applied)
    }
}
