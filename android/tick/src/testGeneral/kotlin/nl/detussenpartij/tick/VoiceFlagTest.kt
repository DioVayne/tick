package nl.detussenpartij.tick

import android.app.Application
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncEngine
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * When the switch for speaking tasks (`TEST_FEATURES` of the server, `voiceTasks` in `/api/config` and `/config.js`)
 * reaches this phone: on the first start, after an update of the app, after it was turned on, and after a new login.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class VoiceFlagTest {
    private val rig = LegacyRig()

    private fun server(on: Boolean) {
        val features = """["placecheck","condall",${if (on) "\"voicetasks\"," else ""}"makesmaller","aiduration","aimanager"]"""
        rig.server.answers["GET /api/config"] = HttpResponse(200, """{"testFeatures":$features,"voiceTasks":$on}""")
        rig.server.answers["GET /config.js"] = HttpResponse(200, "export default {\"timeZone\":\"Europe/Amsterdam\",\"userId\":\"u1\",\"testFeatures\":$features,\"voiceTasks\":$on};\n")
    }

    /** Is the microphone there, in an app that starts now with what the phone has? */
    private fun there(): Boolean = runBlocking {
        FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
            .also { it.setServerConfig(rig.repo.serverConfig.first()) }.isEnabled("voice")
    }

    @Test fun `on the first start it comes with the first round, and is on without a tap`() {
        server(on = true)
        assertFalse("the server has not said anything yet", there())
        runBlocking { rig.engine.sync(Parts.ALL) }
        assertTrue(there())
        rig.server.offline = true
        assertTrue("an app that was updated or stopped starts with what the phone kept, also offline", there())
    }

    @Test fun `turned on later it comes within the hour, or at once when the list is pulled down`() {
        server(on = false)
        runBlocking { rig.engine.sync(Parts.ALL) }
        server(on = true)
        rig.now += SyncEngine.CONFIG_EVERY_MS - 1
        runBlocking { rig.engine.sync(Parts.ALL) }
        assertFalse("not before the hour is over", there())
        rig.now += 1
        runBlocking { rig.engine.sync(Parts.ALL) }
        assertTrue(there())

        server(on = false)
        runBlocking { rig.repo.refresh() }
        assertFalse(there())
        server(on = true)
        runBlocking { rig.repo.refresh() }
        assertTrue("pull to refresh asks for it", there())
    }

    @Test fun `after a new login it is there at once`() {
        server(on = false)
        runBlocking { rig.engine.sync(Parts.ALL) }
        server(on = true)
        runBlocking { rig.repo.logout(0) }
        assertFalse(there())
        assertEquals(LoginResult.Ok::class, runBlocking { rig.repo.loginWithKey(LegacyRig.ACCOUNT.base, LegacyRig.ACCOUNT.token) }::class)
        runBlocking { rig.engine.sync(Parts.ALL) }
        assertTrue(there())
    }
}
