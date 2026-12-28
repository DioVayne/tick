package nl.detussenpartij.tick

import nl.detussenpartij.tick.feature.account.BuildAddress
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.AppRoot
import nl.detussenpartij.tick.ui.appStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The Google Play build starts on app.ticktodo.nl and can log in on any other Tick, as the app before it could. Only
 * compiled for that build; the Tick behind it is made up, nothing goes to the real one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlayLoginTest {
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    @Test fun `the app starts on its own Tick, with a way to another address and back`() {
        assertEquals("https://app.ticktodo.nl", BuildAddress.START)
        for (lang in listOf("en", "nl")) {
            val tick = SampleTick(lang, loggedIn = false, lastBase = BuildAddress.START)
            appStage(tick, lang, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, fixedBase = BuildAddress.fixed) }) {
                assertTrue("${all()}", has(s(R.string.login_password)) && has("app.ticktodo.nl"))
                click(s(R.string.nat_other_address))
                assertTrue("the address step, with the way back: ${all()}", has(s(R.string.nat_connect_title)) && canClick("app.ticktodo.nl"))
            }
        }
    }

    @Test fun `somebody with a Tick of their own logs in there again`() {
        val tick = SampleTick(loggedIn = false, lastBase = SampleTick.BASE)
        appStage(tick, content = { AppRoot(tick.features, tick.repo, tick.actions, tick.look, fixedBase = BuildAddress.fixed) }) {
            assertTrue("${all()}", has(s(R.string.login_password)) && has("tick.example.com"))
        }
    }
}
