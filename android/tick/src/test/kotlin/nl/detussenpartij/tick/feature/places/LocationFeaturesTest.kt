package nl.detussenpartij.tick.feature.places

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.os.Looper
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.FakeActivities
import nl.detussenpartij.tick.FakeGeofences
import nl.detussenpartij.tick.LegacyFakes
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyRig
import nl.detussenpartij.tick.core.feature.BuildFlags
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.serverTask
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The four features around place alerts in the app's own list: which exist in which build and on which server, who
 * has a switch, and that switching place alerts on and off through the registry starts and stops the real work.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LocationFeaturesTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val geofences = FakeGeofences()
    private val activities = FakeActivities()
    private lateinit var rig: LegacyRig

    private fun registry(playStore: Boolean = false, off: Set<String> = emptySet()) =
        FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore), MemoryUserSwitches(off))

    private val ids = listOf("places", "road", "battery", "placecheck")

    @Before fun setUp() {
        rig = LegacyRig()
        rig.engine.onRound = { round -> SyncHooks.runAfterSync(app, round) }
        LegacyFakes.install(app, rig, geofences, activities)
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("token", "tick_test").commit()
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACTIVITY_RECOGNITION,
        )
    }

    @After fun tearDown() = LegacyFakes.reset()

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun `the four features are in the app's list, each with its settings, and only the map of a favourite place as a screen`() {
        val all = FeatureList.all.associateBy { it.id }
        assertTrue(all.keys.containsAll(ids))
        // What a person sets with the notifications; what is only to look into a problem under Advanced.
        val settings = ids.map { all.getValue(it).settings(ServerConfig.NONE) }
        assertEquals(listOf(listOf("places", "placelist", "geolog"), listOf("road"), listOf("battery"), listOf("placecheck")), settings.map { list -> list.map { it.id } })
        assertEquals(mapOf(SettingsGroup.Notify to listOf("places", "placelist", "road"), SettingsGroup.Advanced to listOf("geolog", "battery", "placecheck")), settings.flatten().groupBy({ it.group }, { it.id }))
        for (id in ids) assertEquals(id, if (id == "places") listOf(PlacesFeature.EDIT) else emptyList(), all.getValue(id).destinations().map { it.id })
        // Only place alerts has a switch under Features; the road has its own (off until you turn it on).
        assertEquals(listOf(true, false, false, false), ids.map { all.getValue(it).userSwitchable })
    }

    @Test fun `the general build has place alerts, the road and the battery help, not the test notification`() {
        val r = registry()
        // (Run with -PtickPreset=play the code itself is the Google Play build, and the road says no on its own.)
        assertEquals(listOf(true, !BuildConfig.PLAY_STORE, true, false), ids.map(r::isEnabled))
        assertTrue("places" in r.switchable().map { it.id })
        assertFalse(listOf("road", "battery", "placecheck").any { it in r.switchable().map { f -> f.id } })
    }

    @Test fun `the Google Play build has no road feature, and keeps place alerts and the battery help`() {
        val r = registry(playStore = true)
        assertEquals(listOf(true, false, true, false), ids.map(r::isEnabled))
        // Also when a build forgot to leave the id out: the feature itself says no in a Play build.
        val forgot = FeatureRegistry(FeatureList.all, BuildFlags(playStore = true, compiledOut = emptySet()), MemoryUserSwitches())
        assertFalse(forgot.isEnabled("road"))
    }

    @Test fun `the test notification exists only on a Tick that lists the test feature`() {
        val r = registry()
        assertFalse(r.isEnabled("placecheck"))
        r.setServerConfig(ServerConfig(testFeatures = setOf("placecheck", "condall")))
        assertTrue(r.isEnabled("placecheck"))
        r.setServerConfig(ServerConfig(testFeatures = setOf("condall")))
        assertFalse(r.isEnabled("placecheck"))
    }

    @Test fun `place alerts switched off by the user contribute nothing`() {
        val r = registry(off = setOf("places"))
        assertFalse(r.isEnabled("places"))
        assertFalse(r.enabledFlow.value.flatMap { it.settings(ServerConfig.NONE) }.any { it.id == "places" || it.id == "geolog" })
        assertTrue("the battery help stays", r.isEnabled("battery"))
    }

    @Test fun `the registry starts the work once a screen is up, and the user's switch stops and restarts it`() {
        rig.server.put(serverTask("a", lat = 52.0))
        val user = PrefsUserSwitches(app)
        val r = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), user)
        runBlocking { rig.engine.sync() }
        settle()
        geofences.calls.clear()
        geofences.registered.clear()

        // Until the first screen is drawn the registry starts nothing.
        r.load()
        assertEquals(emptyList<String>(), geofences.calls)
        r.startBackground()
        settle()
        assertTrue(geofences.calls.toString(), geofences.calls.isEmpty() || geofences.calls.any { it.startsWith("add") })

        user.set("places", false)
        settle()
        assertFalse(r.isEnabled("places"))
        assertEquals(emptySet<String>(), geofences.registered)
        assertEquals("remove all", geofences.calls.last())
        assertEquals(listOf("unsubscribe"), activities.calls)

        geofences.calls.clear()
        user.set("places", true)
        settle()
        assertTrue(r.isEnabled("places"))
        assertEquals(1, geofences.registered.size)
        assertTrue(geofences.calls.toString(), geofences.calls.any { it.startsWith("add a#") })
    }

    @Test fun `a test notification that waits is cancelled when the server drops the test feature`() {
        val r = registry()
        r.setServerConfig(ServerConfig(testFeatures = setOf("placecheck")))
        r.startBackground()
        LegacyLocation.schedulePlaceCheck(app)
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        assertEquals(1, alarms.scheduledAlarms.size)
        assertEquals(LegacyLocation.PlaceCheckResult.WAITING, runBlocking { LegacyLocation.placeCheckState(app) }.result)

        r.setServerConfig(ServerConfig.NONE)
        assertEquals(0, alarms.scheduledAlarms.size)
    }
}
