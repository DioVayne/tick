package nl.detussenpartij.tick.feature.timeprefs

import nl.detussenpartij.tick.afterSave
import nl.detussenpartij.tick.clock
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.feature.devices.DevicesFeature
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalTime

/** The features of the account's settings (`timeprefs` and `devices`): where they exist, and the words after a change. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccountSettingsFeaturesTest {
    private fun context(server: ServerConfig, play: Boolean = false) = FeatureContext(FeatureList.buildFlags(playStore = play), server, MemoryUserSwitches())
    private val offers = ServerConfig(flags = mapOf("appSettings" to true))

    @Test fun `only on a Tick that takes settings from the app, so never while logged out - and in the Play build too`() {
        for (feature in listOf(TimePrefsFeature, DevicesFeature)) {
            assertFalse(feature.id, feature.available(context(ServerConfig.NONE)))
            assertFalse("an older Tick does not say it", feature.available(context(ServerConfig(flags = mapOf("webLogin" to true)))))
            assertFalse(feature.available(context(ServerConfig(flags = mapOf("appSettings" to false)))))
            assertTrue(feature.available(context(offers)))
            assertTrue(feature.available(context(offers, play = true)))
            assertFalse("a block of settings, not something to switch off", feature.userSwitchable)
            assertTrue(feature in FeatureList.all)
            assertFalse(feature.id in FeatureList.PLAY_LEAVES_OUT)
        }
    }

    @Test fun `Time is a block of Settings, Devices a block and a screen of its own that is not in the bar`() {
        assertEquals("timeprefs", TimePrefsFeature.id)
        assertEquals("timeprefs", TimePrefsFeature.settingsSection.id)
        assertEquals(emptyList<String>(), TimePrefsFeature.destinations().map { it.id })
        assertEquals("devices", DevicesFeature.id)
        assertEquals("devices", DevicesFeature.settingsSection.id)
        val screen = DevicesFeature.destinations().single()
        assertEquals(DevicesFeature.SCREEN, screen.id)
        assertEquals(NavPlace.None, screen.place)
        assertFalse(screen.overlay)
        // As in the web app, under "For you": the notifications, Time, the account, Devices (the whole list is in
        // SettingsBlocksTest).
        val reminders = FeatureList.all.first { it.id == "reminders" }.settingsSection!!
        for (block in listOf(reminders, TimePrefsFeature.settingsSection, DevicesFeature.settingsSection)) assertEquals(SettingsGroup.You, block.group)
        assertTrue(TimePrefsFeature.settingsSection.order > reminders.order)
        assertTrue(DevicesFeature.settingsSection.order > TimePrefsFeature.settingsSection.order)
        // The row of Devices opens the screen itself.
        assertEquals(DevicesFeature.SCREEN, DevicesFeature.settingsSection.opens)
        assertNull(TimePrefsFeature.settingsSection.opens)
    }

    @Test fun `without the server's yes the registry has neither the blocks nor the screen`() {
        val registry = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
        assertNull(registry.destination(DevicesFeature.SCREEN))
        assertFalse(registry.switchable().any { it.id == "timeprefs" || it.id == "devices" })
    }

    @Test fun `with the server's yes the registry has both, whatever the user switched`() {
        val registry = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = true), MemoryUserSwitches(off = setOf("timeprefs", "devices")))
        registry.setServerConfig(offers)
        assertTrue(registry.isEnabled("timeprefs"))
        assertTrue(registry.isEnabled("devices"))
        assertEquals(DevicesFeature.SCREEN, registry.destination(DevicesFeature.SCREEN)?.id)
        registry.setServerConfig(ServerConfig.NONE)
        assertNull(registry.destination(DevicesFeature.SCREEN))
    }

    @Test fun `a time is written with two digits each, on the 24-hour clock`() {
        assertEquals("07:05", clock(LocalTime.of(7, 5)))
        assertEquals("00:00", clock(LocalTime.MIDNIGHT))
        assertEquals("23:59", clock(LocalTime.of(23, 59)))
    }

    @Test fun `after a change the app says Saved, or why it did not happen`() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals("Saved", context.afterSave(Online.Ok(1)))
        assertEquals("Saving failed: Can only be changed while online", context.afterSave(Online.Offline))
        assertEquals("Saving failed: Unknown time zone", context.afterSave(Online.Refused("err.invalid_timezone", "Unknown time zone")))
        assertEquals("the key says it when there is no sentence", "Saving failed: err.invalid_timezone", context.afterSave(Online.Refused("err.invalid_timezone", " ")))
        assertEquals("Saving failed: ", context.afterSave(Online.Refused(null, null)))
        assertEquals("For now this can only be changed in Tick in your browser.", context.afterSave(Online.Refused("err.forbidden", "Not allowed with this sign-in")))
    }
}
