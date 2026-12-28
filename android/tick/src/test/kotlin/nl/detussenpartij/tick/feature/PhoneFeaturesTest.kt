package nl.detussenpartij.tick.feature

import android.app.Application
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.feature.phone.PhoneFeature
import nl.detussenpartij.tick.feature.phonecal.PhoneCalFeature
import nl.detussenpartij.tick.feature.updates.UpdatesFeature
import nl.detussenpartij.tick.feature.voice.VoiceFeature
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The four features of milestone 4C in the registry: `phone`, `phonecal`, `voice` and `updates`. Which exist in which
 * build and on which Tick, and which have a switch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PhoneFeaturesTest {
    private val everything = ServerConfig(testFeatures = setOf("voicetasks"), flags = mapOf("calendarFeeds" to true, "voiceTasks" to true))

    private fun registry(playStore: Boolean = false, server: ServerConfig = ServerConfig.NONE, off: Set<String> = emptySet()) =
        FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore), MemoryUserSwitches(off)).also { it.setServerConfig(server) }

    @Test fun `the four are in the app's list, each in its own folder`() {
        val ids = FeatureList.all.map { it.id }
        for (id in listOf("phone", "phonecal", "voice", "updates")) assertTrue(id, id in ids)
        assertEquals("calendarFeeds", PhoneCalFeature.SERVER_FLAG)
        assertEquals("voiceTasks", VoiceFeature.SERVER_FLAG)
    }

    @Test fun `what the phone must allow is always there and has no switch`() {
        for (play in listOf(false, true)) {
            val r = registry(playStore = play, off = setOf("phone"))
            assertTrue(r.isEnabled("phone"))
            assertNotNull("the app shortcut opens it by this id", r.destination(LegacyPhone.SCREEN))
            assertTrue("phone" !in r.switchable().map { it.id })
        }
        assertEquals("phone", LegacyPhone.SCREEN)
        assertFalse(PhoneFeature.userSwitchable)
        // In Settings it is a row under Advanced that opens the screen itself, and the warning on the start screen.
        val row = PhoneFeature.settings(ServerConfig.NONE).first()
        assertEquals(SettingsGroup.Advanced, row.group)
        assertEquals(SettingsPlace.Screen(LegacyPhone.SCREEN), row.place)
        assertNotNull(row.notice)
    }

    @Test fun `calendars on this phone exist only on a Tick that offers calendars, in every build`() {
        for (play in listOf(false, true)) {
            assertFalse("the server has not answered yet", registry(playStore = play).isEnabled("phonecal"))
            assertFalse(registry(playStore = play, server = ServerConfig(flags = mapOf("calendarFeeds" to false))).isEnabled("phonecal"))
            assertTrue(registry(playStore = play, server = everything).isEnabled("phonecal"))
            assertFalse("the user's own switch", registry(playStore = play, server = everything, off = setOf("phonecal")).isEnabled("phonecal"))
            assertTrue("phonecal" in registry(playStore = play, server = everything).switchable().map { it.id })
        }
    }

    @Test fun `voice add is never in the Google Play build, whatever the server says`() {
        val play = registry(playStore = true, server = everything)
        assertFalse(play.isEnabled("voice"))
        assertTrue("voice" in FeatureList.PLAY_LEAVES_OUT)
        assertTrue("its switch is not shown there either", "voice" !in play.switchable().map { it.id })
        assertFalse(VoiceFeature.available(nl.detussenpartij.tick.core.feature.FeatureContext(FeatureList.buildFlags(true), everything, MemoryUserSwitches())))
    }

    @Test fun `in the general build voice add exists only where the server turned the test feature on`() {
        // A build made with -PtickPreset=play does not compile the recorder at all: there it is never available.
        val inBuild = !BuildConfig.PLAY_STORE
        assertEquals(inBuild, LegacyPhone.voiceInBuild())
        assertEquals(inBuild, registry(server = everything).isEnabled("voice"))
        assertFalse("the server has not answered yet", registry().isEnabled("voice"))
        assertFalse("the test feature alone is not enough: the server must be able to do it", registry(server = ServerConfig(testFeatures = setOf("voicetasks"))).isEnabled("voice"))
        assertFalse(registry(server = ServerConfig(flags = mapOf("voiceTasks" to false, "calendarFeeds" to true))).isEnabled("voice"))
        assertFalse("the user's own switch", registry(server = everything, off = setOf("voice")).isEnabled("voice"))
    }

    @Test fun `the update check is not available while this app is Tick Next, in any build`() {
        assumeFalse("about Tick Next, not the build of the switch-over (SwitchTest)", BuildConfig.SWITCHED)
        assertTrue(BuildConfig.APPLICATION_ID.endsWith(".next"))
        for (play in listOf(false, true)) {
            val r = registry(playStore = play, server = everything)
            assertFalse(r.isEnabled("updates"))
            assertTrue("no switch for what is not there", "updates" !in r.switchable().map { it.id })
            assertNull("no block in Settings", r.enabled().flatMap { it.settings(everything) }.firstOrNull { it.id == "updates" })
        }
        assertTrue("updates" in FeatureList.PLAY_LEAVES_OUT)
        assertFalse(UpdatesFeature.available(nl.detussenpartij.tick.core.feature.FeatureContext(FeatureList.buildFlags(false), everything, MemoryUserSwitches())))
    }

    @Test fun `a feature with a switch has a name to show next to it`() {
        // Settings names a switch after the name of the feature, else after its first screen.
        for (feature in listOf(PhoneCalFeature, VoiceFeature, UpdatesFeature)) {
            assertTrue(feature.id, feature.userSwitchable)
            assertNotNull(feature.id, feature.name ?: feature.destinations().firstOrNull()?.label)
        }
    }
}
