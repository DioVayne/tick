package nl.detussenpartij.tick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test

/**
 * The safety rule of the update check: the app may only ever offer a file that updates THIS app. The release files on
 * GitHub are built for one application id; an app with another id (Tick Next, a build of your own) offers nothing.
 */
class UpdateRuleTest {
    @Test fun `only the app the release files are built for is offered an update`() {
        assertEquals("nl.detussenpartij.tick", UpdateRule.RELEASE_APP)
        assertTrue(UpdateRule.offers(false, "nl.detussenpartij.tick"))
    }

    @Test fun `Tick Next, which lives next to that app, is never offered its file`() {
        assumeFalse("about Tick Next, not the build of the switch-over (SwitchTest)", BuildConfig.SWITCHED)
        assertFalse(UpdateRule.offers(false, "nl.detussenpartij.tick.next"))
        assertFalse("this very build", UpdateRule.offers(BuildConfig.PLAY_STORE, BuildConfig.APPLICATION_ID))
        assertTrue("which is Tick Next", BuildConfig.APPLICATION_ID.endsWith(".next"))
        assertFalse(LegacyPhone.updatesAvailable())
    }

    @Test fun `a build of your own, or no id at all, is offered nothing`() {
        assertFalse(UpdateRule.offers(false, "com.example.tick"))
        assertFalse(UpdateRule.offers(false, "com.example.tick.next"))
        assertFalse(UpdateRule.offers(false, "nl.detussenpartij.tick.debug"))
        assertFalse(UpdateRule.offers(false, "NL.DETUSSENPARTIJ.TICK"))
        assertFalse(UpdateRule.offers(false, ""))
        assertFalse(UpdateRule.offers(false, null))
    }

    @Test fun `the Google Play app never looks on GitHub, whatever its id`() {
        assertFalse(UpdateRule.offers(true, "nl.detussenpartij.tick"))
        assertFalse(LegacyPhone.updatesAvailable(playStore = true, applicationId = "nl.detussenpartij.tick"))
    }

    @Test fun `the build that has the update check offers it for the release app only`() {
        assertEquals("the general build has it, the Google Play build does not", !BuildConfig.PLAY_STORE, GeneralParts.PRESENT)
        assertEquals(GeneralParts.PRESENT, LegacyPhone.updatesAvailable(playStore = false, applicationId = "nl.detussenpartij.tick"))
        assertFalse(LegacyPhone.updatesAvailable(playStore = false, applicationId = "nl.detussenpartij.tick.next"))
    }
}
